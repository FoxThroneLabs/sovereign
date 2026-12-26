package com.sovereign.app

import android.content.Context
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Status bar tweaks for LineageOS-based ROMs (AuroraOSP, crDroid, LineageOS, …): clock
 * position, battery style and battery percentage. These are the ROM's own settings, so the
 * choices, their names and their translations are read from the ROM's LineageParts app,
 * and a change shows at once. Writing them needs the system shell (root or Foxlink).
 */
object StatusBarCore {
    const val CLOCK = "status_bar_clock"
    const val BATTERY = "status_bar_battery_style"
    const val PERCENT = "status_bar_show_battery_percent"
    val KEYS = listOf(CLOCK, BATTERY, PERCENT)

    data class Option(val value: String, val label: String)

    private val ROW = Regex("""name=(\S+), value=(\S*)""")

    /** `content query` rows -> name to value. */
    fun parseRows(out: String): Map<String, String> =
        out.lineSequence().mapNotNull { ROW.find(it)?.let { m -> m.groupValues[1] to m.groupValues[2] } }.toMap()

    /** Pairs the ROM's labels with its values; a list that doesn't line up is not used. */
    fun options(labels: List<String>?, values: List<String>?): List<Option> {
        if (labels == null || values == null || labels.size != values.size || labels.isEmpty()) return emptyList()
        return labels.zip(values) { l, v -> Option(v, l) }
    }

    fun isSafeValue(v: String) = v.matches(Regex("""-?\d{1,4}"""))

    fun writeCommand(key: String, value: String): String {
        require(key in KEYS && isSafeValue(value))
        return "content insert --uri content://lineagesettings/system --bind name:s:$key --bind value:s:$value"
    }

    val READ_COMMAND = "content query --uri content://lineagesettings/system --projection name:value"
}

object StatusBarTweaks {
    private const val PARTS = "org.lineageos.lineageparts"

    data class Choices(val clock: List<StatusBarCore.Option>, val battery: List<StatusBarCore.Option>, val percent: List<StatusBarCore.Option>)

