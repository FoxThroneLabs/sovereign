package com.sovereign.app

import android.content.Context
import android.content.Intent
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Button Remapper (root): a long or double press of a volume button does another job.
 * The work is done by a small program of its own (module/buttons), which only listens
 * to the buttons, so they keep working whatever happens to it. This side writes its
 * settings, keeps it running and starts it after every boot.
 */
object ButtonsCore {
    const val DIR = "/data/adb/sovereign/buttons"
    const val BOOT_PATH = "/data/adb/service.d/sovereign_buttons.sh"
    private const val NAME = "sovereign_buttons"
    private const val TAG = "Sovereign Buttons v1"

    /** The names are the keys of keys.conf, which Buttons.java reads. */
    enum class Press(val key: String) { UP_LONG("up_long"), UP_DOUBLE("up_double"), DOWN_LONG("down_long"), DOWN_DOUBLE("down_double") }

    /** Jobs without a choice of their own; an app is "app:<package>", a boot script "script:<name>". */
    val JOBS = listOf("none", "torch", "next", "previous", "play", "ringer", "screenshot", "camera")

    data class Setup(val jobs: Map<Press, String> = emptyMap(), val screenOff: Boolean = true) {
        fun job(p: Press) = jobs[p] ?: "none"
        val any: Boolean get() = Press.entries.any { job(it) != "none" }
    }

    /** What switching it on starts with. */
    val FIRST = Setup(mapOf(Press.UP_LONG to "next", Press.DOWN_LONG to "previous", Press.UP_DOUBLE to "torch"))

    fun validJob(j: String): Boolean = j in JOBS ||
        j.startsWith("app:") && FirewallCore.validPackage(j.removePrefix("app:")) ||
        j.startsWith("script:") && ScriptsCore.validName(j.removePrefix("script:"))

    fun conf(s: Setup): String {
        for (p in Press.entries) require(validJob(s.job(p)))
        return Press.entries.joinToString("") { "${it.key} ${s.job(it)}\n" } + "screen_off ${if (s.screenOff) 1 else 0}\n"
    }

    fun parseConf(text: String): Setup {
        val m = text.lines().filter { ' ' in it }.associate { it.substringBefore(' ') to it.substringAfter(' ').trim() }
        return Setup(Press.entries.associateWith { p -> m[p.key]?.takeIf(::validJob) ?: "none" }, m["screen_off"] != "0")
    }

    /**
     * Keeps the listener running: it ends when Android itself restarts, and has to start
     * anew then. Five quick ends in a row and it stays off until the next start.
     */
    val RUN: String
        get() = """
        |#!/system/bin/sh
        |# $TAG - keeps Sovereign's button listener running.
        |D=$DIR
        |echo ${'$'}${'$'} > ${'$'}D/loop
        |n=0
        |while [ -f ${'$'}D/on ] && [ ${'$'}n -lt 5 ] && [ "${'$'}(cat ${'$'}D/loop)" = ${'$'}${'$'} ]; do
        |  t=${'$'}(date +%s)
        |  CLASSPATH=${'$'}D/buttons.dex app_process /system/bin --nice-name=$NAME com.sovereign.buttons.Buttons ${'$'}D
        |  [ ${'$'}? = 3 ] && break
        |  [ ${'$'}((${'$'}(date +%s) - t)) -gt 300 ] && n=0
        |  n=${'$'}((n + 1)); sleep 10
        |done
        |""".trimMargin()

    val BOOT_SCRIPT: String
        get() = "#!/system/bin/sh\n# $TAG - installed by the Sovereign app (Button Remapper). Delete this file to stop it.\n" +
            "[ -f $DIR/on ] && [ -f $DIR/buttons.dex ] || exit 0\n" + LateBoot.guard(DIR) + "\n" +
            "rm -f \$D/state \$D/pid; exec sh \$D/run.sh >/dev/null 2>&1 </dev/null\n"

    /** Ends the loop and the listener; checks the name, so a reused number never hits another program. */
    private const val STOP = "rm -f $DIR/loop; p=\$(cat $DIR/pid 2>/dev/null); [ -n \"\$p\" ] && grep -q $NAME /proc/\$p/cmdline 2>/dev/null && kill \$p; rm -f $DIR/pid $DIR/state"

    /** [dex] is a copy of the listener root can read. */
    fun onCommand(s: Setup, dex: String): String {
        require(Regex("^/[A-Za-z0-9._/-]+$").matches(dex))
        return "mkdir -p $DIR /data/adb/service.d && chmod 0700 $DIR && $STOP; " +
            "cp $dex $DIR/buttons.dex && chmod 0600 $DIR/buttons.dex && " +
            "${ScriptsCore.put(conf(s), "$DIR/keys.conf", "0600")} && ${ScriptsCore.put(RUN, "$DIR/run.sh", "0700")} && " +
            "${ScriptsCore.put(BOOT_SCRIPT, BOOT_PATH, "0755")} && ${LateBoot.resume(DIR)} && touch $DIR/on && " +
            "(setsid sh $DIR/run.sh >/dev/null 2>&1 </dev/null &) && " +
            "i=0; while [ \$i -lt 20 ] && [ ! -s $DIR/state ]; do sleep 0.5; i=\$((i + 1)); done; echo \"@@STATE|\$(cat $DIR/state 2>/dev/null)\""
    }

