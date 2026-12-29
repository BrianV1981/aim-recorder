package com.aim.recorder.security

import com.aim.recorder.codec.EncodedAudioResult
import com.aim.recorder.storage.AudioCodecProfile
import com.aim.recorder.storage.RecordedEntry
import com.aim.recorder.storage.RecordingBookmark
import com.aim.recorder.storage.RecordingStorageManager
import com.aim.recorder.storage.SidecarMetadataV2
import com.aim.recorder.storage.SidecarStorageContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VaultFilterPolicyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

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
            audioFile = File(tempFolder.root, name),
            sidecarFile = null,
            metadata = meta,
            sizeBytes = 10_000L,
            lastModifiedMs = 1798470000000L
        )
    }

    @Test
    fun hidesVaultEntriesWhenLockedPurgesStudioSelectionsAndRevealsWhenUnlocked() {
        val public1 = entry("public_1.m4a", vaultLocked = false)
        val secret1 = entry("secret_1.m4a", vaultLocked = true)
        val public2 = entry("public_2.m4a", vaultLocked = false)
        val all = listOf(public1, secret1, public2)

        assertEquals(1, VaultFilterPolicy.countVaultEntries(all))

        // Locked: vault entries strictly hidden in both Feed and Studio.
        val whileLocked = VaultFilterPolicy.filterVisibleEntries(all, vaultUnlocked = false, showVaultOnly = false)
        assertEquals(listOf(public1, public2), whileLocked)

        // Studio selection sanitizer immediately purges Vault clip paths when Vault locks.
        val sanitized = VaultFilterPolicy.sanitizeStudioSelections(
            visibleEntries = whileLocked,
            selectedClipPath = secret1.audioFile.absolutePath,
            spliceQueuePaths = listOf(public1.audioFile.absolutePath, secret1.audioFile.absolutePath)
        )
        assertNull("Vault clip must be cleared from Studio selectedClipPath when locked", sanitized.selectedClipPath)
        assertEquals(listOf(public1.audioFile.absolutePath), sanitized.spliceQueuePaths)

        // Unlocked all: all entries visible.
        val unlockedAll = VaultFilterPolicy.filterVisibleEntries(all, vaultUnlocked = true, showVaultOnly = false)
        assertEquals(3, unlockedAll.size)

        // Unlocked vault-only: only secret entries visible.
        val unlockedVaultOnly = VaultFilterPolicy.filterVisibleEntries(all, vaultUnlocked = true, showVaultOnly = true)
        assertEquals(listOf(secret1), unlockedVaultOnly)
    }

    @Test
    fun studioDerivedTrimCutAndSpliceInheritVaultLockAndSuppressExternalSync() {
        val dir = tempFolder.newFolder("AIMRecorder", "All")
        val manager = RecordingStorageManager(dir)

        val publicSource = entry("public_clip.m4a", vaultLocked = false)
        val vaultSource = entry("vault_clip.m4a", vaultLocked = true)

        assertFalse(VaultFilterPolicy.resolveDerivedVaultLock(listOf(publicSource)))
        assertTrue(VaultFilterPolicy.resolveDerivedVaultLock(listOf(vaultSource)))
        assertTrue(
            "Splicing a public clip with a Vault clip must taint output as Vault-locked",
            VaultFilterPolicy.resolveDerivedVaultLock(listOf(publicSource, vaultSource))
        )

        // Finalize a derived clip from [publicSource, vaultSource] and prove sidecar vault_locked=true.
        val target = manager.prepareAudioTarget(
            startedAtEpochMs = 1798470500000L,
            sourceType = com.aim.recorder.capture.RecordingSourceType.VOICE_MEMO,
            memoSlug = "spliced_2_clips"
        )
        val payload = "DERIVED_VAULT_AUDIO".toByteArray()
        target.writeBytes(payload)
        val req = VaultFilterPolicy.buildStudioDerivedFinalizationRequest(
            sourceEntries = listOf(publicSource, vaultSource),
            startedAtEpochMs = 1798470500000L,
            enableProvenanceChain = true,
            derivedFromSha256 = vaultSource.metadata!!.sha256,
            bookmarks = listOf(RecordingBookmark(offsetMs = 500L, label = "Confidential")),
            notes = "Spliced clip"
        )
        val finalized = manager.finalizeRecording(
            encoded = EncodedAudioResult(
                file = target,
                durationMs = 6_000L,
                bytesWritten = payload.size.toLong(),
                sha256 = SidecarStorageContract.computeSha256Hex(payload),
                codec = AudioCodecProfile.AAC_M4A,
                bitrateBps = 48_000,
                sampleRateHz = 32_000
            ),
            request = req
        )
        assertTrue(finalized.kept)
        val derivedMeta = finalized.metadata!!
        assertTrue("Derived clip must inherit vault_locked=true on disk", derivedMeta.vaultLocked)
        assertEquals(SidecarMetadataV2.SCHEMA_VERSION_V2_1, derivedMeta.schemaVersion)
        assertFalse(
            "Derived Vault clip must suppress external sync when syncVaultRecordings=false",
            VaultFilterPolicy.shouldAllowExternalSync(derivedMeta, syncVaultRecordings = false)
        )
    }

    @Test
    fun lifecycleRelockPredicateLocksOnBackgroundButSkipsRotationAndInFlightSystemFlows() {
        assertTrue(
            "Normal Home/Recents/screen-off ON_STOP must re-lock",
            VaultFilterPolicy.shouldRelockOnStop(isChangingConfigurations = false, hasInFlightExternalFlow = false)
        )
        assertFalse(
            "Screen rotation must not re-lock active session",
            VaultFilterPolicy.shouldRelockOnStop(isChangingConfigurations = true, hasInFlightExternalFlow = false)
        )
        assertFalse(
            "In-flight BiometricPrompt or Camera TakePicture must not re-lock mid-intent",
            VaultFilterPolicy.shouldRelockOnStop(isChangingConfigurations = false, hasInFlightExternalFlow = true)
        )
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