    /** A camera hole in the middle of the top edge leaves no room for a centred clock. */
    private fun hasCentredCutout(c: Context): Boolean = try {
        val d = if (Build.VERSION.SDK_INT >= 30) c.display
        else @Suppress("DEPRECATION") (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
        val cut = if (Build.VERSION.SDK_INT >= 29) d?.cutout else null
        val r = cut?.boundingRectTop
        val w = c.resources.displayMetrics.widthPixels
        r != null && !r.isEmpty && kotlin.math.abs(r.centerX() - w / 2) < w / 10
    } catch (e: Exception) { false }

    /** Where LineageOS-based ROMs keep LineageParts, for when Android won't look it up by name. */
    private val PARTS_APKS = listOf("system_ext", "system", "product").map { "/$it/priv-app/LineageParts/LineageParts.apk" }

    /**
     * LineageParts' resources. Some ROMs (AuroraOSP on Android 17) run it under the system
     * account and Android then answers "not found" to other apps asking for it by name, so
     * the app file itself is read instead (system files are readable by every app).
     */
    private fun partsResources(c: Context): android.content.res.Resources? {
        val pm = c.packageManager
        try { return pm.getResourcesForApplication(PARTS) } catch (_: Exception) {}
        for (path in PARTS_APKS) {
            if (!java.io.File(path).canRead()) continue
            try {
                val info = pm.getPackageArchiveInfo(path, 0)?.applicationInfo ?: continue
                info.sourceDir = path
                info.publicSourceDir = path
                return pm.getResourcesForApplication(info)
            } catch (_: Exception) {}
        }
        return null
    }

    /** The ROM's own choices, or null when this ROM has no LineageParts. */
    fun choices(c: Context): Choices? = try {
        val res = partsResources(c) ?: return null
        fun arr(name: String, texts: Boolean): List<String>? {
            val id = res.getIdentifier(name, "array", PARTS)
            if (id == 0) return null
            return if (texts) res.getTextArray(id).map { it.toString() } else res.getStringArray(id).toList()
        }
        val notch = hasCentredCutout(c) && arr("status_bar_clock_position_values_notch", false) != null
        val clock = if (notch) StatusBarCore.options(arr("status_bar_clock_position_entries_notch", true), arr("status_bar_clock_position_values_notch", false))
        else StatusBarCore.options(arr("status_bar_clock_position_entries", true), arr("status_bar_clock_position_values", false))
        Choices(
            clock = clock,
            battery = StatusBarCore.options(arr("status_bar_battery_style_entries", true), arr("status_bar_battery_style_values", false)),
            percent = StatusBarCore.options(arr("status_bar_battery_percentage_entries", true), arr("status_bar_battery_percentage_values", false)),
        ).takeIf { it.clock.isNotEmpty() || it.battery.isNotEmpty() || it.percent.isNotEmpty() }
    } catch (e: Exception) {
        android.util.Log.w("SovStatusBar", "can't read the ROM's status bar choices", e)
        null
    }

    suspend fun read(): Map<String, String>? {
        val out = DisplayTweaks.sh(StatusBarCore.READ_COMMAND)
        if (out.startsWith("Error")) return null
        return StatusBarCore.parseRows(out).filterKeys { it in StatusBarCore.KEYS }
    }

    suspend fun write(key: String, value: String): Boolean =
        !DisplayTweaks.sh(StatusBarCore.writeCommand(key, value)).startsWith("Error")
}

/** Tweaks tab: the ROM's status bar settings, changed through root or Foxlink. */
@Composable
fun StatusBarCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    val choices = remember { StatusBarTweaks.choices(context) }
    var shell by remember { mutableStateOf<Boolean?>(null) }
    var current by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (choices == null) return@LaunchedEffect
        shell = DisplayTweaks.hasShell()
        if (shell == true) current = StatusBarTweaks.read().orEmpty()
    }

    fun set(key: String, value: String) {
        if (busy || current[key] == value) return
        busy = true
        scope.launch {
            val ok = StatusBarTweaks.write(key, value)
            if (ok) current = StatusBarTweaks.read() ?: (current + (key to value))
            else withContext(Dispatchers.Main) { Toast.makeText(context, context.getString(R.string.dt_failed), Toast.LENGTH_SHORT).show() }
            busy = false
        }
    }

    InfoCard(tr(R.string.stb_title)) {
        when {
            choices == null -> Text(tr(R.string.stb_not_offered), color = theme.mutedText, fontSize = 13.sp)
            shell == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            shell == false -> Text(tr(R.string.dt_needs_lane), color = Color(0xFFF87171), fontSize = 13.sp)
            else -> {
                if (choices.clock.isNotEmpty()) {
                    Text(tr(R.string.lbl_clock_position), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        choices.clock.forEach { o -> SbChip(o.label, current[StatusBarCore.CLOCK] == o.value, theme.accent) { set(StatusBarCore.CLOCK, o.value) } }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }
                if (choices.battery.isNotEmpty()) {
                    Text(tr(R.string.lbl_battery_icon_style), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    val now = choices.battery.firstOrNull { it.value == current[StatusBarCore.BATTERY] }?.label ?: tr(R.string.stb_choose)
                    SbChip("$now  ▾", true, theme.accent) { picking = true }
                    Spacer(modifier = Modifier.height(10.dp))
                }
                if (choices.percent.isNotEmpty()) {
                    Text(tr(R.string.stb_percent), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        choices.percent.forEach { o -> SbChip(o.label, current[StatusBarCore.PERCENT] == o.value, theme.accent) { set(StatusBarCore.PERCENT, o.value) } }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
                Text(tr(R.string.stb_note), color = theme.mutedText, fontSize = 12.sp)
            }
        }
    }

    if (picking && choices != null) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(tr(R.string.lbl_battery_icon_style)) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    items(choices.battery) { o ->
                        val on = current[StatusBarCore.BATTERY] == o.value
                        Text(
                            (if (on) "✓  " else "") + o.label,
                            color = if (on) theme.accent else theme.bodyText,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            fontSize = 15.sp,
                            modifier = Modifier.fillMaxWidth().clickable { set(StatusBarCore.BATTERY, o.value); picking = false }.padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text(tr(R.string.cancel)) } },
        )
    }
}

@Composable
private fun SbChip(label: String, on: Boolean, accent: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (on) accent else Color(0xFF2A2A35))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(label, color = if (on) Color.White else Color(0xFFD4D4D8), fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
    }
}
