package com.sovereign.app

import android.content.Context
import android.content.pm.PackageManager
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Leftover cleaner. Android itself removes the private data of a deleted app, so this
 * looks where it doesn't: the shared folders of every user, SD cards (which outlive
 * phones and resets) and the well-known folders apps make in the main storage. Without
 * a believable list of installed apps it finds nothing: then every folder would look
 * like a leftover.
 */
object LeftoverCore {
    data class Known(val folder: String, val label: String, val packages: List<String>)

    /** [personal]: photos, videos, music and documents inside, which may be the user's own. */
    data class Item(val path: String, val label: String, val bytes: Long, val files: Int, val personal: Int)

    private val PKG = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    private val ROOT = Regex("/data/media/[0-9]+|/storage/emulated/[0-9]+|/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")
    private const val MIN_APPS = 30

    fun readKnown(text: String): List<Known> = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.mapNotNull { l ->
        l.split('|').takeIf { it.size == 3 }?.let { Known(it[0], it[1], it[2].split(' ').filter(String::isNotEmpty)) }
    }

    /** /data/media is the storage itself, for all users; the shell only gets the usual way in. */
    val LIST_COMMAND = """
        pm list packages -u 2>/dev/null; echo @@DIRS
        set --; for r in /data/media/[0-9]*; do [ -d "${'$'}r/Android" ] && set -- "${'$'}@" "${'$'}r"; done
        [ ${'$'}# -gt 0 ] || set -- /storage/emulated/0
        for r in /storage/*-*; do [ -d "${'$'}r" ] && set -- "${'$'}@" "${'$'}r"; done
        for r in "${'$'}@"; do for d in "${'$'}r"/* "${'$'}r"/Android/data/* "${'$'}r"/Android/media/* "${'$'}r"/Android/obb/*; do
        [ -d "${'$'}d" ] && [ ! -L "${'$'}d" ] && echo "${'$'}d"; done; done; echo @@END
    """.trimIndent()

    fun packages(out: String): Set<String> =
        out.lineSequence().takeWhile { it != "@@DIRS" }.filter { it.startsWith("package:") }.map { it.removePrefix("package:").trim() }.toSet()

    private fun installed(rule: String, apps: Set<String>) =
        if (rule.endsWith(".*")) rule.removeSuffix("*").lowercase().let { p -> apps.any { it.startsWith(p) } } else rule.lowercase() in apps

    /**
     * Path to app name for every folder without its app; null when the app list can't be
     * trusted. SD cards don't keep upper and lower case apart, so neither does this.
     */
    fun find(out: String, fromAndroid: Set<String>, known: List<Known>, self: String): Map<String, String>? {
        val lines = out.lines()
        val from = lines.indexOf("@@DIRS"); val end = lines.indexOf("@@END")
        val shell = packages(out)
        if (from < 0 || end < from) return null
        for (l in listOf(shell, fromAndroid)) if (l.size < MIN_APPS || self !in l || "android" !in l) return null
        val apps = (shell + fromAndroid).mapTo(HashSet()) { it.lowercase() }
        return lines.subList(from + 1, end).mapNotNull { path -> owner(path, known)?.takeIf { (_, rules) -> rules.none { installed(it, apps) } }?.let { path to it.first } }.toMap()
    }

    /** Who a folder belongs to: name and packages. Null for every folder this tool must leave alone. */
    private fun owner(path: String, known: List<Known>): Pair<String, List<String>>? {
        val name = path.substringAfterLast('/')
        val parent = path.substringBeforeLast('/')
        if (ROOT.matches(parent)) return known.firstOrNull { it.folder == name }?.let { it.label to it.packages }
        val root = listOf("/Android/data", "/Android/media", "/Android/obb").firstOrNull(parent::endsWith)?.let(parent::removeSuffix) ?: return null
        return if (ROOT.matches(root) && PKG.matches(name)) name to listOf(name) else null
    }

    fun mayDelete(path: String, known: List<Known>) = owner(path, known) != null

    private const val PERSONAL = "\\.(jpe?g|png|gif|webp|heic|dng|mp4|mkv|mov|3gp|webm|mp3|m4a|opus|ogg|flac|wav|pdf|docx?|xlsx?|pptx?|txt|zip|vcf)$"

    fun sizeCommand(paths: Collection<String>) = paths.joinToString("\n", postfix = "\ntrue") { p ->
        "echo \"@@ \$(du -sk '$p' | cut -f1) \$(find '$p' -type f | wc -l) \$(find '$p' -type f | grep -ciE '$PERSONAL') $p\""
    }

    fun sizes(out: String, names: Map<String, String>): List<Item> = out.lines().mapNotNull { l ->
        val f = l.takeIf { it.startsWith("@@ ") }?.split(' ', limit = 5) ?: return@mapNotNull null
        if (f.size < 5) return@mapNotNull null
        val label = names[f[4]] ?: return@mapNotNull null
        Item(f[4], label, (f[1].toLongOrNull() ?: return@mapNotNull null) * 1024, f[2].toIntOrNull() ?: return@mapNotNull null, f[3].toIntOrNull() ?: return@mapNotNull null)
    }.sortedByDescending { it.bytes }

