package com.sovereign.app

import android.content.pm.ApplicationInfo
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ACCENT = androidx.compose.ui.graphics.Color(0xFFF97316)
private val PANEL = androidx.compose.ui.graphics.Color(0xFF14141A)
private val ROW = androidx.compose.ui.graphics.Color(0xFF1C1C24)
private val GREEN = androidx.compose.ui.graphics.Color(0xFF34D399)
private val RED = androidx.compose.ui.graphics.Color(0xFFF87171)

/** One app in the Root Profiles picker. */
private data class RpApp(val pkg: String, val label: String, val uid: Int, val system: Boolean)

/** A one-line, localized summary of what a profile does. */
private fun summaryOf(t: RootProfilesCore.Template): String {
    val parts = ArrayList<String>()
    parts.add(
        when (t.grant) {
            RootProfilesCore.Grant.ALLOW ->
                if (t.expiryHours <= 0) tr(R.string.auto_rp_sum_allow_forever)
                else tr(R.string.auto_rp_sum_allow_hours, t.expiryHours)
            RootProfilesCore.Grant.DENY -> tr(R.string.auto_rp_sum_deny)
            RootProfilesCore.Grant.ASK -> tr(R.string.auto_rp_sum_ask)
        }
    )
    if (t.hideModules) parts.add(tr(R.string.auto_rp_sum_hidden))
    if (t.notify) parts.add(tr(R.string.auto_rp_sum_notify))
    return parts.joinToString(" · ")
}

private val switchColors
    @Composable get() = SwitchDefaults.colors(
        checkedThumbColor = androidx.compose.ui.graphics.Color.White,
        checkedTrackColor = ACCENT,
        uncheckedThumbColor = androidx.compose.ui.graphics.Color.Gray,
        uncheckedTrackColor = androidx.compose.ui.graphics.Color(0xFF2A2A2A),
    )

/**
 * Root Profiles dialog: manage profiles (built-in + your own), apply one to a
 * batch of apps, and inspect which apps hold root right now. Magisk engine only;
 * the caller gates it to [GrantSource.Backend.MAGISK].
 */
