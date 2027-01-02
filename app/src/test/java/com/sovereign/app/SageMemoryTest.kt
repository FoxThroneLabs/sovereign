package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SageMemoryTest {
    @Test
    fun remembersNewestFirstAndRefreshesDuplicates() {
        var f = SageMemoryCore.remember(emptyList(), "Likes metalcore", 1000L)
        f = SageMemoryCore.remember(f, "Building an app called Sovereign", 2000L)
        assertEquals(2, f.size)
        assertEquals("Building an app called Sovereign", f[0].text)
        val id = f[1].id
        f = SageMemoryCore.remember(f, "  likes   METALCORE ", 3000L)
        assertEquals(2, f.size)
        assertEquals(id, f[1].id)
        assertEquals(3000L, f[1].updatedMs)
    }

    @Test
    fun aCorrectionReplacesInsteadOfStacking() {
        var f = SageMemoryCore.remember(emptyList(), "Phone is a Pixel 8", 1000L)
        f = SageMemoryCore.replace(f, f[0].id, "Phone is a Pixel 9", 2000L)
        assertEquals(1, f.size)
        assertEquals("Phone is a Pixel 9", f[0].text)
        assertEquals(2000L, f[0].updatedMs)
    }

    @Test
    fun forgetsByIdAndByWords() {
        var f = SageMemoryCore.remember(emptyList(), "Dog is called Biscuit", 1000L)
        f = SageMemoryCore.remember(f, "Cat is called Miso", 2000L)
        fun found(q: String) = SageMemoryCore.matching(f, q).map { it.text }
        assertEquals(listOf("Dog is called Biscuit"), found("biscuit"))
        assertEquals(listOf("Dog is called Biscuit"), found("about my dog."))
        assertEquals(2, found("is called").size)
        assertEquals(emptyList<String>(), found("hamster"))
        for (q in listOf("it", "is", "cat called", "the", "", "bis")) assertEquals(q, if (q == "is") 2 else 0, found(q).size)
        assertTrue(SageMemoryCore.forget(f, f[0].id).none { it.id == f[0].id })
    }

    @Test
    fun commandsParseAndQuestionsAreNotCommands() {
        assertEquals(
            SageMemoryCore.Command.REMEMBER to "my phone is a Pixel 9",
            SageMemoryCore.command("remember: my phone is a Pixel 9")
        )
        assertEquals(
            SageMemoryCore.Command.FORGET to "the Pixel 9",
            SageMemoryCore.command("Forget the Pixel 9")
        )
        assertNull(SageMemoryCore.command("remember when we talked about kernels?"))
        assertNull(SageMemoryCore.command("what is my battery at?"))
        assertNull(SageMemoryCore.command("remember"))
        for (p in listOf("Forget it", "forget it.", "forget about that", "forget that, how full is my storage?")) assertNull(p, SageMemoryCore.command(p))
        assertEquals(SageMemoryCore.Command.FORGET to "that I like tea", SageMemoryCore.command("forget that I like tea"))
        assertNull(SageMemoryCore.command("remembering things is fun"))
    }

    @Test
    fun memoryKeeperOpsApplyAndGarbageChangesNothing() {
        var f = SageMemoryCore.remember(emptyList(), "Phone is a Pixel 8", 1000L)
        val id = f[0].id
        f = SageMemoryCore.applyOps(f, "noise before [{\"op\":\"replace\",\"id\":$id,\"text\":\"Phone is a Pixel 9\"},{\"op\":\"save\",\"text\":\"Likes metalcore\"}] noise after", 2000L)
        assertEquals(2, f.size)
        assertTrue(f.any { it.text == "Phone is a Pixel 9" })
        f = SageMemoryCore.applyOps(f, "[{\"op\":\"forget\",\"id\":$id}]", 3000L)
        assertEquals(1, f.size)
        assertEquals(f, SageMemoryCore.applyOps(f, "no json here", 4000L))
        assertEquals(f, SageMemoryCore.applyOps(f, "[]", 4000L))
        assertEquals(f, SageMemoryCore.applyOps(f, "[{\"op\":\"replace\",\"id\":999,\"text\":\"ghost\"}]", 4000L))
    }

    @Test
    fun savesAndLoadsAndHasLimits() {
        var f = emptyList<SageFact>()
        repeat(120) { f = SageMemoryCore.remember(f, "fact number $it", 1000L + it) }
        assertEquals(SageMemoryCore.MAX_FACTS, f.size)
        assertEquals(f.size, f.map { it.id }.toSet().size)
        assertEquals(f, SageMemoryCore.fromJson(SageMemoryCore.toJson(f)))
        assertNull(SageMemoryCore.fromJson("not json"))
        assertEquals("", SageMemoryCore.promptBlock(emptyList()))
        assertTrue(SageMemoryCore.promptBlock(f).contains("fact number 119"))
    }
}
