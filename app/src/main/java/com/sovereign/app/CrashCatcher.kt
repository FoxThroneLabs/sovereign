package com.sovereign.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Crash Catcher (root). Android itself writes down every app that crashes or stops
 * answering, in /data/system/dropbox, and throws the records away after a few days.
 * This only reads them: no hook, no service, nothing kept by Sovereign.
 */
object CrashCore {
    const val DIR = "/data/system/dropbox"
    private const val MOST = 600
    /** The start of a record has everything the list needs; freezes go on for 100 KB. */
    private const val HEAD = 6000

    enum class Kind { CRASH, FREEZE, NATIVE }

    /** [reason] is Android's own line about it, "" when the record has none. */
    data class Entry(val file: String, val kind: Kind, val time: Long, val pkg: String, val version: String, val reason: String)

    private val NAME = Regex("^(?:data_app|system_app|system_server)_(crash|anr|native_crash)@([0-9]+)\\.txt(\\.gz)?$")

    /** Only says that the error above it came from another process; it is not the reason. */
    private const val REMOTE = "Caused by: android.os.RemoteException: Remote stack trace"

    /** "ProcessRecord{b61fec9 23692:com.app/u0a7}": only the name in it helps anyone. */
    private val RECORD = Regex("ProcessRecord\\{\\S+ [0-9]+:([^/}]+)[^}]*\\}")

    fun validName(file: String) = NAME.matches(file)

    /** One tar stream: hundreds of separate reads would take ten seconds. */
    val LIST_COMMAND = "cd $DIR && F=\$(ls | grep -E '^(data_app|system_app|system_server)_(crash|anr|native_crash)@[0-9]+[.]txt([.]gz)?$' | sort -t @ -k 2 -rn | head -n $MOST) && [ -n \"\$F\" ] && tar -cf - \$F 2>/dev/null"

    fun parse(file: String, head: String): Entry? {
        val m = NAME.matchEntire(file) ?: return null
        val kind = when (m.groupValues[1]) { "crash" -> Kind.CRASH; "anr" -> Kind.FREEZE; else -> Kind.NATIVE }
        val lines = head.lines()
        fun field(name: String) = lines.firstOrNull { it.startsWith("$name: ") }?.substringAfter(": ")?.trim().orEmpty()
        val pack = field("Package")
        val process = field("Process").ifEmpty { if (file.startsWith("system_server")) "system_server" else return null }
        // "com.app v123 (1.2.3)"; the system itself has no package line.
        val pkg = pack.substringBefore(' ').ifEmpty { process.substringBefore(':') }
        val version = Regex("\\((.*)\\)\\s*$").find(pack)?.groupValues?.get(1).orEmpty()
        val body = lines.dropWhile { it.isNotBlank() }.dropWhile { it.isBlank() }
        val reason = when (kind) {
            Kind.FREEZE -> field("Subject").replace(RECORD, "$1")
            Kind.NATIVE -> lines.firstOrNull { it.startsWith("Abort message:") || it.startsWith("signal ") }?.trim().orEmpty()
            Kind.CRASH -> (body.lastOrNull { it.startsWith("Caused by: ") && !it.startsWith(REMOTE) }?.removePrefix("Caused by: ") ?: body.firstOrNull().orEmpty()).trim()
        }
        return Entry(file, kind, m.groupValues[2].toLong(), pkg, version, reason)
    }

    private fun InputStream.fill(into: ByteArray, count: Int = into.size): Int {
        var n = 0
        while (n < count) { val r = read(into, n, count - n); if (r < 0) break; n += r }
        return n
    }

    fun text(file: String, bytes: ByteArray, most: Int): String = try {
        // Android sometimes writes a plain one with a .gz name.
        val zipped = bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
        val out = ByteArray(most)
        val n = (if (zipped) GZIPInputStream(bytes.inputStream()) else bytes.inputStream()).use { it.fill(out) }
        String(out, 0, n)
    } catch (_: Exception) { "" }

