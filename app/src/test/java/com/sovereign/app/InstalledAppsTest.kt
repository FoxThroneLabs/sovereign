package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InstalledAppsTest {
    @Test fun triesAgainWhenAndroidBreaksOff() {
        var calls = 0
        val waits = ArrayList<Int>()
        val got = InstalledApps.read(pause = { waits += it }) {
            if (++calls < 3) throw RuntimeException("Failure retrieving array; only received 390 of 923")
            listOf("a", "b")
        }
        assertEquals(listOf("a", "b"), got)
        assertEquals(listOf(1, 2), waits)
    }

    @Test fun givesUpInsteadOfCrashing() {
        var calls = 0
        assertNull(InstalledApps.read<String>(pause = {}) { calls++; throw IllegalStateException("gone") })
        assertEquals(4, calls)
    }

    @Test fun anEmptyListIsNoAnswer() = assertNull(InstalledApps.read<String>(tries = 2, pause = {}) { emptyList() })
}
