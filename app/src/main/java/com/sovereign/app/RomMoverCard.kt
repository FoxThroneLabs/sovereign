package com.sovereign.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.DateFormat
import java.util.Date

private val RED = Color(0xFFF87171)
private val AMBER = Color(0xFFFBBF24)

private fun kindName(k: MoverCore.Kind) = tr(when (k) {
    MoverCore.Kind.GRANT -> R.string.auto_mover_k_grant
    MoverCore.Kind.HIDE -> R.string.auto_mover_k_hide
    MoverCore.Kind.FIREWALL -> R.string.auto_mover_k_firewall
    MoverCore.Kind.PARTS -> R.string.auto_mover_k_parts
    MoverCore.Kind.APPSET -> R.string.auto_mover_k_appset
    MoverCore.Kind.SCRIPT -> R.string.auto_mover_k_script
    MoverCore.Kind.MODULE -> R.string.auto_mover_k_module
})

private fun whyText(w: MoverCore.Why) = tr(when (w) {
    MoverCore.Why.ALREADY -> R.string.auto_mover_w_already
    MoverCore.Why.NOT_INSTALLED -> R.string.auto_mover_w_not_installed
    MoverCore.Why.GONE -> R.string.auto_mover_w_gone
    MoverCore.Why.NO_GRANTS -> R.string.auto_mover_w_no_grants
    MoverCore.Why.NO_HIDE -> R.string.auto_mover_w_no_hide
    MoverCore.Why.NO_BOOT -> R.string.auto_mover_w_no_boot
    MoverCore.Why.OTHER_SIGNER -> R.string.auto_mover_w_signer
    MoverCore.Why.OTHER_PHONE -> R.string.auto_mover_w_phone
    MoverCore.Why.OTHER_ANDROID -> R.string.auto_mover_w_android
    MoverCore.Why.ROM_FILES -> R.string.auto_mover_w_rom_files
    MoverCore.Why.FREEZES -> R.string.auto_mover_w_freezes
    MoverCore.Why.REPLACES -> R.string.auto_mover_w_replaces
})

private val READY = mapOf(
    DefaultsCore.SETTINGS to R.string.auto_bdef_settings, DefaultsCore.APPS to R.string.auto_bdef_apps, DefaultsCore.CHARGE to R.string.auto_bdef_charge,
    DefaultsCore.PERF to R.string.auto_bdef_perf, DefaultsCore.LOGS to R.string.auto_bdef_logs,
)

private fun titleOf(i: MoverCore.Item): String = when {
    i.kind == MoverCore.Kind.GRANT && i.key == MoverCore.ADB -> tr(R.string.auto_mover_adb)
    i.kind == MoverCore.Kind.MODULE && i.key == MoverCore.ZYGISK && i.title.isEmpty() -> tr(R.string.auto_mover_zygisk)
    i.title.isEmpty() -> tr(READY.getValue(i.key))
    else -> i.title
}

/** What the setup holds for this one, when that isn't clear from the name. */
private fun detailOf(i: MoverCore.Item, s: MoverCore.Setup): String? = when (i.kind) {
    MoverCore.Kind.GRANT -> if (s.grants.any { it.pkg == i.key && !it.allow }) tr(R.string.auto_mover_denied) else null
    MoverCore.Kind.SCRIPT -> if (s.scripts.any { it.name == i.key && !it.on }) tr(R.string.auto_mover_off) else null
    MoverCore.Kind.MODULE -> s.modules.firstOrNull { it.id == i.key }?.let { m ->
        listOfNotNull(m.version.ifBlank { null }, if (m.on) null else tr(R.string.auto_mover_off)).joinToString(" · ").ifEmpty { null }
    }
    else -> null
}

private fun romOf(p: MoverCore.Phone) = tr(R.string.auto_mover_rom, p.rom.ifEmpty { p.build }, p.model, android(p.sdk))

/** The version people know; Android itself only keeps the number of its interface. */
private fun android(sdk: Int) = when {
    sdk >= 33 -> "${sdk - 20}"
    sdk == 32 || sdk == 31 -> "12"
    sdk >= 29 -> "${sdk - 19}"
    sdk == 28 -> "9"
    else -> "8"
}

