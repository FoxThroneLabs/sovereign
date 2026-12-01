package com.sovereign.app

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import kotlinx.coroutines.launch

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
                Toast.makeText(context, "$label updated", Toast.LENGTH_SHORT).show()
            } else {
                note = "$label didn't take on this device."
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
            if (hide) "Hide $item icon" else "Show $item icon",
            listOf(cmd),
            "settings get secure icon_blacklist"
        ) { back -> parseCsvSet(back).contains(item) == hide }
    }

    fun setAnimScale(scale: String) {
        apply(
            "Animation speed",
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
        apply("Immersive status bar", listOf(cmd), "settings get global policy_control") { back ->
            (back.contains("immersive.status=*") || back.contains("immersive.full=*")) == on
        }
    }

    fun setDt2w(on: Boolean) {
        apply(
            "Double-tap to wake",
            listOf("settings put secure double_tap_to_wake ${if (on) "1" else "0"}"),
            "settings get secure double_tap_to_wake"
        ) { back -> back == if (on) "1" else "0" }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        TabHeader("🔧", "ROM Tweaks", "Every write is read back and proven.")

        when (probe) {
            null -> Text("Reading your settings…", color = theme.mutedText, fontSize = 14.sp)
            false -> InfoCard("Tweaks need a connection") {
                Text(
                    "Reading and writing Android's settings store needs the Spirit Link lane (Foxlink) or root. Connect one, then reopen this tab.",
                    color = theme.mutedText,
                    fontSize = 13.sp
                )
            }
            true -> {
                InfoCard("Status Bar") {
                    TweakSwitchRow(
                        label = "Hide clock",
                        checked = blacklist.contains("clock"),
                        enabled = !busy
                    ) { toggleBlacklist("clock", it) }
                    TweakSwitchRow(
                        label = "Hide battery icon",
                        checked = blacklist.contains("battery"),
                        enabled = !busy
                    ) { toggleBlacklist("battery", it) }
                    Text(
                        "Written to the secure icon blacklist and read back.",
                        color = theme.mutedText,
                        fontSize = 12.sp
                    )
                }

                InfoCard("Display & Interaction") {
                    Text("Animation speed", color = theme.bodyText, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    val current = when (animRaw) {
                        "0", "0.0" -> "0.0"
                        "0.5" -> "0.5"
                        "1", "1.0" -> "1.0"
                        else -> null
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((label, value) in listOf("Off" to "0.0", "0.5x" to "0.5", "1x" to "1.0")) {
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
                            "Current scale reads \"$animRaw\" — set by another tool.",
                            color = theme.mutedText,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    TweakSwitchRow(
                        label = "Immersive status bar",
                        checked = immersive,
                        enabled = !busy
                    ) { setImmersive(it) }
                    TweakSwitchRow(
                        label = "Double-tap to wake",
                        checked = dt2w == true,
                        enabled = !busy
                    ) { setDt2w(it) }
                    if (dt2w == null) {
                        Text(
                            "This device hasn't set double-tap to wake — the switch tries the write and reports what reads back.",
                            color = theme.mutedText,
                            fontSize = 12.sp
                        )
                    }
                }

                InfoCard("Quick Settings") {
                    if (qsTiles != null) {
                        Text(
                            qsTiles!!.split(",").joinToString(" · "),
                            color = theme.bodyText,
                            fontSize = 13.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Your current tiles, read live. Tile editing lands in a later pass.",
                            color = theme.mutedText,
                            fontSize = 12.sp
                        )
                    } else {
                        Text(
                            "Couldn't read your tile list.",
                            color = theme.mutedText,
                            fontSize = 13.sp
                        )
                    }
                }

                InfoCard("Root-only tweaks") {
                    StatusRow("Clock position", "Needs root", false)
                    StatusRow("Battery icon style", "Needs root", false)
                    Text(
                        "These live in SystemUI overlays — they unlock when Sovereign has root.",
                        color = theme.mutedText,
                        fontSize = 12.sp
                    )
                }

                if (note != null) {
                    Text(note!!, color = Color(0xFFF87171), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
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
