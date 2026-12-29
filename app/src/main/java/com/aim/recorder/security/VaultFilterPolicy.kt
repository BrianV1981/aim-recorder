package com.aim.recorder.security

import com.aim.recorder.capture.CallDirection
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.storage.RecordedEntry
import com.aim.recorder.storage.RecordingBookmark
import com.aim.recorder.storage.RecordingFinalizationRequest
import com.aim.recorder.storage.SidecarMetadataV2

data class SanitizedStudioSelection(
    val selectedClipPath: String?,
    val spliceQueuePaths: List<String>
)

/**
 * Pure-JVM Zero-Trust Private Vault visibility, lifecycle re-lock, Studio selection sanitization,
 * derived Copy-on-Edit inheritance, and external-sync suppression policy.
 */
object VaultFilterPolicy {

    fun isVaultLocked(entry: RecordedEntry): Boolean {
        return entry.metadata?.vaultLocked == true
    }

    fun countVaultEntries(entries: List<RecordedEntry>): Int {
        return entries.count { isVaultLocked(it) }
    }

    /**
     * Filters recordings according to biometric vault lock state:
     * - When [vaultUnlocked] is false: all vault-locked recordings are strictly hidden (Feed & Studio).
     * - When [vaultUnlocked] is true and [showVaultOnly] is true: shows only vault-locked recordings.
     * - When [vaultUnlocked] is true and [showVaultOnly] is false: shows all recordings.
     */
    fun filterVisibleEntries(
        entries: List<RecordedEntry>,
        vaultUnlocked: Boolean,
        showVaultOnly: Boolean = false
    ): List<RecordedEntry> {
        if (!vaultUnlocked) {
            return entries.filterNot { isVaultLocked(it) }
        }
        return if (showVaultOnly) {
            entries.filter { isVaultLocked(it) }
        } else {
            entries
        }
    }

    /**
     * Purges any Studio selected clip or splice-queue path that is no longer in [visibleEntries]
     * (for example, immediately when Private Vault transitions from unlocked to locked).
     */
    fun sanitizeStudioSelections(
        visibleEntries: List<RecordedEntry>,
        selectedClipPath: String?,
        spliceQueuePaths: List<String>
    ): SanitizedStudioSelection {
        val allowedPaths = visibleEntries.mapTo(HashSet()) { it.audioFile.absolutePath }
        val cleanSelected = selectedClipPath?.takeIf { it in allowedPaths }
        val cleanSplice = spliceQueuePaths.filter { it in allowedPaths }
        return SanitizedStudioSelection(
            selectedClipPath = cleanSelected,
            spliceQueuePaths = cleanSplice
        )
    }

    /**
     * Determines whether a derived Studio Copy-on-Edit clip (Trim, Cut, or Multi-Clip Splice)
     * must inherit Private Vault protection. Any Vault-locked input taints the derived output
     * as Vault-locked so sensitive audio never leaks to public Feed or external sync.
     */
    fun resolveDerivedVaultLock(sourceEntries: List<RecordedEntry>): Boolean {
        return sourceEntries.any { isVaultLocked(it) }
    }

    /**
     * Builds the RecordingFinalizationRequest for Studio Copy-on-Edit operations, guaranteeing
     * Private Vault inheritance across Trim, Cut, and Splice.
     */
    fun buildStudioDerivedFinalizationRequest(
        sourceEntries: List<RecordedEntry>,
        startedAtEpochMs: Long,
        enableProvenanceChain: Boolean,
        derivedFromSha256: String?,
        bookmarks: List<RecordingBookmark>,
        notes: String
    ): RecordingFinalizationRequest {
        return RecordingFinalizationRequest(
            sourceType = RecordingSourceType.VOICE_MEMO,
            direction = CallDirection.UNKNOWN,
            startedAtEpochMs = startedAtEpochMs,
            audioSourceUsed = "STUDIO_CLIP_EDITOR",
            dspAgcDb = 0,
            vaultLocked = resolveDerivedVaultLock(sourceEntries),
            enableProvenanceChain = enableProvenanceChain,
            derivedFromSha256 = derivedFromSha256,
            bookmarks = bookmarks,
            notes = notes
        )
    }

    /**
     * Lifecycle ON_STOP re-lock predicate: re-locks App & Private Vault when the user leaves the
     * app (Home, Recents, or screen-off) while skipping false locks during configuration changes
     * (screen rotation) or in-flight system prompts (BiometricPrompt, Camera TakePicture, Picker).
     */
    fun shouldRelockOnStop(
        isChangingConfigurations: Boolean,
        hasInFlightExternalFlow: Boolean
    ): Boolean {
        return !isChangingConfigurations && !hasInFlightExternalFlow
    }

    /**
     * Private Vault recordings are excluded from automatic external sync broadcasts
     * (e.g., aim-mobile-backup or standalone SyncDestination) unless explicitly opted in.
     */
    fun shouldAllowExternalSync(
        metadata: SidecarMetadataV2?,
        syncVaultRecordings: Boolean
    ): Boolean {
        if (metadata == null) return true
        return !metadata.vaultLocked || syncVaultRecordings
    }
}
