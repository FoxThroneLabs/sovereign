package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsNewTest {

    @Test
    fun baseVersionStripsChannelSuffix() {
        assertEquals("1.0.3", whatsNewBaseVersion("1.0.3-beta"))
        assertEquals("1.0.3", whatsNewBaseVersion("1.0.3"))
        assertEquals("1.0.2", whatsNewBaseVersion(" 1.0.2 "))
    }

    @Test
    fun notesResolveThroughSuffix() {
        assertEquals(whatsNewNotes("1.0.3"), whatsNewNotes("1.0.3-beta"))
        assertTrue(whatsNewNotes("1.0.3").isNotEmpty())
        assertTrue(whatsNewNotes("1.0.2").isNotEmpty())
    }

    @Test
    fun unknownVersionHasNoNotes() {
        assertTrue(whatsNewNotes("9.9.9").isEmpty())
        assertTrue(whatsNewNotes("").isEmpty())
    }
}
