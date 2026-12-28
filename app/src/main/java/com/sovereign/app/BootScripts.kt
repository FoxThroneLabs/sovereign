package com.sovereign.app

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Shared by the tools that do their work with a script after every start. */
object LateBoot {
    /**
     * Waits for the start to finish, and stops the tool in [dir] when starts keep
     * going wrong: either Bootloop Guard has tripped, or the phone went down within
     * [SETTLE_SEC] seconds of this script twice in a row. "paused" then keeps the
     * tool off until the user turns it back on.
     */
    const val SETTLE_SEC = 180

    fun guard(dir: String): String = """
        |D=$dir
        |[ -f ${'$'}D/paused ] && exit 0
        |[ -f /data/adb/sovereign/bootguard/tripped ] && { touch ${'$'}D/paused; exit 0; }
        |n=${'$'}(cat ${'$'}D/fails 2>/dev/null)
        |case "${'$'}n" in ''|*[!0-9]*) n=0 ;; esac
        |[ "${'$'}n" -ge 2 ] && { touch ${'$'}D/paused; exit 0; }
        |i=0
        |until [ "${'$'}(getprop sys.boot_completed)" = 1 ]; do
        |  sleep 2; i=${'$'}((i + 2)); [ ${'$'}i -ge 900 ] && exit 0
        |done
        |echo ${'$'}((n + 1)) > ${'$'}D/fails; sync
        |( sleep $SETTLE_SEC; echo 0 > ${'$'}D/fails ) >/dev/null 2>&1 &
        |""".trimMargin()

    fun resume(dir: String) = "rm -f $dir/paused; echo 0 > $dir/fails"
}

/**
 * Boot scripts (root): the user's own commands, run as root after every start.
 * Each script is a file of its own; "<name>.on" next to it means it runs. One
 * runner in service.d starts them side by side once the phone has finished
 * starting, and keeps each one's output (the first 64 KB) and exit code.
 */
object ScriptsCore {
    const val DIR = "/data/adb/sovereign/scripts"
    const val RUNNER = "$DIR/.run.sh"
    const val BOOT_PATH = "/data/adb/service.d/sovereign_scripts.sh"
    const val SCRIPT_TAG = "Sovereign Boot Scripts v2"
    /** The master switch: while this file is there nothing runs at start. */
    const val OFF = "$DIR/off"
    private const val APPS = "$DIR/${DefaultsCore.APPS}"
    private const val LOGS = "$DIR/${DefaultsCore.LOGS}"
    /** Fits a command line once encoded. */
    const val MAX_BYTES = 64 * 1024

