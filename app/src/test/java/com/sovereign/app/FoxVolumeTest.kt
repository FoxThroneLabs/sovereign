package com.sovereign.app

import androidx.compose.ui.graphics.Color
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoxVolumeTest {
    private val ready = PowerMenuIntegration.Status(
        rooted = true, zygiskOn = true, installedVersion = FoxVolume.MODULE_VERSION,
        waitingForRestart = false, removing = false, tripped = false, foxgateOn = false
    )
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "module/powermenu-zygisk").isDirectory }
    private val java = File(root, "module/powermenu-zygisk/java/com/sovereign/powermenu")

    @Test
    fun followsTheDesign() {
        assertEquals("embers;0C0C0E;F97316;E8B34B;E8B34B", FoxVolume.look(PowerMenuPresets.byId("throne_room"), Color.Red, Color.Blue))
        assertEquals("embers;0C0C0E;FF0000;0000FF;FF0000", FoxVolume.look(null, Color.Red, Color.Blue))
    }

    @Test
    fun saysWhatIsMissing() {
        assertNull(FoxVolume.note(ready))
        assertEquals(R.string.auto_vol_needs_root, FoxVolume.note(ready.copy(rooted = false)))
        assertEquals(R.string.auto_vol_needs_module, FoxVolume.note(ready.copy(installedVersion = null)))
        assertEquals(R.string.auto_vol_needs_module, FoxVolume.note(ready.copy(installedVersion = 4)))
        assertEquals(R.string.auto_vol_needs_restart, FoxVolume.note(ready.copy(waitingForRestart = true)))
        assertEquals(R.string.auto_vol_module_off, FoxVolume.note(ready.copy(tripped = true)))
        assertEquals(R.string.auto_vol_module_off, FoxVolume.note(ready.copy(zygiskOn = false)))
    }

    /** The panel inside System UI must know the setting, the pictures and every effect the app names. */
    @Test
    fun thePanelAndTheAppMatch() {
        val hook = File(java, "FoxVolume.java").readText()
        val panel = File(java, "FoxVolumePanel.java").readText()
        assertTrue(hook.contains("KEY = \"${FoxVolume.KEY}\""))
        assertTrue(FoxVolume.MODULE_VERSION <= PowerMenuIntegration.BUNDLED_VERSION)
        listOf("ring", "fox").forEach { assertTrue(it, File(root, "app/src/main/assets/foxvolume/$it.webp").isFile) }
        PowerMenuPresets.ALL.map { it.effect.name.lowercase() }.filter { it != "embers" }   // embers is the default
            .forEach { assertTrue(it, panel.contains("case \"$it\":")) }
    }
}
