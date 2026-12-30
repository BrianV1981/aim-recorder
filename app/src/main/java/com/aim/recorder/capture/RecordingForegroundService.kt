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
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.Process
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.CallLog
import android.provider.ContactsContract
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.aim.recorder.MainActivity
import com.aim.recorder.R
import com.aim.recorder.calibration.AudioSourceCandidate
import com.aim.recorder.codec.AudioEncoderFactory
import com.aim.recorder.codec.EncodedAudioResult
import com.aim.recorder.dsp.AudioDspPipeline
import com.aim.recorder.dsp.PreRollRingBuffer
import com.aim.recorder.dsp.SilenceSkipVadConfig
import com.aim.recorder.dsp.SilenceSkipVadProcessor
import com.aim.recorder.dsp.TwoPassCallMasterer
import com.aim.recorder.security.AndroidKeystoreSecretProtector
import com.aim.recorder.security.StandaloneSyncCoordinator
import com.aim.recorder.security.VaultFilterPolicy
import com.aim.recorder.storage.AimBackupHandshake
import com.aim.recorder.storage.AudioCodecProfile
import com.aim.recorder.storage.RecorderAppConfig
import com.aim.recorder.storage.RecordingBookmark
import com.aim.recorder.storage.RecordingFinalizationRequest
import com.aim.recorder.storage.RecordingLocation
import com.aim.recorder.storage.RecordingStorageManager
import com.aim.recorder.storage.SidecarStorageContract
import com.aim.recorder.ui.widget.AimRecorderWidgetProvider
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Foreground microphone service executing:
 * 1) Real-time AudioRecord capture -> pure-Kotlin DSP -> hardware AAC-LC (.m4a @ 48 kbps) -> atomic .props sidecar.
 * 2) Pre-Roll "Audio Dashcam" circular PCM-16 RAM buffer (zero disk wear until Save Pre-Roll flushes & continues live).
 * 3) Shake-to-Mark 3-axis accelerometer bookmarking with crisp haptic pulse confirmation.
 * 4) Real-time Home Screen Widget synchronization.
 */
class RecordingForegroundService : Service() {

