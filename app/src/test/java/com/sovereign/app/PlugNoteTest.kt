package com.sovereign.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlugNoteTest {
    private val ready = PowerMenuIntegration.Status(
        rooted = true, zygiskOn = true, installedVersion = PowerMenuIntegration.PLUG_VERSION,
        waitingForRestart = false, removing = false, tripped = false, foxgateOn = false
    )

    @Test
    fun saysWhatIsMissing() {
        assertNull(plugNote(ready))
        assertEquals(R.string.auto_plug_needs_root, plugNote(ready.copy(rooted = false)))
        assertEquals(R.string.auto_plug_needs_module, plugNote(ready.copy(installedVersion = null)))
        assertEquals(R.string.auto_plug_needs_module, plugNote(ready.copy(installedVersion = 3)))
        assertEquals(R.string.auto_plug_needs_module, plugNote(ready.copy(removing = true)))
        assertEquals(R.string.auto_plug_needs_restart, plugNote(ready.copy(waitingForRestart = true)))
        assertEquals(R.string.auto_plug_module_off, plugNote(ready.copy(tripped = true)))
        assertEquals(R.string.auto_plug_module_off, plugNote(ready.copy(zygiskOn = false)))
    }

    /** The hook and the app must agree on names, and the app on the module it carries. */
    @Test
    fun theModuleAndTheAppMatch() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "module/powermenu-zygisk").isDirectory }
        val hook = File(root, "module/powermenu-zygisk/java/com/sovereign/powermenu/FoxgateHook.java").readText()
        val prop = File(root, "module/powermenu-zygisk/module.prop").readText()
        listOf("com.sovereign.app.PLUGGED", "com.sovereign.app.UNPLUGGED", PlugReceiver::class.java.name)
            .forEach { assertTrue(it, hook.contains("\"$it\"")) }
        assertTrue(prop.lines().contains("versionCode=${PowerMenuIntegration.BUNDLED_VERSION}"))
    }

    @Test
    fun edgeLightingNeedsItsOwnListener() {
        val pkg = "com.sovereign.app"
        val other = "org.x/org.x.L:$pkg/$pkg.SovereignNotificationCatcher"
        assertEquals(false, EdgeLight.hasListener(other, pkg))
        assertEquals(true, EdgeLight.hasListener("$other:$pkg/$pkg.EdgeLightListener", pkg))
    }
}
