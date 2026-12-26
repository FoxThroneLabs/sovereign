package com.sovereign.app

import com.sovereign.app.DisplayCore.Size
import com.sovereign.app.DisplayCore.Snapshot
import com.sovereign.app.DisplayCore.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayCoreTest {
    private val stock = Snapshot(420, null, Size(1080, 2400), null, null, null)

    @Test
    fun parsesWmOutputWithAndWithoutOverride() {
        assertEquals(420 to null, DisplayCore.parseDensity("Physical density: 420"))
        assertEquals(420 to 380, DisplayCore.parseDensity("Physical density: 420\nOverride density: 380"))
        assertEquals(Size(1080, 2400) to Size(810, 1800), DisplayCore.parseSize("Physical size: 1080x2400\nOverride size: 810x1800"))
        assertNull(DisplayCore.parseSetting("null"))
        assertEquals("90.0", DisplayCore.parseSetting("90.0\n"))
    }

    @Test
    fun restoreScriptPutsBackExactlyWhatWasThere() {
        val s = Snapshot(420, 380, Size(1080, 2400), null, "60.0", null)
        val r = DisplayCore.restoreScript(s)
        assertTrue(r.contains("wm size reset"))
        assertTrue(r.contains("wm density 380"))
        assertTrue(r.contains("settings put system peak_refresh_rate 60.0"))
        assertTrue(r.contains("settings delete system min_refresh_rate"))
    }

    @Test
    fun lowerResolutionKeepsTextSizeByScalingDensity() {
        val script = DisplayCore.applyScript(stock, Target(100, 75, null), null to null)
        assertTrue(script.contains("wm size 810x1800"))
        assertTrue(script.contains("wm density 315"))
    }

    @Test
    fun fixedRateSetsMinAndPeakAndPhoneDecidesRestoresOriginal() {
        val fixed = DisplayCore.applyScript(stock, Target(100, 100, 90), null to null)
        assertTrue(fixed.contains("peak_refresh_rate 90.0") && fixed.contains("min_refresh_rate 90.0"))
        val auto = DisplayCore.applyScript(stock, Target(100, 100, null), "60.0" to null)
        assertTrue(auto.contains("settings put system peak_refresh_rate 60.0"))
        assertTrue(auto.contains("settings delete system min_refresh_rate"))
    }

    @Test
    fun targetReadsBackWhatApplyWrote() {
        val t = Target(110, 75, 90)
        val s = stock.copy(
            density = DisplayCore.densityFor(420, t),
            size = DisplayCore.sizeFor(stock.physSize, 75),
            peak = "90.0", min = "90.0",
        )
        assertEquals(t, DisplayCore.targetOf(s))
        assertEquals(Target(100, 100, null), DisplayCore.targetOf(stock))
        assertEquals(Target(100, 100, null), DisplayCore.targetOf(stock.copy(peak = "Infinity", min = "Infinity")))
        assertTrue(DisplayCore.restoreScript(stock.copy(peak = "Infinity")).contains("peak_refresh_rate Infinity"))
    }

    @Test
    fun ratesComeFromModesAtTheScreensOwnResolution() {
        val modes = listOf(Triple(1080, 2400, 60f), Triple(1080, 2400, 90.0001f), Triple(720, 1600, 120f))
        assertEquals(listOf(60, 90), DisplayCore.rates(modes, Size(1080, 2400)))
    }

    @Test
    fun watchdogOnlyActsOnItsOwnTrialAndCleansUp() {
        val w = DisplayCore.watchdogScript("/m", "abc", "wm density reset", 25)
        assertTrue(w.startsWith("sleep 25"))
        assertTrue(w.contains("= \"abc\" ] || {"))
        assertTrue(w.contains("rm -f /m \"\$0\""))
    }

    @Test
    fun resolutionChangesPauseOneHandedModeOnlyWhenTheSizeChanges() {
        val same = DisplayCore.guardResize("wm density 400", null, null)
        assertEquals("wm density 400", same)
        val g = DisplayCore.guardResize("wm size reset", Size(810, 1800), null)
        val lines = g.lines()
        assertTrue(lines[1].contains("one_handed_mode_enabled 0"))
        assertEquals("wm size reset", lines[2])
        assertTrue(lines[3].contains("sleep 3; settings put secure one_handed_mode_enabled 1"))
        assertTrue(lines.all { !it.contains("one_handed_mode_enabled 1") || it.startsWith("if [ \"\$sov_oh\" = 1 ]") })
    }
}