    private val isSessionRunning = AtomicBoolean(false)
    private val isPreRollArmed = AtomicBoolean(false)
    private val isActivelyRecording = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)

    private val preRollSaveRequest = AtomicReference<PreRollSaveRequest?>(null)
    private val preemptedStartParams = AtomicReference<ActiveSessionParams?>(null)

    @Volatile
    private var captureThread: Thread? = null

    private var sensorManager: SensorManager? = null
    private var shakeDetector: ShakeToMarkDetector? = null
    private var shakeSensorRegistered: Boolean = false

    private val shakeListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            if (event == null || !isActivelyRecording.get() || isPaused.get()) return
            val detector = shakeDetector ?: return
            val timestampMs = event.timestamp / 1_000_000L
            if (detector.onAccelerometerSample(event.values[0], event.values[1], event.values[2], timestampMs)) {
                val mark = RecordingStateBus.addLiveBookmark("Shake Mark")
                if (mark != null) {
                    Log.i(TAG, "Shake-to-Mark stamped '${mark.label}' at ${mark.offsetMs} ms")
                    triggerBookmarkHapticPulse()
                    updateNotification()
                    AimRecorderWidgetProvider.requestRefreshAll(applicationContext)
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private data class ActiveSessionParams(
        val sourceType: RecordingSourceType,
        val direction: CallDirection,
        val phoneNumber: String?,
        val contactName: String?,
        val voipApp: String?,
        val memoSlug: String?,
        val startedAtEpochMs: Long
    )

    private data class PreRollSaveRequest(
        val memoSlug: String?,
        val triggerLabel: String?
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

                if (isPreRollArmed.get()) {
                    // Seamlessly preempt armed dashcam mode when a call or direct memo starts.
                    Log.i(TAG, "Preempting Pre-Roll Dashcam for ${params.sourceType}")
                    preemptedStartParams.set(params)
                    isPreRollArmed.set(false)
                } else {
                    beginSession(directParams = params, preRollDurationSec = null)
                }
            }

            ACTION_ARM_PREROLL -> {
                val requestedSec = intent.getIntExtra(EXTRA_PREROLL_DURATION_SEC, -1)
                val resolvedSec = if (requestedSec > 0) {
                    PreRollRingBuffer.sanitizeDurationSeconds(requestedSec)
                } else {
                    loadAppConfig().resolvedPreRollDurationSec()
                }
                beginSession(directParams = null, preRollDurationSec = resolvedSec)
            }

            ACTION_SAVE_PREROLL -> {
                val slug = intent.getStringExtra(EXTRA_MEMO_SLUG)
                val triggerLabel = intent.getStringExtra(EXTRA_BOOKMARK_LABEL)
                if (isPreRollArmed.get()) {
                    Log.i(TAG, "Save Pre-Roll requested -> promoting RAM buffer to live .m4a")
                    preRollSaveRequest.set(PreRollSaveRequest(slug, triggerLabel))
                    isPreRollArmed.set(false)
                } else if (!isSessionRunning.get()) {
                    // Graceful fallback if Save Pre-Roll is triggered while idle: start a live memo immediately.
                    val fallbackParams = ActiveSessionParams(
                        sourceType = RecordingSourceType.VOICE_MEMO,
                        direction = CallDirection.UNKNOWN,
                        phoneNumber = null,
                        contactName = null,
                        voipApp = null,
                        memoSlug = slug ?: "preroll_memo",
                        startedAtEpochMs = System.currentTimeMillis()
                    )
                    beginSession(directParams = fallbackParams, preRollDurationSec = null)
                }
            }

            ACTION_TOGGLE_PAUSE -> {
                if (isActivelyRecording.get()) {
                    val nextPaused = !isPaused.get()
                    isPaused.set(nextPaused)
                    RecordingStateBus.onPausedChanged(nextPaused)
                    updateNotification()
                    AimRecorderWidgetProvider.requestRefreshAll(applicationContext)
                }
            }

            ACTION_ADD_BOOKMARK -> {
                if (isActivelyRecording.get()) {
                    val customLabel = intent.getStringExtra(EXTRA_BOOKMARK_LABEL)
                    val attachmentPath = intent.getStringExtra(EXTRA_BOOKMARK_ATTACHMENT)
                    val bookmark = RecordingStateBus.addLiveBookmark(
                        label = customLabel,
                        attachment = attachmentPath
                    )
                    if (bookmark != null) {
                        Log.i(TAG, "Added live bookmark '${bookmark.label}' at ${bookmark.offsetMs} ms")
                        if (intent.getBooleanExtra(EXTRA_TRIGGER_HAPTIC, false)) {
                            triggerBookmarkHapticPulse()
                        }
                        updateNotification()
                        AimRecorderWidgetProvider.requestRefreshAll(applicationContext)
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
        unregisterShakeSensor()
        isPreRollArmed.set(false)
        isActivelyRecording.set(false)
        isSessionRunning.set(false)
        captureThread?.interrupt()
        captureThread = null
        super.onDestroy()
    }

    private fun beginSession(directParams: ActiveSessionParams?, preRollDurationSec: Int?) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            RecordingStateBus.onRecordingStopped(
                summary = null,
                error = "Microphone permission (RECORD_AUDIO) is required."
            )
            AimRecorderWidgetProvider.requestRefreshAll(applicationContext)
            stopSelf()
            return
        }

        if (!isSessionRunning.compareAndSet(false, true)) {
            Log.w(TAG, "Capture session already running; ignoring duplicate start request")
            return
        }

        isPaused.set(false)
        preRollSaveRequest.set(null)
        preemptedStartParams.set(null)

        val initialNotification = if (preRollDurationSec != null) {
            buildPreRollNotification(
                durationSec = preRollDurationSec,
                bufferedSec = 0L
            )
        } else {
            val peerLabel = resolvePeerLabel(requireNotNull(directParams))
            buildRecordingNotification(
                title = "Recording: $peerLabel",
                subtitle = "AAC-LC 48 kbps · Initializing DSP...",
                paused = false,
                bookmarkCount = 0
            )
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    initialNotification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, initialNotification)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "startForeground failed", t)
            isSessionRunning.set(false)
            RecordingStateBus.onRecordingStopped(null, "Foreground microphone start failed: ${t.message}")
            AimRecorderWidgetProvider.requestRefreshAll(applicationContext)
            stopSelf()
            return
        }

        val worker = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            runUnifiedCaptureLoop(directParams, preRollDurationSec)
        }, "aim-audio-capture")
        captureThread = worker
        worker.start()
    }

    private fun stopCaptureAndShutdown() {
        preemptedStartParams.set(null)
        preRollSaveRequest.set(null)
        isPreRollArmed.set(false)
        isActivelyRecording.set(false)
        if (!isSessionRunning.get()) {
            stopForegroundCompat()
            AimRecorderWidgetProvider.requestRefreshAll(applicationContext)
            stopSelf()
        }
    }

    private fun runUnifiedCaptureLoop(
        directParams: ActiveSessionParams?,
        preRollDurationSec: Int?
    ) {
        val appConfig = loadAppConfig()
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

        val preferredCodec = appConfig.resolvedCodec()
        val opened = openAudioRecordWithFallback(
            preferred = appConfig.resolvedAudioSource(),
            preferredSampleRateHz = preferredCodec.defaultSampleRateHz
        )
        if (opened == null) {
            isSessionRunning.set(false)
            RecordingStateBus.onRecordingStopped(
                summary = null,
                error = "Could not initialize AudioRecord on any audio source."
            )
            AimRecorderWidgetProvider.requestRefreshAll(applicationContext)
            stopForegroundCompat()
            stopSelf()
            return
        }

        val (audioRecord, activeSource, sampleRateHz, minBufBytes) = opened
        val frameSamples = (sampleRateHz / 50).coerceAtLeast(320) // 20 ms DSP frames
        val pcmBuffer = ShortArray(maxOf(frameSamples, minBufBytes / 2))

        var audioRecordStarted = false
        var finalSummary: String? = null
        var finalError: String? = null

        var activeParams: ActiveSessionParams? = directParams
        var preRollSamplesToFlush: ShortArray? = null
        var preRollTriggerLabel: String? = null

        try {
            // PHASE 1: Optional Pre-Roll "Audio Dashcam" RAM Ring Buffer (zero disk I/O)
            if (preRollDurationSec != null) {
                val ringBuffer = PreRollRingBuffer(
                    sampleRateHz = sampleRateHz,
                    maxDurationSeconds = preRollDurationSec
                )
                isPreRollArmed.set(true)
                audioRecord.startRecording()
                audioRecordStarted = true

                RecordingStateBus.onPreRollArmed(
                    capacityMs = ringBuffer.maxDurationMs,
                    audioSourceActive = activeSource.wireName
                )
                updateNotification()
                AimRecorderWidgetProvider.requestRefreshAll(applicationContext)

                var lastUiPublishMs = 0L
                var lastWidgetTickMs = 0L

                while (isPreRollArmed.get()) {
                    val read = audioRecord.read(pcmBuffer, 0, frameSamples)
                    if (read <= 0) {
                        if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) {
                            finalError = "AudioRecord pre-roll read error ($read)"
                            break
                        }
                        continue
                    }

                    ringBuffer.write(pcmBuffer, read)

                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastUiPublishMs >= 120L) {
                        lastUiPublishMs = nowMs
                        val (rmsDb, level) = computeRawFrameMeter(pcmBuffer, read)
                        RecordingStateBus.onPreRollTelemetry(
                            bufferedMs = ringBuffer.bufferedDurationMs,
                            capacityMs = ringBuffer.maxDurationMs,
                            inputRmsDb = rmsDb,
                            normalizedLevel = level
                        )
                    }
                    if (nowMs - lastWidgetTickMs >= 1_500L) {
                        lastWidgetTickMs = nowMs
                        updateNotification()
                        AimRecorderWidgetProvider.requestRefreshAll(applicationContext)
                    }
                }

                val saveReq = preRollSaveRequest.getAndSet(null)
                val preemptReq = preemptedStartParams.getAndSet(null)

                when {
                    saveReq != null -> {
                        val drained = ringBuffer.drainInOrder()
                        val bufferedMs = (drained.size.toLong() * 1_000L) / sampleRateHz.toLong()
                        val nowMs = System.currentTimeMillis()
                        preRollSamplesToFlush = drained
                        preRollTriggerLabel = saveReq.triggerLabel ?: "Pre-Roll Trigger"
                        activeParams = ActiveSessionParams(
                            sourceType = RecordingSourceType.VOICE_MEMO,
                            direction = CallDirection.UNKNOWN,
                            phoneNumber = null,
                            contactName = null,
                            voipApp = null,
                            memoSlug = saveReq.memoSlug ?: "preroll_memo",
                            startedAtEpochMs = (nowMs - bufferedMs).coerceAtLeast(0L)
                        )
                        triggerBookmarkHapticPulse()
                    }

                    preemptReq != null -> {
                        ringBuffer.clear()
                        activeParams = preemptReq
                    }

                    else -> {
                        ringBuffer.clear()
                        if (finalError == null) {
                            finalSummary = "Audio Dashcam disarmed (0 bytes written to disk)"
                        }
                        return
                    }
                }
            }

            // PHASE 2: Active Live Recording (direct start, preempted call, or promoted Pre-Roll)
            val params = activeParams ?: return
            val peerLabel = resolvePeerLabel(params)
            val latestConfig = loadAppConfig()
            val activeInputLabel = AudioInputRouter.applyPreferredInputDevice(
                context = applicationContext,
                audioRecord = audioRecord,
                preference = latestConfig.resolvedInputDevicePreference(),
                sourceType = params.sourceType
            )

            // Opt-in one-shot geotagging resolved asynchronously so recording begins with 0 ms delay.
            val capturedLocation = AtomicReference<RecordingLocation?>(null)
            if (latestConfig.optInGeotagging) {
                Thread({
                    val loc = OneShotLocationResolver.resolveOneShot(applicationContext)
                    if (loc != null) {
                        capturedLocation.set(loc)
                        Log.i(TAG, "One-shot geotag resolved (${loc.label ?: "${loc.lat},${loc.lon}"})")
                    }
                }, "aim-oneshot-geo").start()
            }

            val isTwoPassCallSession = params.sourceType == RecordingSourceType.CELLULAR ||
                params.sourceType == RecordingSourceType.VOIP
            val dspConfig = latestConfig.toLiveCaptureDspConfig(
                sourceType = params.sourceType,
                sampleRateHz = sampleRateHz
            )
            var appliedAgcDb = latestConfig.effectiveAgcMaxGainDb(params.sourceType)
            val dspPipeline = AudioDspPipeline(dspConfig)
            val encoder = AudioEncoderFactory.create(
                requested = latestConfig.resolvedCodec(),
                sampleRateHz = sampleRateHz
            )
            val codecProfile = encoder.codecProfile
            val vadProcessor = if (!isTwoPassCallSession &&
                latestConfig.silenceSkipEnabled
            ) {
                SilenceSkipVadProcessor(
                    SilenceSkipVadConfig(
                        sampleRateHz = sampleRateHz,
                        silenceThresholdDb = latestConfig.resolvedSilenceThresholdDb()
                    )
                )
            } else {
                null
            }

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
            var callSpoolFile: File? = null
            var callSpoolStream: BufferedOutputStream? = null
            var spoolScratchBytes = ByteArray(0)
            try {
                if (isTwoPassCallSession) {
                    val spoolDir = File(cacheDir, "call_spool").apply { mkdirs() }
                    val spool = File(spoolDir, "${targetFile.nameWithoutExtension}.spool.pcm")
                    if (spool.exists()) spool.delete()
                    callSpoolFile = spool
                    callSpoolStream = BufferedOutputStream(FileOutputStream(spool), 65_536)
                } else {
                    encoder.start(targetFile)
                    encoderStarted = true
                }
                if (!audioRecordStarted) {
                    audioRecord.startRecording()
                    audioRecordStarted = true
                }

                isActivelyRecording.set(true)
                var encodedSampleCount = 0L

                val flushSamples = preRollSamplesToFlush
                if (!isTwoPassCallSession && flushSamples != null && flushSamples.isNotEmpty()) {
                    val chunk = ShortArray(frameSamples)
                    var offset = 0
                    while (offset < flushSamples.size) {
                        val len = minOf(frameSamples, flushSamples.size - offset)
                        System.arraycopy(flushSamples, offset, chunk, 0, len)
                        dspPipeline.processPcm16InPlace(chunk, len)
                        encoder.encodePcm16(chunk, len)
                        offset += len
                        encodedSampleCount += len.toLong()
                    }
                    val initialElapsedMs = (encodedSampleCount * 1_000L) / sampleRateHz.toLong()
                    val triggerMark = RecordingBookmark(
                        offsetMs = initialElapsedMs,
                        label = preRollTriggerLabel ?: "Pre-Roll Trigger",
                        createdAtIso = SidecarStorageContract.formatUtcIsoTimestamp(System.currentTimeMillis())
                    )
                    RecordingStateBus.onPreRollPromotedToRecording(
                        sourceType = params.sourceType,
                        direction = params.direction,
                        peerLabel = peerLabel,
                        audioSourceActive = activeSource.wireName,
                        codec = codecProfile,
                        initialElapsedMs = initialElapsedMs,
                        triggerBookmark = triggerMark,
                        activeInputDeviceLabel = activeInputLabel
                    )
                } else {
                    RecordingStateBus.onRecordingStarted(
                        sourceType = params.sourceType,
                        direction = params.direction,
                        peerLabel = peerLabel,
                        audioSourceActive = activeSource.wireName,
                        codec = codecProfile,
                        activeInputDeviceLabel = activeInputLabel
                    )
                }

                registerShakeSensorIfEnabled(latestConfig)
                updateNotification()
                AimRecorderWidgetProvider.requestRefreshAll(applicationContext)

                var lastUiPublishMs = 0L

                while (isActivelyRecording.get()) {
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

                    var lastMetrics: com.aim.recorder.dsp.DspFrameMetrics? = null
                    var vadSkipping = false
                    var vadSkippedMs = 0L

                    if (isTwoPassCallSession) {
                        lastMetrics = dspPipeline.processPcm16InPlace(pcmBuffer, read)
                        val outStream = requireNotNull(callSpoolStream)
                        spoolScratchBytes = TwoPassCallMasterer.writePcm16LeChunk(
                            out = outStream,
                            samples = pcmBuffer,
                            count = read,
                            scratchBytes = spoolScratchBytes
                        )
                        encodedSampleCount += read.toLong()
                    } else if (vadProcessor != null) {
                        val vadDecision = vadProcessor.processFrame(pcmBuffer, read)
                        vadSkipping = vadDecision.isSkippingSilence
                        vadSkippedMs = vadDecision.totalSkippedMs
                        for (emitFrame in vadDecision.framesToEmit) {
                            lastMetrics = dspPipeline.processPcm16InPlace(emitFrame, emitFrame.size)
                            encoder.encodePcm16(emitFrame, emitFrame.size)
                            encodedSampleCount += emitFrame.size.toLong()
                        }
                    } else {
                        lastMetrics = dspPipeline.processPcm16InPlace(pcmBuffer, read)
                        encoder.encodePcm16(pcmBuffer, read)
                        encodedSampleCount += read.toLong()
                    }

                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastUiPublishMs >= 65L) {
                        lastUiPublishMs = nowMs
                        val elapsedMs = (encodedSampleCount * 1_000L) / sampleRateHz.toLong()
                        val m = lastMetrics
                        val uiLevel = if (isTwoPassCallSession && m != null) {
                            ((m.inputRmsDb + 82f) / 56f).coerceIn(0.04f, 1.0f)
                        } else {
                            m?.normalizedLevel ?: 0.04f
                        }
                        RecordingStateBus.onFrameTelemetry(
                            elapsedMs = elapsedMs,
                            inputRmsDb = m?.inputRmsDb ?: -96f,
                            outputRmsDb = m?.outputRmsDb ?: -96f,
                            appliedAgcGainDb = if (isTwoPassCallSession) appliedAgcDb.toFloat() else (m?.appliedAgcGainDb ?: 0f),
                            normalizedLevel = uiLevel,
                            vadSkippedMs = vadSkippedMs,
                            vadSkippingActive = vadSkipping
                        )
                    }
                }

                unregisterShakeSensor()
                runCatching { audioRecord.stop() }
                audioRecordStarted = false

                val bookmarksSnapshot = RecordingStateBus.state.value.bookmarks

                // Kick off Android 12+ post-hangup CallLog caller-ID query concurrently with two-pass mastering
                // so caller-ID polling adds zero extra wall-clock latency after hangup.
                val enrichedCallerRef = AtomicReference<Pair<String, String?>?>(null)
                val callerLookupThread = if (params.sourceType == RecordingSourceType.CELLULAR &&
                    params.phoneNumber.isNullOrBlank()
                ) {
                    Thread({
                        enrichedCallerRef.set(resolvePostHangupCallerInfo(params.startedAtEpochMs))
                    }, "aim-calllog-lookup").apply { start() }
                } else {
                    null
                }

                val encodedResult = if (isTwoPassCallSession) {
                    runCatching { callSpoolStream?.flush() }
                    runCatching { callSpoolStream?.close() }
                    callSpoolStream = null

                    val capturedDurationMs = (encodedSampleCount * 1_000L) / sampleRateHz.toLong()
                    val spool = requireNotNull(callSpoolFile)
                    val preMasterDecision = RecordingRulesEngine(latestConfig.toRulesConfig())
                        .evaluatePostRecording(durationMs = capturedDurationMs, sourceType = params.sourceType)

                    if (!preMasterDecision.shouldKeep || encodedSampleCount <= 0L || !spool.exists()) {
                        runCatching { spool.delete() }
                        EncodedAudioResult(
                            file = targetFile,
                            durationMs = capturedDurationMs,
                            bytesWritten = 0L,
                            sha256 = "",
                            codec = codecProfile,
                            bitrateBps = encoder.bitrateBps,
                            sampleRateHz = sampleRateHz
                        )
                    } else {
                        RecordingStateBus.onMasteringStarted(
                            "K-Weighted LUFS · Spectral Tilt · Wiener Denoise ($peerLabel)"
                        )
                        runCatching {
                            getSystemService(NotificationManager::class.java)?.notify(
                                NOTIFICATION_ID,
                                buildRecordingNotification(
                                    title = "Mastering: $peerLabel",
                                    subtitle = "4-Stage K-Weighted LUFS + Wiener Denoise...",
                                    paused = false,
                                    bookmarkCount = bookmarksSnapshot.size
                                )
                            )
                        }
                        encoder.start(targetFile)
                        encoderStarted = true
                        if (latestConfig.enableAgc) {
                            val masterConfig = latestConfig.toCallMasteringConfig(sampleRateHz)
                            val report = TwoPassCallMasterer.masterSpoolFile(
                                rawPcm16LeFile = spool,
                                config = masterConfig
                            ) { masteredChunk, count ->
                                encoder.encodePcm16(masteredChunk, count)
                            }
                            appliedAgcDb = report.appliedMeanSpeechGainDb.roundToInt()
                            Log.i(
                                TAG,
                                String.format(
                                    Locale.US,
                                    "Two-pass mastered %s (%d frames): floor=%.1f dB, speechIn=%.1f dB -> speechOut=%.1f dB, meanGain=+%.1f dB",
                                    targetFile.name,
                                    report.frameCount,
                                    report.measuredNoiseFloorDb,
                                    report.measuredSpeechRmsDb,
                                    report.outputSpeechRmsDb,
                                    report.appliedMeanSpeechGainDb
                                )
                            )
                        } else {
                            TwoPassCallMasterer.streamRawSpoolPassthrough(
                                rawPcm16LeFile = spool,
                                frameSamples = frameSamples
                            ) { rawChunk, count ->
                                encoder.encodePcm16(rawChunk, count)
                            }
                            appliedAgcDb = 0
                        }
                        val finished = encoder.finish()
                        encoderStarted = false
                        runCatching { spool.delete() }
                        finished
                    }
                } else {
                    val finished = encoder.finish()
                    encoderStarted = false
                    finished
                }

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
                        dspAgcDb = appliedAgcDb,
                        location = capturedLocation.get(),
                        enableProvenanceChain = latestConfig.provenanceChainEnabled,
                        bookmarks = bookmarksSnapshot
                    )
                )

                // Post-hangup CallLog enrichment: join concurrent lookup thread started at hangup.
                if (callerLookupThread != null) {
                    runCatching { callerLookupThread.join(4_000L) }
                    if (finalized.kept) {
                        val enriched = enrichedCallerRef.get()
                        if (enriched != null) {
                            finalized = storageManager.renameAndEnrichCallRecording(
                                finalized = finalized,
                                resolvedPhoneNumber = enriched.first,
                                resolvedContactName = enriched.second,
                                startedAtEpochMs = params.startedAtEpochMs
                            )
                        }
                    }
                }

                if (finalized.kept && finalized.audioFile != null && finalized.metadata != null) {
                    val allowExternalSync = VaultFilterPolicy.shouldAllowExternalSync(
                        metadata = finalized.metadata,
                        syncVaultRecordings = latestConfig.syncVaultRecordings
                    )
                    if (allowExternalSync) {
                        AimBackupHandshake.notifyRecordingFinalized(
                            context = applicationContext,
                            audioFile = finalized.audioFile,
                            sidecarFile = finalized.sidecarFile,
                            metadata = finalized.metadata
                        )
                        dispatchStandaloneSyncIfConfigured(
                            config = latestConfig,
                            audioFile = finalized.audioFile,
                            sidecarFile = finalized.sidecarFile,
                            metadata = finalized.metadata
                        )
                    }
                    val sec = finalized.metadata.durationMs / 1000.0
                    val sealTag = finalized.metadata.provenance?.let { " · Seal #${it.chainSeq}" }.orEmpty()
                    finalSummary = "Saved ${finalized.audioFile.name} (${String.format(Locale.US, "%.1fs", sec)}, ${bookmarksSnapshot.size} bookmarks$sealTag)"
                    Log.i(TAG, finalSummary)
                } else {
                    finalSummary = "Discarded short recording (${finalized.reason})"
                    Log.i(TAG, finalSummary)
                }
            } catch (t: Throwable) {
                runCatching { callSpoolStream?.close() }
                runCatching { callSpoolFile?.delete() }
                if (encoderStarted) {
                    runCatching { encoder.abort() }
                }
                throw t
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Capture loop failed", t)
            finalError = t.message ?: t.javaClass.simpleName
        } finally {
            unregisterShakeSensor()
            if (audioRecordStarted) {
                runCatching { audioRecord.stop() }
            }
            runCatching { audioRecord.release() }
            isPreRollArmed.set(false)
            isActivelyRecording.set(false)
            isPaused.set(false)
            isSessionRunning.set(false)
            RecordingStateBus.onRecordingStopped(summary = finalSummary, error = finalError)
            AimRecorderWidgetProvider.requestRefreshAll(applicationContext)
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun dispatchStandaloneSyncIfConfigured(
        config: RecorderAppConfig,
        audioFile: File,
        sidecarFile: File?,
        metadata: com.aim.recorder.storage.SidecarMetadataV2
    ) {
        StandaloneSyncCoordinator.dispatchAsync(
            config = config,
            audioFile = audioFile,
            sidecarFile = sidecarFile,
            metadata = metadata
        ) { res ->
            Log.i(TAG, "Standalone sync finished: success=${res.success} (${res.message})")
        }
    }

    private fun registerShakeSensorIfEnabled(config: RecorderAppConfig) {
        if (!config.shakeToMarkEnabled || shakeSensorRegistered) return
        val sm = getSystemService(SensorManager::class.java) ?: return
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val sensitivity = config.resolvedShakeSensitivity()
        shakeDetector = ShakeToMarkDetector(
            ShakeDetectorConfig(thresholdMetersPerSecSq = sensitivity.thresholdMetersPerSecSq)
        )
        sensorManager = sm
        val registered = sm.registerListener(shakeListener, accel, SensorManager.SENSOR_DELAY_GAME)
        shakeSensorRegistered = registered
        if (registered) {
            Log.i(TAG, "Shake-to-Mark armed (${sensitivity.label}: ${sensitivity.thresholdMetersPerSecSq} m/s^2)")
        }
    }

    private fun unregisterShakeSensor() {
        if (shakeSensorRegistered) {
            runCatching { sensorManager?.unregisterListener(shakeListener) }
            shakeSensorRegistered = false
        }
        shakeDetector?.reset()
        shakeDetector = null
    }

    private fun triggerBookmarkHapticPulse() {
        runCatching {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(
                    VibrationEffect.createOneShot(HAPTIC_PULSE_MS, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(HAPTIC_PULSE_MS)
            }
        }
    }

    private fun computeRawFrameMeter(samples: ShortArray, length: Int): Pair<Float, Float> {
        if (length <= 0) return -96f to 0.04f
        var sumSq = 0.0
        for (i in 0 until length) {
            val norm = samples[i].toDouble() / 32768.0
            sumSq += norm * norm
        }
        val rms = sqrt(sumSq / length.toDouble())
        val rmsDb = if (rms <= 1e-6) -96f else (20.0 * log10(rms)).toFloat().coerceIn(-96f, 0f)
        val level = ((rmsDb + 60f) / 60f).coerceIn(0.04f, 1.0f)
        return rmsDb to level
    }

    private fun resolvePeerLabel(params: ActiveSessionParams): String {
        return params.contactName?.takeIf { it.isNotBlank() }
            ?: params.phoneNumber?.takeIf { it.isNotBlank() }
            ?: if (params.sourceType == RecordingSourceType.VOICE_MEMO) "Field Voice Memo" else "Active Call"
    }

    private fun loadAppConfig(): RecorderAppConfig {
        return AndroidKeystoreSecretProtector.openSettingsStore(applicationContext).load()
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
        val rates = linkedSetOf(preferredSampleRateHz, 32_000, 48_000, 16_000)

        for (source in sources) {
            val androidSource = mapAndroidAudioSource(source)
            for (rate in rates) {
                val minBuf = AudioRecord.getMinBufferSize(
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuf <= 0) continue

                // ~1.0s AudioRecord buffer prevents overrun during retroactive Pre-Roll AAC flush.
                val bufferSize = maxOf(minBuf * 4, rate * 2)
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
        val notification = if (state.status == CaptureStatus.PRE_ROLL_ARMED) {
            buildPreRollNotification(
                durationSec = (state.preRollCapacityMs / 1_000L).toInt().coerceAtLeast(10),
                bufferedSec = (state.preRollBufferedMs / 1_000L).coerceAtLeast(0L)
            )
        } else {
            val title = if (state.status == CaptureStatus.PAUSED) {
                "Paused: ${state.peerLabel.ifBlank { "A.I.M. Recorder" }}"
            } else {
                "Recording: ${state.peerLabel.ifBlank { "A.I.M. Recorder" }}"
            }
            val subtitle = "${state.codec.displayLabel} · ${state.audioSourceActive} · ${state.bookmarks.size} marks"
            buildRecordingNotification(
                title = title,
                subtitle = subtitle,
                paused = state.status == CaptureStatus.PAUSED,
                bookmarkCount = state.bookmarks.size
            )
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, notification)
    }

    private fun buildPreRollNotification(
        durationSec: Int,
        bufferedSec: Long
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
        val savePending = PendingIntent.getService(
            this,
            104,
            Intent(this, RecordingForegroundService::class.java).setAction(ACTION_SAVE_PREROLL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val disarmPending = PendingIntent.getService(
            this,
            105,
            Intent(this, RecordingForegroundService::class.java).setAction(ACTION_STOP_RECORDING),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Audio Dashcam Armed (${bufferedSec}s / ${durationSec}s RAM)")
            .setContentText("Zero disk writes · Tap Save to capture last ${durationSec}s")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentPending)
            .addAction(0, "Save ${durationSec}s", savePending)
            .addAction(0, "Disarm", disarmPending)
            .build()
    }

    private fun buildRecordingNotification(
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
            Intent(this, RecordingForegroundService::class.java).apply {
                action = ACTION_ADD_BOOKMARK
                putExtra(EXTRA_TRIGGER_HAPTIC, true)
            },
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
                description = "Live recording telemetry with Pause, Bookmark, Pre-Roll Dashcam, and Stop controls."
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
        private const val HAPTIC_PULSE_MS = 45L

        const val ACTION_START_RECORDING = "com.aim.recorder.action.START_RECORDING"
        const val ACTION_ARM_PREROLL = "com.aim.recorder.action.ARM_PREROLL"
        const val ACTION_SAVE_PREROLL = "com.aim.recorder.action.SAVE_PREROLL"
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
        const val EXTRA_BOOKMARK_ATTACHMENT = "extra_bookmark_attachment"
        const val EXTRA_PREROLL_DURATION_SEC = "extra_preroll_duration_sec"
        const val EXTRA_TRIGGER_HAPTIC = "extra_trigger_haptic"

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

        fun armPreRoll(
            context: Context,
            durationSeconds: Int? = null
        ) {
            val intent = Intent(context, RecordingForegroundService::class.java).apply {
                action = ACTION_ARM_PREROLL
                if (durationSeconds != null) {
                    putExtra(EXTRA_PREROLL_DURATION_SEC, durationSeconds)
                }
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun savePreRoll(
            context: Context,
            memoSlug: String? = null,
            triggerLabel: String? = null
        ) {
            val intent = Intent(context, RecordingForegroundService::class.java).apply {
                action = ACTION_SAVE_PREROLL
                if (!memoSlug.isNullOrBlank()) putExtra(EXTRA_MEMO_SLUG, memoSlug)
                if (!triggerLabel.isNullOrBlank()) putExtra(EXTRA_BOOKMARK_LABEL, triggerLabel)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun togglePause(context: Context) {
            val intent = Intent(context, RecordingForegroundService::class.java).setAction(ACTION_TOGGLE_PAUSE)
            context.startService(intent)
        }

        fun addBookmark(
            context: Context,
            label: String? = null,
            triggerHaptic: Boolean = false,
            attachment: String? = null
        ) {
            val intent = Intent(context, RecordingForegroundService::class.java).apply {
                action = ACTION_ADD_BOOKMARK
                if (!label.isNullOrBlank()) putExtra(EXTRA_BOOKMARK_LABEL, label)
                if (!attachment.isNullOrBlank()) putExtra(EXTRA_BOOKMARK_ATTACHMENT, attachment)
                if (triggerHaptic) putExtra(EXTRA_TRIGGER_HAPTIC, true)
            }
            context.startService(intent)
        }

        fun stopRecording(context: Context) {
            val intent = Intent(context, RecordingForegroundService::class.java).setAction(ACTION_STOP_RECORDING)
            context.startService(intent)
        }
    }
}
