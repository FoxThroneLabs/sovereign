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

    // The answers now live only on the worker. The app just gates which
    // typed text may be sent, so real commands and ordinary searches never
    // leave the phone; whether a sent value matches is judged server-side.
    @Test fun terminalGateIsAShortSingleWord() {
        assertTrue(BetaHuntRemote.isSendableWord(" fox "))
        assertTrue(BetaHuntRemote.isSendableWord("FOX"))
        assertFalse(BetaHuntRemote.isSendableWord("fox; id")) // shell metacharacters
        assertFalse(BetaHuntRemote.isSendableWord("two words")) // a space
        assertFalse(BetaHuntRemote.isSendableWord("a".repeat(13))) // too long
        assertFalse(BetaHuntRemote.isSendableWord("  "))
    }

    @Test fun catalogGateIsAShortPlainPhrase() {
        assertTrue(BetaHuntRemote.isSendablePhrase("nine tails"))
        assertTrue(BetaHuntRemote.isSendablePhrase(" Nine-Tails "))
        assertFalse(BetaHuntRemote.isSendablePhrase("rm -rf /")) // metacharacters
        assertFalse(BetaHuntRemote.isSendablePhrase("one two three four")) // too many words
        assertFalse(BetaHuntRemote.isSendablePhrase("a".repeat(25))) // too long
    }

    @Test fun huntIsFifteenUniqueDoors() {
        assertEquals(15, BetaEggHunt.candidates.size)
        assertEquals(15, BetaEggHunt.candidates.map { it.id }.toSet().size)
        // No answer is bundled on the phone: the app marks no door as the egg.
        assertEquals(0, BetaEggHunt.candidates.count { it.correct })
    }

    @Test fun headerDoorsAreUniqueAndReal() {
        val headers = BetaEggHunt.candidates.mapNotNull { it.headerTitle }
        assertEquals(headers.size, headers.toSet().size)
        BetaEggHunt.candidates.filter { it.headerTitle != null }.forEach {
            assertTrue(it.taps in 5..9)
            assertEquals(it.id, BetaEggHunt.forHeader(it.headerTitle!!)?.id)
        }
        assertEquals(null, BetaEggHunt.forHeader("SETTINGS"))
    }

    @Test fun decoyAnimatesOnceThenGoesPlain() {
        assertTrue(BetaEggHunt.showFullDecoyAnimation(seenBefore = false))
        assertFalse(BetaEggHunt.showFullDecoyAnimation(seenBefore = true))
        assertEquals(15, BetaEggHunt.candidates.map { BetaEggHunt.seenPref(it.id) }.toSet().size)
    }

    @Test fun scareFamiliesCoverEveryDoorButTheTypedTerminalEgg() {
        // Every door has a scare family except the terminal fox (typed, no scene style).
        val styled = BetaEggHunt.candidates.map { it.id }.toSet() - "terminal-fox"
        assertEquals(styled, BetaEggHunt.scareStyles.keys)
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