    private val NAME = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,39}$")

    fun validName(n: String) = NAME.matches(n)

    /** A usable name from a file name or whatever was typed. */
    fun cleanName(raw: String): String =
        raw.substringAfterLast('/').removeSuffix(".sh").trim()
            .replace(Regex("[^A-Za-z0-9_-]+"), "_").trim('_', '-').take(40)

    /** Windows line ends break a shell script; a missing last line end loses the last line. */
    fun cleanText(text: String): String =
        text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').trimEnd('\n') + "\n"

    /**
     * Runs script $1 and keeps what it says. Started detached, so nothing waits for it.
     * dd writes each bit at once (head would hold it back until a long script ends); the
     * cat behind it keeps a chatty script from stopping on a full pipe.
     */
    val RUN_ONE: String
        get() = """
        |#!/system/bin/sh
        |# $SCRIPT_TAG - runs one script and keeps its output.
        |D=$DIR
        |S="${'$'}1"
        |[ -f "${'$'}D/${'$'}S.sh" ] || exit 0
        |rm -f "${'$'}D/${'$'}S.rc"
        |date +%s > "${'$'}D/${'$'}S.time"
        |{ sh "${'$'}D/${'$'}S.sh"; echo ${'$'}? > "${'$'}D/${'$'}S.rc"; } 2>&1 < /dev/null | { dd bs=16 count=4096 of="${'$'}D/${'$'}S.log" 2>/dev/null; cat > /dev/null; }
        |""".trimMargin() + "\n"

    val BOOT_SCRIPT: String
        get() = "#!/system/bin/sh\n" +
            "# $SCRIPT_TAG - installed by the Sovereign app. Runs the scripts\n" +
            "# you turned on in Sovereign after every start. Delete this file to stop them.\n" +
            "[ -f $RUNNER ] || exit 0\n" +
            // Starts keep going wrong: switch back on what the app freezer had just switched off.
            "if [ -s $APPS.did ]; then\n" +
            "  n=\$(cat $DIR/fails 2>/dev/null)\n" +
            "  case \"\$n\" in ''|*[!0-9]*) n=0 ;; esac\n" +
            "  if [ \"\$n\" -ge 2 ] || [ -f $DIR/paused ] || [ -f /data/adb/sovereign/bootguard/tripped ]; then\n" +
            "    sh $APPS.sh undo >/dev/null 2>&1 </dev/null &\n" +
            "  fi\n" +
            "fi\n" +
            "[ -f $OFF ] && exit 0\n" +
            // The boot log saver listens from here on, so a start that never finishes leaves a log.
            "if [ -f $LOGS.on ] && [ ! -f $DIR/paused ]; then sh $LOGS.sh early >/dev/null 2>&1 </dev/null & fi\n" +
            LateBoot.guard(DIR) + "\n" +
            "for f in \$D/*.on; do\n" +
            "  [ -f \"\$f\" ] || continue\n" +
            "  s=\${f##*/}; s=\${s%.on}\n" +
            "  sh $RUNNER \"\$s\" >/dev/null 2>&1 &\n" +
            "done\n" +
            "exit 0\n"

    fun put(text: String, path: String, mode: String) =
        "echo ${SovBind.b64(text)} | base64 -d > $path && chmod $mode $path"

    /** (Re)writes the runner and the boot script, so an app update brings its own along. */
    val SETUP: String =
        "mkdir -p $DIR /data/adb/service.d && chmod 0700 $DIR && ${put(RUN_ONE, RUNNER, "0700")} && ${put(BOOT_SCRIPT, BOOT_PATH, "0755")}"

    fun saveCommand(name: String, text: String): String {
        require(validName(name))
        return "$SETUP && ${put(cleanText(text), "$DIR/$name.sh", "0700")} && echo @@OK"
    }

    fun enableCommand(name: String, on: Boolean): String {
        require(validName(name))
        return if (on) "$SETUP && touch $DIR/$name.on && echo @@OK" else "rm -f $DIR/$name.on && echo @@OK"
    }

    fun deleteCommand(name: String): String {
        require(validName(name))
        return "cd $DIR && rm -f $name.sh $name.on $name.rc $name.time $name.log; " +
            "ls $DIR/*.sh >/dev/null 2>&1 || rm -f $BOOT_PATH; [ ! -f $DIR/$name.sh ] && echo @@OK"
    }

    /** Detached, so a script that never ends doesn't hold the app. */
    fun runCommand(name: String): String {
        require(validName(name))
        return "$SETUP; (setsid sh $RUNNER $name >/dev/null 2>&1 </dev/null &); echo @@OK"
    }

    fun readCommand(name: String, ext: String): String {
        require(validName(name))
        return "cat $DIR/$name.$ext 2>/dev/null"
    }

    fun masterCommand(on: Boolean): String = "$SETUP && " + (if (on) "rm -f $OFF" else "touch $OFF") + " && echo @@OK"

    fun resumeCommand() = LateBoot.resume(DIR) + "; echo @@OK"

    fun listCommand(): String =
        "for f in $DIR/*.sh; do [ -f \"\$f\" ] || continue; s=\${f##*/}; s=\${s%.sh}; " +
            "o=0; [ -f $DIR/\$s.on ] && o=1; " +
            "echo \"@@S|\$s|\$o|\$(cat $DIR/\$s.time 2>/dev/null)|\$(cat $DIR/\$s.rc 2>/dev/null)\"; done; " +
            "[ -f $DIR/paused ] && echo @@PAUSED; [ -f $OFF ] && echo @@OFF; true"

    /** [lastRun] in seconds, null when never; [exit] null while it runs or when it was cut off. */
    data class Script(val name: String, val on: Boolean, val lastRun: Long?, val exit: Int?)

    /** [scripts] are the user's own, [defaults] the ready-made ones that have been set up. */
    data class Listing(val scripts: List<Script>, val paused: Boolean, val defaults: List<Script> = emptyList(), val master: Boolean = true)

    fun parseList(out: String): Listing {
        val list = out.lines().filter { it.startsWith("@@S|") }.mapNotNull { l ->
            val p = l.trim().split('|')
            if (p.size != 5 || !validName(p[1])) null
            else Script(p[1], p[2] == "1", p[3].toLongOrNull(), p[4].toIntOrNull())
        }
        val (ready, own) = list.partition { it.name in DefaultsCore.ALL }
        return Listing(own, out.lines().any { it.trim() == "@@PAUSED" }, ready, out.lines().none { it.trim() == "@@OFF" })
    }
}

object BootScripts {
    enum class Lane { READY, NO_ROOT, NO_BOOT_SCRIPTS }

    data class State(val lane: Lane, val listing: ScriptsCore.Listing, val extra: DefaultsCore.Extra = DefaultsCore.Extra())