    /** Reads the records out of a tar stream, newest first as they come. */
    fun readTar(input: InputStream): List<Entry> {
        val found = ArrayList<Entry>()
        val header = ByteArray(512)
        while (input.fill(header) == 512 && header[0] != 0.toByte()) {
            fun str(at: Int, len: Int) = String(header, at, len, Charsets.ISO_8859_1).substringBefore('\u0000').trim()
            val size = str(124, 12).toLongOrNull(8) ?: break
            val padded = (size + 511) / 512 * 512
            if (size > 8_000_000) { var left = padded; while (left > 0) { val s = input.skip(left); if (s <= 0) return found; left -= s }; continue }
            val data = ByteArray(padded.toInt())
            if (input.fill(data) < size) break
            val name = str(0, 100)
            if (validName(name)) parse(name, text(name, data.copyOf(size.toInt()), HEAD))?.let(found::add)
        }
        return found
    }

    enum class Why { MEMORY, NOT_ALLOWED, DATA, MISSING_PART, TOO_SLOW, ENGINE, FROZE, ANDROID, OWN_MISTAKE }

    /** Plain words for the usual reasons; only what the record really says. */
    fun why(e: Entry): Why {
        val name = e.reason.substringBefore(':').substringAfterLast('.')
        return when {
            e.kind == Kind.FREEZE -> Why.FROZE
            e.kind == Kind.NATIVE -> Why.ENGINE
            name == "OutOfMemoryError" -> Why.MEMORY
            name.startsWith("DeadSystem") -> Why.ANDROID
            name == "SecurityException" || name.endsWith("ServiceStartNotAllowedException") -> Why.NOT_ALLOWED
            name.startsWith("SQLite") -> Why.DATA
            name in setOf("UnsatisfiedLinkError", "ClassNotFoundException", "NoClassDefFoundError", "NoSuchMethodError") -> Why.MISSING_PART
            "DidNotStartInTime" in name || "DidNotStopInTime" in name || name == "TimeoutException" -> Why.TOO_SLOW
            else -> Why.OWN_MISTAKE
        }
    }
}

object CrashCatcher {
    data class App(val pkg: String, val label: String, val entries: List<CrashCore.Entry>)

    /** Null when the records can't be read. */
    suspend fun scan(context: Context): List<App>? = withContext(Dispatchers.IO) {
        val p = ForeignRoot.start(CrashCore.LIST_COMMAND) ?: return@withContext null
        val entries = try {
            p.outputStream.close()
            p.inputStream.buffered(65536).use(CrashCore::readTar)
        } catch (_: Exception) { return@withContext null } finally { p.destroy() }
        val pm = context.packageManager
        entries.groupBy { it.pkg }.map { (pkg, list) ->
            val label = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }
            App(pkg, label, list.sortedByDescending { it.time })
        }.sortedWith(compareByDescending<App> { it.entries.size }.thenBy { it.label.lowercase() })
    }

    suspend fun full(file: String): String = withContext(Dispatchers.IO) {
        if (!CrashCore.validName(file)) return@withContext ""
        val p = ForeignRoot.start("cat ${CrashCore.DIR}/$file") ?: return@withContext ""
        try {
            p.outputStream.close()
            CrashCore.text(file, p.inputStream.use { it.readBytes() }, 60_000)
        } catch (_: Exception) { "" } finally { p.destroy() }
    }
}

private fun whyText(e: CrashCore.Entry): String = tr(when (CrashCore.why(e)) {
    CrashCore.Why.MEMORY -> R.string.auto_crash_memory
    CrashCore.Why.NOT_ALLOWED -> R.string.auto_crash_not_allowed
    CrashCore.Why.DATA -> R.string.auto_crash_data
    CrashCore.Why.MISSING_PART -> R.string.auto_crash_missing_part
    CrashCore.Why.TOO_SLOW -> R.string.auto_crash_too_slow
    CrashCore.Why.ENGINE -> R.string.auto_crash_engine
    CrashCore.Why.FROZE -> R.string.auto_crash_froze
    CrashCore.Why.ANDROID -> R.string.auto_crash_android
    CrashCore.Why.OWN_MISTAKE -> R.string.auto_crash_own_mistake
})

private fun whenText(context: Context, time: Long): String =
    DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL)