    /** The choices stay, for the next time it is switched on. */
    fun offCommand(): String = "rm -f $DIR/on $BOOT_PATH; $STOP; [ ! -f $DIR/on ] && echo @@OFF"

    fun readCommand(): String =
        "[ -f $DIR/on ] && echo '@@ON|1'; [ -f $DIR/paused ] && echo '@@PAUSED|1'; " +
            "p=\$(cat $DIR/pid 2>/dev/null); [ -n \"\$p\" ] && grep -q $NAME /proc/\$p/cmdline 2>/dev/null && echo '@@RUNS|1'; " +
            "echo \"@@STATE|\$(cat $DIR/state 2>/dev/null)\"; sed 's/^/@@C|/' $DIR/keys.conf 2>/dev/null; echo @@END"

    /** [quiet]: Android holds the volume still during a long press; else it is put back afterwards. */
    data class Status(val on: Boolean, val paused: Boolean, val runs: Boolean, val quiet: Boolean, val noButtons: Boolean, val setup: Setup?)

    fun parse(out: String): Status {
        val l = out.lines().map { it.trim() }
        val state = l.firstOrNull { it.startsWith("@@STATE|") }?.substringAfter('|').orEmpty()
        val conf = l.filter { it.startsWith("@@C|") }.map { it.removePrefix("@@C|") }
        return Status("@@ON|1" in l, "@@PAUSED|1" in l, "@@RUNS|1" in l, "noquiet" !in state, state == "nobuttons", conf.takeIf { it.isNotEmpty() }?.let { parseConf(it.joinToString("\n")) })
    }
}

object Buttons {
    data class State(val lane: BootScripts.Lane, val status: ButtonsCore.Status? = null, val scripts: List<String> = emptyList())
    data class Choice(val pkg: String, val label: String)

    suspend fun state(): State = withContext(Dispatchers.IO) {
        val s = BootScripts.state()
        if (s.lane != BootScripts.Lane.READY) return@withContext State(s.lane)
        val out = ForeignRoot.execute(ButtonsCore.readCommand())?.output.orEmpty()
        State(s.lane, ButtonsCore.parse(out), s.listing.scripts.map { it.name })
    }

    /** Null when the listener runs, else a text that says what went wrong. */
    suspend fun set(context: Context, setup: ButtonsCore.Setup): Int? = withContext(Dispatchers.IO) {
        val dex = java.io.File(context.cacheDir, "buttons.dex")
        try {
            context.assets.open("buttons/buttons.dex").use { i -> dex.outputStream().use { i.copyTo(it) } }
            val out = ForeignRoot.execute(ButtonsCore.onCommand(setup, dex.path))?.output.orEmpty()
            val state = out.lines().firstOrNull { it.startsWith("@@STATE|") }?.substringAfter('|')?.trim()
            when {
                state == "ok" || state == "ok noquiet" -> null
                state == "nobuttons" -> { off(); R.string.auto_btn_no_buttons }
                else -> R.string.auto_btn_failed
            }
        } finally { dex.delete() }
    }

    suspend fun off(): Boolean = withContext(Dispatchers.IO) { ForeignRoot.execute(ButtonsCore.offCommand())?.output?.contains("@@OFF") == true }

    /** After an app update: bring the newer listener along. */
    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        fun md5(b: ByteArray) = java.security.MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }
        val have = ForeignRoot.execute("[ -f ${ButtonsCore.DIR}/on ] && md5sum ${ButtonsCore.DIR}/buttons.dex")?.output?.trim()?.substringBefore(' ')
        if (have.isNullOrEmpty() || have.length != 32) return@withContext
        if (have == md5(context.assets.open("buttons/buttons.dex").use { it.readBytes() })) return@withContext
        ButtonsCore.parse(ForeignRoot.execute(ButtonsCore.readCommand())?.output.orEmpty()).setup?.let { set(context, it) }
    }

    /** Apps with an icon in the launcher; null when Android didn't give the list. */
    suspend fun apps(context: Context): List<Choice>? = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        InstalledApps.read { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0) }
            ?.map { Choice(it.activityInfo.packageName, it.loadLabel(pm).toString()) }?.distinctBy { it.pkg }?.sortedBy { it.label.lowercase() }
    }

    fun label(context: Context, pkg: String): String = runCatching {
        context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() }
    }.getOrDefault(pkg)
}

private fun pressText(p: ButtonsCore.Press): String = tr(when (p) {
    ButtonsCore.Press.UP_LONG -> R.string.auto_btn_up_long
    ButtonsCore.Press.UP_DOUBLE -> R.string.auto_btn_up_double
    ButtonsCore.Press.DOWN_LONG -> R.string.auto_btn_down_long
    ButtonsCore.Press.DOWN_DOUBLE -> R.string.auto_btn_down_double
})