/** Tweaks tab: the whole root setup in one file, for a move to another ROM. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RomMoverCard() {
    val context = LocalContext.current
    val theme = currentTheme()
    var rooted by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { rooted = ForeignRoot.isRooted() }
    val state = RomMover.state
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { if (it != null) RomMover.save(context, it) }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) RomMover.open(context, it) }

    InfoCard(tr(R.string.auto_mover_title)) {
        Text(tr(R.string.auto_mover_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(6.dp))
        Text(tr(R.string.auto_mover_what), color = theme.mutedText, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(8.dp))
        when (rooted) {
            null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            false -> Text(tr(R.string.auto_root_tool_needs_root), color = theme.mutedText, fontSize = 13.sp)
            else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { saver.launch(RomMover.fileName()) }, enabled = !RomMover.busy,
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                ) { Text(tr(R.string.auto_mover_save), fontWeight = FontWeight.Bold, color = theme.buttonText) }
                TextButton(onClick = { opener.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }, enabled = !RomMover.busy) {
                    Text(tr(R.string.auto_mover_open), fontWeight = FontWeight.Bold, color = theme.accent)
                }
            }
        }
        when (state) {
            RomMover.State.Saving -> Working(R.string.auto_mover_saving)
            RomMover.State.Opening -> Working(R.string.auto_mover_opening)
            RomMover.State.Restoring -> Working(R.string.auto_mover_restoring)
            is RomMover.State.Failed -> Text(tr(state.why), color = RED, fontSize = 13.sp)
            is RomMover.State.Saved -> {
                Spacer(modifier = Modifier.height(6.dp))
                Text(tr(R.string.auto_mover_saved), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Counts(state.setup.count)
                if (state.leftOut.isNotEmpty()) Text(tr(R.string.auto_mover_left_out, state.leftOut.joinToString()), color = RED, fontSize = 13.sp)
                Text(tr(R.string.auto_mover_copy), color = AMBER, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            }
            is RomMover.State.Restored -> {
                Spacer(modifier = Modifier.height(6.dp))
                Text(tr(if (state.done.isEmpty()) R.string.auto_mover_none_done else R.string.auto_mover_done), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Counts(state.done)
                if (state.failed.isNotEmpty()) Text(tr(R.string.auto_mover_failed, state.failed.joinToString { titleOf(it) }), color = RED, fontSize = 13.sp)
                if (state.restart) Text(tr(R.string.auto_mover_restart), color = AMBER, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                if (state.needsService) Text(tr(R.string.auto_mover_service), color = AMBER, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            }
            else -> {}
        }
    }
    if (state is RomMover.State.Opened) MoverDialog(state)
}

@Composable
private fun Working(text: Int) {
    val theme = currentTheme()
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = theme.accent)
    Text(tr(text), color = theme.mutedText, fontSize = 12.sp)
}

@Composable
private fun Counts(count: Map<MoverCore.Kind, Int>) {
    for ((k, n) in count) if (n > 0) Text(tr(R.string.auto_mover_count, kindName(k), n), color = currentTheme().bodyText, fontSize = 13.sp)
}

@Composable
private fun MoverDialog(o: RomMover.State.Opened) {
    val context = LocalContext.current
    val theme = currentTheme()
    var ticked by remember(o) { mutableStateOf(o.items.filter { it.tick }.toSet()) }
    var confirm by remember { mutableStateOf(false) }
    val groups = remember(o) { o.items.groupBy { it.kind } }
    val box = CheckboxDefaults.colors(checkedColor = theme.accent, uncheckedColor = Color.Gray, checkmarkColor = theme.buttonText)

    // A tap next to the window doesn't close it: the ticks would be lost.
    Dialog(onDismissRequest = RomMover::close, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Box(modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.88f).clip(RoundedCornerShape(18.dp)).background(Color(0xFF14141A)).padding(16.dp)) {
            Column(modifier = Modifier.fillMaxSize()) {
                Text(tr(R.string.auto_mover_title), color = theme.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(tr(R.string.auto_mover_from, romOf(o.setup.phone), DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(o.setup.madeMs))), color = Color.White, fontSize = 13.sp)
                Text(tr(R.string.auto_mover_to, romOf(o.here.phone)), color = Color.White, fontSize = 13.sp)
                Text(tr(R.string.auto_mover_hint), color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)) {
                    for ((kind, list) in groups) {
                        // The box of a group ticks what is safe; the rest is ticked one by one.
                        val safe = list.filter { it.tick }
                        val on = list.count { it in ticked }
                        item(key = kind.name) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(tr(R.string.auto_mover_count, kindName(kind), list.size), color = theme.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    if (kind == MoverCore.Kind.MODULE) Text(tr(R.string.auto_mover_module_note), color = Color.Gray, fontSize = 11.sp)
                                }
                                TriStateCheckbox(
                                    state = when (on) { 0 -> ToggleableState.Off; list.size -> ToggleableState.On; else -> ToggleableState.Indeterminate },
                                    enabled = safe.isNotEmpty() || on > 0, colors = box,
                                    onClick = { ticked = if (on == 0) ticked + safe else ticked - list.toSet() },
                                )
                            }
                        }
                        items(list, key = { "${kind.name}/${it.key}" }) { i ->
                            fun flip() { ticked = if (i in ticked) ticked - i else ticked + i }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(enabled = i.can) { flip() }.padding(start = 10.dp)) {
                                Column(modifier = Modifier.weight(1f).padding(vertical = 6.dp)) {
                                    Text(titleOf(i), color = if (i.can) Color.White else Color.Gray, fontSize = 14.sp)
                                    detailOf(i, o.setup)?.let { Text(it, color = Color.Gray, fontSize = 11.sp) }
                                    i.why?.let { Text(whyText(it), color = if (i.can) AMBER else Color.Gray, fontSize = 12.sp) }
                                }
                                Checkbox(checked = i in ticked, enabled = i.can, onCheckedChange = { flip() }, colors = box)
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    TextButton(onClick = RomMover::close) { Text(tr(R.string.cancel), color = Color(0xFFD4D4D8)) }
                    Button(
                        onClick = { confirm = true }, enabled = ticked.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                    ) { Text(tr(R.string.auto_mover_restore, ticked.size), fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
    if (confirm) ConfirmActionDialog(
        title = tr(R.string.auto_mover_confirm_title),
        message = tr(R.string.auto_mover_confirm) +
            (if (ticked.any { it.kind == MoverCore.Kind.MODULE }) "\n\n" + tr(R.string.auto_mover_confirm_modules) else ""),
        onConfirm = { confirm = false; RomMover.restore(context, o, ticked) },
        onDismiss = { confirm = false },
    )
}