    suspend fun state(): State = withContext(Dispatchers.IO) {
        val none = ScriptsCore.Listing(emptyList(), false)
        if (!ForeignRoot.isRooted()) return@withContext State(Lane.NO_ROOT, none)
        val runner = ForeignRoot.execute(SovBind.RUNNER_COMMAND)?.output?.trim()?.lines()?.lastOrNull()?.trim()
        if (runner != "yes") return@withContext State(Lane.NO_BOOT_SCRIPTS, none)
        val out = ForeignRoot.execute(ScriptsCore.listCommand() + "; " + DefaultsCore.extraCommand())?.output.orEmpty()
        State(Lane.READY, ScriptsCore.parseList(out), DefaultsCore.parseExtra(out))
    }

    suspend fun run(command: String): Boolean = withContext(Dispatchers.IO) {
        ForeignRoot.execute(command)?.output?.trim()?.endsWith("@@OK") == true
    }

    suspend fun read(name: String, ext: String): String = withContext(Dispatchers.IO) {
        ForeignRoot.execute(ScriptsCore.readCommand(name, ext))?.output.orEmpty()
    }

    /** Name and text of a picked file; null when it isn't a text file that fits. */
    suspend fun import(context: Context, uri: Uri): Pair<String, String>? = withContext(Dispatchers.IO) {
        runCatching {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }.orEmpty()
            val bytes = context.contentResolver.openInputStream(uri)?.use { s ->
                val buf = ByteArray(ScriptsCore.MAX_BYTES + 1)
                var n = 0
                while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                buf.copyOf(n)
            } ?: return@runCatching null
            if (bytes.size > ScriptsCore.MAX_BYTES || bytes.any { it == 0.toByte() }) null
            else ScriptsCore.cleanName(name) to String(bytes)
        }.getOrNull()
    }
}

