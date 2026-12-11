package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BetaEggRulesTest {
    @Test fun bannerIsBetaOnlyAndOneTime() {
        assertTrue(BetaEggRules.shouldShowBanner("beta", dismissed = false))
        assertFalse(BetaEggRules.shouldShowBanner("beta", dismissed = true))
        assertFalse(BetaEggRules.shouldShowBanner("public", dismissed = false))
    }

    @Test fun terminalEggIsExactHarmlessWord() {
        assertTrue(BetaEggRules.isTerminalEgg(" fox "))
        assertTrue(BetaEggRules.isTerminalEgg("FOX"))
        assertFalse(BetaEggRules.isTerminalEgg("fox; id"))
        assertFalse(BetaEggRules.isTerminalEgg("id"))
    }

    @Test fun catalogEggNormalizesSpacingOnly() {
        assertTrue(BetaEggRules.isCatalogEgg("nine tails"))
        assertTrue(BetaEggRules.isCatalogEgg(" Nine-Tails "))
        assertFalse(BetaEggRules.isCatalogEgg("nine tails app"))
    }

    @Test fun huntIsFifteenDoorsOneRealEgg() {
        assertEquals(15, BetaEggHunt.candidates.size)
        assertEquals(1, BetaEggHunt.candidates.count { it.correct })
        assertEquals(14, BetaEggHunt.candidates.count { !it.correct })
        assertEquals(15, BetaEggHunt.candidates.map { it.id }.toSet().size)
        assertEquals("terminal-fox", BetaEggHunt.candidates.single { it.correct }.id)
    }

    @Test fun headerDoorsAreUniqueAndReal() {
        val headers = BetaEggHunt.candidates.mapNotNull { it.headerTitle }
        assertEquals(headers.size, headers.toSet().size)
        BetaEggHunt.candidates.filter { it.headerTitle != null }.forEach {
            assertTrue(it.headerTaps in 5..9)
            assertEquals(it.id, BetaEggHunt.forHeader(it.headerTitle!!)?.id)
        }
        assertEquals(null, BetaEggHunt.forHeader("SETTINGS"))
    }

    @Test fun decoyAnimatesOnceThenGoesPlain() {
        assertTrue(BetaEggHunt.showFullDecoyAnimation(seenBefore = false))
        assertFalse(BetaEggHunt.showFullDecoyAnimation(seenBefore = true))
        assertEquals(15, BetaEggHunt.candidates.map { BetaEggHunt.seenPref(it.id) }.toSet().size)
    }

    @Test fun allFiveScareFamiliesCoverTheDecoys() {
        val decoys = BetaEggHunt.candidates.filter { !it.correct }.map { it.id }.toSet()
        assertEquals(decoys, BetaEggHunt.scareStyles.keys)
        assertEquals(
            setOf("over-tapped", "peek-through", "late-night", "idle-stare", "search-command"),
            BetaEggHunt.scareStyles.values.toSet()
        )
        assertEquals(null, BetaEggHunt.styleOf("terminal-fox"))
    }

    @Test fun lateNightWindowIsAfterMidnightOrHalloween() {
        assertTrue(BetaEggHunt.isLateNightWindow(0, 12, 11))
        assertTrue(BetaEggHunt.isLateNightWindow(3, 12, 11))
        assertFalse(BetaEggHunt.isLateNightWindow(13, 12, 11))
        assertTrue(BetaEggHunt.isLateNightWindow(13, 10, 31))
        assertFalse(BetaEggHunt.isLateNightWindow(13, 10, 30))
    }

    @Test fun betaRiddlebookHasFifteenDoorsAndNoAnswer() {
        assertEquals(15, Regex("\"id\":\"door-").findAll(RiddlebookPacks.BETA_JSON).count())
        assertTrue(RiddlebookPacks.BETA_JSON.contains("Fifteen doors, one real egg"))
        assertFalse(RiddlebookPacks.BETA_JSON.contains("terminal-fox"))
        assertFalse(RiddlebookPacks.BETA_JSON.contains("nine tails"))
    }
}