/** Tweaks tab: which apps crash or freeze, how often and why. */
@Composable
fun CrashCatcherCard() {
    val theme = currentTheme()
    var rooted by remember { mutableStateOf<Boolean?>(null) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { rooted = ForeignRoot.isRooted() }

    InfoCard(tr(R.string.auto_crash_title)) {
        Text(tr(R.string.auto_crash_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        when (rooted) {
            null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            false -> Text(tr(R.string.auto_root_tool_needs_root), color = theme.mutedText, fontSize = 13.sp)
            else -> Button(
                onClick = { open = true },
                colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
            ) { Text(tr(R.string.auto_crash_look), fontWeight = FontWeight.Bold, color = theme.buttonText) }
        }
    }
    if (open) CrashDialog { open = false }
}

@Composable
private fun CrashDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val theme = currentTheme()
    var apps by remember { mutableStateOf<List<CrashCatcher.App>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var shown by remember { mutableStateOf<CrashCore.Entry?>(null) }
    LaunchedEffect(Unit) { CrashCatcher.scan(context).let { apps = it; failed = it == null } }

    ScriptDialog(tr(R.string.auto_crash_title), onDismiss) {
        val list = apps
        when {
            failed -> Text(tr(R.string.auto_crash_failed), color = Color.Gray, fontSize = 13.sp)
            list == null -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
            list.isEmpty() -> Text(tr(R.string.auto_crash_none), color = Color.Gray, fontSize = 13.sp)
            else -> {
                val oldest = list.minOf { a -> a.entries.minOf { it.time } }
                Text(tr(R.string.auto_crash_since, whenText(context, oldest)), color = Color.Gray, fontSize = 12.sp)
                LazyColumn(modifier = Modifier.fillMaxSize().padding(top = 6.dp)) {
                    items(list, key = { it.pkg }) { app ->
                        Column(modifier = Modifier.fillMaxWidth().clickable { expanded = if (expanded == app.pkg) null else app.pkg }.padding(vertical = 8.dp)) {
                            Text(app.label, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val froze = app.entries.count { it.kind == CrashCore.Kind.FREEZE }
                            val crashed = app.entries.size - froze
                            Text(
                                listOfNotNull(
                                    if (crashed > 0) tr(R.string.auto_crash_crashed, crashed) else null,
                                    if (froze > 0) tr(R.string.auto_crash_frozen, froze) else null,
                                    tr(R.string.auto_crash_last, whenText(context, app.entries[0].time)),
                                ).joinToString(" · "),
                                color = if (crashed > 0) Color(0xFFFCA5A5) else Color(0xFFFBBF24), fontSize = 12.sp,
                            )
                            Text(whyText(app.entries[0]), color = Color.Gray, fontSize = 12.sp)
                            if (expanded == app.pkg) for (e in app.entries.take(20)) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { shown = e }.padding(top = 8.dp, start = 8.dp)) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(listOf(whenText(context, e.time), e.version).filter { it.isNotEmpty() }.joinToString(" · "), color = Color(0xFFD4D4D8), fontSize = 12.sp)
                                        if (e.reason.isNotEmpty()) Text(e.reason, color = Color.Gray, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(tr(R.string.auto_crash_details), color = theme.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    shown?.let { e -> CrashText(e) { shown = null } }
}

@Composable
private fun CrashText(e: CrashCore.Entry, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val theme = currentTheme()
    var text by remember(e) { mutableStateOf<String?>(null) }
    LaunchedEffect(e) { text = CrashCatcher.full(e.file) }
    ScriptDialog(e.pkg, onDismiss) {
        val t = text
        if (t == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        else {
            Text(tr(R.string.auto_crash_private), color = Color.Gray, fontSize = 12.sp)
            TextButton(enabled = t.isNotEmpty(), onClick = {
                val ok = try {
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Crash", t)); true
                } catch (_: Exception) { false }
                Toast.makeText(context, context.getString(if (ok) R.string.auto_crash_copied else R.string.auto_crash_failed), Toast.LENGTH_SHORT).show()
            }) { Text(tr(R.string.auto_crash_copy), color = theme.accent, fontWeight = FontWeight.Bold) }
            SelectionContainer(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Text(t.ifEmpty { tr(R.string.auto_crash_gone) }, color = Color(0xFFD4D4D8), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}
