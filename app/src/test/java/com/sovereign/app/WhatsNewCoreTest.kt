package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsNewCoreTest {
    @Test
    fun splitsSentenceNotesIntoPoints() {
        val notes = "1.1.42: New in the Tweaks tab: status bar tweaks (clock, battery). Quick settings tile editor. Both work with root or Foxlink."
        assertEquals(
            listOf("New in the Tweaks tab: status bar tweaks (clock, battery).", "Quick settings tile editor.", "Both work with root or Foxlink."),
            WhatsNewCore.points(notes),
        )
    }

    @Test
    fun usesLinesWhenNotesAreAList() {
        assertEquals(listOf("One thing. still one", "Two"), WhatsNewCore.points("- One thing. still one\n- Two\n"))
        assertTrue(WhatsNewCore.points("  ").isEmpty())
    }

    @Test
    fun tagDropsBuildSuffix() {
        assertEquals("v1.1.43", WhatsNewCore.tagFor("1.1.43-debug"))
        assertEquals("v1.1.43", WhatsNewCore.tagFor("1.1.43"))
    }
}
