package com.sovereign.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Files tool, screen half (2026-12-25). Replaces the old inline Root File
 * Manager card in Tools with a full-screen browser. Backend + guard rules:
 * FilesBackend.kt.
 *
 * House rules kept from the old card: deletes always ask first; anything
 * outside your storage asks again with a plain warning; kernel paths and
 * top-level system folders are never changed (FilesCore.zoneFor).
 */

private val FILES_RED = Color(0xFFF87171)

@Composable
fun FilesToolCard() {
    val theme = currentTheme()
    var open by remember { mutableStateOf(false) }
    InfoCard(tr(R.string.files_title)) {
        Text(tr(R.string.files_card_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { open = true },
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
        ) { Text(tr(R.string.files_open), fontWeight = FontWeight.Bold, color = theme.buttonText) }
    }
    if (open) FilesDialog(onDismiss = { open = false })
}

/** A pending "are you sure?" with what to run on yes. */
private class Pending(val title: String, val message: String, val confirm: String, val action: () -> Unit)

private fun fileIcon(e: FilesCore.Entry): String {
    if (e.kind == FilesCore.Kind.DIR) return "📁"
    if (e.kind == FilesCore.Kind.LINK_DIR) return "🔗"
    if (e.kind == FilesCore.Kind.OTHER) return "⚙️"
    if (FilesCore.archiveKind(e.name) != null) return if (e.name.lowercase().endsWith(".apk")) "📦" else "🗜️"
    return when (mimeOf(e.name)?.substringBefore('/')) {
        "image" -> "🖼️"
        "video" -> "🎬"
        "audio" -> "🎵"
        else -> "📄"
    }
}

private fun mimeOf(name: String): String? {
    val ext = name.substringAfterLast('.', "").lowercase()
    if (ext.isEmpty()) return null
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
}

/** Files other apps should open (media, documents, APKs); everything else opens as text here. */
private fun prefersOtherApp(name: String): Boolean {
    val m = mimeOf(name) ?: return false
    return m.startsWith("image/") || m.startsWith("video/") || m.startsWith("audio/") ||
        m == "application/pdf" || m == "application/vnd.android.package-archive"
}

private fun fmtDate(sec: Long): String =
    if (sec <= 0) "—" else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(sec * 1000))