private fun jobText(context: Context, job: String): String = when {
    job.startsWith("app:") -> tr(R.string.auto_btn_open, Buttons.label(context, job.removePrefix("app:")))
    job.startsWith("script:") -> tr(R.string.auto_btn_script, job.removePrefix("script:"))
    else -> tr(when (job) {
        "torch" -> R.string.auto_btn_torch
        "next" -> R.string.auto_btn_next
        "previous" -> R.string.auto_btn_previous
        "play" -> R.string.auto_btn_play
        "ringer" -> R.string.auto_btn_ringer
        "screenshot" -> R.string.auto_btn_screenshot
        "camera" -> R.string.auto_btn_camera
        else -> R.string.auto_btn_none
    })
}

/** Tweaks tab: more jobs for the volume buttons. */
@Composable
fun ButtonsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var state by remember { mutableStateOf<Buttons.State?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    var picking by remember { mutableStateOf<ButtonsCore.Press?>(null) }
    LaunchedEffect(Unit) { state = Buttons.state() }

    fun apply(setup: ButtonsCore.Setup?) {
        busy = true
        scope.launch {
            problem = if (setup == null) { if (Buttons.off()) null else R.string.auto_btn_failed } else Buttons.set(context, setup)
            state = Buttons.state()
            busy = false
        }
    }

    InfoCard(tr(R.string.auto_btn_title)) {
        Text(tr(R.string.auto_btn_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        val s = state
        val st = s?.status
        when {
            s == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            s.lane == BootScripts.Lane.NO_ROOT -> Text(tr(R.string.auto_root_tool_needs_root), color = theme.mutedText, fontSize = 13.sp)
            st == null -> Text(tr(R.string.auto_bscr_needs_engine), color = theme.mutedText, fontSize = 13.sp)
            else -> {
                val setup = st.setup ?: ButtonsCore.FIRST
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(tr(R.string.auto_btn_switch), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(tr(if (!st.on) R.string.tw_off else if (st.runs) R.string.auto_btn_runs else if (st.noButtons) R.string.auto_btn_no_buttons else R.string.auto_btn_stopped),
                            color = if (st.on && !st.runs) Color(0xFFF87171) else theme.mutedText, fontSize = 12.sp)
                    }
                    Switch(checked = st.on, enabled = !busy, onCheckedChange = { apply(if (it) (if (setup.any) setup else ButtonsCore.FIRST) else null) })
                }
                if (st.on && !st.runs && !st.noButtons) TextButton(enabled = !busy, onClick = { apply(setup) }) {
                    Text(tr(R.string.auto_btn_start), color = theme.accent, fontWeight = FontWeight.Bold)
                }
                if (st.on) {
                    for (p in ButtonsCore.Press.entries) Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !busy) { picking = p }.padding(vertical = 9.dp),
                    ) {
                        Text(pressText(p), color = theme.bodyText, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                        Text(jobText(context, setup.job(p)), color = theme.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(tr(R.string.auto_btn_screen_off), color = theme.bodyText, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                        Switch(checked = setup.screenOff, enabled = !busy, onCheckedChange = { apply(setup.copy(screenOff = it)) })
                    }
                    Text(tr(R.string.auto_btn_note), color = theme.mutedText, fontSize = 12.sp)
                }
            }
        }
        problem?.let { Text(tr(it), color = Color(0xFFF87171), fontSize = 13.sp) }
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = theme.accent)
    }

    picking?.let { p ->
        val setup = state?.status?.setup ?: ButtonsCore.FIRST
        var apps by remember { mutableStateOf<List<Buttons.Choice>?>(null) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { Buttons.apps(context).let { apps = it.orEmpty(); failed = it == null } }
        fun pick(job: String) { picking = null; apply(setup.copy(jobs = setup.jobs + (p to job))) }

        @Composable
        fun Line(text: String, job: String) = Text(
            text, color = if (setup.job(p) == job) theme.accent else Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (setup.job(p) == job) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.fillMaxWidth().clickable { pick(job) }.padding(vertical = 10.dp),
        )
        ScriptDialog(pressText(p), onDismiss = { picking = null }) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(ButtonsCore.JOBS) { Line(jobText(context, it), it) }
                val scripts = state?.scripts.orEmpty()
                if (scripts.isNotEmpty()) item { Text(tr(R.string.auto_btn_your_scripts), color = Color.Gray, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp)) }
                items(scripts) { Line(it, "script:$it") }
                item { Text(tr(R.string.auto_btn_apps), color = Color.Gray, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp)) }
                item {
                    if (apps == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), color = theme.accent)
                    if (failed) Text(tr(R.string.auto_apps_list_failed_reopen), color = Color.Gray, fontSize = 13.sp)
                }
                items(apps.orEmpty()) { Line(it.label, "app:${it.pkg}") }
            }
        }
    }
}
