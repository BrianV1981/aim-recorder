package com.aim.recorder.security

import com.aim.recorder.storage.RecordedEntry
import com.aim.recorder.storage.SidecarMetadataV2

/**
 * Pure-JVM Zero-Trust Private Vault visibility and external-sync suppression policy.
 */
object VaultFilterPolicy {

    fun isVaultLocked(entry: RecordedEntry): Boolean {
        return entry.metadata?.vaultLocked == true
    }

    fun countVaultEntries(entries: List<RecordedEntry>): Int {
        return entries.count { isVaultLocked(it) }
    }

    /**
     * Filters Feed recordings according to biometric vault lock state:
     * - When [vaultUnlocked] is false: all vault-locked recordings are strictly hidden.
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
