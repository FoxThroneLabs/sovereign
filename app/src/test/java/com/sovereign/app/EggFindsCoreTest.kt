package com.sovereign.app

import com.sovereign.app.EggFindsCore.Reply
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EggFindsCoreTest {
    private val none = EggFindLedger()

    @Test fun sendsOnlyDoorsNotSettledYet() {
        val l = EggFindLedger(counted = setOf("a"), refused = setOf("b"), sentName = "fox")
        assertEquals(listOf("c", "d"), EggFindsCore.toSend(setOf("d", "c", "b", "a"), l, "fox"))
        assertTrue(EggFindsCore.toSend(setOf("a", "b"), l, "fox").isEmpty())
        assertTrue(EggFindsCore.toSend(emptySet(), none, "fox").isEmpty())
    }

    @Test fun newNameRepeatsOneCountedDoorNeverARefusedOne() {
        val l = EggFindLedger(counted = setOf("c", "b"), refused = setOf("a"), sentName = "old")
        assertEquals(listOf("b"), EggFindsCore.toSend(setOf("a", "b", "c"), l, "new"))
        val onlyRefused = EggFindLedger(refused = setOf("a"))
        assertTrue(EggFindsCore.toSend(setOf("a"), onlyRefused, "new").isEmpty())
    }

    @Test fun readsServerReplies() {
        assertEquals(Reply.COUNTED, EggFindsCore.reply(200, """{"ok":true,"found":3,"total":15}"""))
        assertEquals(Reply.REFUSED, EggFindsCore.reply(403, """{"ok":false}"""))
        for (s in listOf(400, 404, 429, 500, 503)) assertEquals(Reply.STOP, EggFindsCore.reply(s, """{"ok":false}"""))
        assertEquals(Reply.STOP, EggFindsCore.reply(200, "<html>sign in to wifi</html>"))
    }

    @Test fun resendsWhenServerCountedFewer() {
        val l = EggFindLedger(counted = setOf("a", "b"), refused = setOf("c"), sentName = "fox")
        assertEquals(l, EggFindsCore.settle(l, 2))
        assertEquals(l, EggFindsCore.settle(l, null))
        assertEquals(l.copy(counted = emptySet()), EggFindsCore.settle(l, 1))
    }

    @Test fun readsHuntersAndDropsBadRows() {
        val root = JSONObject("""{"progress":[{"discordUsername":"Fox","found":4,"lastAtMs":1},
            {"discordUsername":"bad name!","found":9},{"discordUsername":"zero","found":0}]}""")
        assertEquals(listOf(EggHunter("fox", 4)), EggFindsCore.parseHunters(root))
        assertTrue(EggFindsCore.parseHunters(JSONObject("{}")).isEmpty())
    }

    @Test fun boardCarriesHuntersAndTotal() {
        val r = BetaEggBoardRules.parseLeaderboard(200, """{"ok":true,"live":true,"setId":"beta-2027-01","total":15,
            "winners":[],"progress":[{"discordUsername":"fox","found":2}]}""") as BetaEggBoardResult.Loaded
        assertEquals(15, r.board.total)
        assertEquals(1, r.board.hunters.size)
    }
}
