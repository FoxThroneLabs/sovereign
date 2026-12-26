package com.sovereign.app

import android.content.Context
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Status bar tweaks for LineageOS-based ROMs (AuroraOSP, crDroid, LineageOS, …): clock,
 * battery, network speed meter, quick settings and double-tap to sleep. These are the ROM's
 * own settings, so the choices, their names and their translations are read from the ROM's
 * LineageParts app, and a change shows at once. Writing them needs the system shell (root or
 * Foxlink). Each setting lives in one of three tables, named here so the shell commands stay
 * fixed: the ROM's system and secure tables, and Android's own secure table.
 */
object StatusBarCore {
    enum class Table(val tag: String) { LINEAGE_SYSTEM("ls"), LINEAGE_SECURE("lx"), SECURE("s") }

    data class Key(val table: Table, val name: String) {
        val id get() = "${table.tag}:$name"
    }

    val CLOCK = Key(Table.LINEAGE_SYSTEM, "status_bar_clock")
    val CLOCK_SECONDS = Key(Table.SECURE, "clock_seconds")
    val CLOCK_AUTO_HIDE = Key(Table.LINEAGE_SYSTEM, "status_bar_clock_auto_hide")
    val AM_PM = Key(Table.LINEAGE_SYSTEM, "status_bar_am_pm")
    val BATTERY = Key(Table.LINEAGE_SYSTEM, "status_bar_battery_style")
    val PERCENT = Key(Table.LINEAGE_SYSTEM, "status_bar_show_battery_percent")
    val TRAFFIC = Key(Table.LINEAGE_SECURE, "network_traffic_mode")
    val TRAFFIC_POSITION = Key(Table.LINEAGE_SECURE, "network_traffic_position")
    val TRAFFIC_AUTOHIDE = Key(Table.LINEAGE_SECURE, "network_traffic_autohide")
    val PULLDOWN = Key(Table.LINEAGE_SYSTEM, "qs_quick_pulldown")
    val BRIGHTNESS = Key(Table.LINEAGE_SECURE, "qs_show_brightness_slider")
    val BRIGHTNESS_POSITION = Key(Table.LINEAGE_SECURE, "qs_brightness_slider_position")
    val AUTO_BRIGHTNESS = Key(Table.LINEAGE_SECURE, "qs_show_auto_brightness")
    val DOUBLE_TAP_SLEEP = Key(Table.LINEAGE_SYSTEM, "double_tap_sleep_gesture")

    val KEYS = listOf(
        CLOCK, CLOCK_SECONDS, CLOCK_AUTO_HIDE, AM_PM, BATTERY, PERCENT, TRAFFIC, TRAFFIC_POSITION,
        TRAFFIC_AUTOHIDE, PULLDOWN, BRIGHTNESS, BRIGHTNESS_POSITION, AUTO_BRIGHTNESS, DOUBLE_TAP_SLEEP,
    )

    /** What the ROM uses when a setting was never changed (from LineageParts' own screens). */
    val DEFAULTS = mapOf(
        CLOCK to "0", CLOCK_SECONDS to "0", CLOCK_AUTO_HIDE to "0", AM_PM to "2", BATTERY to "0",
        PERCENT to "0", TRAFFIC to "0", TRAFFIC_POSITION to "0", TRAFFIC_AUTOHIDE to "0", PULLDOWN to "0",
        BRIGHTNESS to "1", BRIGHTNESS_POSITION to "0", AUTO_BRIGHTNESS to "1", DOUBLE_TAP_SLEEP to "1",
    )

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

    private const val SEP = "---sov---"
    private const val LS_URI = "content://lineagesettings/system"
    private const val LX_URI = "content://lineagesettings/secure"

    fun writeCommand(key: Key, value: String): String {
        require(key in KEYS && isSafeValue(value))
        return when (key.table) {
            Table.LINEAGE_SYSTEM -> "content insert --uri $LS_URI --bind name:s:${key.name} --bind value:s:$value"
            Table.LINEAGE_SECURE -> "content insert --uri $LX_URI --bind name:s:${key.name} --bind value:s:$value"
            Table.SECURE -> "settings put secure ${key.name} $value"
        }
    }

