package com.sovereign.app

import androidx.compose.ui.res.stringResource
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The phone's own power menu (hold the power button) on LineageOS-based ROMs: which items it
 * shows, and Advanced restart (Restart… then System / Recovery / Bootloader / Fastbootd). These
 * are the ROM's own settings: the ROM's power menu service watches them, so a change shows the
 * next time the menu opens. No module, no hook. Writing them needs the system shell (root or
 * Foxlink).
 */
object PowerMenuCore {
    /** Items the ROM's own power menu screen lets you switch, in its order. */
    val ITEMS = listOf("screenshot", "airplane", "users", "bugreport", "emergency")

    const val ACTIONS = "power_menu_actions"
    const val ADVANCED = "advanced_reboot"
    private const val URI = "content://lineagesettings/secure"
    private val SAFE = Regex("""[a-z_]{1,32}""")

    /** The saved list, or the ROM's default when it was never changed. */
    fun parse(saved: String?, defaults: List<String>): List<String> =
        if (saved.isNullOrBlank() || saved == "null") defaults
        else saved.split('|').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** Switch one item on or off, keeping the order of everything else. */
    fun toggle(list: List<String>, item: String, on: Boolean): List<String> =
        if (on) (if (item in list) list else list + item) else list.filter { it != item }

    fun writeActions(list: List<String>): String {
        require(list.isNotEmpty() && list.all { it.matches(SAFE) })
        return "content insert --uri $URI --bind name:s:$ACTIONS --bind value:s:'${list.joinToString("|")}'"
    }

    fun writeAdvanced(on: Boolean) =
        "content insert --uri $URI --bind name:s:$ADVANCED --bind value:s:${if (on) 1 else 0}"

    const val READ = "content query --uri $URI --projection name:value"

    private val ROW = Regex("""name=(\S+), value=(\S*)""")

    fun rows(out: String): Map<String, String> =
        out.lineSequence().mapNotNull { ROW.find(it)?.let { m -> m.groupValues[1] to m.groupValues[2] } }.toMap()
}

/** Raised by the Tweaks card: the main screen goes to Throne, where the System UI module card scrolls into view. */
object PowerMenuLaunch {
    var requested by mutableStateOf(false)
    var showCard by mutableStateOf(false)
}

object PowerMenuTweaks {
    private const val PARTS = "org.lineageos.lineageparts"

    data class State(val items: List<String>, val advanced: Boolean)

    /** Android's own default power menu list (a system resource, readable by any app). */
    fun defaults(): List<String> = try {
        val r = android.content.res.Resources.getSystem()
        val id = r.getIdentifier("config_globalActionsList", "array", "android")
        if (id == 0) emptyList() else r.getStringArray(id).toList()
    } catch (_: Exception) { emptyList() }

    /** The ROM's own names for each item, from LineageParts; null when the ROM has none. */
    fun titles(c: Context): Map<String, String>? {
        val res = StatusBarTweaks.lineageParts(c) ?: return null
        fun str(n: String): String? = res.getIdentifier(n, "string", PARTS).takeIf { it != 0 }?.let { res.getString(it) }
        val names = mapOf(
            "screenshot" to "power_menu_screenshot_title",
            "airplane" to "power_menu_airplane_title",
            "users" to "power_menu_users_title",
            "bugreport" to "power_menu_bug_report_title",
            "emergency" to "power_menu_emergency_title",
            "section" to "power_menu_items_title",
            "advanced" to "power_menu_advanced_restart_title",
            "advanced_summary" to "power_menu_advanced_restart_summary",
        )
        val out = names.mapNotNull { (k, n) -> str(n)?.let { k to it } }.toMap()
        return if (PowerMenuCore.ITEMS.none { it in out }) null else out
    }

    suspend fun read(): State? {
        val out = DisplayTweaks.sh(PowerMenuCore.READ)
        if (out.startsWith("Error")) return null
        val rows = PowerMenuCore.rows(out)
        return State(
            PowerMenuCore.parse(rows[PowerMenuCore.ACTIONS], defaults()),
            rows[PowerMenuCore.ADVANCED] != "0", // the ROM's default is on
        )
    }

    suspend fun run(cmd: String) = !DisplayTweaks.sh(cmd).startsWith("Error")
}

/** Tweaks tab: what the phone's own power menu shows, changed through root or Foxlink. */
@Composable
fun PowerMenuTweaksCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    val titles = remember { PowerMenuTweaks.titles(context) }
    var shell by remember { mutableStateOf<Boolean?>(null) }
    var state by remember { mutableStateOf<PowerMenuTweaks.State?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (titles == null) return@LaunchedEffect
        shell = DisplayTweaks.hasShell()
        if (shell == true) state = PowerMenuTweaks.read()
    }

    fun change(cmd: () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            val ok = try { PowerMenuTweaks.run(cmd()) } catch (_: Exception) { false }
            state = PowerMenuTweaks.read() ?: state
            if (!ok) withContext(Dispatchers.Main) { Toast.makeText(context, context.getString(R.string.dt_failed), Toast.LENGTH_SHORT).show() }
            busy = false
        }
    }

    @Composable
    fun SwitchRow(title: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = theme.bodyText, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = on,
            onCheckedChange = onChange,
            enabled = !busy,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = theme.accent),
        )
    }

    // Phones whose ROM has no such settings (stock) are shown the way to Sovereign's own power menu.
    if (titles == null) {
        InfoCard(stringResource(R.string.auto_pm_own_title)) {
            Text(stringResource(R.string.auto_pm_own_desc), color = theme.mutedText, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = { PowerMenuLaunch.requested = true; PowerMenuLaunch.showCard = true },
                colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = Color.White),
            ) { Text(stringResource(R.string.auto_pm_own_open), fontWeight = FontWeight.Bold) }
        }
        return
    }

    InfoCard(stringResource(R.string.auto_pm_rom_title)) {
        val s = state
        when {
            shell == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            shell == false -> Text(tr(R.string.dt_needs_lane), color = Color(0xFFF87171), fontSize = 13.sp)
            s == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            else -> {
                titles["advanced"]?.let { t ->
                    SwitchRow(t, s.advanced) { on -> change { PowerMenuCore.writeAdvanced(on) } }
                    titles["advanced_summary"]?.let { Text(it, color = theme.mutedText, fontSize = 12.sp) }
                    Spacer(modifier = Modifier.height(10.dp))
                }
                Text((titles["section"] ?: stringResource(R.string.auto_pm_rom_title)).uppercase(), color = theme.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Spacer(modifier = Modifier.height(6.dp))
                PowerMenuCore.ITEMS.forEach { item ->
                    val t = titles[item] ?: return@forEach
                    SwitchRow(t, item in s.items) { on -> change { PowerMenuCore.writeActions(PowerMenuCore.toggle(s.items, item, on)) } }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(tr(R.string.pmt_note), color = theme.mutedText, fontSize = 12.sp)
            }
        }
    }
}
