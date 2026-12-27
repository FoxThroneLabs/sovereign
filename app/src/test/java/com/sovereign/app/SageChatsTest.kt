package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SageChatsTest {
    private fun ask(q: String, a: String) = listOf(SageAI.Turn("user", q), SageAI.Turn("sage", a))

    @Test
    fun aNewChatKeepsTheOldOne() {
        var s = SageChatsCore.add(SageChatsCore.State(), 0L, ask("battery?", "80%"), 1000L)
        val first = s.open
        s = SageChatsCore.add(s, first, ask("storage?", "half full"), 2000L)
        assertEquals(4, s.current!!.turns.size)
        s = SageChatsCore.add(s.copy(open = 0L), 0L, ask("hello", "hi"), 3000L)
        assertEquals(2, s.chats.size)
        assertEquals("hello", SageChatsCore.title(s.current!!))
        assertEquals("battery?", SageChatsCore.title(s.chats[1]))
    }

    @Test
    fun anAnswerLandsInTheChatItWasAskedIn() {
        var s = SageChatsCore.add(SageChatsCore.State(), 0L, ask("one", "1"), 1000L)
        val one = s.open
        s = SageChatsCore.add(s.copy(open = 0L), 0L, ask("two", "2"), 1000L)
        val two = s.open
        assertTrue(one != two)
        s = SageChatsCore.add(s, one, ask("late", "answer"), 5000L)
        assertEquals(two, s.open)
        assertEquals(4, s.chats.first { it.id == one }.turns.size)
        assertEquals(s, SageChatsCore.add(SageChatsCore.delete(s, 99L), 99L, ask("gone", "x"), 6000L))
    }

    @Test
    fun deletingTheOpenChatLeavesAnEmptyOne() {
        val s = SageChatsCore.add(SageChatsCore.State(), 0L, ask("one", "1"), 1000L)
        val d = SageChatsCore.delete(s, s.open)
        assertNull(d.current)
        assertEquals(0, d.chats.size)
    }

    @Test
    fun savesAndLoadsAndHasLimits() {
        var s = SageChatsCore.State()
        repeat(40) { s = SageChatsCore.add(s.copy(open = 0L), 0L, ask("q$it \"é\n", "a"), 1000L) }
        assertEquals(SageChatsCore.MAX_CHATS, s.chats.size)
        assertEquals(s.chats.size, s.chats.map { it.id }.toSet().size)
        repeat(80) { s = SageChatsCore.add(s, s.open, listOf(SageAI.Turn("user", "x", local = true)), 2000L) }
        s = SageChatsCore.add(s, s.open, List(150) { SageAI.Turn("sage", "$it") }, 3000L)
        assertEquals(SageChatsCore.MAX_TURNS, s.current!!.turns.size)
        assertEquals(s, SageChatsCore.fromJson(SageChatsCore.toJson(s)))
        assertNull(SageChatsCore.fromJson("not json"))
    }

    @Test
    fun readsTheChatOlderVersionsKept() {
        val turns = SageChatsCore.turnsFromJson(org.json.JSONArray("""[{"r":"user","t":"hi"},{"r":"sage","t":"yo"}]"""))
        assertEquals(ask("hi", "yo"), turns)
    }
}