    /** One shell call that reads all three tables. */
    val READ_COMMAND: String = listOf(
        "content query --uri $LS_URI --projection name:value",
        "echo $SEP",
        "content query --uri $LX_URI --projection name:value",
        "echo $SEP",
    ).joinToString("; ") + "; " + KEYS.filter { it.table == Table.SECURE }
        .joinToString("; ") { "echo \"${it.name}=$(settings get secure ${it.name})\"" }

    /** The read output -> every known setting's value, with the ROM default where it was never set. */
    fun parseRead(out: String): Map<Key, String> {
        val parts = out.split(SEP)
        val ls = parseRows(parts.getOrElse(0) { "" })
        val lx = parseRows(parts.getOrElse(1) { "" })
        val sec = parts.getOrElse(2) { "" }.lineSequence().mapNotNull { l ->
            val i = l.indexOf('=')
            if (i <= 0) null else l.substring(0, i).trim() to l.substring(i + 1).trim()
        }.filter { it.second != "null" && it.second.isNotEmpty() }.toMap()
        return KEYS.associateWith { k ->
            when (k.table) {
                Table.LINEAGE_SYSTEM -> ls[k.name]
                Table.LINEAGE_SECURE -> lx[k.name]
                Table.SECURE -> sec[k.name]
            } ?: DEFAULTS.getValue(k)
        }
    }
}

object StatusBarTweaks {
    private const val PARTS = "org.lineageos.lineageparts"

    /** One setting the ROM offers: its title in the ROM's words, and its choices (none = an on/off switch). */
    data class Item(val key: StatusBarCore.Key, val title: String, val options: List<StatusBarCore.Option> = emptyList()) {
        val isSwitch get() = options.isEmpty()
    }

    data class Section(val title: String, val items: List<Item>)

    /** A camera hole in the middle of the top edge leaves no room for anything centred. */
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

    /**
     * The settings this ROM offers, grouped, with the ROM's own names. A setting whose name
     * or choices the ROM doesn't have is left out; null when the ROM has no LineageParts.
     */
    fun sections(c: Context): List<Section>? = try {
        val res = partsResources(c) ?: return null
        fun arr(name: String, texts: Boolean): List<String>? {
            val id = res.getIdentifier(name, "array", PARTS)
            if (id == 0) return null
            return if (texts) res.getTextArray(id).map { it.toString() } else res.getStringArray(id).toList()
        }
        fun str(name: String): String? = res.getIdentifier(name, "string", PARTS).takeIf { it != 0 }?.let { res.getString(it) }
        fun list(key: StatusBarCore.Key, title: String?, entries: String, notch: Boolean = false): Item? {
            val n = notch && hasCentredCutout(c) && arr("${entries}_values_notch", false) != null
            val sfx = if (n) "_notch" else ""
            val o = StatusBarCore.options(arr("${entries}_entries$sfx", true), arr("${entries}_values$sfx", false))
            return if (title == null || o.isEmpty()) null else Item(key, title, o)
        }
        fun switch(key: StatusBarCore.Key, title: String?) = title?.let { Item(key, it) }
        val K = StatusBarCore
        listOf(
            Section(tr(R.string.stb_sec_clock), listOfNotNull(
                list(K.CLOCK, tr(R.string.lbl_clock_position), "status_bar_clock_position", notch = true),
                switch(K.CLOCK_SECONDS, str("status_bar_clock_show_seconds_title")),
                switch(K.CLOCK_AUTO_HIDE, str("status_bar_clock_auto_hide_title")),
                list(K.AM_PM, str("status_bar_am_pm_title"), "status_bar_am_pm"),
            )),
            Section(tr(R.string.stb_sec_battery), listOfNotNull(
                list(K.BATTERY, tr(R.string.lbl_battery_icon_style), "status_bar_battery_style"),
                list(K.PERCENT, tr(R.string.stb_percent), "status_bar_battery_percentage"),
            )),
            Section(str("network_traffic_settings_title") ?: tr(R.string.stb_sec_traffic), listOfNotNull(
                list(K.TRAFFIC, str("network_traffic_mode_title"), "network_traffic_mode"),
                list(K.TRAFFIC_POSITION, str("network_traffic_position_title"), "network_traffic_position", notch = true),
                switch(K.TRAFFIC_AUTOHIDE, str("network_traffic_autohide")),
            )),
            Section(tr(R.string.lbl_quick_settings), listOfNotNull(
                list(K.PULLDOWN, str("status_bar_quick_qs_pulldown_title"), "status_bar_quick_qs_pulldown"),
                list(K.BRIGHTNESS, str("status_bar_brightness_slider_title"), "status_bar_brightness_slider"),
                list(K.BRIGHTNESS_POSITION, str("status_bar_brightness_slider_position_title"), "status_bar_brightness_slider_position"),
                switch(K.AUTO_BRIGHTNESS, str("status_bar_brightness_slider_auto_title")),
                switch(K.DOUBLE_TAP_SLEEP, str("status_bar_double_tap_to_sleep_title")),
            )),
        ).filter { it.items.isNotEmpty() }.ifEmpty { null }
    } catch (e: Exception) {
        android.util.Log.w("SovStatusBar", "can't read the ROM's status bar choices", e)
        null
    }

