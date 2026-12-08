package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DozeTimingTest {

    @Test
    fun stopsAreIncreasingAndContainStockAndAggressive() {
        val stops = DozeTiming.STOPS_MIN
        assertEquals(stops.sorted(), stops)
        assertEquals(stops.distinct(), stops)
        assertTrue(DozeTiming.STOCK_LIGHT_MIN in stops)
        assertTrue(DozeTiming.STOCK_DEEP_MIN in stops)
        assertTrue(DozeTiming.AGGRO_MIN in stops)
        assertEquals(DozeTiming.MIN_MINUTES, stops.first())
        assertEquals(DozeTiming.MAX_MINUTES, stops.last())
    }

    @Test
    fun minutesMsRoundTrip() {
        for (m in listOf(1, 4, 30, 240)) {
            assertEquals(m, DozeTiming.msToMinutes(DozeTiming.minutesToMs(m)))
        }
        assertEquals(60_000L, DozeTiming.minutesToMs(1))
        assertEquals(240_000L, DozeTiming.minutesToMs(DozeTiming.STOCK_LIGHT_MIN))
        assertEquals(1_800_000L, DozeTiming.minutesToMs(DozeTiming.STOCK_DEEP_MIN))
    }

    @Test
    fun parseAggroString() {
        val map = DozeTiming.parseConstants(
            "inactive_to=60000,motion_inactive_to=60000,idle_after_inactive_to=60000,sensing_to=0,locating_to=0"
        )
        assertEquals(60000L, map["idle_after_inactive_to"])
        assertEquals(60000L, map["inactive_to"])
        assertEquals(0L, map["sensing_to"])
        assertFalse(map.containsKey(DozeTiming.LIGHT_KEY))
    }

    @Test
    fun parseEmptyAndNull() {
        assertTrue(DozeTiming.parseConstants(null).isEmpty())
        assertTrue(DozeTiming.parseConstants("").isEmpty())
        assertTrue(DozeTiming.parseConstants("null").isEmpty())
        assertTrue(DozeTiming.parseConstants("  null \n").isEmpty())
        // junk segments are ignored, good ones kept
        val map = DozeTiming.parseConstants("garbage,idle_after_inactive_to=90000,x=y")
        assertEquals(mapOf(DozeTiming.DEEP_KEY to 90000L), map)
    }

    @Test
    fun serializeRoundTripsAndUsesCanonicalOrder() {
        val map = DozeTiming.parseConstants(DozeTiming.AGGRO_STRING)
        assertEquals(DozeTiming.AGGRO_STRING, DozeTiming.serializeConstants(map))
        val shuffled = mapOf("locating_to" to 0L, "inactive_to" to 60000L)
        assertEquals("inactive_to=60000,locating_to=0", DozeTiming.serializeConstants(shuffled))
    }

    @Test
    fun effectiveMinutesFallsBackToStock() {
        val empty = emptyMap<String, Long>()
        assertEquals(DozeTiming.STOCK_LIGHT_MIN, DozeTiming.effectiveMinutes(empty, DozeTiming.LIGHT_KEY, DozeTiming.STOCK_LIGHT_MIN))
        assertEquals(DozeTiming.STOCK_DEEP_MIN, DozeTiming.effectiveMinutes(empty, DozeTiming.DEEP_KEY, DozeTiming.STOCK_DEEP_MIN))
        val map = mapOf(DozeTiming.LIGHT_KEY to 600_000L)
        assertEquals(10, DozeTiming.effectiveMinutes(map, DozeTiming.LIGHT_KEY, DozeTiming.STOCK_LIGHT_MIN))
    }

    @Test
    fun nearestStopIndexSnaps() {
        val stops = DozeTiming.STOPS_MIN
        for ((i, stop) in stops.withIndex()) {
            assertEquals(i, DozeTiming.nearestStopIndex(stop))
        }
        assertEquals(stops.indexOf(5), DozeTiming.nearestStopIndex(7))   // |7-5|=2 < |7-10|=3
        assertEquals(stops.indexOf(10), DozeTiming.nearestStopIndex(8))  // |8-10|=2 < |8-5|=3
        assertEquals(stops.indexOf(2), DozeTiming.nearestStopIndex(3))   // tie -> lower stop
        assertEquals(0, DozeTiming.nearestStopIndex(1))
        assertEquals(stops.lastIndex, DozeTiming.nearestStopIndex(240))
    }

    @Test
    fun typedMinutesValidation() {
        assertEquals(30, DozeTiming.parseTypedMinutes("30"))
        assertEquals(45, DozeTiming.parseTypedMinutes(" 45 "))
        assertEquals(1, DozeTiming.parseTypedMinutes("1"))
        assertEquals(240, DozeTiming.parseTypedMinutes("240"))
        assertNull(DozeTiming.parseTypedMinutes("0"))
        assertNull(DozeTiming.parseTypedMinutes("241"))
        assertNull(DozeTiming.parseTypedMinutes("-5"))
        assertNull(DozeTiming.parseTypedMinutes("abc"))
        assertNull(DozeTiming.parseTypedMinutes(""))
        assertNull(DozeTiming.parseTypedMinutes("12.5"))
    }

    @Test
    fun aggressiveNeedsBothControlsAtOneMinute() {
        assertTrue(DozeTiming.isAggressive(1, 1))
        assertFalse(DozeTiming.isAggressive(1, 30))
        assertFalse(DozeTiming.isAggressive(4, 1))
        assertFalse(DozeTiming.isAggressive(4, 30))
    }

    @Test
    fun withControlValuesSetsAndRemovesKeys() {
        // from stock: set light to 10 -> only the light key appears
        val m1 = DozeTiming.withControlValues(emptyMap(), 10, DozeTiming.STOCK_DEEP_MIN)
        assertEquals(mapOf(DozeTiming.LIGHT_KEY to 600_000L), m1)
        // back to stock removes it again -> pure stock
        val m2 = DozeTiming.withControlValues(m1, DozeTiming.STOCK_LIGHT_MIN, DozeTiming.STOCK_DEEP_MIN)
        assertTrue(m2.isEmpty())
        // other keys in the string are preserved untouched
        val aggro = DozeTiming.parseConstants(DozeTiming.AGGRO_STRING)
        val m3 = DozeTiming.withControlValues(aggro, 10, 60)
        assertEquals(600_000L, m3[DozeTiming.LIGHT_KEY])
        assertEquals(3_600_000L, m3[DozeTiming.DEEP_KEY])
        assertEquals(60000L, m3["inactive_to"])
        assertEquals(0L, m3["sensing_to"])
    }

    @Test
    fun applyCommandDeletesWhenEmpty() {
        assertEquals(
            "settings delete global device_idle_constants",
            DozeTiming.applyCommand(emptyMap())
        )
        val cmd = DozeTiming.applyCommand(mapOf(DozeTiming.DEEP_KEY to 900_000L))
        assertEquals("settings put global device_idle_constants idle_after_inactive_to=900000", cmd)
    }

    @Test
    fun aggroStringMovesBothControlsToOneMinute() {
        val map = DozeTiming.parseConstants(DozeTiming.AGGRO_STRING)
        val light = DozeTiming.effectiveMinutes(map, DozeTiming.LIGHT_KEY, DozeTiming.STOCK_LIGHT_MIN)
        val deep = DozeTiming.effectiveMinutes(map, DozeTiming.DEEP_KEY, DozeTiming.STOCK_DEEP_MIN)
        assertTrue(DozeTiming.isAggressive(light, deep))
    }
}
