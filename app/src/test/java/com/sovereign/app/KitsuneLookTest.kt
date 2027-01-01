package com.sovereign.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KitsuneLookTest {
    private val module = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "module/powermenu-zygisk").isDirectory }
        .resolve("module/powermenu-zygisk")
    private val hook = File(module, "java/com/sovereign/powermenu/Kitsune.java").readText()

    @Test
    fun theModuleKnowsTheSettings() {
        assertTrue("KEY = \"${KitsuneLook.KEY}\"" in hook)
        assertTrue("KEY_WITHOUT = \"${KitsuneLook.KEY_WITHOUT}\"" in hook)
        assertTrue("KEY_PLAY = \"${KitsuneLook.KEY_PLAY}\"" in hook)
        assertTrue("\"${KitsuneLook.VALUE}\".equals(value)" in hook)
    }

    @Test
    fun theModuleKnowsEveryPart() {
        for (p in KitsuneLook.Part.entries) {
            assertTrue(p.id, "wants(\"${p.id}\")" in hook)
            if (p.playable) assertTrue(p.id, "case \"${p.id}\"" in hook)
        }
    }

    @Test
    fun partsIgnoreWhatTheyDontKnow() {
        assertEquals(setOf(KitsuneLook.Part.BACK, KitsuneLook.Part.PILL), KitsuneLook.parts("pill,nonsense,back,"))
        assertTrue(KitsuneLook.parts(null).isEmpty())
        assertTrue(KitsuneLook.parts("null").isEmpty())
    }

    @Test
    fun theBundledModuleIsTheOneTheAppAsksFor() {
        val version = Regex("versionCode=(\\d+)").find(File(module, "module.prop").readText())!!.groupValues[1].toInt()
        assertEquals(version, PowerMenuIntegration.BUNDLED_VERSION)
        assertTrue(KitsuneLook.MODULE_VERSION <= version)
    }

    @Test
    fun removingTheModuleClearsTheSet() {
        for (k in listOf(KitsuneLook.KEY, KitsuneLook.KEY_WITHOUT, KitsuneLook.KEY_PLAY)) assertTrue("delete global $k;" in KitsuneLook.CLEAR + ";")
    }
}
