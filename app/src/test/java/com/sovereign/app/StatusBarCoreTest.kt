package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusBarCoreTest {
    @Test
    fun parsesContentQueryRows() {
        val out = "Row: 9 name=status_bar_battery_style, value=0\nRow: 10 name=status_bar_clock, value=2\nRow: 11 name=empty_one, value="
        val m = StatusBarCore.parseRows(out)
        assertEquals("0", m["status_bar_battery_style"])
        assertEquals("2", m["status_bar_clock"])
        assertEquals("", m["empty_one"])
    }

    @Test
    fun optionsOnlyWhenTheRomListsLineUp() {
        assertEquals(2, StatusBarCore.options(listOf("Right", "Left"), listOf("0", "2")).size)
        assertTrue(StatusBarCore.options(listOf("Right"), listOf("0", "2")).isEmpty())
        assertTrue(StatusBarCore.options(null, listOf("0")).isEmpty())
    }

    @Test
    fun writesOnlyKnownKeysAndNumbers() {
        assertEquals(
            "content insert --uri content://lineagesettings/system --bind name:s:status_bar_clock --bind value:s:0",
            StatusBarCore.writeCommand(StatusBarCore.CLOCK, "0"),
        )
        assertFalse(StatusBarCore.isSafeValue("0; reboot"))
        assertTrue(runCatching { StatusBarCore.writeCommand("other_key", "1") }.isFailure)
    }
}
