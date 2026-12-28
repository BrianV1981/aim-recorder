package com.aim.recorder.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AimThemeAndScrambleTest {

    @Test
    fun allSixAimGrammarThemesResolveCleanly() {
        assertEquals(6, AimUiTheme.entries.size)
        assertEquals(AimUiTheme.EMERALD, AimUiTheme.fromKey("emerald"))
        assertEquals(AimUiTheme.OLED, AimUiTheme.fromKey("OLED"))
        assertEquals(AimUiTheme.LIGHT, AimUiTheme.fromKey("light"))
        assertEquals(AimUiTheme.NAVY, AimUiTheme.fromKey("navy"))
        assertEquals(AimUiTheme.CYBER, AimUiTheme.fromKey("cyber"))
        assertEquals(AimUiTheme.AMBER, AimUiTheme.fromKey("amber"))
        assertEquals(AimUiTheme.EMERALD, AimUiTheme.fromKey("nonexistent"))

        assertFalse(tokensFor(AimUiTheme.LIGHT).isDark)
        assertTrue(tokensFor(AimUiTheme.CYBER).isDark)
        assertTrue(tokensFor(AimUiTheme.AMBER).isDark)
        assertNotEquals(tokensFor(AimUiTheme.CYBER).accent, tokensFor(AimUiTheme.AMBER).accent)
    }

    @Test
    fun matrixScramblePreservesSpacesAndLocksPrefixDeterministically() {
        assertEquals("", AimMatrixScramble.computeFrame("", 0))
        val target = "Don't rent a seat."

        val frame0 = AimMatrixScramble.computeFrame(target, 0)
        assertEquals(target.length, frame0.length)
        assertEquals(' ', frame0[5])
        assertEquals(' ', frame0[10])
        assertEquals(' ', frame0[12])
        assertNotEquals(target, frame0)

        val frame6 = AimMatrixScramble.computeFrame(target, 6)
        assertTrue(frame6.startsWith("Don't "))
        assertNotEquals(target, frame6)

        assertEquals(target, AimMatrixScramble.computeFrame(target, target.length))
        assertEquals(target, AimMatrixScramble.computeFrame(target, target.length + 5))
    }
}
