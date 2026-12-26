package com.sovereign.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Quick settings tile editor. The tiles are mirrored in the secure setting sysui_qs_tiles,
 * but newer System UI (Android 14+) keeps its own list and puts the setting straight back
 * when something else writes it. So a save goes through System UI itself with
 * `cmd statusbar set-tiles`, and only falls back to the setting where that command doesn't
 * exist. Both need the system shell (root or Foxlink). Free of Android types for tests.
 */
object QsCore {
    private val STOCK = Regex("""[A-Za-z0-9_\-]{1,64}""")
    private val CUSTOM = Regex("""custom\([A-Za-z0-9_.]{1,200}/[A-Za-z0-9_.$]{1,200}\)""")

    fun isSafe(spec: String) = STOCK.matches(spec) || CUSTOM.matches(spec)

    fun parse(raw: String?): List<String> =
        raw?.takeUnless { it == "null" || it.startsWith("Error") }
            ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct().orEmpty()

    fun move(list: List<String>, i: Int, by: Int): List<String> {
        val j = i + by
        if (i !in list.indices || j !in list.indices) return list
        return list.toMutableList().apply { add(j, removeAt(i)) }
    }

    /** Tiles that could be added: the ROM's own and apps' tiles, minus those already in use. */
    fun addable(current: List<String>, stock: List<String>, custom: List<String>): List<String> =
        (stock + custom).distinct().filter { it !in current && isSafe(it) }

    /**
     * Never writes an empty panel or anything that isn't a plain tile id. Uses System UI's
     * own set-tiles where it exists, the setting where it doesn't.
     */
    fun writeCommand(tiles: List<String>): String? {
        if (tiles.isEmpty() || !tiles.all(::isSafe)) return null
        val list = "'${tiles.joinToString(",")}'"
        return "if cmd statusbar help 2>/dev/null | grep -q set-tiles; then cmd statusbar set-tiles $list; " +
            "else settings put secure sysui_qs_tiles $list; fi"
    }
}

object QsTiles {
    private const val PREFS = "sovereign_qs_tiles"
    private const val K_ORIGINAL = "original"
    private const val SYSUI = "com.android.systemui"

    suspend fun read(): List<String>? {
        val out = DisplayTweaks.sh("settings get secure sysui_qs_tiles")
        if (out.startsWith("Error")) return null
        return QsCore.parse(out).ifEmpty { null }
    }

    /** Saves [tiles]; the list from before Sovereign's first save is kept for "Back to how it was". */
    suspend fun write(c: Context, before: List<String>, tiles: List<String>): Boolean {
        val cmd = QsCore.writeCommand(tiles) ?: return false
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.contains(K_ORIGINAL)) p.edit().putString(K_ORIGINAL, before.joinToString(",")).apply()
        val out = DisplayTweaks.sh(cmd)
        if (out.startsWith("Error")) {
            android.util.Log.w("SovQs", "save failed: ${out.take(300)}")
            return false
        }
        // System UI applies the list a moment later; read it back to confirm.
        repeat(6) {
            kotlinx.coroutines.delay(300)
            if (read() == tiles) return true
        }
        android.util.Log.w("SovQs", "saved list didn't take")
        return false
    }

    fun original(c: Context): List<String>? =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_ORIGINAL, null)?.let { QsCore.parse(it) }?.ifEmpty { null }

    fun forgetOriginal(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()

    /** The ROM's built-in tiles, from System UI's own list (with the ROM's overlays when Android allows). */
    suspend fun stock(c: Context): List<String> {
        val pm = c.packageManager
        val res = try { pm.getResourcesForApplication(SYSUI) } catch (_: Exception) {
            val path = DisplayTweaks.sh("pm path $SYSUI").lineSequence().firstOrNull { it.startsWith("package:") }?.removePrefix("package:")?.trim()
            try {
                path?.let { p -> pm.getPackageArchiveInfo(p, 0)?.applicationInfo?.also { it.sourceDir = p; it.publicSourceDir = p } }
                    ?.let { pm.getResourcesForApplication(it) }
            } catch (_: Exception) { null }
        } ?: return emptyList()
        val id = res.getIdentifier("quick_settings_tiles_stock", "string", SYSUI)
        return if (id == 0) emptyList() else QsCore.parse(res.getString(id))
    }

    /** Apps' tiles as custom(pkg/class), with each tile's own name. */
    fun custom(c: Context): Map<String, String> {
        val pm = c.packageManager
        val found = try {
            pm.queryIntentServices(Intent("android.service.quicksettings.action.QS_TILE"), PackageManager.GET_META_DATA)
        } catch (_: Exception) { emptyList() }
        return found.mapNotNull { r ->
            val si = r.serviceInfo ?: return@mapNotNull null
            if (si.permission != "android.permission.BIND_QUICK_SETTINGS_TILE") return@mapNotNull null
            val spec = "custom(${si.packageName}/${si.name})"
            val tile = r.loadLabel(pm)?.toString()?.trim().orEmpty()
            val app = try { pm.getApplicationLabel(pm.getApplicationInfo(si.packageName, 0)).toString() } catch (_: Exception) { "" }
            val label = when {
                tile.isEmpty() -> app
                app.isEmpty() || tile == app -> tile
                else -> "$tile ($app)"
            }
            spec to label.ifEmpty { si.packageName }
        }.toMap()
    }
}

