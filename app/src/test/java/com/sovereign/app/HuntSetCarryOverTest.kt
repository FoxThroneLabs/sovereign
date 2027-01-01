package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A new month starts clean: nothing saved for the last set may count for this one. */
class HuntSetCarryOverTest {

    @Test
    fun theWinIsSavedForThisSetOnly() {
        assertTrue(BetaHuntRemote.WON_PREF.endsWith(BetaEggBoardRules.SET_ID))
    }

    @Test
    fun theBooksPagesAreSavedForThisMonthOnly() {
        val month = "%d-%02d".format(BetaEggBoardRules.HUNT_YEAR, BetaEggBoardRules.HUNT_MONTH)
        val pack = RiddlebookPacks.betaBundled()!!
        assertEquals(BetaHuntKeyData.bundledDoors.size, pack.entries.size)
        assertEquals(pack.entries.size, pack.entries.map { it.id }.toSet().size)
        pack.entries.forEach { assertTrue(it.id, it.id.startsWith("$month-")) }
    }

    @Test
    fun everyDoorHasItsOwnWords() {
        BetaHuntKeyData.bundledDoors.forEach {
            assertTrue(it.id, JanuaryEggs.isJanuaryDoor(it.id))
            assertTrue(it.id, !JanuaryEggs.sageHints[it.id].isNullOrBlank())
            assertTrue(it.id, it.wrongLine.isNotBlank())
        }
        assertEquals(BetaHuntKeyData.bundledDoors.map { it.id }, JanuaryEggs.doorIds)
    }
}
