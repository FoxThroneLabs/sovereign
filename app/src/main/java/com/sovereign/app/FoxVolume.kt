package com.sovereign.app

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The app side of the fox volume panel.
 *
 * The panel itself runs inside System UI (FoxVolume.java in Sovereign's System UI module). It
 * is on while the phone's global setting KEY holds a design, "effect;background;accent;
 * secondary;ring", and takes its two pictures from this app's assets/foxvolume. An empty
 * setting, or Sovereign uninstalled, means Android's own slider.
 */
object FoxVolume {
    const val KEY = "sovereign_fox_volume"
    /** First module version that has the panel. */
    const val MODULE_VERSION = 5

    fun current(context: Context): String? = try {
        Settings.Global.getString(context.contentResolver, KEY)?.takeIf { it.isNotEmpty() && it != "null" }
    } catch (e: SecurityException) { null }

    /** What the panel should look like: the picked Foxgate design, else the app's own colours. */
    fun look(design: PowerMenuPreset?, accent: Color, secondary: Color): String {
        val d = design ?: PowerMenuPresets.byId("throne_room").copy(accent = accent, secondary = secondary, ring = accent)
        return (listOf(d.effect.name.lowercase(java.util.Locale.ROOT)) +
            listOf(d.background, d.accent, d.secondary, d.ring).map { hex(it) }).joinToString(";")
    }

    private fun hex(c: Color) = String.format(java.util.Locale.ROOT, "%06X", c.toArgb() and 0xFFFFFF)

    /** Turns the panel on with [look], or off with null. Uses root. True when it took. */
    suspend fun set(context: Context, look: String?): Boolean = withContext(Dispatchers.IO) {
        if (RootShell.isRooted()) {
            RootShell.execute(if (look == null) "settings delete global $KEY" else "settings put global $KEY '$look'")
        }
        current(context) == look
    }

    internal fun note(s: PowerMenuIntegration.Status): Int? = when {
        !s.rooted -> R.string.auto_vol_needs_root
        !s.installed || s.installedVersion!! < MODULE_VERSION -> R.string.auto_vol_needs_module
        s.waitingForRestart -> R.string.auto_vol_needs_restart
        s.tripped || !s.zygiskOn -> R.string.auto_vol_module_off
        else -> null
    }
}

/** Keeps the panel, when it is on, in the look the user has now (design or app colours). */
@Composable
fun FoxVolumeSync(designId: String?) {
    val context = LocalContext.current
    val theme = currentTheme()
    LaunchedEffect(designId, theme.accent, theme.secondaryAccent) {
        val now = FoxVolume.current(context) ?: return@LaunchedEffect
        val want = FoxVolume.look(PowerMenuPresets.ALL.firstOrNull { it.id == designId }, theme.accent, theme.secondaryAccent)
        if (now != want) FoxVolume.set(context, want)
    }
}

@Composable
fun FoxVolumeCard(designId: String?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var on by remember { mutableStateOf(FoxVolume.current(context) != null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<PowerMenuIntegration.Status?>(null) }
    LaunchedEffect(Unit) { status = withContext(Dispatchers.IO) { PowerMenuIntegration.detect(context) } }
    FoxVolumeSync(designId)
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier.fillMaxWidth().clip(shape).background(theme.cardFill)
            .border(1.dp, theme.accent.copy(alpha = 0.25f), shape).padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.auto_vol_title), color = Color.White, fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)
            )
            Switch(
                checked = on,
                enabled = !busy && (on || status?.let { it.rooted && it.installed && it.installedVersion!! >= FoxVolume.MODULE_VERSION } == true),
                onCheckedChange = { want ->
                    busy = true
                    scope.launch {
                        val look = if (!want) null else FoxVolume.look(
                            PowerMenuPresets.ALL.firstOrNull { it.id == designId }, theme.accent, theme.secondaryAccent
                        )
                        failed = !FoxVolume.set(context, look)
                        on = FoxVolume.current(context) != null
                        busy = false
                    }
                }
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(stringResource(R.string.auto_vol_desc), color = Color.Gray, fontSize = 12.sp)
        val note = if (failed) R.string.auto_vol_failed else status?.let { FoxVolume.note(it) }
        note?.let {
            Spacer(modifier = Modifier.height(8.dp))
            Text(stringResource(it), color = Color(0xFFF59E0B), fontSize = 12.sp)
        }
    }
}
