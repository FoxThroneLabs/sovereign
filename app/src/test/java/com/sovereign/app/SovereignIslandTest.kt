package com.sovereign.app

import java.io.File
import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SovereignIslandTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "module/powermenu-zygisk").isDirectory }

    @Test
    fun wordsSurviveTheShellAndTheSetting() {
        val words = listOf("En charge; l'été", "Заряжено", "Plein dans %s")
        val v = SovereignIsland.value(words)
        assertFalse(v.contains('\''))
        val p = v.split(";")
        assertEquals(words, p.map { URLDecoder.decode(it, "UTF-8") })
    }

    @Test
    fun theModuleKnowsTheSetting() {
        val hook = File(root, "module/powermenu-zygisk/java/com/sovereign/powermenu/FoxIsland.java").readText()
        assertTrue(hook.contains("KEY = \"${SovereignIsland.KEY}\""))
        assertTrue(SovereignIsland.MODULE_VERSION <= PowerMenuIntegration.BUNDLED_VERSION)
        val text = File(root, "app/src/main/res/values/phone_translated.xml").readText()
        assertTrue(text.contains("<string name=\"auto_island_full_in\">Full in %s</string>"))
    }
}
