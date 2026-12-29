package com.aim.recorder.capture

import com.aim.recorder.security.AesGcmSecretProtector
import com.aim.recorder.security.SecretProtector
import com.aim.recorder.storage.RecorderAppConfig
import com.aim.recorder.storage.RecordingSettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator

class AutomationIntentContractTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun disabledByDefaultOutOfTheBoxToPreventUnauthenticatedThirdPartyTriggers() {
        assertFalse(
            "RecorderAppConfig.automationApiEnabled must default to false (opt-in)",
            RecorderAppConfig().automationApiEnabled
        )

        val defaultBlocked = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_START_MEMO
        )
        assertEquals(AutomationCommand.Ignored("automation_api_disabled"), defaultBlocked)
    }

    @Test
    fun parsesAllPublicAutomationActionsWhenExplicitlyEnabled() {
        val start = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_START_MEMO,
            extras = mapOf(AutomationIntentContract.EXTRA_MEMO_SLUG to "  Site Inspection  "),
            automationApiEnabled = true
        )
        assertEquals(AutomationCommand.StartMemo("Site Inspection"), start)

        val stop = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_STOP,
            automationApiEnabled = true
        )
        assertEquals(AutomationCommand.Stop, stop)

        val mark = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_ADD_BOOKMARK,
            extras = mapOf(AutomationIntentContract.EXTRA_LABEL to "Price Agreed"),
            automationApiEnabled = true
        )
        assertEquals(AutomationCommand.AddBookmark("Price Agreed"), mark)

        val savePreRoll = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_SAVE_PREROLL,
            extras = mapOf(
                AutomationIntentContract.EXTRA_TITLE to "Driveway Idea",
                AutomationIntentContract.EXTRA_LABEL to "Aha Moment"
            ),
            automationApiEnabled = true
        )
        assertEquals(AutomationCommand.SavePreRoll("Driveway Idea", "Aha Moment"), savePreRoll)

        val armPreRoll = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_ARM_PREROLL,
            extras = mapOf(AutomationIntentContract.EXTRA_DURATION_SEC to "180"),
            automationApiEnabled = true
        )
        assertEquals(AutomationCommand.ArmPreRoll(180), armPreRoll)
    }

    @Test
    fun enforcesSharedTokenWhenConfiguredAndEncryptsTokenAtRestInSettingsStore() {
        val missingToken = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_START_MEMO,
            extras = emptyMap(),
            automationApiEnabled = true,
            requiredToken = "tasker-secret-991"
        )
        assertEquals(AutomationCommand.Ignored("invalid_automation_token"), missingToken)

        val wrongToken = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_START_MEMO,
            extras = mapOf(AutomationIntentContract.EXTRA_TOKEN to "wrong-token"),
            automationApiEnabled = true,
            requiredToken = "tasker-secret-991"
        )
        assertEquals(AutomationCommand.Ignored("invalid_automation_token"), wrongToken)

        val validToken = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_START_MEMO,
            extras = mapOf(
                AutomationIntentContract.EXTRA_TOKEN to "tasker-secret-991",
                AutomationIntentContract.EXTRA_MEMO_SLUG to "car_note"
            ),
            automationApiEnabled = true,
            requiredToken = "tasker-secret-991"
        )
        assertEquals(AutomationCommand.StartMemo("car_note"), validToken)

        // Verify automation_api_token is sealed at rest under aimks1: when SecretProtector is active.
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val protector = AesGcmSecretProtector { key }
        val cfgFile = File(tempFolder.root, RecordingSettingsStore.CONFIG_FILE_NAME)
        val store = RecordingSettingsStore(cfgFile, protector)
        store.save(RecorderAppConfig(automationApiEnabled = true, automationApiToken = "tasker-secret-991"))
        val rawJson = cfgFile.readText()
        assertFalse("Cleartext automation token must not appear on disk", rawJson.contains("tasker-secret-991"))
        assertTrue(rawJson.contains(SecretProtector.ENVELOPE_PREFIX))
        assertEquals("tasker-secret-991", store.load().automationApiToken)
    }

    @Test
    fun respectsDisabledApiToggleAndClampsInvalidInputs() {
        val blocked = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_START_MEMO,
            automationApiEnabled = false
        )
        assertEquals(AutomationCommand.Ignored("automation_api_disabled"), blocked)

        val clampedArm = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_ARM_PREROLL,
            extras = mapOf(AutomationIntentContract.EXTRA_DURATION_SEC to "9999"),
            automationApiEnabled = true
        )
        assertEquals(AutomationCommand.ArmPreRoll(300), clampedArm)

        val longLabel = "x".repeat(250)
        val trimmedMark = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_ADD_BOOKMARK,
            extras = mapOf(AutomationIntentContract.EXTRA_LABEL to longLabel),
            automationApiEnabled = true
        )
        assertTrue(trimmedMark is AutomationCommand.AddBookmark)
        assertEquals(120, (trimmedMark as AutomationCommand.AddBookmark).label?.length)

        val unknown = AutomationIntentContract.parse(
            action = "com.example.UNKNOWN",
            automationApiEnabled = true
        )
        assertTrue(unknown is AutomationCommand.Ignored)
    }
}