@Composable
fun RootProfilesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var templates by remember { mutableStateOf(RootProfiles.allTemplates(context)) }
    var assignments by remember { mutableStateOf(RootProfiles.assignments(context)) }
    var apps by remember { mutableStateOf<List<RpApp>?>(null) }
    var query by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }
    var selectedTemplate by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RootProfilesCore.Template?>(null) }
    var creating by remember { mutableStateOf(false) }
    var sessions by remember { mutableStateOf<List<CapabilityCore.Session>?>(null) }
    var sessionsBusy by remember { mutableStateOf(false) }

    fun reloadTemplates() {
        templates = RootProfiles.allTemplates(context)
        assignments = RootProfiles.assignments(context)
    }

    LaunchedEffect(Unit) {
        val list = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            InstalledApps.apps(context)?.asSequence()
                ?.filter { it.packageName != context.packageName }
                ?.map {
                    RpApp(
                        it.packageName,
                        pm.getApplicationLabel(it).toString(),
                        it.uid,
                        (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                    )
                }
                ?.distinctBy { it.pkg }
                ?.sortedBy { it.label.lowercase() }
                ?.toList() ?: emptyList()
        }
        apps = list
    }

    val appliedMsg = stringResource(R.string.auto_rp_applied)
    val failMsg = stringResource(R.string.auto_rp_apply_failed)
    val pickFirst = stringResource(R.string.auto_rp_pick_first)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.9f)
                .clip(RoundedCornerShape(18.dp))
                .background(PANEL)
                .padding(16.dp)
        ) {
            val all = apps
            val filtered = all?.filter {
                (showSystem || !it.system || it.pkg in picked) &&
                    (query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true))
            } ?: emptyList()

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.auto_rp_title),
                            color = ACCENT, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.done), color = ACCENT, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text(stringResource(R.string.auto_rp_hint), color = androidx.compose.ui.graphics.Color.Gray, fontSize = 12.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.auto_rp_profiles),
                            color = androidx.compose.ui.graphics.Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { creating = true }) {
                            Text(stringResource(R.string.auto_rp_new), color = ACCENT, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                items(templates, key = { it.id }) { t ->
                    val selected = selectedTemplate == t.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(ROW)
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { selectedTemplate = if (selected) null else t.id },
                            colors = RadioButtonDefaults.colors(selectedColor = ACCENT, unselectedColor = androidx.compose.ui.graphics.Color.Gray)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(t.name, color = androidx.compose.ui.graphics.Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text(summaryOf(t), color = androidx.compose.ui.graphics.Color.Gray, fontSize = 12.sp)
                        }
                        if (t.builtIn) {
                            Text(stringResource(R.string.auto_rp_builtin), color = androidx.compose.ui.graphics.Color.Gray, fontSize = 11.sp)
                        } else {
                            TextButton(onClick = { editing = t }) {
                                Text(stringResource(R.string.auto_rp_edit), color = ACCENT, fontSize = 13.sp)
                            }
                            TextButton(onClick = {
                                RootProfiles.deleteTemplate(context, t.id)
                                if (selectedTemplate == t.id) selectedTemplate = null
                                reloadTemplates()
                            }) {
                                Text(stringResource(R.string.auto_rp_delete), color = RED, fontSize = 13.sp)
                            }
                        }
                    }
                }

                item {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.auto_rp_apps),
                            color = androidx.compose.ui.graphics.Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(stringResource(R.string.auto_rp_show_system), color = androidx.compose.ui.graphics.Color.Gray, fontSize = 12.sp)
                        Switch(checked = showSystem, onCheckedChange = { showSystem = it }, colors = switchColors)
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text(stringResource(R.string.auto_rp_search), color = androidx.compose.ui.graphics.Color.Gray) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = androidx.compose.ui.graphics.Color.White,
                            unfocusedTextColor = androidx.compose.ui.graphics.Color.White,
                            focusedBorderColor = ACCENT,
                            unfocusedBorderColor = androidx.compose.ui.graphics.Color.Gray,
                            cursorColor = ACCENT,
                        )
                    )
                    Spacer(Modifier.height(4.dp))
                }

                if (all == null) {
                    item { Text(stringResource(R.string.auto_rp_loading), color = androidx.compose.ui.graphics.Color.Gray, fontSize = 14.sp) }
                } else {
                    items(filtered, key = { it.pkg }) { app ->
                        val checked = app.pkg in picked
                        val assignedId = assignments[app.pkg]
                        val assignedName = templates.firstOrNull { it.id == assignedId }?.name
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, color = androidx.compose.ui.graphics.Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    assignedName ?: app.pkg,
                                    color = if (assignedName != null) ACCENT else androidx.compose.ui.graphics.Color.Gray,
                                    fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            Checkbox(
                                checked = checked,
                                enabled = !busy,
                                onCheckedChange = { picked = if (it) picked + app.pkg else picked - app.pkg },
                                colors = CheckboxDefaults.colors(checkedColor = ACCENT, uncheckedColor = androidx.compose.ui.graphics.Color.Gray, checkmarkColor = androidx.compose.ui.graphics.Color.White)
                            )
                        }
                    }
                }

                item {
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            val tid = selectedTemplate
                            val tpl = templates.firstOrNull { it.id == tid }
                            if (tpl == null || picked.isEmpty()) {
                                Toast.makeText(context, pickFirst, Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            val targets = (all ?: emptyList()).filter { it.pkg in picked }.map { it.pkg to it.uid }
                            busy = true
                            scope.launch {
                                val n = RootProfiles.applyToApps(context, tpl, targets)
                                busy = false
                                picked = emptySet()
                                assignments = RootProfiles.assignments(context)
                                Toast.makeText(
                                    context,
                                    if (n > 0 || targets.isEmpty()) appliedMsg.format(n) else failMsg,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        enabled = !busy && selectedTemplate != null && picked.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = ACCENT)
                    ) {
                        Text(stringResource(R.string.auto_rp_apply, picked.size), fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color.White)
                    }
                    Spacer(Modifier.height(16.dp))

                    // Inspector
                    Text(stringResource(R.string.auto_rp_sessions_title), color = androidx.compose.ui.graphics.Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.auto_rp_sessions_desc), color = androidx.compose.ui.graphics.Color.Gray, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            sessionsBusy = true
                            scope.launch {
                                sessions = RootProfiles.liveRootSessions()
                                sessionsBusy = false
                            }
                        },
                        enabled = !sessionsBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = ACCENT)
                    ) {
                        Text(stringResource(R.string.auto_rp_sessions_check), fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color.White)
                    }
                    Spacer(Modifier.height(8.dp))
                }

                val ss = sessions
                if (ss != null) {
                    if (ss.isEmpty()) {
                        item { Text(stringResource(R.string.auto_rp_sessions_none), color = androidx.compose.ui.graphics.Color.Gray, fontSize = 13.sp) }
                    } else {
                        items(ss, key = { it.pid }) { s ->
                            val label = s.ownerUid?.let { uid ->
                                try {
                                    val pkgs = context.packageManager.getPackagesForUid(uid)
                                    pkgs?.firstOrNull()?.let { p ->
                                        context.packageManager.getApplicationLabel(
                                            context.packageManager.getApplicationInfo(p, 0)
                                        ).toString()
                                    }
                                } catch (e: Exception) { null }
                            } ?: stringResource(R.string.auto_rp_owner_unknown)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(ROW)
                                    .padding(10.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Text(label, color = androidx.compose.ui.graphics.Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Text(stringResource(R.string.auto_rp_pid, s.pid), color = androidx.compose.ui.graphics.Color.Gray, fontSize = 11.sp)
                                }
                                Text(
                                    if (s.fullRoot) stringResource(R.string.auto_rp_full_root)
                                    else stringResource(R.string.auto_rp_caps, s.caps.joinToString(", ").ifEmpty { "—" }),
                                    color = if (s.fullRoot) RED else GREEN, fontSize = 12.sp
                                )
                                Text(stringResource(R.string.auto_rp_context, s.context), color = androidx.compose.ui.graphics.Color.Gray, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    if (creating) {
        RootProfileEditorDialog(
            existing = null,
            onDismiss = { creating = false },
            onSaved = { creating = false; reloadTemplates() }
        )
    }
    editing?.let { t ->
        RootProfileEditorDialog(
            existing = t,
            onDismiss = { editing = null },
            onSaved = { editing = null; reloadTemplates() }
        )
    }
}

/**
 * Create or edit a user profile. Only the settings the Magisk engine can enforce
 * are offered. Expiry shows only when Root is Allow.
 */
@Composable
private fun RootProfileEditorDialog(
    existing: RootProfilesCore.Template?,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var grant by remember { mutableStateOf(existing?.grant ?: RootProfilesCore.Grant.ALLOW) }
    var expiry by remember { mutableStateOf((existing?.expiryHours ?: 0).toString()) }
    var hide by remember { mutableStateOf(existing?.hideModules ?: false) }
    var notify by remember { mutableStateOf(existing?.notify ?: false) }
    val badName = stringResource(R.string.auto_rp_name_bad)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(18.dp))
                .background(PANEL)
                .padding(18.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(if (existing == null) R.string.auto_rp_ed_new else R.string.auto_rp_ed_edit),
                    color = ACCENT, fontSize = 19.sp, fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.auto_rp_ed_name), color = androidx.compose.ui.graphics.Color.Gray) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = androidx.compose.ui.graphics.Color.White,
                        unfocusedTextColor = androidx.compose.ui.graphics.Color.White,
                        focusedBorderColor = ACCENT,
                        unfocusedBorderColor = androidx.compose.ui.graphics.Color.Gray,
                        cursorColor = ACCENT,
                    )
                )
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.auto_rp_ed_root), color = androidx.compose.ui.graphics.Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                val grantLabels = listOf(
                    RootProfilesCore.Grant.ALLOW to stringResource(R.string.auto_rp_grant_allow),
                    RootProfilesCore.Grant.DENY to stringResource(R.string.auto_rp_grant_deny),
                    RootProfilesCore.Grant.ASK to stringResource(R.string.auto_rp_grant_ask),
                )
                grantLabels.forEach { (g, lbl) ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        RadioButton(
                            selected = grant == g,
                            onClick = { grant = g },
                            colors = RadioButtonDefaults.colors(selectedColor = ACCENT, unselectedColor = androidx.compose.ui.graphics.Color.Gray)
                        )
                        Text(lbl, color = androidx.compose.ui.graphics.Color.White, fontSize = 14.sp)
                    }
                }
                if (grant == RootProfilesCore.Grant.ALLOW) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = expiry,
                        onValueChange = { v -> expiry = v.filter { it.isDigit() }.take(5) },
                        label = { Text(stringResource(R.string.auto_rp_ed_expiry), color = androidx.compose.ui.graphics.Color.Gray) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = androidx.compose.ui.graphics.Color.White,
                            unfocusedTextColor = androidx.compose.ui.graphics.Color.White,
                            focusedBorderColor = ACCENT,
                            unfocusedBorderColor = androidx.compose.ui.graphics.Color.Gray,
                            cursorColor = ACCENT,
                        )
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.auto_rp_ed_hide), color = androidx.compose.ui.graphics.Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(checked = hide, onCheckedChange = { hide = it }, colors = switchColors)
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.auto_rp_ed_notify), color = androidx.compose.ui.graphics.Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(checked = notify, onCheckedChange = { notify = it }, colors = switchColors)
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.auto_rp_cancel), color = androidx.compose.ui.graphics.Color.Gray)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (!RootProfilesCore.validName(name)) {
                                Toast.makeText(context, badName, Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            RootProfiles.saveTemplate(
                                context, existing?.id, name, grant,
                                expiry.toIntOrNull() ?: 0, hide, notify
                            )
                            onSaved()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ACCENT)
                    ) {
                        Text(stringResource(R.string.auto_rp_save), fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color.White)
                    }
                }
            }
        }
    }
}
