package com.sovereign.app

import androidx.compose.ui.res.stringResource
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.ButtonDefaults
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
 * ROM Tweaks tab (v60). The tab-wide rule, founder-set 2026-12-01: every
 * tweak shows what it writes and reads it back - if the device ignores a
 * write, the tab says so ("didn't take on this device") instead of
 * pretending. All reads/writes go through RootShell, so on stock they
 * ride the Foxlink lane (shell tier: settings store is shell-writable)
 * and rooted phones ride the daemon. With neither, the tab says what it
 * needs instead of showing fake values.
 */
@Composable
fun SovereignTweaks() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()

    var probe by remember { mutableStateOf<Boolean?>(null) }
    var blacklist by remember { mutableStateOf<Set<String>>(emptySet()) }
    var animRaw by remember { mutableStateOf<String?>(null) }
    var immersive by remember { mutableStateOf(false) }
    var dt2w by remember { mutableStateOf<Boolean?>(null) }
    var qsTiles by remember { mutableStateOf<String?>(null) }
    var qsLabels by remember { mutableStateOf<List<String>>(emptyList()) }
    var qsEditing by remember { mutableStateOf(false) }
    var qsStock by remember { mutableStateOf<List<String>>(emptyList()) }
    var qsCustom by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    fun qsLabelOf(spec: String): String = qsCustom[spec] ?: qsTileLabel(spec) { pkg ->
        try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            null
        }
    }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }

    suspend fun readAll() {
        val bl = RootShell.execute("settings get secure icon_blacklist")
        if (bl.startsWith("Error")) {
            probe = false
            return
        }
        probe = true
        blacklist = parseCsvSet(bl)
        val a = RootShell.execute("settings get global window_animation_scale")
        animRaw = if (a.startsWith("Error") || a == "null") null else a
        val pc = RootShell.execute("settings get global policy_control")
        immersive = pc.contains("immersive.status=*") || pc.contains("immersive.full=*")
        val d = RootShell.execute("settings get secure double_tap_to_wake")
        dt2w = when (d) {
            "1" -> true
            "0" -> false
            else -> null
        }
        val qs = RootShell.execute("settings get secure sysui_qs_tiles")
        qsTiles = if (qs.startsWith("Error") || qs == "null") null else qs
        qsLabels = qsTiles?.split(",")?.map { tile ->
            qsTileLabel(tile) { pkg ->
                try {
                    val pm = context.packageManager
                    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                } catch (e: Exception) {
                    null
                }
            }
        } ?: emptyList()
    }

    LaunchedEffect(Unit) { readAll() }

    fun apply(label: String, cmds: List<String>, readCmd: String, expect: (String) -> Boolean) {
        if (busy) return
        busy = true
        note = null
        scope.launch {
            for (c in cmds) RootShell.execute(c)
            val back = RootShell.execute(readCmd)
            val ok = !back.startsWith("Error") && expect(back)
            readAll()
            busy = false
            if (ok) {
                Toast.makeText(context, context.getString(R.string.fmt_label_updated, label), Toast.LENGTH_SHORT).show()
            } else {
                note = tr(R.string.tw_didn_t_take_on_this_device, label)
            }
        }
    }

    fun toggleBlacklist(item: String, hide: Boolean) {
        val next = if (hide) blacklist + item else blacklist - item
        val cmd = if (next.isEmpty()) {
            "settings delete secure icon_blacklist"
        } else {
            "settings put secure icon_blacklist ${next.joinToString(",")}"
        }
        apply(
            if (hide) tr(R.string.tw_hide_icon, item) else tr(R.string.tw_show_icon, item),
            listOf(cmd),
            "settings get secure icon_blacklist"
        ) { back -> parseCsvSet(back).contains(item) == hide }
    }

    fun setAnimScale(scale: String) {
        apply(
            tr(R.string.animation_speed),
            listOf(
                "settings put global window_animation_scale $scale",
                "settings put global transition_animation_scale $scale",
                "settings put global animator_duration_scale $scale"
            ),
            "settings get global window_animation_scale"
        ) { back -> back == scale }
    }

    fun setImmersive(on: Boolean) {
        val cmd = if (on) {
            "settings put global policy_control immersive.status=*"
        } else {
            "settings delete global policy_control"
        }
        apply(tr(R.string.tw_immersive_status_bar), listOf(cmd), "settings get global policy_control") { back ->
            (back.contains("immersive.status=*") || back.contains("immersive.full=*")) == on
        }
    }

    fun setDt2w(on: Boolean) {
        apply(
            tr(R.string.tw_double_tap_to_wake),
            listOf("settings put secure double_tap_to_wake ${if (on) "1" else "0"}"),
            "settings get secure double_tap_to_wake"
        ) { back -> back == if (on) "1" else "0" }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberTabScroll("tweaks"))
            .padding(16.dp)
    ) {
        TabHeader("🔧", tr(R.string.lbl_rom_tweaks), tr(R.string.tw_every_write_is_read_back_and))

        when (probe) {
            null -> Text(stringResource(R.string.reading_your_settings), color = theme.mutedText, fontSize = 14.sp)
            false -> InfoCard(stringResource(R.string.lbl_tweaks_need_a_connection)) {
                Text(
                    stringResource(R.string.reading_and_writing_android_s_settings_store_nee),
                    color = theme.mutedText,
                    fontSize = 13.sp
                )
            }
            true -> {
                InfoCard(stringResource(R.string.lbl_status_bar)) {
                    TweakSwitchRow(
                        label = tr(R.string.tw_hide_clock),
                        checked = blacklist.contains("clock"),
                        enabled = !busy
                    ) { toggleBlacklist("clock", it) }
                    TweakSwitchRow(
                        label = tr(R.string.tw_hide_battery_icon),
                        checked = blacklist.contains("battery"),
                        enabled = !busy
                    ) { toggleBlacklist("battery", it) }
                    Text(
                        stringResource(R.string.written_to_the_secure_icon_blacklist_and_read_ba),
                        color = theme.mutedText,
                        fontSize = 12.sp
                    )
                }

                InfoCard(stringResource(R.string.lbl_display_interaction)) {
                    Text(stringResource(R.string.animation_speed), color = theme.bodyText, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    val current = when (animRaw) {
                        "0", "0.0" -> "0.0"
                        "0.5" -> "0.5"
                        "1", "1.0" -> "1.0"
                        else -> null
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((label, value) in listOf(tr(R.string.tw_off) to "0.0", "0.5x" to "0.5", "1x" to "1.0")) {
                            val selected = current == value
                            M3Button(
                                onClick = { setAnimScale(value) },
                                enabled = !busy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (selected) theme.accent else theme.cardFill,
                                    contentColor = if (selected) theme.buttonText else theme.mutedText
                                )
                            ) {
                                Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    if (animRaw != null && current == null) {
                        Text(
                            stringResource(R.string.fmt_current_scale_reads, animRaw ?: ""),
                            color = theme.mutedText,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    TweakSwitchRow(
                        label = tr(R.string.tw_immersive_status_bar),
                        checked = immersive,
                        enabled = !busy
                    ) { setImmersive(it) }
                    TweakSwitchRow(
                        label = tr(R.string.tw_double_tap_to_wake),
                        checked = dt2w == true,
                        enabled = !busy
                    ) { setDt2w(it) }
                    if (dt2w == null) {
                        Text(
                            stringResource(R.string.this_device_hasn_t_set_double_tap_to_wake_the_sw),
                            color = theme.mutedText,
                            fontSize = 12.sp
                        )
                    }
                }

                InfoCard(stringResource(R.string.lbl_quick_settings)) {
                    if (qsLabels.isNotEmpty()) {
                        qsLabels.forEachIndexed { i, label ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                            ) {
                                Text(
                                    "${i + 1}",
                                    color = theme.mutedText,
                                    fontSize = 12.sp,
                                    modifier = Modifier.width(28.dp)
                                )
                                Text(
                                    label,
                                    color = theme.bodyText,
                                    fontSize = 13.sp
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(tr(R.string.qs_list_note), color = theme.mutedText, fontSize = 12.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                        M3Button(
                            onClick = {
                                scope.launch {
                                    qsStock = QsTiles.stock(context)
                                    qsCustom = withContext(Dispatchers.IO) { QsTiles.custom(context) }
                                    qsEditing = true
                                }
                            },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(tr(R.string.qs_edit), fontWeight = FontWeight.Bold) }
                    } else {
                        Text(
                            stringResource(R.string.couldn_t_read_your_tile_list),
                            color = theme.mutedText,
                            fontSize = 13.sp
                        )
                    }
                }

                if (note != null) {
                    Text(note!!, color = Color(0xFFF87171), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }

        StatusBarCard()
        PowerMenuTweaksCard()
        DisplayTweaksCard()
        AppSettingsCard()
        SystemlessHostsCard()
        BootAnimationCard()
        SystemFontCard()
        AppFirewallCard()
        NetTalkCard()
        AppPartsCard()
        ButtonsCard()
        BootScriptsCard()
        MemoryTuningCard()
        RescueBackupCard()
        RomMoverCard()
        CrashCatcherCard()
        UsbStickCard()
        DeviceInfoCard()
    }

    if (qsEditing) {
        val current = QsCore.parse(qsTiles)
        fun save(tiles: List<String>, restoring: Boolean) {
            scope.launch {
                val ok = QsTiles.write(context, current, tiles)
                if (ok && restoring) QsTiles.forgetOriginal(context)
                android.widget.Toast.makeText(context, tr(if (ok) R.string.qs_saved else R.string.dt_failed), android.widget.Toast.LENGTH_SHORT).show()
                if (ok) qsEditing = false
                readAll()
            }
        }
        QsTileEditorDialog(
            current = current,
            addable = QsCore.addable(current, qsStock, qsCustom.keys.toList()),
            labelOf = ::qsLabelOf,
            canRestore = QsTiles.original(context)?.let { it != current } == true,
            onSave = { save(it, restoring = false) },
            onRestore = { QsTiles.original(context)?.let { save(it, restoring = true) } },
            onDismiss = { qsEditing = false },
        )
    }
}

private val QS_TILE_LABELS: Map<String, String> get() = mapOf(
    "wifi" to "Wi-Fi",
    "internet" to tr(R.string.qst_internet),
    "modes_dnd" to tr(R.string.qst_modes_dnd),
    "record_issue" to tr(R.string.qst_record_issue),
    "hearing_devices" to tr(R.string.qst_hearing_devices),
    "notes" to tr(R.string.qst_notes),
    "desktopeffects" to tr(R.string.qst_desktopeffects),
    "ambient_display" to tr(R.string.qst_ambient_display),
    "aod" to tr(R.string.qst_aod),
    "caffeine" to tr(R.string.qst_caffeine),
    "heads_up" to tr(R.string.qst_heads_up),
    "profiles" to tr(R.string.qst_profiles),
    "reading_mode" to tr(R.string.qst_reading_mode),
    "usb_tether" to tr(R.string.qst_usb_tether),
    "vpn" to tr(R.string.qst_vpn),
    "cell" to tr(R.string.tw_mobile_data),
    "bt" to tr(R.string.tw_bluetooth),
    "dnd" to tr(R.string.tw_do_not_disturb),
    "flashlight" to tr(R.string.tw_flashlight),
    "airplane" to tr(R.string.tw_airplane_mode),
    "hotspot" to tr(R.string.tw_hotspot),
    "wallet" to tr(R.string.tw_wallet),
    "rotation" to "Auto-rotate",
    "controls" to tr(R.string.tw_device_controls),
    "qr_code_scanner" to tr(R.string.tw_scan_qr_code),
    "alarm" to tr(R.string.tw_alarm),
    "battery" to tr(R.string.tw_battery_saver),
    "night" to tr(R.string.tw_night_light),
    "cast" to tr(R.string.tw_cast),
    "screenrecord" to tr(R.string.tw_screen_record),
    "mictoggle" to tr(R.string.tw_microphone_access),
    "cameratoggle" to tr(R.string.tw_camera_access),
    "reverse" to tr(R.string.tw_color_inversion),
    "inversion" to tr(R.string.tw_color_inversion),
    "dark" to tr(R.string.tw_dark_theme),
    "reduce_brightness" to tr(R.string.tw_extra_dim),
    "location" to tr(R.string.tg_location),
    "nfc" to "NFC",
    "data" to tr(R.string.tg_data_saver),
    "saver" to tr(R.string.tg_data_saver),
    "sync" to tr(R.string.tg_sync),
    "vibrate" to tr(R.string.tw_vibrate),
    "work" to tr(R.string.tw_work_profile),
    "screenshot" to tr(R.string.tw_screenshot),
    "onehanded" to tr(R.string.tw_one_handed_mode),
    "font_scaling" to tr(R.string.tw_font_size),
    "color_correction" to tr(R.string.tw_color_correction),
    "screen_timeout" to tr(R.string.tw_screen_timeout)
)

/**
 * Turn one raw sysui_qs_tiles entry into a human label. Stock tiles use
 * the name map; custom(pkg/class) tiles resolve to the owning app's
 * label, with class-name hints for the tiles whose app label alone
 * would not say what the tile does. Unknown ids fall back to a
 * prettified id - never the raw custom(...) component string.
 */
private fun qsTileLabel(raw: String, appLabel: (String) -> String?): String {
    val t = raw.trim()
    if (t.startsWith("custom(") && t.endsWith(")")) {
        val comp = t.substring(7, t.length - 1)
        val pkg = comp.substringBefore("/")
        val cls = comp.substringAfter("/", "")
        return when {
            cls.contains("AdbWireless") -> tr(R.string.auto_wireless_debugging)
            cls.contains("SharingTile") -> tr(R.string.auto_nearby_share)
            cls.contains("SafetyCenter") -> tr(R.string.auto_safety_center)
            cls.contains("WildlifeVpn") -> "Wildlife VPN"
            else -> appLabel(pkg) ?: pkg.substringAfterLast('.')
                .replaceFirstChar { c -> c.uppercase() }
        }
    }
    return QS_TILE_LABELS[t] ?: t.replace('_', ' ')
        .replaceFirstChar { c -> c.uppercase() }
}

private fun parseCsvSet(raw: String): Set<String> =
    if (raw == "null" || raw.isBlank() || raw.startsWith("Error")) {
        emptySet()
    } else {
        raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

@Composable
private fun TweakSwitchRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val theme = currentTheme()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = theme.bodyText, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = theme.accent,
                uncheckedThumbColor = theme.mutedText,
                uncheckedTrackColor = theme.cardFill
            )
        )
    }
}
