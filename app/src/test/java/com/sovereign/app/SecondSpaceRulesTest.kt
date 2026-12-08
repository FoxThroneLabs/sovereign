package com.sovereign.app

import org.junit.Assert.assertEquals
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

    @Test
    fun standardSetNamesTheProvisionedApps() {
        // The exact packages the space is provisioned with - the
        // unfreeze heals these by name.
        assertEquals(
            setOf(
                "com.android.vending",
                "com.google.android.contacts",
                "com.google.android.documentsui",
                "com.google.android.gms",
            ),
            SecondSpace.STANDARD_SPACE_PACKAGES
        )
    }

    @Test
    fun unfreezeTargetsHealByNameWithEmptyJournalAndUniverse() {
        // The pre-journal heal case: nothing recorded, nothing
        // enumerated - the standard set and Sovereign still come back.
        val targets = SecondSpace.unfreezeTargets(emptySet(), emptySet(), own)
        assertTrue(targets.containsAll(SecondSpace.STANDARD_SPACE_PACKAGES))
        assertTrue(targets.contains(own))
    }

    @Test
    fun unfreezeTargetsUnionJournalAndEnumerated() {
        val targets = SecondSpace.unfreezeTargets(
            setOf("com.example.journaled"),
            setOf("com.example.hidden"),
            own
        )
        assertTrue(targets.contains("com.example.journaled"))
        assertTrue(targets.contains("com.example.hidden"))
        assertTrue(targets.contains("com.android.vending"))
        assertTrue(targets.contains(own))
    }
}
