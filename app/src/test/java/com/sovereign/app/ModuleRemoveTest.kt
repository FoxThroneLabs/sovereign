package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Runs the real commands in a real shell, on folders standing in for /data/adb. */
class ModuleRemoveTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun sh(command: String): String {
        val p = ProcessBuilder("sh", "-c", command.replace("/data/adb", tmp.root.path)).start()
        return p.inputStream.readBytes().toString(Charsets.UTF_8).also { p.waitFor() }.trim()
    }

    private fun module(path: String) = File(tmp.root, path).apply { mkdirs(); File(this, "module.prop").writeText("x") }
    private fun marked() = ModuleRemove.parse(sh(ModuleRemove.LIST_COMMAND))

    @Test
    fun marksAndTakesBack() {
        val a = module("modules/a"); module("modules/b")
        assertEquals(emptySet<String>(), marked())
        assertEquals("ok", sh(ModuleRemove.command("a", true)))
        assertEquals(setOf("a"), marked())
        assertTrue(File(a, "module.prop").exists())
        assertEquals("ok", sh(ModuleRemove.command("a", false)))
        assertEquals(emptySet<String>(), marked())
    }

    @Test
    fun copyWaitingForARebootIsMarkedToo() {
        module("modules/a"); val waiting = module("modules_update/a")
        assertEquals("ok", sh(ModuleRemove.command("a", true)))
        assertTrue(File(waiting, "remove").exists())
        assertEquals("ok", sh(ModuleRemove.command("a", false)))
        assertFalse(File(waiting, "remove").exists())
    }

    @Test
    fun missingModuleIsNotOkAndNothingIsMade() {
        File(tmp.root, "modules").mkdirs()
        assertEquals("", sh(ModuleRemove.command("gone", true)))
        assertFalse(File(tmp.root, "modules/gone").exists())
    }

    @Test
    fun oddNamesStayOneName() {
        val odd = "it's; touch hacked"
        module("modules/$odd")
        assertEquals("ok", sh(ModuleRemove.command(odd, true)))
        assertEquals(setOf(odd), marked())
        assertEquals(emptySet<String>(), ModuleRemove.parse("Error: exit 1"))
    }
}
