package com.aim.recorder.wear

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.aim.recorder.wear.protocol.WearMemoManifest
import com.aim.recorder.wear.protocol.WearTransferProtocol
import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Standalone Wear OS microphone foreground service recording offline AAC-LC (.m4a @ 48 kbps)
 * wrist memos with haptic confirmation and automatic Bluetooth RFCOMM transfer to the phone.
 */
class WearMemoRecorderService : Service() {

    private val isRecording = AtomicBoolean(false)

    @Volatile
    private var captureThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startWristCapture()
            ACTION_ADD_MARK -> {
                if (isRecording.get()) {
                    val iso = formatUtcIso(System.currentTimeMillis())
                    val added = WearStateBus.addWristBookmark(createdAtIso = iso)
                    if (added != null) {
                        vibratePulse(40L)
                    }
                }
            }

            ACTION_STOP -> isRecording.set(false)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRecording.set(false)
        captureThread?.interrupt()
        captureThread = null
        super.onDestroy()
    }

    private fun startWristCapture() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            WearStateBus.onWristRecordingStopped("Mic permission needed", WearPhoneSyncClient.countPendingMemos(this))
            stopSelf()
            return
        }
        if (!isRecording.compareAndSet(false, true)) return

        val notification = buildNotification()
        try {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (t: Throwable) {
            Log.e(TAG, "Wear startForeground failed", t)
            isRecording.set(false)
            stopSelf()
            return
        }

        vibratePulse(50L)
        WearStateBus.onWristRecordingStarted()

        val worker = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            runLoop()
        }, "aim-wear-capture")
        captureThread = worker
        worker.start()
    }

    @SuppressLint("MissingPermission")
    private fun runLoop() {
        val sampleRate = 32_000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2_048)

        val audioRecord = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf * 2, sampleRate / 4)
            )
        }.getOrNull()

        if (audioRecord == null || audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord?.release()
            isRecording.set(false)
            WearStateBus.onWristRecordingStopped("Watch mic init failed", WearPhoneSyncClient.countPendingMemos(this))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val transferId = "wear_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val startedEpochMs = System.currentTimeMillis()
        val pendingDir = WearPhoneSyncClient.pendingDir(applicationContext)
        val targetAudio = File(pendingDir, "$transferId.m4a")
        val encoder = WearAacEncoder(sampleRateHz = sampleRate, bitrateBps = 48_000)

        var banner = "Saved wrist memo"
        try {
            encoder.start(targetAudio)
            audioRecord.startRecording()

            val frameSamples = sampleRate / 50 // 20 ms
            val buf = ShortArray(frameSamples)
            var encodedSamples = 0L
            var lastUiMs = 0L

            while (isRecording.get()) {
                val read = audioRecord.read(buf, 0, frameSamples)
                if (read <= 0) continue
                encoder.encodePcm16(buf, read)
                encodedSamples += read.toLong()
                val now = System.currentTimeMillis()
                if (now - lastUiMs >= 150L) {
                    lastUiMs = now
                    WearStateBus.onWristElapsed((encodedSamples * 1_000L) / sampleRate.toLong())
                }
            }

            runCatching { audioRecord.stop() }
            val bookmarksSnapshot = WearStateBus.state.value.wristBookmarks
            val (finalFile, durationMs) = encoder.finish()

            if (finalFile.exists() && finalFile.length() > 0L) {
                val bytes = finalFile.readBytes()
                val manifest = WearMemoManifest(
                    transferId = transferId,
                    watchDeviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Wear OS Watch",
                    startedAtEpochMs = startedEpochMs,
                    durationMs = durationMs.coerceAtLeast(1_000L),
                    sampleRateHz = sampleRate,
                    bitrateBps = 48_000,
                    codecId = "aac_m4a",
                    audioSha256 = WearTransferProtocol.sha256Hex(bytes),
                    totalBytes = bytes.size.toLong(),
                    bookmarks = bookmarksSnapshot
                )
                val manifestFile = File(pendingDir, "$transferId.manifest.json")
                manifestFile.writeText(
                    WearTransferProtocol.json.encodeToString(manifest),
                    StandardCharsets.UTF_8
                )
                banner = "Saved ${durationMs / 1000L}s · syncing..."
                vibratePulse(60L)
                WearPhoneSyncClient.syncPendingMemosAsync(applicationContext)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Wrist capture failed", t)
            runCatching { encoder.abort() }
            banner = "Capture error"
        } finally {
            runCatching { audioRecord.release() }
            isRecording.set(false)
            WearStateBus.onWristRecordingStopped(
                banner = banner,
                pendingCount = WearPhoneSyncClient.countPendingMemos(applicationContext)
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun vibratePulse(durationMs: Long) {
        runCatching {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wear_launcher)
            .setContentTitle("A.I.M. Wrist Memo")
            .setContentText("Recording AAC-LC 48 kbps...")
            .setOngoing(true)
            .build()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(CHANNEL_ID, "Wrist Voice Memos", NotificationManager.IMPORTANCE_LOW)
        nm.createNotificationChannel(ch)
    }

    private fun formatUtcIso(epochMs: Long): String {
        return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(epochMs))
    }

    companion object {
        private const val TAG = "WearMemoService"
        private const val CHANNEL_ID = "aim_wear_capture"
        private const val NOTIFICATION_ID = 4701

        const val ACTION_START = "com.aim.recorder.wear.ACTION_START"
        const val ACTION_ADD_MARK = "com.aim.recorder.wear.ACTION_ADD_MARK"
        const val ACTION_STOP = "com.aim.recorder.wear.ACTION_STOP"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, WearMemoRecorderService::class.java).setAction(ACTION_START)
            )
        }

        fun addBookmark(context: Context) {
            context.startService(
                Intent(context, WearMemoRecorderService::class.java).setAction(ACTION_ADD_MARK)
            )
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, WearMemoRecorderService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
