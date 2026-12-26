package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Test

class LogViewerCommandTest {
    @Test
    fun picksTheRightLogAndKeepsTheFilterSafe() {
        assertEquals("dmesg | tail -n 120", logViewerCommand(kernel = true, filter = ""))
        assertEquals("logcat -d -t 120 | tail -n 120", logViewerCommand(kernel = false, filter = " "))
        assertEquals("dmesg | grep -i -F -- 'wlan' | tail -n 120", logViewerCommand(true, "wlan"))
        // quotes, semicolons and $ are dropped, so the filter can't break out of the quotes
        assertEquals("logcat -d -t 400 | grep -i -F -- 'a reboot x' | tail -n 120", logViewerCommand(false, "a'; reboot \$x"))
    }
}
