package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FoxTeleportTest {

    @Test
    fun portalFitsAboveTheButtons() {
        // width, height, half the buttons' height, free space wanted under them (dp)
        for ((w, h, half, free) in listOf(
            listOf(411f, 914f, 198f, 132f),   // Pixel 7, wheel
            listOf(411f, 914f, 240f, 34f),    // Pixel 7, list with every button
            listOf(360f, 800f, 180f, 132f),
            listOf(360f, 640f, 215f, 34f)     // small phone
        )) {
            val r = FoxTeleport.room(w, h, half, free)
            val top = h / 2f - half + r.shift
            assertTrue("buttons stay on screen", h / 2f + half + r.shift <= h - free + 0.5f || r.shift == 0f)
            assertTrue("ring above the buttons on  x ", r.centerY + r.ring / 2f <= top)
            assertTrue("ring below the status bar", r.centerY - r.ring / 2f >= 40f)
            assertTrue(r.ring <= w * 0.8f)
        }
    }

    @Test
    fun noRoomLeavesTheButtonsAlone() {
        val r = FoxTeleport.room(640f, 360f, 176f, 132f)   // sideways
        assertEquals(0f, r.shift, 0f)
        assertEquals(96f, r.ring, 0f)
    }
}