/**
 * Full-screen editor: your tiles in order (move up, down, remove) and the tiles you can add.
 * Nothing changes until Save.
 */
@Composable
fun QsTileEditorDialog(
    current: List<String>,
    addable: List<String>,
    labelOf: (String) -> String,
    canRestore: Boolean,
    onSave: (List<String>) -> Unit,
    onRestore: () -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = currentTheme()
    var tiles by remember { mutableStateOf(current) }
    var adding by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(modifier = Modifier.fillMaxSize().background(Color(0xFF14141B)).padding(16.dp)) {
            Text(tr(R.string.qs_editor_title), color = theme.accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(tr(R.string.qs_hint), color = theme.mutedText, fontSize = 12.sp)
            Spacer(modifier = Modifier.height(10.dp))
            if (!adding) {
                Text(tr(R.string.qs_in_use, tiles.size), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    itemsIndexed(tiles, key = { _, t -> t }) { i, t ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}", color = theme.mutedText, fontSize = 12.sp, modifier = Modifier.width(28.dp))
                            Text(labelOf(t), color = theme.bodyText, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            QsIcon("▲", tr(R.string.qs_move_up), i > 0) { tiles = QsCore.move(tiles, i, -1) }
                            QsIcon("▼", tr(R.string.qs_move_down), i < tiles.lastIndex) { tiles = QsCore.move(tiles, i, 1) }
                            QsIcon("✕", tr(R.string.qs_remove), tiles.size > 1) { tiles = tiles - t }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text(tr(R.string.qs_add), color = theme.bodyText) }
                if (canRestore) {
                    OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) { Text(tr(R.string.dt_restore), color = theme.bodyText) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(tr(R.string.cancel), color = theme.bodyText) }
                    Button(
                        onClick = { onSave(tiles) },
                        enabled = tiles.isNotEmpty() && tiles != current,
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = Color.White),
                        modifier = Modifier.weight(1f),
                    ) { Text(tr(R.string.qs_save), fontWeight = FontWeight.Bold) }
                }
            } else {
                Text(tr(R.string.qs_add), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                val left = addable.filter { it !in tiles }.sortedBy { labelOf(it).lowercase() }
                if (left.isEmpty()) Text(tr(R.string.qs_none_left), color = theme.mutedText, fontSize = 13.sp)
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    items(left, key = { it }) { t ->
                        Text(
                            "+  " + labelOf(t),
                            color = theme.bodyText,
                            fontSize = 15.sp,
                            modifier = Modifier.fillMaxWidth().clickable { tiles = tiles + t; adding = false }.padding(vertical = 12.dp),
                        )
                    }
                }
                OutlinedButton(onClick = { adding = false }, modifier = Modifier.fillMaxWidth()) { Text(tr(R.string.cancel), color = theme.bodyText) }
            }
        }
    }
}

@Composable
private fun QsIcon(symbol: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .padding(start = 4.dp)
            .size(40.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) Color(0xFF2A2A35) else Color(0xFF1C1C24))
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, color = if (enabled) Color(0xFFD4D4D8) else Color(0xFF4A4A55), fontSize = 14.sp)
    }
}
