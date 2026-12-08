package com.sovereign.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondSpaceRulesTest {

    private val own = "com.sovereign.app"

    @Test
    fun frozenSpaceReadsOff() {
        // Freeze hides every app except Sovereign itself, so the
        // launchable set is exactly {own package} and the space is off.
        assertFalse(SecondSpace.spaceAppearsOn(setOf(own), own))
    }

    @Test
    fun liveSpaceReadsOn() {
        assertTrue(
            SecondSpace.spaceAppearsOn(
                setOf(own, "com.android.contacts", "com.android.vending"), own
            )
        )
    }

    @Test
    fun emptyLaunchableSetReadsOff() {
        // No read at all (space gone or query failed) must never claim on.
        assertFalse(SecondSpace.spaceAppearsOn(emptySet(), own))
    }

    @Test
    fun otherAppsWithoutSovereignStillReadOn() {
        assertTrue(SecondSpace.spaceAppearsOn(setOf("com.android.contacts"), own))
    }
}
