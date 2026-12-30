package com.aim.recorder

import com.aim.recorder.capture.AccessibilityServiceListMerger
import com.aim.recorder.capture.AimCallListenerService
import com.aim.recorder.storage.SidecarMetadataV2
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets

class ReleaseReadinessContractTest {

    private fun resolveRepoRoot(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".").canonicalFile
        return if (File(cwd, "distribution/obtainium-aim-recorder.json").exists()) {
            cwd
        } else {
            cwd.parentFile ?: cwd
        }
    }

    @Test
    fun versionConstantAndFastlaneChangelogMatchV111Contract() {
        assertEquals("1.1.1", SidecarMetadataV2.RECORDER_VERSION)

        val root = resolveRepoRoot()
        val changelog14 = File(root, "fastlane/metadata/android/en-US/changelogs/14.txt")
        assertTrue("Expected fastlane changelog 14.txt at ${changelog14.absolutePath}", changelog14.isFile)
        val bytes = changelog14.readBytes()
        assertTrue("Fastlane changelog must be non-empty", bytes.isNotEmpty())
        assertTrue(
            "F-Droid fastlane changelog must be <= 500 UTF-8 bytes, was ${bytes.size}",
            bytes.size <= 500
        )
        val text = String(bytes, StandardCharsets.UTF_8)
        assertTrue(text.contains("v1.1.1"))
    }

    @Test
    fun accessibilityMergerAndAdbCommandPreserveExistingServicesIdempotently() {
        val shortComp = AimCallListenerService.COMPONENT_FLATTENED
        val fullComp = AimCallListenerService.COMPONENT_FULL
        val talkerComp = "com.talker.acr.helper/com.talker.acr.service.AnyCallListenerService"

        // Fresh/empty/null settings set cleanly without bogus 'null:' prefix
        assertEquals(shortComp, AccessibilityServiceListMerger.mergeComponentPreservingExisting(null))
        assertEquals(shortComp, AccessibilityServiceListMerger.mergeComponentPreservingExisting(""))
        assertEquals(shortComp, AccessibilityServiceListMerger.mergeComponentPreservingExisting("null"))

        // Existing third-party accessibility service is preserved intact
        assertEquals(
            "$talkerComp:$shortComp",
            AccessibilityServiceListMerger.mergeComponentPreservingExisting(talkerComp)
        )

        // Idempotent when already enabled under either short or full component name
        assertEquals(
            "$talkerComp:$shortComp",
            AccessibilityServiceListMerger.mergeComponentPreservingExisting("$talkerComp:$shortComp")
        )
        assertEquals(
            "$talkerComp:$fullComp",
            AccessibilityServiceListMerger.mergeComponentPreservingExisting("$talkerComp:$fullComp")
        )
        assertTrue(AccessibilityServiceListMerger.isComponentPresent("$talkerComp:$shortComp"))
        assertTrue(AccessibilityServiceListMerger.isComponentPresent(fullComp))
        assertFalse(AccessibilityServiceListMerger.isComponentPresent(talkerComp))
        assertFalse(AccessibilityServiceListMerger.isComponentPresent("null"))

        // ADB_ENABLE_COMMAND must read current services and append ($c:$s), never blind-overwrite
        val cmd = AimCallListenerService.ADB_ENABLE_COMMAND
        assertTrue(cmd.contains("settings get secure enabled_accessibility_services"))
        assertTrue(cmd.contains("\$c:\$s"))
        assertFalse("Cross-shell ADB snippet must avoid inner double quotes", cmd.contains('"'))
    }

    @Test
    fun obtainiumConfigsMatchSignedAndDebugApksWhileRejectingUnsignedApks() {
        val root = resolveRepoRoot()
        val json = Json { ignoreUnknownKeys = true }

        val phoneFile = File(root, "distribution/obtainium-aim-recorder.json")
        val wearFile = File(root, "distribution/obtainium-aim-recorder-wear.json")
        assertTrue(phoneFile.isFile)
        assertTrue(wearFile.isFile)

        val phoneOuter = json.parseToJsonElement(phoneFile.readText(StandardCharsets.UTF_8)).jsonObject
        val phoneSettingsRaw = phoneOuter["additionalSettings"]?.jsonPrimitive?.content
        assertNotNull(phoneSettingsRaw)
        val phoneRegexStr = json.parseToJsonElement(phoneSettingsRaw!!).jsonObject["apkFilterRegEx"]?.jsonPrimitive?.content
        assertNotNull(phoneRegexStr)
        val phoneRegex = Regex(phoneRegexStr!!)

        assertTrue(phoneRegex.matches("aim-recorder-v1.1.1-release.apk"))
        assertTrue(phoneRegex.matches("aim-recorder-v1.1.1-debug.apk"))
        assertFalse("Must reject unsigned release APK", phoneRegex.matches("aim-recorder-v1.1.0-release-unsigned.apk"))
        assertFalse("Must reject any unsigned APK", phoneRegex.matches("aim-recorder-v1.1.1-unsigned.apk"))
        assertFalse("Phone config must not match Wear APK", phoneRegex.matches("aim-recorder-wear-v1.1.1-release.apk"))

        val wearOuter = json.parseToJsonElement(wearFile.readText(StandardCharsets.UTF_8)).jsonObject
        val wearSettingsRaw = wearOuter["additionalSettings"]?.jsonPrimitive?.content
        assertNotNull(wearSettingsRaw)
        val wearRegexStr = json.parseToJsonElement(wearSettingsRaw!!).jsonObject["apkFilterRegEx"]?.jsonPrimitive?.content
        assertNotNull(wearRegexStr)
        val wearRegex = Regex(wearRegexStr!!)

        assertTrue(wearRegex.matches("aim-recorder-wear-v1.1.1-release.apk"))
        assertTrue(wearRegex.matches("aim-recorder-wear-v1.1.1-debug.apk"))
        assertFalse("Must reject unsigned Wear APK", wearRegex.matches("aim-recorder-wear-v1.1.0-release-unsigned.apk"))
        assertFalse("Wear config must not match Phone APK", wearRegex.matches("aim-recorder-v1.1.1-release.apk"))
    }
}
