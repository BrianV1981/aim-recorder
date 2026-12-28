package com.aim.recorder.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationIntentContractTest {

    @Test
    fun parsesAllPublicAutomationActionsWithExtras() {
        val start = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_START_MEMO,
            extras = mapOf(AutomationIntentContract.EXTRA_MEMO_SLUG to "  Site Inspection  ")
        )
        assertEquals(AutomationCommand.StartMemo("Site Inspection"), start)

        val stop = AutomationIntentContract.parse(action = AutomationIntentContract.ACTION_STOP)
        assertEquals(AutomationCommand.Stop, stop)

        val mark = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_ADD_BOOKMARK,
            extras = mapOf(AutomationIntentContract.EXTRA_LABEL to "Price Agreed")
        )
        assertEquals(AutomationCommand.AddBookmark("Price Agreed"), mark)

        val savePreRoll = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_SAVE_PREROLL,
            extras = mapOf(
                AutomationIntentContract.EXTRA_TITLE to "Driveway Idea",
                AutomationIntentContract.EXTRA_LABEL to "Aha Moment"
            )
        )
        assertEquals(AutomationCommand.SavePreRoll("Driveway Idea", "Aha Moment"), savePreRoll)

        val armPreRoll = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_ARM_PREROLL,
            extras = mapOf(AutomationIntentContract.EXTRA_DURATION_SEC to "180")
        )
        assertEquals(AutomationCommand.ArmPreRoll(180), armPreRoll)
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
            extras = mapOf(AutomationIntentContract.EXTRA_DURATION_SEC to "9999")
        )
        assertEquals(AutomationCommand.ArmPreRoll(300), clampedArm)

        val longLabel = "x".repeat(250)
        val trimmedMark = AutomationIntentContract.parse(
            action = AutomationIntentContract.ACTION_ADD_BOOKMARK,
            extras = mapOf(AutomationIntentContract.EXTRA_LABEL to longLabel)
        )
        assertTrue(trimmedMark is AutomationCommand.AddBookmark)
        assertEquals(120, (trimmedMark as AutomationCommand.AddBookmark).label?.length)

        val unknown = AutomationIntentContract.parse(action = "com.example.UNKNOWN")
        assertTrue(unknown is AutomationCommand.Ignored)
    }
}
