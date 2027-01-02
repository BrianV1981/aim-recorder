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

    @Test
    fun releaseNotesTemplateAndWorkflowEnforceQuickInstallBlock() {
        val root = resolveRepoRoot()
        val templateFile = File(root, "distribution/RELEASE_NOTES_TEMPLATE.md")
        assertTrue("Expected tracked release notes template at ${templateFile.absolutePath}", templateFile.isFile)
        val template = templateFile.readText(StandardCharsets.UTF_8)

        // 3-step Quick Install contract (#17)
        assertTrue(template.contains("### Quick Install"))
        assertTrue(template.contains("sha256sum -c SHA256SUMS.txt"))
        assertTrue(template.contains("apksigner verify --print-certs {{PHONE_APK}}"))
        assertTrue(template.contains("adb install -r {{PHONE_APK}}"))
        assertTrue(template.contains("distribution/obtainium-aim-recorder.json"))
        assertTrue(template.contains("distribution/obtainium-aim-recorder-wear.json"))
        assertTrue(template.contains("docs/USER_GUIDE.md"))
        assertTrue(
            "Release notes template must embed the verbatim append-safe ADB accessibility command",
            template.contains(AimCallListenerService.ADB_ENABLE_COMMAND)
        )
        assertTrue(template.contains("### Release Artifacts & Verification"))
        assertTrue(template.contains("{{CERT_SHA256}}"))

        // Placeholder substitution completeness check
        val rendered = template
            .replace("{{TAG}}", "v1.1.1")
            .replace("{{CHANGELOG_SECTION}}", "### Highlights in `v1.1.1` (`versionCode=14`)\n- Hardened release notes\n\n")
            .replace("{{PHONE_APK}}", "aim-recorder-v1.1.1-release.apk")
            .replace("{{WEAR_APK}}", "aim-recorder-wear-v1.1.1-release.apk")
            .replace(
                "{{CERT_SHA256}}",
                "E2:FD:68:2E:6F:B2:07:FD:6F:BF:DB:FA:DE:41:5F:6F:C1:CB:01:5B:72:86:F9:85:3D:DA:1E:7B:45:DA:7A:3A"
            )
        assertFalse("All template tokens must be substituted cleanly", rendered.contains("{{"))

        // Workflow integration contract
        val workflowFile = File(root, ".github/workflows/release.yml")
        assertTrue(workflowFile.isFile)
        val workflow = workflowFile.readText(StandardCharsets.UTF_8)
        assertTrue(workflow.contains("distribution/RELEASE_NOTES_TEMPLATE.md"))
        assertTrue(workflow.contains("### Quick Install"))
        assertTrue(workflow.contains("--notes-file"))
        assertTrue(workflow.contains("cert_sha256"))
    }
}