private fun filesCopyText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun openWith(context: Context, path: String) {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(path))
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeOf(path) ?: "*/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, FilesCore.baseName(path)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, tr(R.string.files_no_app), Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        Toast.makeText(context, tr(R.string.files_op_failed, e.message ?: ""), Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun FilesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val theme = currentTheme()
    val scope = rememberCoroutineScope()

    var lane by remember { mutableStateOf<FilesBackend.Lane?>(null) }
    var placeRoot by remember { mutableStateOf("/sdcard") }
    var path by remember { mutableStateOf("/sdcard") }
    var entries by remember { mutableStateOf<List<FilesCore.Entry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(FilesCore.Sort.NAME) }
    var filter by remember { mutableStateOf("") }
    var clip by remember { mutableStateOf<Pair<String, Boolean>?>(null) } // src path, isMove
    var menuFor by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Pending?>(null) }
    var renameFor by remember { mutableStateOf<String?>(null) }
    var newFolderOpen by remember { mutableStateOf(false) }
    var textFor by remember { mutableStateOf<Pair<String, Long>?>(null) }
    var archiveFor by remember { mutableStateOf<Pair<String, FilesCore.ArchiveKind>?>(null) }
    var detailsFor by remember { mutableStateOf<FilesCore.Entry?>(null) }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) { lane = FilesBackend.detect(context) }

    LaunchedEffect(path, reload, lane) {
        val l = lane ?: return@LaunchedEffect
        if (l == FilesBackend.Lane.NONE) return@LaunchedEffect
        loading = true
        val (list, why) = FilesBackend.list(path)
        entries = list
        error = why
        loading = false
    }

    fun go(p: String) { menuFor = null; filter = ""; path = p }
    fun refresh() { reload++ }
    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    /** Run [op] after the zone check: BLOCKED refuses, SYSTEM warns first. */
    fun guarded(target: String, itself: Boolean, then: () -> Unit) {
        when (FilesCore.zoneFor(target, itself)) {
            FilesCore.Zone.BLOCKED -> toast(tr(R.string.files_blocked, target))
            FilesCore.Zone.SYSTEM -> pending = Pending(
                tr(R.string.files_system_title), tr(R.string.files_system_body, target), tr(R.string.cg_continue), then
            )
            FilesCore.Zone.USER -> then()
        }
    }

    fun runOp(block: suspend () -> FilesResult, onOk: (FilesResult) -> Unit = {}) {
        busy = true
        scope.launch {
            val r = block()
            busy = false
            if (r.ok) onOk(r) else toast(tr(R.string.files_op_failed, r.message))
            refresh()
        }
    }

    fun askDelete(full: String) {
        guarded(full, itself = true) {
            pending = Pending(
                tr(R.string.files_delete_title, FilesCore.baseName(full)), tr(R.string.files_delete_body), tr(R.string.files_act_delete)
            ) { runOp({ FilesBackend.delete(full) }) }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler {
            when {
                menuFor != null -> menuFor = null
                path != placeRoot && path != "/" -> go(FilesCore.parent(path))
                else -> onDismiss()
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth(0.97f)
                .fillMaxHeight(0.95f)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF14141A))
                .padding(12.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header: title, access chip, close
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(tr(R.string.files_title), color = theme.accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.width(8.dp))
                    val laneText = when (lane) {
                        FilesBackend.Lane.ROOT -> tr(R.string.files_mode_root)
                        FilesBackend.Lane.SHIZUKU -> tr(R.string.files_mode_shizuku)
                        FilesBackend.Lane.FOXLINK -> tr(R.string.files_mode_foxlink)
                        FilesBackend.Lane.APP -> tr(R.string.files_mode_app)
                        FilesBackend.Lane.NONE -> tr(R.string.files_mode_none)
                        null -> "…"
                    }
                    Text(
                        laneText, color = theme.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        modifier = Modifier
                            .border(1.dp, theme.accent, RoundedCornerShape(10.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text(tr(R.string.done), color = theme.accent, fontWeight = FontWeight.Bold) }
                }

                if (lane == FilesBackend.Lane.NONE) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(tr(R.string.files_need_access), color = Color.White, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= 30) {
                                try {
                                    context.startActivity(
                                        Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:${context.packageName}"))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } catch (e: Exception) {
                                    try { context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e2: Exception) { }
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                    ) { Text(tr(R.string.files_grant_storage), color = theme.buttonText, fontWeight = FontWeight.Bold) }
                    TextButton(onClick = { scope.launch { lane = FilesBackend.detect(context) } }) {
                        Text(tr(R.string.files_check_again), color = theme.accent)
                    }
                    return@Column
                }

                // Places
                val shell = lane == FilesBackend.Lane.ROOT || lane == FilesBackend.Lane.SHIZUKU || lane == FilesBackend.Lane.FOXLINK
                val places = buildList {
                    add(tr(R.string.files_place_storage) to "/sdcard")
                    add(tr(R.string.files_place_downloads) to "/sdcard/Download")
                    add(tr(R.string.files_place_backups) to "/sdcard/Sovereign")
                    if (shell) add(tr(R.string.files_place_android_data) to "/sdcard/Android/data")
                    if (shell) add(tr(R.string.files_place_root) to "/")
                    if (lane == FilesBackend.Lane.ROOT) add("/data/adb" to "/data/adb")
                }
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((label, p) in places) {
                        val on = path == p || (p != "/" && path.startsWith("$p/"))
                        Text(
                            label, fontSize = 12.sp, maxLines = 1,
                            color = if (on) theme.buttonText else theme.bodyText,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (on) theme.accent else Color(0xFF24242C))
                                .clickable { placeRoot = p; go(p) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))

                // Breadcrumb
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val segs = path.split('/').filter { it.isNotEmpty() }
                    Text("/", color = theme.accent, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                        modifier = Modifier.clickable { if (shell) go("/") }.padding(4.dp))
                    var acc = ""
                    segs.forEachIndexed { i, s ->
                        acc += "/$s"
                        val target = acc
                        Text(s, color = if (i == segs.lastIndex) Color.White else theme.accent, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                            fontWeight = if (i == segs.lastIndex) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.clickable { go(target) }.padding(vertical = 4.dp, horizontal = 2.dp))
                        if (i != segs.lastIndex) Text("/", color = theme.mutedText, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    }
                }

                // Toolbar
                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TextButton(onClick = { if (path != "/") go(FilesCore.parent(path)) }) { Text("↑ " + tr(R.string.files_up), color = theme.accent, fontSize = 13.sp) }
                    TextButton(onClick = { refresh() }) { Text("⟳ " + tr(R.string.files_refresh), color = theme.accent, fontSize = 13.sp) }
                    TextButton(onClick = {
                        sort = when (sort) { FilesCore.Sort.NAME -> FilesCore.Sort.SIZE; FilesCore.Sort.SIZE -> FilesCore.Sort.DATE; FilesCore.Sort.DATE -> FilesCore.Sort.NAME }
                    }) {
                        val s = when (sort) { FilesCore.Sort.NAME -> tr(R.string.files_sort_name); FilesCore.Sort.SIZE -> tr(R.string.files_sort_size); FilesCore.Sort.DATE -> tr(R.string.files_sort_date) }
                        Text("⇅ $s", color = theme.accent, fontSize = 13.sp)
                    }
                    TextButton(onClick = { showHidden = !showHidden }) {
                        Text(if (showHidden) tr(R.string.files_hidden_hide) else tr(R.string.files_hidden_show), color = theme.accent, fontSize = 13.sp)
                    }
                    TextButton(onClick = { guarded(path, itself = false) { newFolderOpen = true } }) {
                        Text("+ " + tr(R.string.files_new_folder), color = theme.accent, fontSize = 13.sp)
                    }
                }
                OutlinedTextField(
                    value = filter, onValueChange = { filter = it }, singleLine = true,
                    placeholder = { Text(tr(R.string.files_filter), color = theme.mutedText, fontSize = 13.sp) },
                    modifier = Modifier.fillMaxWidth()
                )
                if (loading || busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), color = theme.accent)

                // Listing
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    val list = entries
                    when {
                        error != null -> Text(tr(R.string.files_cant_open, error ?: ""), color = FILES_RED, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
                        list == null -> {}
                        else -> {
                            val shown = FilesCore.sorted(
                                list.filter { (showHidden || !it.name.startsWith(".")) && (filter.isBlank() || it.name.contains(filter.trim(), ignoreCase = true)) },
                                sort
                            )
                            if (shown.isEmpty()) {
                                Text(
                                    if (filter.isNotBlank()) tr(R.string.files_search_none, filter.trim()) else tr(R.string.files_empty),
                                    color = theme.mutedText, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp)
                                )
                            } else LazyColumn(modifier = Modifier.fillMaxSize()) {
                                item {
                                    Text(if (shown.size == 1) tr(R.string.files_item_one) else tr(R.string.files_items, shown.size), color = theme.mutedText, fontSize = 11.sp, modifier = Modifier.padding(vertical = 4.dp))
                                }
                                items(shown, key = { it.name }) { e ->
                                    val full = FilesCore.join(path, e.name)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                val ak = FilesCore.archiveKind(e.name)
                                                when {
                                                    e.isDir -> go(full)
                                                    e.kind == FilesCore.Kind.OTHER -> detailsFor = e
                                                    prefersOtherApp(e.name) && FilesCore.storageRoot(full) != null && FilesBackend.hasAllFilesAccess(context) -> openWith(context, full)
                                                    ak != null -> archiveFor = full to ak
                                                    else -> textFor = full to e.size
                                                }
                                            }
                                            .padding(vertical = 6.dp)
                                    ) {
                                        Text(fileIcon(e), fontSize = 20.sp, modifier = Modifier.width(34.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(e.name, color = if (e.isDir) Color.White else theme.bodyText, fontSize = 14.sp,
                                                fontWeight = if (e.isDir) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            val sub = when {
                                                e.kind == FilesCore.Kind.LINK_DIR -> tr(R.string.files_link) + " · " + tr(R.string.files_folder)
                                                e.isDir -> tr(R.string.files_folder) + " · " + fmtDate(e.mtimeSec)
                                                e.kind == FilesCore.Kind.LINK_FILE -> tr(R.string.files_link)
                                                else -> fmtBytes(e.size) + " · " + fmtDate(e.mtimeSec)
                                            }
                                            Text(sub, color = theme.mutedText, fontSize = 11.sp, maxLines = 1)
                                        }
                                        Box {
                                            TextButton(onClick = { menuFor = full }) { Text("⋮", color = theme.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                                            DropdownMenu(expanded = menuFor == full, onDismissRequest = { menuFor = null }) {
                                                @Composable
                                                fun menuItem(label: String, color: Color = Color.Unspecified, act: () -> Unit) =
                                                    DropdownMenuItem(text = { Text(label, color = color) }, onClick = { menuFor = null; act() })
                                                val ak = FilesCore.archiveKind(e.name)
                                                if (!e.isDir && ak != null) {
                                                    menuItem(tr(R.string.files_act_view_archive)) { archiveFor = full to ak }
                                                }
                                                if (!e.isDir && e.kind != FilesCore.Kind.OTHER) {
                                                    menuItem(tr(R.string.files_act_open_text)) { textFor = full to e.size }
                                                }
                                                if (!e.isDir && FilesCore.storageRoot(full) != null && FilesBackend.hasAllFilesAccess(context)) {
                                                    menuItem(tr(R.string.files_act_open_with)) { openWith(context, full) }
                                                }
                                                menuItem(tr(R.string.files_act_copy)) {
                                                    clip = full to false
                                                }
                                                menuItem(tr(R.string.files_act_move)) {
                                                    guarded(full, itself = true) { clip = full to true }
                                                }
                                                menuItem(tr(R.string.files_act_rename)) {
                                                    guarded(full, itself = true) { renameFor = full }
                                                }
                                                menuItem(tr(R.string.files_act_details)) { detailsFor = e }
                                                menuItem(tr(R.string.files_act_copy_path)) {
                                                    filesCopyText(context, "path", full)
                                                    toast(tr(R.string.files_copied_path))
                                                }
                                                menuItem(tr(R.string.files_act_delete), FILES_RED) { askDelete(full) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Paste bar
                clip?.let { (src, isMove) ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF24242C))
                            .padding(10.dp)
                    ) {
                        Text(
                            tr(if (isMove) R.string.files_paste_bar_move else R.string.files_paste_bar_copy, FilesCore.baseName(src)),
                            color = Color.White, fontSize = 12.sp
                        )
                        FlowRow {
                            TextButton(onClick = {
                                val dest = path
                                guarded(dest, itself = false) {
                                    runOp({ FilesBackend.paste(src, dest, isMove) }) { clip = null }
                                }
                            }) { Text(tr(R.string.files_paste), color = theme.accent, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { clip = null }) { Text(tr(R.string.cancel), color = theme.mutedText) }
                        }
                    }
                }
            }
        }
    }

    // ---- dialogs over the browser --------------------------------------

    pending?.let { p ->
        ConfirmActionDialog(
            title = p.title, message = p.message, confirmText = p.confirm,
            onConfirm = { pending = null; p.action() },
            onDismiss = { pending = null },
        )
    }

    renameFor?.let { target ->
        NameDialog(
            title = tr(R.string.files_act_rename), initial = FilesCore.baseName(target),
            onDismiss = { renameFor = null },
            onOk = { name ->
                renameFor = null
                if (name != FilesCore.baseName(target)) runOp({ FilesBackend.rename(target, name) })
            }
        )
    }

    if (newFolderOpen) {
        NameDialog(
            title = tr(R.string.files_new_folder), initial = "",
            onDismiss = { newFolderOpen = false },
            onOk = { name ->
                newFolderOpen = false
                val dir = path
                runOp({ FilesBackend.mkdir(dir, name) })
            }
        )
    }

    textFor?.let { (p, size) -> FilesTextDialog(p, size, onDismiss = { textFor = null }) }

    archiveFor?.let { (p, k) ->
        FilesArchiveDialog(
            path = p, kind = k, onDismiss = { archiveFor = null },
            onExtract = { items ->
                archiveFor = null
                guarded(FilesCore.parent(p), itself = false) {
                    runOp({ FilesBackend.extract(p, k, items) }) { r -> toast(tr(R.string.files_extracted, r.message)) }
                }
            }
        )
    }

    detailsFor?.let { e -> FilesDetailsDialog(FilesCore.join(path, e.name), e, onDismiss = { detailsFor = null }) }
}

@Composable
private fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    val theme = currentTheme()
    var text by remember { mutableStateOf(initial) }
    val valid = FilesCore.validName(text.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = theme.cardFill,
        title = { Text(title, color = theme.bodyText, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (text.isNotEmpty() && !valid) Text(tr(R.string.files_bad_name), color = FILES_RED, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = { if (valid) onOk(text.trim()) }, enabled = valid) {
                Text(tr(R.string.files_ok), color = if (valid) theme.accent else theme.mutedText, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.cancel), color = theme.mutedText) } },
    )
}

@Composable
private fun FilesTextDialog(path: String, size: Long, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val theme = currentTheme()
    var result by remember { mutableStateOf<FilesBackend.Text?>(null) }
    LaunchedEffect(path) { result = FilesBackend.readText(path, size) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.97f)
                .fillMaxHeight(0.92f)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF101014))
                .padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(FilesCore.baseName(path), color = theme.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                val ok = result as? FilesBackend.Text.Ok
                if (ok != null) TextButton(onClick = {
                    filesCopyText(context, FilesCore.baseName(path), ok.text)
                    Toast.makeText(context, tr(R.string.files_text_copied), Toast.LENGTH_SHORT).show()
                }) { Text(tr(R.string.files_act_copy), color = theme.accent) }
                TextButton(onClick = onDismiss) { Text(tr(R.string.done), color = theme.accent, fontWeight = FontWeight.Bold) }
            }
            when (val r = result) {
                null -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
                is FilesBackend.Text.Binary -> Text(tr(R.string.files_text_binary), color = theme.mutedText, fontSize = 13.sp)
                is FilesBackend.Text.Failed -> Text(tr(R.string.files_op_failed, r.why), color = FILES_RED, fontSize = 13.sp)
                is FilesBackend.Text.Ok -> {
                    if (r.truncated) Text(tr(R.string.files_text_truncated, fmtBytes(FilesCore.TEXT_LIMIT.toLong())), color = theme.mutedText, fontSize = 11.sp)
                    val lines = remember(r) { r.text.lines() }
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(lines.size) { i ->
                            Row {
                                Text("${i + 1}", color = Color(0xFF55555F), fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(40.dp))
                                Text(lines[i], color = Color(0xFFE4E4EA), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilesArchiveDialog(path: String, kind: FilesCore.ArchiveKind, onDismiss: () -> Unit, onExtract: (List<FilesCore.ArchiveItem>) -> Unit) {
    val theme = currentTheme()
    var items by remember { mutableStateOf<List<FilesCore.ArchiveItem>?>(null) }
    var why by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(path) {
        val (l, w) = FilesBackend.archiveList(path, kind)
        items = l
        why = w
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.97f)
                .fillMaxHeight(0.92f)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF101014))
                .padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("🗜️ " + FilesCore.baseName(path), color = theme.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(tr(R.string.done), color = theme.accent, fontWeight = FontWeight.Bold) }
            }
            val list = items
            when {
                why != null -> Text(tr(R.string.files_archive_unreadable, why ?: ""), color = FILES_RED, fontSize = 13.sp)
                list == null -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
                else -> {
                    val unsafe = list.any { FilesCore.unsafeEntry(it.name) }
                    val total = list.mapNotNull { it.size }.sum()
                    Text(
                        tr(R.string.files_archive_entries, list.size) + if (total > 0) " · " + fmtBytes(total) else "",
                        color = theme.mutedText, fontSize = 12.sp
                    )
                    if (unsafe) Text(tr(R.string.files_archive_unsafe), color = FILES_RED, fontSize = 12.sp)
                    else Button(
                        onClick = { onExtract(list) },
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                        modifier = Modifier.padding(vertical = 6.dp)
                    ) { Text(tr(R.string.files_act_extract), color = theme.buttonText, fontWeight = FontWeight.Bold) }
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(list) { a ->
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (a.name.endsWith("/")) "📁" else "📄", fontSize = 14.sp, modifier = Modifier.width(26.dp))
                                Text(a.name, color = if (FilesCore.unsafeEntry(a.name)) FILES_RED else theme.bodyText, fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                                a.size?.takeIf { s -> !a.name.endsWith("/") && s >= 0 }?.let { s ->
                                    Text(fmtBytes(s), color = theme.mutedText, fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilesDetailsDialog(path: String, entry: FilesCore.Entry, onDismiss: () -> Unit) {
    val theme = currentTheme()
    val scope = rememberCoroutineScope()
    var d by remember { mutableStateOf<FilesBackend.Details?>(null) }
    var folderSize by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(path) { d = FilesBackend.details(path) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = theme.cardFill,
        title = { Text(entry.name, color = theme.bodyText, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                @Composable
                fun row(label: String, value: String) {
                    Text(label, color = theme.mutedText, fontSize = 11.sp)
                    Text(value, color = theme.bodyText, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    Spacer(modifier = Modifier.height(6.dp))
                }
                row(tr(R.string.files_details_path), path)
                val info = d
                if (info == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent) else {
                    if (!entry.isDir) row(tr(R.string.files_details_size), info.size?.let { fmtBytes(it) } ?: "—")
                    row(tr(R.string.files_details_modified), info.modifiedSec?.let { fmtDate(it) } ?: "—")
                    row(tr(R.string.files_details_perms), info.perms)
                    if (info.owner != "—") row(tr(R.string.files_details_owner), info.owner)
                    if (info.context != "—") row(tr(R.string.files_details_context), info.context)
                }
                if (entry.isDir) {
                    Text(tr(R.string.files_details_folder_size), color = theme.mutedText, fontSize = 11.sp)
                    if (folderSize != null) Text(folderSize!!, color = theme.bodyText, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    else TextButton(onClick = {
                        folderSize = "…"
                        scope.launch { folderSize = FilesBackend.folderSize(path)?.let { fmtBytes(it) } ?: "—" }
                    }) { Text(tr(R.string.files_details_measure), color = theme.accent) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.done), color = theme.accent, fontWeight = FontWeight.Bold) } },
    )
}
