package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PowerMenuCoreTest {
    private val def = listOf("emergency", "lockdown", "power", "restart", "logout", "screenshot", "bugreport")

    @Test fun neverChangedUsesTheRomDefault() {
        assertEquals(def, PowerMenuCore.parse(null, def))
        assertEquals(def, PowerMenuCore.parse("null", def))
        assertEquals(listOf("power", "restart"), PowerMenuCore.parse("power|restart|power", def))
    }

    @Test fun toggleKeepsOrder() {
        assertEquals(def + "airplane", PowerMenuCore.toggle(def, "airplane", true))
        assertEquals(def, PowerMenuCore.toggle(def, "screenshot", true))
        assertEquals(def - "bugreport", PowerMenuCore.toggle(def, "bugreport", false))
    }

    @Test fun commandsAreFixed() {
        assertEquals(
            "content insert --uri content://lineagesettings/secure --bind name:s:power_menu_actions --bind value:s:'power|restart'",
            PowerMenuCore.writeActions(listOf("power", "restart")),
        )
        assertEquals(
            "content insert --uri content://lineagesettings/secure --bind name:s:advanced_reboot --bind value:s:0",
            PowerMenuCore.writeAdvanced(false),
        )
    }

    @Test(expected = IllegalArgumentException::class) fun refusesOddNames() {
        PowerMenuCore.writeActions(listOf("power'; reboot"))
    }
}