    fun deleteCommand(path: String) = "[ -d '$path' ] && [ ! -L '$path' ] && rm -rf '$path'; [ -e '$path' ] || echo @@GONE"
}

object Leftovers {
    private fun known(c: Context) = LeftoverCore.readKnown(c.assets.open("leftovers/folders.txt").bufferedReader().use { it.readText() })

    /** Also the ones deleted with their data kept, and those of a work profile through the shell. */
    private fun fromAndroid(c: Context): Set<String> = try {
        c.packageManager.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES).mapTo(HashSet()) { it.packageName }
    } catch (_: Exception) { emptySet() }

    private suspend fun names(c: Context) = LeftoverCore.find(RootShell.execute(LeftoverCore.LIST_COMMAND), fromAndroid(c), known(c), c.packageName)

    /** Null when the phone can't be read. */
    suspend fun scan(c: Context): List<LeftoverCore.Item>? = withContext(Dispatchers.IO) {
        val names = names(c) ?: return@withContext null
        if (names.isEmpty()) emptyList() else LeftoverCore.sizes(RootShell.execute(LeftoverCore.sizeCommand(names.keys)), names)
    }

    /** Looks again first: an app may have been installed since the list was made. Returns what is really gone. */
    suspend fun delete(c: Context, paths: List<String>): Set<String> = withContext(Dispatchers.IO) {
        val now = names(c) ?: return@withContext emptySet()
        val known = known(c)
        paths.filter { it in now && LeftoverCore.mayDelete(it, known) }
            .filterTo(HashSet()) { RootShell.execute(LeftoverCore.deleteCommand(it)).lines().last() == "@@GONE" }
    }
}

private fun placeText(path: String): String =
    path.replace(Regex("^/data/media/0/|^/storage/emulated/0/"), "").replace(Regex("^/data/media/([0-9]+)/"), "($1) ").replace(Regex("^/storage/[^/]+/"), "SD: ")

/** Spirit tab: folders of apps that are no longer on the phone. */
@Composable
fun LeftoversCard() {
    val theme = currentTheme()
    var open by remember { mutableStateOf(false) }
    InfoCard(tr(R.string.auto_left_title)) {
        Text(tr(R.string.auto_left_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { open = true },
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
        ) { Text(tr(R.string.auto_left_look), fontWeight = FontWeight.Bold, color = theme.buttonText) }
    }
    if (open) LeftoversDialog { open = false }
}

@Composable
private fun LeftoversDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var found by remember { mutableStateOf<List<LeftoverCore.Item>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<List<LeftoverCore.Item>?>(null) }
    LaunchedEffect(Unit) { Leftovers.scan(context).let { found = it; failed = it == null } }
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    ScriptDialog(tr(R.string.auto_left_title), onDismiss) {
        val list = found
        if (failed) Text(tr(R.string.auto_left_failed), color = Color.Gray, fontSize = 13.sp)
        else if (list == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        else if (list.isEmpty()) Text(tr(R.string.auto_left_none), color = Color(0xFF86EFAC), fontSize = 14.sp)
        else {
            val plain = list.filter { it.personal == 0 }
            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
            Text(tr(R.string.auto_left_found, list.size, size(list.sumOf { it.bytes })), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            if (plain.size > 1) TextButton(enabled = !busy, onClick = { ask = plain }) {
                Text(tr(R.string.auto_left_all, plain.size), color = Color(0xFFFCA5A5), fontWeight = FontWeight.Bold)
            }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(list, key = { it.path }) { item ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(item.label, color = Color.White, fontSize = 14.sp)
                            Text("${placeText(item.path)} · ${size(item.bytes)}", color = Color.Gray, fontSize = 12.sp)
                            if (item.personal > 0) Text(tr(R.string.auto_left_personal, item.personal), color = Color(0xFFFBBF24), fontSize = 12.sp)
                        }
                        TextButton(enabled = !busy, onClick = { ask = listOf(item) }) { Text(tr(R.string.delete), color = Color(0xFFFCA5A5)) }
                    }
                }
            }
        }
    }
    ask?.let { items ->
        val personal = items.sumOf { it.personal }
        ConfirmActionDialog(
            title = if (items.size == 1) items[0].label else tr(R.string.auto_left_all, items.size),
            message = (if (personal > 0) tr(R.string.auto_left_confirm_personal, personal) + "\n\n" else "") + tr(R.string.auto_left_confirm, size(items.sumOf { it.bytes })),
            confirmText = tr(R.string.delete),
            onConfirm = {
                ask = null; busy = true
                scope.launch {
                    val gone = Leftovers.delete(context, items.map { it.path })
                    found = found?.filter { it.path !in gone }
                    if (gone.size < items.size) Toast.makeText(context, context.getString(R.string.auto_left_not_all), Toast.LENGTH_LONG).show()
                    busy = false
                }
            },
            onDismiss = { ask = null },
        )
    }
}
