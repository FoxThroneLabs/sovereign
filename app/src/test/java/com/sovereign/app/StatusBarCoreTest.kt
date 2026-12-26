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
    fun readsAllThreeTablesWithDefaultsForUnsetOnes() {
        val out = "Row: 1 name=status_bar_clock, value=2\nRow: 2 name=network_traffic_mode, value=3\n---sov---\n" +
            "Row: 1 name=network_traffic_mode, value=1\nRow: 2 name=qs_show_brightness_slider, value=2\n---sov---\nclock_seconds=1\n"
        val m = StatusBarCore.parseRead(out)
        assertEquals("2", m[StatusBarCore.CLOCK])
        assertEquals("1", m[StatusBarCore.TRAFFIC]) // from the ROM's secure table, not its system one
        assertEquals("2", m[StatusBarCore.BRIGHTNESS])
        assertEquals("1", m[StatusBarCore.CLOCK_SECONDS])
        assertEquals("1", m[StatusBarCore.DOUBLE_TAP_SLEEP]) // never set -> ROM default
        assertEquals("0", StatusBarCore.parseRead("---sov---\n---sov---\nclock_seconds=null")[StatusBarCore.CLOCK_SECONDS])
        assertEquals(StatusBarCore.KEYS.size, m.size)
    }

    @Test
    fun optionsOnlyWhenTheRomListsLineUp() {
        assertEquals(2, StatusBarCore.options(listOf("Right", "Left"), listOf("0", "2")).size)
        assertTrue(StatusBarCore.options(listOf("Right"), listOf("0", "2")).isEmpty())
        assertTrue(StatusBarCore.options(null, listOf("0")).isEmpty())
    }

    @Test
    fun writesToTheRightTableAndOnlyNumbers() {
        assertEquals(
            "content insert --uri content://lineagesettings/system --bind name:s:status_bar_clock --bind value:s:0",
            StatusBarCore.writeCommand(StatusBarCore.CLOCK, "0"),
        )
        assertEquals(
            "content insert --uri content://lineagesettings/secure --bind name:s:network_traffic_mode --bind value:s:3",
            StatusBarCore.writeCommand(StatusBarCore.TRAFFIC, "3"),
        )
        assertEquals("settings put secure clock_seconds 1", StatusBarCore.writeCommand(StatusBarCore.CLOCK_SECONDS, "1"))
        assertFalse(StatusBarCore.isSafeValue("0; reboot"))
        val other = StatusBarCore.Key(StatusBarCore.Table.SECURE, "adb_enabled")
        assertTrue(runCatching { StatusBarCore.writeCommand(other, "1") }.isFailure)
    }
}