/** Tweaks tab: the user's own scripts at every start. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun BootScriptsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var state by remember { mutableStateOf<BootScripts.State?>(null) }
    var busy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Triple<String?, String, String>?>(null) }   // saved name, name, text
    var output by remember { mutableStateOf<Pair<String, String>?>(null) }
    var turnOn by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }

    suspend fun reload() { state = BootScripts.state() }
    LaunchedEffect(Unit) { reload() }

    fun toast(id: Int) = Toast.makeText(context, context.getString(id), Toast.LENGTH_LONG).show()
    fun act(done: Int? = null, command: String) {
        if (busy) return
        busy = true
        scope.launch {
            val ok = BootScripts.run(command)
            if (!ok) toast(R.string.auto_bscr_failed) else if (done != null) toast(done)
            reload()
            busy = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val f = BootScripts.import(context, uri)
            if (f == null) toast(R.string.auto_bscr_bad_file) else editing = Triple(null, f.first, f.second)
        }
    }

    InfoCard(tr(R.string.auto_bscr_title)) {
        Text(tr(R.string.auto_bscr_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        val s = state
        when {
            s == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            s.lane == BootScripts.Lane.NO_ROOT -> Text(tr(R.string.auto_root_tool_needs_root), color = theme.mutedText, fontSize = 13.sp)
            s.lane == BootScripts.Lane.NO_BOOT_SCRIPTS -> Text(tr(R.string.auto_bscr_needs_engine), color = theme.mutedText, fontSize = 13.sp)
            else -> {
                if (s.listing.paused) {
                    Text(tr(R.string.auto_bscr_paused), color = Color(0xFFF87171), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { act(command = ScriptsCore.resumeCommand()) }, enabled = !busy) {
                        Text(tr(R.string.auto_bscr_resume), color = theme.accent, fontWeight = FontWeight.Bold)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(tr(R.string.auto_bdef_master), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(tr(if (s.listing.master) R.string.auto_bdef_master_on else R.string.auto_bdef_master_off), color = theme.mutedText, fontSize = 12.sp)
                    }
                    Switch(checked = s.listing.master, enabled = !busy, onCheckedChange = { act(command = ScriptsCore.masterCommand(it)) })
                }
                Spacer(modifier = Modifier.height(10.dp))
                BootDefaultsList(
                    s, busy, onBusy = { busy = it }, reload = { reload() },
                    onLog = { title, name -> scope.launch { reload(); output = title to BootScripts.read(name, "log") } },
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(tr(R.string.auto_bdef_yours), color = theme.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                if (s.listing.scripts.isEmpty()) Text(tr(R.string.auto_bscr_none), color = theme.bodyText, fontSize = 14.sp)
                for (one in s.listing.scripts) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(one.name, color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(lastRunText(context, one), color = theme.mutedText, fontSize = 12.sp)
                        }
                        Switch(checked = one.on, enabled = !busy, onCheckedChange = { if (it) turnOn = one.name else act(command = ScriptsCore.enableCommand(one.name, false)) })
                    }
                    FlowRow {
                        TextButton(enabled = !busy, onClick = { act(R.string.auto_bscr_started, ScriptsCore.runCommand(one.name)) }) { Text(tr(R.string.auto_bscr_run), color = theme.accent) }
                        TextButton(enabled = !busy, onClick = {
                            scope.launch { reload(); output = one.name to BootScripts.read(one.name, "log") }
                        }) { Text(tr(R.string.auto_bscr_output), color = theme.accent) }
                        TextButton(enabled = !busy, onClick = {
                            scope.launch { editing = Triple(one.name, one.name, BootScripts.read(one.name, "sh")) }
                        }) { Text(tr(R.string.auto_bscr_edit), color = theme.accent) }
                        TextButton(enabled = !busy, onClick = { deleting = one.name }) { Text(tr(R.string.delete), color = theme.mutedText) }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { editing = Triple(null, "", "") }, enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                    ) { Text(tr(R.string.auto_bscr_write), fontWeight = FontWeight.Bold, color = theme.buttonText) }
                    Button(
                        onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText),
                    ) { Text(tr(R.string.auto_bscr_import), color = theme.bodyText) }
                }
            }
        }
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = theme.accent)
    }

    turnOn?.let { name ->
        ConfirmActionDialog(
            title = name, message = tr(R.string.auto_bscr_on_confirm),
            onConfirm = { turnOn = null; act(command = ScriptsCore.enableCommand(name, true)) }, onDismiss = { turnOn = null },
        )
    }
    deleting?.let { name ->
        ConfirmActionDialog(
            title = name, message = tr(R.string.auto_bscr_delete_confirm), confirmText = tr(R.string.delete),
            onConfirm = { deleting = null; act(command = ScriptsCore.deleteCommand(name)) }, onDismiss = { deleting = null },
        )
    }
    output?.let { (name, text) ->
        ScriptDialog(name, onDismiss = { output = null }) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(text.ifBlank { tr(R.string.auto_bscr_no_output) }, color = Color.White, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
    editing?.let { (saved, firstName, firstText) ->
        var name by remember(saved, firstName) { mutableStateOf(firstName) }
        var text by remember(saved, firstText) { mutableStateOf(firstText) }
        val taken = saved == null && ScriptsCore.cleanName(name).let { n -> n in DefaultsCore.ALL || state?.listing?.scripts?.any { it.name == n } == true }
        ScriptDialog(saved ?: tr(R.string.auto_bscr_new), onDismiss = { editing = null }) {
            if (saved == null) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(tr(R.string.auto_bscr_name), color = Color.Gray) },
                    textStyle = TextStyle(color = Color.White), modifier = Modifier.fillMaxWidth())
                if (taken) Text(tr(R.string.auto_bscr_taken), color = Color(0xFFF87171), fontSize = 12.sp)
            }
            OutlinedTextField(text, { text = it }, label = { Text(tr(R.string.auto_bscr_commands), color = Color.Gray) },
                textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                modifier = Modifier.fillMaxWidth().weight(1f))
            Text(tr(R.string.auto_bscr_edit_note), color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
            val clean = saved ?: ScriptsCore.cleanName(name)
            Button(
                onClick = { editing = null; act(R.string.auto_bscr_saved, ScriptsCore.saveCommand(clean, text)) },
                enabled = !busy && !taken && ScriptsCore.validName(clean) && text.isNotBlank() && text.toByteArray().size <= ScriptsCore.MAX_BYTES,
                colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(tr(R.string.save), fontWeight = FontWeight.Bold) }
        }
    }
}

fun lastRunText(context: Context, one: ScriptsCore.Script?): String {
    val t = one?.lastRun?.let { android.text.format.DateUtils.formatDateTime(context, it * 1000, android.text.format.DateUtils.FORMAT_SHOW_TIME or android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_ABBREV_ALL) }
    return when {
        t == null -> tr(R.string.auto_bscr_never)
        one.exit == null -> tr(R.string.auto_bscr_running, t)
        one.exit == 0 -> tr(R.string.auto_bscr_ok, t)
        else -> tr(R.string.auto_bscr_error, t, one.exit)
    }
}

@Composable
internal fun ScriptDialog(title: String, onDismiss: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.8f).clip(RoundedCornerShape(18.dp)).background(Color(0xFF14141A)).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = currentTheme().accent, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(tr(R.string.close), color = currentTheme().accent) }
            }
            content()
        }
    }
}
