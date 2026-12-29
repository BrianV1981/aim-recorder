package com.aim.recorder.security

import com.aim.recorder.capture.RecordingStateBus
import com.aim.recorder.storage.RecorderAppConfig
import com.aim.recorder.storage.SidecarMetadataV2
import com.aim.recorder.storage.SidecarStorageContract
import java.io.File

/**
 * Shared pure-JVM standalone cloud sync coordinator used across RecordingForegroundService,
 * StudioEditEngine, WearCompanionBridgeService, and Settings -> Vault connection testing.
 *
 * Enforces:
 * 1) VaultFilterPolicy external sync suppression for Private Vault recordings.
 * 2) Fail-closed AES-256-GCM encryption enforcement when standaloneSyncEncryptEnabled == true
 *    and standaloneSyncPassphrase is blank (REC-003: zero silent plaintext fallback).
 * 3) Real-time UI status/error telemetry via RecordingStateBus (REC-001: zero swallowed errors).
 */
object StandaloneSyncCoordinator {

    const val FAIL_CLOSED_BLANK_PASSPHRASE_MSG =
        "Standalone sync blocked: AES-256-GCM encryption is ON, but passphrase is blank."

    fun buildDestination(config: RecorderAppConfig): SyncDestination? {
        return when (config.resolvedStandaloneSyncType()) {
            SyncDestinationType.NONE -> null
            SyncDestinationType.WEBDAV -> WebDavSyncDestination(
                baseUrl = config.standaloneSyncUrl,
                username = config.standaloneSyncUsername,
                password = config.standaloneSyncSecret
            )

            SyncDestinationType.S3_COMPATIBLE -> S3CompatibleSyncDestination(
                endpointUrl = config.standaloneSyncUrl,
                bucket = config.standaloneSyncBucket,
                region = config.standaloneSyncRegion,
                accessKeyId = config.standaloneSyncUsername,
                secretAccessKey = config.standaloneSyncSecret
            )
        }
    }

    /**
     * Synchronously executes standalone upload for a finalized recording, enforcing Vault policy
     * and fail-closed encryption, and updates RecordingStateBus with the outcome.
     */
    fun executeSync(
        config: RecorderAppConfig,
        audioFile: File,
        sidecarFile: File?,
        metadata: SidecarMetadataV2,
        publishTelemetry: Boolean = true
    ): SyncUploadResult? {
        val destination = buildDestination(config) ?: return null

        if (!VaultFilterPolicy.shouldAllowExternalSync(metadata, config.syncVaultRecordings)) {
            return null
        }

        if (config.standaloneSyncEncryptEnabled && config.standaloneSyncPassphrase.isBlank()) {
            val blocked = SyncUploadResult(
                success = false,
                uploadedCount = 0,
                encrypted = false,
                message = FAIL_CLOSED_BLANK_PASSPHRASE_MSG
            )
            if (publishTelemetry) {
                RecordingStateBus.onStandaloneSyncResult(success = false, message = blocked.message)
            }
            return blocked
        }

        val passphrase = if (config.standaloneSyncEncryptEnabled) {
            config.standaloneSyncPassphrase
        } else {
            null
        }

        val mediaFiles = metadata.bookmarks.mapNotNull { mark ->
            SidecarStorageContract.resolveAttachmentFile(audioFile, mark.attachment)?.takeIf { it.exists() }
        }

        if (publishTelemetry) {
            RecordingStateBus.onStandaloneSyncStarted("${destination.displayName}: uploading ${audioFile.name}...")
        }

        val result = runCatching {
            destination.uploadRecording(
                audioFile = audioFile,
                sidecarFile = sidecarFile,
                mediaFiles = mediaFiles,
                encryptPassphrase = passphrase,
                requireEncryption = config.standaloneSyncEncryptEnabled
            )
        }.getOrElse { err ->
            SyncUploadResult(
                success = false,
                uploadedCount = 0,
                encrypted = config.standaloneSyncEncryptEnabled,
                message = "${destination.displayName} sync error: ${err.message ?: err.javaClass.simpleName}"
            )
        }

        if (publishTelemetry) {
            RecordingStateBus.onStandaloneSyncResult(success = result.success, message = result.message)
        }
        return result
    }

    /**
     * Dispatches standalone sync asynchronously on a dedicated background worker thread
     * when standalone sync is configured and permitted by VaultFilterPolicy.
     */
    fun dispatchAsync(
        config: RecorderAppConfig,
        audioFile: File,
        sidecarFile: File?,
        metadata: SidecarMetadataV2,
        onComplete: ((SyncUploadResult) -> Unit)? = null
    ) {
        if (config.resolvedStandaloneSyncType() == SyncDestinationType.NONE) return
        if (!VaultFilterPolicy.shouldAllowExternalSync(metadata, config.syncVaultRecordings)) return

        Thread({
            val res = executeSync(
                config = config,
                audioFile = audioFile,
                sidecarFile = sidecarFile,
                metadata = metadata,
                publishTelemetry = true
            )
            if (res != null) {
                onComplete?.invoke(res)
            }
        }, "aim-standalone-sync").start()
    }

    /**
     * Validates configuration (including fail-closed encryption passphrase check) and verifies
     * live connectivity & credentials against the configured WebDAV or S3-Compatible endpoint.
     */
    fun testConnection(
        config: RecorderAppConfig,
        publishTelemetry: Boolean = true
    ): SyncUploadResult {
        val destination = buildDestination(config)
            ?: return SyncUploadResult(false, 0, false, "Standalone Cloud Sync is disabled.")

        if (config.standaloneSyncEncryptEnabled && config.standaloneSyncPassphrase.isBlank()) {
            val blocked = SyncUploadResult(
                success = false,
                uploadedCount = 0,
                encrypted = false,
                message = FAIL_CLOSED_BLANK_PASSPHRASE_MSG
            )
            if (publishTelemetry) {
                RecordingStateBus.onStandaloneSyncResult(success = false, message = blocked.message)
            }
            return blocked
        }

        if (publishTelemetry) {
            RecordingStateBus.onStandaloneSyncStarted("Testing ${destination.displayName} connection...")
        }

        val result = runCatching {
            destination.testConnection()
        }.getOrElse { err ->
            SyncUploadResult(
                success = false,
                uploadedCount = 0,
                encrypted = config.standaloneSyncEncryptEnabled,
                message = "${destination.displayName} connection failed: ${err.message ?: err.javaClass.simpleName}"
            )
        }

        val finalMessage = if (result.success && config.standaloneSyncEncryptEnabled) {
            "${result.message} · AES-256-GCM ready"
        } else {
            result.message
        }
        val enriched = result.copy(
            encrypted = config.standaloneSyncEncryptEnabled,
            message = finalMessage
        )
        if (publishTelemetry) {
            RecordingStateBus.onStandaloneSyncResult(success = enriched.success, message = enriched.message)
        }
        return enriched
    }
}