    suspend fun read(): Map<StatusBarCore.Key, String>? {
        val out = DisplayTweaks.sh(StatusBarCore.READ_COMMAND)
        if (out.startsWith("Error")) return null
        return StatusBarCore.parseRead(out)
    }

    suspend fun write(key: StatusBarCore.Key, value: String): Boolean =
        !DisplayTweaks.sh(StatusBarCore.writeCommand(key, value)).startsWith("Error")
}

/** Tweaks tab: the ROM's status bar settings, changed through root or Foxlink. */
@Composable
fun StatusBarCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    val sections = remember { StatusBarTweaks.sections(context) }
    var shell by remember { mutableStateOf<Boolean?>(null) }
    var current by remember { mutableStateOf<Map<StatusBarCore.Key, String>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<StatusBarTweaks.Item?>(null) }

    LaunchedEffect(Unit) {
        if (sections == null) return@LaunchedEffect
        shell = DisplayTweaks.hasShell()
        if (shell == true) current = StatusBarTweaks.read().orEmpty()
    }

    fun set(key: StatusBarCore.Key, value: String) {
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
            sections == null -> Text(tr(R.string.stb_not_offered), color = theme.mutedText, fontSize = 13.sp)
            shell == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            shell == false -> Text(tr(R.string.dt_needs_lane), color = Color(0xFFF87171), fontSize = 13.sp)
            else -> {
                sections.forEachIndexed { si, sec ->
                    if (si > 0) Spacer(modifier = Modifier.height(6.dp))
                    Text(sec.title.uppercase(), color = theme.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    sec.items.forEach { item ->
                        val value = current[item.key]
                        when {
                            item.isSwitch -> Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(item.title, color = theme.bodyText, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                Switch(
                                    checked = value == "1",
                                    onCheckedChange = { on -> set(item.key, if (on) "1" else "0") },
                                    enabled = !busy,
                                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = theme.accent),
                                )
                            }
                            item.options.size > 5 -> {
                                Text(item.title, color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                val now = item.options.firstOrNull { it.value == value }?.label ?: tr(R.string.stb_choose)
                                SbChip("$now  ▾", true, theme.accent) { picking = item }
                                Spacer(modifier = Modifier.height(10.dp))
                            }
                            else -> {
                                Text(item.title, color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    item.options.forEach { o -> SbChip(o.label, value == o.value, theme.accent) { set(item.key, o.value) } }
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                            }
                        }
                    }
                }
                Text(tr(R.string.stb_note), color = theme.mutedText, fontSize = 12.sp)
            }
        }
    }

    picking?.let { item ->
        AlertDialog(
            onDismissRequest = { picking = null },
            title = { Text(item.title) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    items(item.options) { o ->
                        val on = current[item.key] == o.value
                        Text(
                            (if (on) "✓  " else "") + o.label,
                            color = if (on) theme.accent else theme.bodyText,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            fontSize = 15.sp,
                            modifier = Modifier.fillMaxWidth().clickable { set(item.key, o.value); picking = null }.padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = null }) { Text(tr(R.string.cancel)) } },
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
