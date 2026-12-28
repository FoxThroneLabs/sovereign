package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoxgateFitTest {
    private val arranged = PowerMenuLayouts.ALL.map { it.id }.filter { it != "radial" && it != "list" }
    private val short = 45f to 18f
    private val normal = 77f to 31f   // "Reboot to / Bootloader"
    private val long = 96f to 31f     // the widest a name can get
    private val screens = listOf(
        411.4f to 838.5f,   // Pixel 7
        411f to 914f, 393f to 800f, 360f to 740f, 360f to 640f, 320f to 568f, 600f to 900f, 800f to 1200f
    )

    private fun names(n: Int, all: Boolean) = List(n) { if (all) long else if (it % 3 != 0) normal else short }

    /** Nothing may cover a button or a name: not the portal, the fox, the bar, or each other. */
    private fun check(what: String, r: FoxgateFit.Result, w: Float, h: Float) {
        val ward = h - FoxgateFit.WARD_BOTTOM - FoxgateFit.WARD_HEIGHT
        val portal = r.portal?.let { FoxgateFit.Circle(w / 2f, it.centerY, it.ring / 2f) }
        val round = listOfNotNull(r.fox, portal)
        r.buttons.forEachIndexed { i, b ->
            assertTrue("$what: button $i under the Safe Mode bar", b.y + b.r <= ward)
            assertTrue("$what: button $i off the screen", b.x - b.r >= 0f && b.x + b.r <= w && b.y - b.r >= 0f)
            for (c in round) assertTrue("$what: button $i covered", FoxgateFit.touch(b, c) < 0.5f)
            for (j in i + 1 until r.buttons.size) assertTrue("$what: buttons $i and $j touch", FoxgateFit.touch(b, r.buttons[j]) < 0.5f)
        }
        r.names.forEachIndexed { i, n ->
            assertTrue("$what: name $i under the Safe Mode bar", n.b <= ward)
            assertTrue("$what: name $i off the screen", n.l >= 0f && n.r <= w && n.t >= 0f)
            for (c in round) assertTrue("$what: name $i covered", FoxgateFit.depth(n, c) < 1.5f)
            r.buttons.forEachIndexed { j, b -> if (j != i) assertTrue("$what: name $i on button $j", FoxgateFit.depth(n, b) < 1.5f) }
            for (j in i + 1 until r.names.size) assertTrue("$what: names $i and $j overlap", FoxgateFit.overlap(n, r.names[j]) < 0.5f)
        }
    }

    // The app's own menu has 5 buttons, the power button's 7.
    @Test
    fun nothingIsEverCovered() {
        for ((w, h) in screens) for (id in arranged) for (n in 5..7) for (all in listOf(false, true)) for (teleport in listOf(true, false)) {
            if (all && w < 360f) continue   // three of the widest names do not fit side by side there
            check("$id, $n buttons, ${w}x$h, teleport $teleport", FoxgateFit.fit(id, names(n, all), w, h, teleport), w, h)
        }
    }

    @Test
    fun aPixel7KeepsThePortalAndBigButtons() {
        for (id in arranged) for (n in listOf(5, 7)) {
            val r = FoxgateFit.fit(id, names(n, false), 411.4f, 838.5f, true)
            assertNotNull("$id with $n buttons lost the portal", r.portal)
            assertTrue("$id with $n buttons shrank to ${r.scale}", r.scale >= 0.82f)
        }
    }

    @Test
    fun theCarouselsFoxIsInTheMiddleOfTheRings() {
        for ((w, h) in screens) for (n in 5..7) for (teleport in listOf(true, false)) {
            val r = FoxgateFit.fit("carousel", names(n, false), w, h, teleport)
            assertEquals(w / 2f, r.fox.x, 0.5f)
            assertEquals((r.top + r.bottom) / 2f, r.fox.y, 0.5f)
        }
    }

    @Test
    fun aTinyScreenLosesThePortalNotAButton() {
        val r = FoxgateFit.fit("side_rail", names(8, true), 320f, 568f, true)
        assertEquals(null, r.portal)
        assertEquals(8, r.buttons.size)
    }

    @Test
    fun anyCountAndASidewaysScreenStillPlaceEveryButton() {
        for (id in arranged) for (n in 1..10) for ((w, h) in listOf(411f to 838f, 840f to 380f)) {
            val r = FoxgateFit.fit(id, names(n, false), w, h, true)
            assertEquals(n, r.buttons.size)
            assertEquals(n, r.names.size)
            assertTrue(r.buttons.all { it.x.isFinite() && it.y.isFinite() })
        }
    }

    // An infinity sign lies on its side, with the same buttons on both loops.
    @Test
    fun theInfinityLoopLooksLikeOne() {
        for ((w, h) in screens) for (n in 5..7) for (teleport in listOf(true, false)) {
            val r = FoxgateFit.fit("infinity", names(n, false), w, h, teleport)
            val what = "$n buttons, ${w}x$h, teleport $teleport"
            assertTrue("$what: taller than wide", r.loop * (r.bottom - r.top) < 0.7f * (r.right - r.left))
            val each = n / 2
            for (i in 0 until each) {
                val a = r.buttons[i]
                val b = r.buttons[n - each + i]
                assertEquals("$what: sides differ", w - a.x, b.x, 1f)
                assertEquals("$what: sides differ", a.y, b.y, 1f)
            }
            if (n % 2 == 1) assertEquals("$what: middle one", w / 2f, r.buttons[each].x, 1f)
        }
    }
}
