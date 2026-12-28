package com.aim.recorder.capture

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.Process
import android.provider.CallLog
import android.provider.ContactsContract
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.aim.recorder.MainActivity
import com.aim.recorder.R
import com.aim.recorder.calibration.AudioSourceCandidate
import com.aim.recorder.codec.AacM4aEncoder
import com.aim.recorder.dsp.AudioDspPipeline
import com.aim.recorder.storage.AimBackupHandshake
import com.aim.recorder.storage.AudioCodecProfile
import com.aim.recorder.storage.RecordingFinalizationRequest
import com.aim.recorder.storage.RecordingSettingsStore
import com.aim.recorder.storage.RecordingStorageManager
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground microphone service executing real-time AudioRecord capture ->
 * pure-Kotlin DSP (80 Hz HPF + Adaptive AGC + Soft Limiter) ->
 * hardware AAC-LC (.m4a @ 48 kbps) encoding -> atomic open storage + .props sidecar.
 */
class RecordingForegroundService : Service() {

    private val isRecording = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)

    @Volatile
    private var captureThread: Thread? = null

    private var activeSessionParams: ActiveSessionParams? = null

    private data class ActiveSessionParams(
        val sourceType: RecordingSourceType,
        val direction: CallDirection,
        val phoneNumber: String?,
        val contactName: String?,
        val voipApp: String?,
        val memoSlug: String?,
        val startedAtEpochMs: Long
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_RECORDING -> {
                val sourceType = RecordingSourceType.entries.firstOrNull {
                    it.name == intent.getStringExtra(EXTRA_SOURCE_TYPE)
                } ?: RecordingSourceType.VOICE_MEMO
                val direction = CallDirection.entries.firstOrNull {
                    it.name == intent.getStringExtra(EXTRA_DIRECTION)
                } ?: CallDirection.UNKNOWN
                val params = ActiveSessionParams(
                    sourceType = sourceType,
                    direction = direction,
                    phoneNumber = intent.getStringExtra(EXTRA_PHONE_NUMBER),
                    contactName = intent.getStringExtra(EXTRA_CONTACT_NAME),
                    voipApp = intent.getStringExtra(EXTRA_VOIP_APP),
                    memoSlug = intent.getStringExtra(EXTRA_MEMO_SLUG),
                    startedAtEpochMs = System.currentTimeMillis()
                )
                beginCapture(params)
            }

            ACTION_TOGGLE_PAUSE -> {
                if (isRecording.get()) {
                    val nextPaused = !isPaused.get()
                    isPaused.set(nextPaused)
                    RecordingStateBus.onPausedChanged(nextPaused)
                    updateNotification()
                }
            }

            ACTION_ADD_BOOKMARK -> {
                if (isRecording.get()) {
                    val customLabel = intent.getStringExtra(EXTRA_BOOKMARK_LABEL)
                    val bookmark = RecordingStateBus.addLiveBookmark(customLabel)
                    if (bookmark != null) {
                        Log.i(TAG, "Added live bookmark '${bookmark.label}' at ${bookmark.offsetMs} ms")
                        updateNotification()
                    }
                }
            }

            ACTION_STOP_RECORDING -> {
                stopCaptureAndShutdown()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRecording.set(false)
        captureThread?.interrupt()
        captureThread = null
        super.onDestroy()
    }

    private fun beginCapture(params: ActiveSessionParams) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            RecordingStateBus.onRecordingStopped(
                summary = null,
                error = "Microphone permission (RECORD_AUDIO) is required."
            )
            stopSelf()
            return
        }

        if (!isRecording.compareAndSet(false, true)) {
            Log.w(TAG, "Recording already active; ignoring duplicate start request")
            return
        }

        isPaused.set(false)
        activeSessionParams = params

        val peerLabel = params.contactName?.takeIf { it.isNotBlank() }
            ?: params.phoneNumber?.takeIf { it.isNotBlank() }
            ?: if (params.sourceType == RecordingSourceType.VOICE_MEMO) "Field Voice Memo" else "Active Call"

        val notification = buildNotification(
            title = "Recording: $peerLabel",
            subtitle = "AAC-LC 48 kbps · Initializing DSP...",
            paused = false,
            bookmarkCount = 0
        )

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "startForeground failed", t)
            isRecording.set(false)
            RecordingStateBus.onRecordingStopped(null, "Foreground microphone start failed: ${t.message}")
            stopSelf()
            return
        }

        val worker = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            runCaptureLoop(params, peerLabel)
        }, "aim-audio-capture")
        captureThread = worker
        worker.start()
    }

    private fun stopCaptureAndShutdown() {
        if (!isRecording.get()) {
            stopForegroundCompat()
            stopSelf()
            return
        }
        isRecording.set(false)
        // Worker thread observes isRecording == false, finalizes encoder/sidecar, then stops service.
    }

    private fun runCaptureLoop(params: ActiveSessionParams, peerLabel: String) {
        val settingsStore = RecordingSettingsStore(
            File(filesDir, RecordingSettingsStore.CONFIG_FILE_NAME)
        )
        val appConfig = settingsStore.load()
        val hasAllFiles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
        val appExtDir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: filesDir
        val storageLoc = RecordingStorageManager.resolveActiveDirectory(
            externalStorageRoot = Environment.getExternalStorageDirectory(),
            hasAllFilesAccess = hasAllFiles,
            appExternalFilesDir = appExtDir
        )
        val storageManager = RecordingStorageManager(
            storageDir = storageLoc.directory,
            rulesConfigProvider = { appConfig.toRulesConfig() }
        )

        val opened = openAudioRecordWithFallback(
            preferred = appConfig.resolvedAudioSource(),
            preferredSampleRateHz = AudioCodecProfile.AAC_M4A.defaultSampleRateHz
        )
        if (opened == null) {
            isRecording.set(false)
            RecordingStateBus.onRecordingStopped(
                summary = null,
                error = "Could not initialize AudioRecord on any audio source."
            )
            stopForegroundCompat()
            stopSelf()
            return
        }

        val (audioRecord, activeSource, sampleRateHz, minBufBytes) = opened
        val dspConfig = appConfig.toDspConfig(
            sourceType = params.sourceType,
            sampleRateHz = sampleRateHz
        )
        val effectiveAgcDb = appConfig.effectiveAgcMaxGainDb(params.sourceType)
        val dspPipeline = AudioDspPipeline(dspConfig)
        val codecProfile = AudioCodecProfile.AAC_M4A
        val encoder = AacM4aEncoder(
            sampleRateHz = sampleRateHz,
            bitrateBps = codecProfile.defaultBitrateBps
        )

        val targetFile = storageManager.prepareAudioTarget(
            startedAtEpochMs = params.startedAtEpochMs,
            sourceType = params.sourceType,
            phoneNumber = params.phoneNumber,
            voipApp = params.voipApp,
            contactName = params.contactName,
            memoSlug = params.memoSlug ?: "field_memo",
            codec = codecProfile
        )

        var encoderStarted = false
        var finalSummary: String? = null
        var finalError: String? = null

        try {
            encoder.start(targetFile)
            encoderStarted = true
            audioRecord.startRecording()

            RecordingStateBus.onRecordingStarted(
                sourceType = params.sourceType,
                direction = params.direction,
                peerLabel = peerLabel,
                audioSourceActive = activeSource.wireName,
                codec = codecProfile
            )
            updateNotification()

            val frameSamples = (sampleRateHz / 50).coerceAtLeast(320) // 20 ms DSP frames
            val pcmBuffer = ShortArray(maxOf(frameSamples, minBufBytes / 2))
            var encodedSampleCount = 0L
            var lastUiPublishMs = 0L

            while (isRecording.get()) {
                val read = audioRecord.read(pcmBuffer, 0, frameSamples)
                if (read <= 0) {
                    if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) {
                        finalError = "AudioRecord read error ($read)"
                        break
                    }
                    continue
                }

                if (isPaused.get()) {
                    continue
                }

                val metrics = dspPipeline.processPcm16InPlace(pcmBuffer, read)
                encoder.encodePcm16(pcmBuffer, read)
                encodedSampleCount += read.toLong()

                val nowMs = System.currentTimeMillis()
                if (nowMs - lastUiPublishMs >= 65L) {
                    lastUiPublishMs = nowMs
                    val elapsedMs = (encodedSampleCount * 1_000L) / sampleRateHz.toLong()
                    RecordingStateBus.onFrameTelemetry(
                        elapsedMs = elapsedMs,
                        inputRmsDb = metrics.inputRmsDb,
                        outputRmsDb = metrics.outputRmsDb,
                        appliedAgcGainDb = metrics.appliedAgcGainDb,
                        normalizedLevel = metrics.normalizedLevel
                    )
                }
            }

            runCatching { audioRecord.stop() }
            val bookmarksSnapshot = RecordingStateBus.state.value.bookmarks
            val encodedResult = encoder.finish()
            encoderStarted = false

            var finalized = storageManager.finalizeRecording(
                encoded = encodedResult,
                request = RecordingFinalizationRequest(
                    sourceType = params.sourceType,
                    direction = params.direction,
                    phoneNumber = params.phoneNumber,
                    contactName = params.contactName,
                    voipApp = params.voipApp,
                    startedAtEpochMs = params.startedAtEpochMs,
                    audioSourceUsed = activeSource.wireName,
                    dspAgcDb = effectiveAgcDb,
                    bookmarks = bookmarksSnapshot
                )
            )

            // Post-hangup CallLog enrichment: Android 12+ hides caller ID until CallLog inserts the row after hangup.
            if (finalized.kept &&
                params.sourceType == RecordingSourceType.CELLULAR &&
                params.phoneNumber.isNullOrBlank()
            ) {
                val enriched = resolvePostHangupCallerInfo(params.startedAtEpochMs)
                if (enriched != null) {
                    finalized = storageManager.renameAndEnrichCallRecording(
                        finalized = finalized,
                        resolvedPhoneNumber = enriched.first,
                        resolvedContactName = enriched.second,
                        startedAtEpochMs = params.startedAtEpochMs
                    )
                }
            }

            if (finalized.kept && finalized.audioFile != null && finalized.metadata != null) {
                AimBackupHandshake.notifyRecordingFinalized(
                    context = applicationContext,
                    audioFile = finalized.audioFile,
                    sidecarFile = finalized.sidecarFile,
                    metadata = finalized.metadata
                )
                val sec = finalized.metadata.durationMs / 1000.0
                finalSummary = "Saved ${finalized.audioFile.name} (${String.format(Locale.US, "%.1fs", sec)}, ${bookmarksSnapshot.size} bookmarks)"
                Log.i(TAG, finalSummary)
            } else {
                finalSummary = "Discarded short recording (${finalized.reason})"
                Log.i(TAG, finalSummary)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Capture loop failed", t)
            finalError = t.message ?: t.javaClass.simpleName
            if (encoderStarted) {
                runCatching { encoder.abort() }
            }
        } finally {
            runCatching { audioRecord.release() }
            isRecording.set(false)
            isPaused.set(false)
            activeSessionParams = null
            RecordingStateBus.onRecordingStopped(summary = finalSummary, error = finalError)
            stopForegroundCompat()
            stopSelf()
        }
    }

    private data class OpenedAudioRecord(
        val audioRecord: AudioRecord,
        val source: AudioSourceCandidate,
        val sampleRateHz: Int,
        val minBufferBytes: Int
    )

    @SuppressLint("MissingPermission")
    private fun openAudioRecordWithFallback(
        preferred: AudioSourceCandidate,
        preferredSampleRateHz: Int
    ): OpenedAudioRecord? {
        val sources = linkedSetOf(
            preferred,
            AudioSourceCandidate.VOICE_RECOGNITION,
            AudioSourceCandidate.VOICE_COMMUNICATION,
            AudioSourceCandidate.MIC
        )
        val rates = linkedSetOf(preferredSampleRateHz, 16_000)

        for (source in sources) {
            val androidSource = mapAndroidAudioSource(source)
            for (rate in rates) {
                val minBuf = AudioRecord.getMinBufferSize(
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuf <= 0) continue

                val bufferSize = maxOf(minBuf * 2, rate / 5) // ~100 ms ring buffer
                val record = runCatching {
                    AudioRecord(
                        androidSource,
                        rate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufferSize
                    )
                }.getOrNull() ?: continue

                if (record.state == AudioRecord.STATE_INITIALIZED) {
                    Log.i(TAG, "AudioRecord initialized: source=$source rate=$rate Hz buf=$bufferSize")
                    return OpenedAudioRecord(record, source, rate, minBuf)
                } else {
                    record.release()
                }
            }
        }
        return null
    }

    private fun resolvePostHangupCallerInfo(callStartedAtEpochMs: Long): Pair<String, String?>? {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }

        // Wait briefly for Android's dialer to commit the completed call row to CallLog.Calls.
        val windowStartMs = (callStartedAtEpochMs - 30_000L).coerceAtLeast(0L)
        for (attempt in 0 until 6) {
            if (attempt > 0) {
                runCatching { Thread.sleep(500L) }
            }
            val foundNumber = runCatching {
                contentResolver.query(
                    CallLog.Calls.CONTENT_URI,
                    arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DATE),
                    "${CallLog.Calls.DATE} >= ?",
                    arrayOf(windowStartMs.toString()),
                    "${CallLog.Calls.DATE} DESC"
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val number = cursor.getString(0)?.trim().orEmpty()
                        val cachedName = cursor.getString(1)?.trim().takeUnless { it.isNullOrEmpty() }
                        if (number.isNotEmpty() && !number.equals("unknown", ignoreCase = true)) {
                            number to cachedName
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                }
            }.getOrNull()

            if (foundNumber != null) {
                val resolvedName = foundNumber.second ?: lookupContactDisplayName(foundNumber.first)
                Log.i(TAG, "Post-hangup CallLog enriched caller (attempt=${attempt + 1})")
                return foundNumber.first to resolvedName
            }
        }
        Log.w(TAG, "Post-hangup CallLog did not find a caller number within 3s window")
        return null
    }

    private fun lookupContactDisplayName(phoneNumber: String): String? {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        return runCatching {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phoneNumber)
            )
            contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun mapAndroidAudioSource(candidate: AudioSourceCandidate): Int = when (candidate) {
        AudioSourceCandidate.VOICE_RECOGNITION -> MediaRecorder.AudioSource.VOICE_RECOGNITION
        AudioSourceCandidate.VOICE_COMMUNICATION -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
        AudioSourceCandidate.MIC -> MediaRecorder.AudioSource.MIC
        AudioSourceCandidate.UNPROCESSED -> MediaRecorder.AudioSource.UNPROCESSED
    }

    private fun updateNotification() {
        val state = RecordingStateBus.state.value
        val title = if (state.status == CaptureStatus.PAUSED) {
            "Paused: ${state.peerLabel.ifBlank { "A.I.M. Recorder" }}"
        } else {
            "Recording: ${state.peerLabel.ifBlank { "A.I.M. Recorder" }}"
        }
        val subtitle = "${state.codec.displayLabel} · ${state.audioSourceActive} · ${state.bookmarks.size} marks"
        val notification = buildNotification(
            title = title,
            subtitle = subtitle,
            paused = state.status == CaptureStatus.PAUSED,
            bookmarkCount = state.bookmarks.size
        )
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(
        title: String,
        subtitle: String,
        paused: Boolean,
        bookmarkCount: Int
    ): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            100,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pausePending = PendingIntent.getService(
            this,
            101,
            Intent(this, RecordingForegroundService::class.java).setAction(ACTION_TOGGLE_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val bookmarkPending = PendingIntent.getService(
            this,
            102,
            Intent(this, RecordingForegroundService::class.java).setAction(ACTION_ADD_BOOKMARK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPending = PendingIntent.getService(
            this,
            103,
            Intent(this, RecordingForegroundService::class.java).setAction(ACTION_STOP_RECORDING),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val markLabel = if (bookmarkCount > 0) "+Mark ($bookmarkCount)" else "+Mark"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentPending)
            .addAction(0, if (paused) "Resume" else "Pause", pausePending)
            .addAction(0, markLabel, bookmarkPending)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Active Call & Memo Recording",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Live recording telemetry with Pause, Bookmark, and Stop controls."
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    companion object {
        private const val TAG = "RecordingFgService"
        private const val CHANNEL_ID = "aim_recorder_capture"
        private const val NOTIFICATION_ID = 4101

        const val ACTION_START_RECORDING = "com.aim.recorder.action.START_RECORDING"
        const val ACTION_TOGGLE_PAUSE = "com.aim.recorder.action.TOGGLE_PAUSE"
        const val ACTION_ADD_BOOKMARK = "com.aim.recorder.action.ADD_BOOKMARK"
        const val ACTION_STOP_RECORDING = "com.aim.recorder.action.STOP_RECORDING"

        const val EXTRA_SOURCE_TYPE = "extra_source_type"
        const val EXTRA_DIRECTION = "extra_direction"
        const val EXTRA_PHONE_NUMBER = "extra_phone_number"
        const val EXTRA_CONTACT_NAME = "extra_contact_name"
        const val EXTRA_VOIP_APP = "extra_voip_app"
        const val EXTRA_MEMO_SLUG = "extra_memo_slug"
        const val EXTRA_BOOKMARK_LABEL = "extra_bookmark_label"

        fun startRecording(
            context: Context,
            sourceType: RecordingSourceType,
            direction: CallDirection = CallDirection.UNKNOWN,
            phoneNumber: String? = null,
            contactName: String? = null,
            voipApp: String? = null,
            memoSlug: String? = null
        ) {
            val intent = Intent(context, RecordingForegroundService::class.java).apply {
                action = ACTION_START_RECORDING
                putExtra(EXTRA_SOURCE_TYPE, sourceType.name)
                putExtra(EXTRA_DIRECTION, direction.name)
                putExtra(EXTRA_PHONE_NUMBER, phoneNumber)
                putExtra(EXTRA_CONTACT_NAME, contactName)
                putExtra(EXTRA_VOIP_APP, voipApp)
                putExtra(EXTRA_MEMO_SLUG, memoSlug)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun togglePause(context: Context) {
            val intent = Intent(context, RecordingForegroundService::class.java).setAction(ACTION_TOGGLE_PAUSE)
            context.startService(intent)
        }

        fun addBookmark(context: Context, label: String? = null) {
            val intent = Intent(context, RecordingForegroundService::class.java).apply {
                action = ACTION_ADD_BOOKMARK
                if (!label.isNullOrBlank()) putExtra(EXTRA_BOOKMARK_LABEL, label)
            }
            context.startService(intent)
        }

        fun stopRecording(context: Context) {
            val intent = Intent(context, RecordingForegroundService::class.java).setAction(ACTION_STOP_RECORDING)
            context.startService(intent)
        }
    }
}
