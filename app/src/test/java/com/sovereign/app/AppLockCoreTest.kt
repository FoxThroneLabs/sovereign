package com.sovereign.app

import com.sovereign.app.AppLockCore.Relock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockCoreTest {
    private val locked = setOf("bank")

    @Test
    fun lockedAppNeedsUnlockAndUnlockedAppDoesNot() {
        val s = AppLockCore.State()
        assertTrue(AppLockCore.onForeground(s, "bank", 0, locked, Relock.LEAVE))
        AppLockCore.onUnlocked(s, "bank", 10)
        assertFalse(AppLockCore.onForeground(s, "bank", 20, locked, Relock.LEAVE))
        assertFalse(AppLockCore.onForeground(s, "notes", 30, locked, Relock.LEAVE))
    }

    @Test
    fun leaveModeRelocksOnSwitchingAway() {
        val s = AppLockCore.State()
        AppLockCore.onForeground(s, "bank", 0, locked, Relock.LEAVE)
        AppLockCore.onUnlocked(s, "bank", 1)
        AppLockCore.onForeground(s, "launcher", 2, locked, Relock.LEAVE)
        assertTrue(AppLockCore.onForeground(s, "bank", 3, locked, Relock.LEAVE))
    }

    @Test
    fun timeoutModeKeepsUnlockedForFiveMinutesAfterLeaving() {
        val s = AppLockCore.State()
        AppLockCore.onForeground(s, "bank", 0, locked, Relock.TIMEOUT)
        AppLockCore.onUnlocked(s, "bank", 0)
        // Used for an hour, then left: the clock starts when you leave, not at unlock.
        AppLockCore.onForeground(s, "launcher", 3_600_000, locked, Relock.TIMEOUT)
        assertFalse(AppLockCore.onForeground(s, "bank", 3_600_000 + 60_000, locked, Relock.TIMEOUT))
        AppLockCore.onForeground(s, "launcher", 3_700_000, locked, Relock.TIMEOUT)
        assertTrue(AppLockCore.onForeground(s, "bank", 3_700_000 + AppLockCore.TIMEOUT_MS + 1, locked, Relock.TIMEOUT))
    }

    @Test
    fun screenOffModeSurvivesSwitchingButNotScreenOff() {
        val s = AppLockCore.State()
        AppLockCore.onForeground(s, "bank", 0, locked, Relock.SCREEN_OFF)
        AppLockCore.onUnlocked(s, "bank", 0)
        AppLockCore.onForeground(s, "launcher", 1, locked, Relock.SCREEN_OFF)
        assertFalse(AppLockCore.onForeground(s, "bank", 99_000_000, locked, Relock.SCREEN_OFF))
        AppLockCore.onScreenOff(s)
        assertTrue(AppLockCore.onForeground(s, "bank", 99_000_001, locked, Relock.SCREEN_OFF))
    }

    @Test
    fun unknownRelockNameFallsBackToLeave() {
        assertEquals(Relock.LEAVE, AppLockCore.relockFrom(null))
        assertEquals(Relock.LEAVE, AppLockCore.relockFrom("bogus"))
        assertEquals(Relock.TIMEOUT, AppLockCore.relockFrom("TIMEOUT"))
    }
}
