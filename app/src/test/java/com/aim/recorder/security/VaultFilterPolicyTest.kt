package com.aim.recorder.security

import com.aim.recorder.storage.RecordedEntry
import com.aim.recorder.storage.SidecarMetadataV2
import com.aim.recorder.storage.SidecarStorageContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VaultFilterPolicyTest {

    private fun entry(name: String, vaultLocked: Boolean): RecordedEntry {
        val sha = SidecarStorageContract.computeSha256Hex(name.toByteArray())
        val meta = SidecarMetadataV2(
            sourceType = "cellular",
            direction = "incoming",
            startedAtIso = "2026-12-28T15:00:00Z",
            durationMs = 15_000L,
            sha256 = sha,
            vaultLocked = vaultLocked
        )
        return RecordedEntry(
            audioFile = File(name),
            sidecarFile = null,
            metadata = meta,
            sizeBytes = 10_000L,
            lastModifiedMs = 1798470000000L
        )
    }

    @Test
    fun hidesVaultEntriesWhenLockedAndRevealsWhenUnlocked() {
        val public1 = entry("public_1.m4a", vaultLocked = false)
        val secret1 = entry("secret_1.m4a", vaultLocked = true)
        val public2 = entry("public_2.m4a", vaultLocked = false)
        val all = listOf(public1, secret1, public2)

        assertEquals(1, VaultFilterPolicy.countVaultEntries(all))

        // Locked: vault entries strictly hidden even if showVaultOnly requested.
        val whileLocked = VaultFilterPolicy.filterVisibleEntries(all, vaultUnlocked = false, showVaultOnly = false)
        assertEquals(listOf(public1, public2), whileLocked)

        // Unlocked all: all entries visible.
        val unlockedAll = VaultFilterPolicy.filterVisibleEntries(all, vaultUnlocked = true, showVaultOnly = false)
        assertEquals(3, unlockedAll.size)

        // Unlocked vault-only: only secret entries visible.
        val unlockedVaultOnly = VaultFilterPolicy.filterVisibleEntries(all, vaultUnlocked = true, showVaultOnly = true)
        assertEquals(listOf(secret1), unlockedVaultOnly)
    }

    @Test
    fun suppressesExternalSyncForVaultRecordingsUnlessExplicitlyOptedIn() {
        val publicMeta = entry("pub.m4a", vaultLocked = false).metadata
        val vaultMeta = entry("sec.m4a", vaultLocked = true).metadata

        assertTrue(VaultFilterPolicy.shouldAllowExternalSync(publicMeta, syncVaultRecordings = false))
        assertFalse(VaultFilterPolicy.shouldAllowExternalSync(vaultMeta, syncVaultRecordings = false))
        assertTrue(VaultFilterPolicy.shouldAllowExternalSync(vaultMeta, syncVaultRecordings = true))
    }
}
