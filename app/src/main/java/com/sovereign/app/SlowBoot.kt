package com.sovereign.app

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Slow Boot Finder: how long the phone took to start, and what took the time.
 *
 * Everything comes from records Android and Magisk keep anyway. They fade (the logs are
 * overwritten within hours), so after each start Sovereign leaves one small file with
 * them: a detached root command that waits a minute and ends. What an app cost is the
 * processor time it had used by then, which only means "during the start" while it is
 * fresh; a file made later leaves that part out.
 */
object SlowBootCore {
    const val DIR = "/data/adb/sovereign/boottime"
    private const val KEEP = 12
    /** Seconds after the start at which the apps are measured. */
    const val SETTLE = 60

    /** Writes this start's file, unless it is there already. [wait]: called while the phone starts. */
    fun collect(wait: Boolean): String {
        val body = "D=$DIR; mkdir -p \$D; chmod 700 \$D; id=\$(cat /proc/sys/kernel/random/boot_id); f=\$D/\$id; " +
            "[ -s \$f.txt ] && exit 0; mkdir \$f.lock 2>/dev/null || exit 0; " +
            (if (wait) "sleep $SETTLE; " else "") +
            "{ echo \"@@AT|\$(date +%s)|\$(cut -d' ' -f1 /proc/uptime)\"; " +
            "for p in ro.boottime.init ro.boottime.zygote ro.boottime.bootanim; do echo \"@@P|\$p|\$(getprop \$p)\"; done; " +
            "echo @@BOOTSTAT; bootstat -p 2>/dev/null | grep -E '^(boot_complete|boottime.bootloader.total)[[:space:]]'; " +
            "echo @@EVENTS; logcat -b events -d 2>/dev/null | grep boot_progress_; " +
            "echo @@MAGISK; for l in /cache/magisk.log /data/cache/magisk.log; do [ -s \$l ] && { grep -E ' : (\\*|[^ ]+: exec)' \$l | head -n 300; break; }; done; " +
            "echo @@CPU; if [ -r /proc/uid_cputime/show_uid_stat ]; then sed 's/^/u /' /proc/uid_cputime/show_uid_stat; else ps -A -o UID,TIME+ | sed 's/^/p /'; fi; " +
            "echo @@END; } > \$f.tmp; mv \$f.tmp \$f.txt; rmdir \$f.lock; ls -t \$D/*.txt | tail -n +${KEEP + 1} | while read o; do rm -f \"\$o\"; done"
        return "(" + body + ")"
    }

    /** At boot: detached, so neither the app nor the start waits for it. A leftover lock is from a start that was cut short. */
    fun startCommand(): String =
        "rmdir $DIR/*.lock 2>/dev/null; (setsid sh -c ${SovBind.q(collect(true))} >/dev/null 2>&1 </dev/null &); true"

    fun readCommand(): String = collect(false) + "; for f in \$(ls -t $DIR/*.txt 2>/dev/null); do echo \"@@FILE|\${f##*/}\"; cat \$f; done; echo \"@@NOW|\$(cat /proc/sys/kernel/random/boot_id)\"; ls -d $DIR/*.lock 2>/dev/null | sed 's/^/@@LOCK|/'"

    enum class Part { BOOTLOADER, KERNEL, SYSTEM, ANDROID, LAST }

    /**
     * One start. [parts] in milliseconds, in order. [modules]: how long each module's
     * script held the start. [cpu]: processor milliseconds per uid, empty when it was
     * measured too late to be about the start.
     */
    data class Start(val id: String, val time: Long, val total: Long, val parts: List<Pair<Part, Long>>, val modules: List<Pair<String, Long>>, val cpu: Map<Int, Long>)

    data class History(val starts: List<Start>, val current: Start?, val measuring: Boolean)

    fun parse(out: String, zone: TimeZone = TimeZone.getDefault()): History {
        val lines = out.lines()
        val now = lines.lastOrNull { it.startsWith("@@NOW|") }?.substringAfter('|')?.trim()
        val starts = mutableListOf<Start>()
        var i = 0
        while (i < lines.size) {
            if (!lines[i].startsWith("@@FILE|")) { i++; continue }
            val id = lines[i].substringAfter('|').trim().removeSuffix(".txt")
            val to = (i + 1 until lines.size).firstOrNull { lines[it].startsWith("@@FILE|") || lines[it].startsWith("@@NOW|") } ?: lines.size
            start(id, lines.subList(i + 1, to), zone)?.let { starts += it }
            i = to
        }
        starts.sortByDescending { it.time }
        return History(starts, starts.firstOrNull { it.id == now }, now != null && lines.any { it.startsWith("@@LOCK|") && now in it })
    }

    private val MAGISK = Regex("^([0-9]{2})-([0-9]{2}) ([0-9]{2}):([0-9]{2}):([0-9]{2})\\.([0-9]{3}) .*? : (.*)$")

    private fun start(id: String, l: List<String>, zone: TimeZone): Start? {
        if (l.none { it.trim() == "@@END" }) return null
        fun section(name: String) = l.dropWhile { it.trim() != "@@$name" }.drop(1).takeWhile { !it.startsWith("@@") }
        val at = l.firstOrNull { it.startsWith("@@AT|") }?.trim()?.split('|') ?: return null
        val wall = at.getOrNull(1)?.toLongOrNull() ?: return null
        val up = at.getOrNull(2)?.toDoubleOrNull() ?: return null
        fun prop(p: String) = l.firstOrNull { it.startsWith("@@P|$p|") }?.trim()?.substringAfterLast('|')?.toLongOrNull()?.takeIf { it > 0 }?.div(1_000_000)
        val stat = section("BOOTSTAT").mapNotNull { s -> s.trim().split(Regex("\\s+")).takeIf { it.size == 2 }?.let { it[0] to (it[1].toLongOrNull() ?: 0L) } }.toMap()
        val events = section("EVENTS").mapNotNull { e -> Regex("(boot_progress_[a-z_]+): *\\[?([0-9]+)").find(e)?.let { it.groupValues[1] to it.groupValues[2].toLong() } }.toMap()

        val init = prop("ro.boottime.init")
        val zygote = prop("ro.boottime.zygote") ?: events["boot_progress_start"]
        // Older versions write whole seconds here. No phone starts within half a second.
        val done = stat["boot_complete"]?.takeIf { it > 0 }?.let { if (it < 500) it * 1000 else it } ?: events["boot_progress_enable_screen"] ?: return null
        val loader = stat["boottime.bootloader.total"]?.takeIf { it in 1..300_000 } ?: 0L
        val apps = events["boot_progress_ams_ready"]
        val marks = listOf(Part.KERNEL to init, Part.SYSTEM to zygote, Part.ANDROID to apps, Part.LAST to done)
        val parts = mutableListOf<Pair<Part, Long>>()
        if (loader > 0) parts += Part.BOOTLOADER to loader
        var from = 0L
        for ((part, end) in marks) if (end != null && end in from..done) { parts += part to end - from; from = end }

        return Start(id, wall * 1000 - (up * 1000).toLong(), loader + done, parts, modules(section("MAGISK"), wall * 1000, zygote?.let { wall * 1000 - (up * 1000).toLong() + it }, zone), if (up <= done / 1000.0 + SETTLE * 4) cpu(section("CPU")) else emptyMap())
    }

    /**
     * Magisk runs the early scripts one after the other and writes down when each begins,
     * so the next line tells when it was done. After the last one that line comes late; it was
     * certainly done when Android itself started, at [android]: these times are "at most".
     * Later scripts run side by side and hold nothing up.
     */
    private fun modules(log: List<String>, now: Long, android: Long?, zone: TimeZone): List<Pair<String, Long>> {
        val c = Calendar.getInstance(zone).apply { timeInMillis = now }
        val year = c.get(Calendar.YEAR)
        val rows = log.mapNotNull { line ->
            val g = MAGISK.find(line.trim())?.groupValues ?: return@mapNotNull null
            c.clear(); c.set(year, g[1].toInt() - 1, g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt())
            (c.timeInMillis + g[6].toInt()) to g[7]
        }
        val sum = LinkedHashMap<String, Long>()
        for (n in 0 until rows.size - 1) {
            val m = Regex("^(.+): exec \\[post-fs-data(\\.sh)?]").find(rows[n].second) ?: continue
            // A clock that was set during the start makes the two times strangers to each other.
            val end = android?.takeIf { it in rows[n].first..rows[n + 1].first } ?: rows[n + 1].first
            val took = end - rows[n].first
            if (took in 0..120_000) sum.merge(m.groupValues[1], took, Long::plus)
        }
        return sum.toList().sortedByDescending { it.second }
    }

    private fun cpu(rows: List<String>): Map<Int, Long> {
        val sum = HashMap<Int, Long>()
        for (r in rows.map { it.trim() }) {
            val p = r.split(Regex("[\\s:]+"))
            when (p.getOrNull(0)) {
                "u" -> if (p.size >= 4) sum.merge(p[1].toIntOrNull() ?: continue, ((p[2].toLongOrNull() ?: continue) + (p[3].toLongOrNull() ?: continue)) / 1000, Long::plus)
                // "p 10089   0:02.17", hours in front when it needs them
                "p" -> {
                    val t = r.removePrefix("p ").trim().split(Regex("\\s+"))
                    val clock = t.getOrNull(1)?.split(':') ?: continue
                    val sec = clock.last().toDoubleOrNull() ?: continue
                    val min = clock.dropLast(1).fold(0L) { a, b -> a * 60 + (b.toLongOrNull() ?: 0) }
                    sum.merge(t[0].toIntOrNull() ?: continue, min * 60_000 + (sec * 1000).toLong(), Long::plus)
                }
            }
        }
        return sum
    }

    /** The usual time of the other starts (the middle one); null with fewer than three. */
    fun usual(h: History): Long? = h.starts.filter { it.id != h.current?.id }.map { it.total }.sorted().takeIf { it.size >= 3 }?.let { it[it.size / 2] }
}

object SlowBoot {
    data class App(val label: String, val ms: Long)
    /** [apps] null when Android didn't give the list of apps. */
    data class Found(val history: SlowBootCore.History, val apps: List<App>?)

    /** Called once per start (SuAccessReceiver). */
    suspend fun atBoot() = withContext(Dispatchers.IO) { if (ForeignRoot.isRooted()) ForeignRoot.execute(SlowBootCore.startCommand()) }

    /** Null without root. */
    suspend fun scan(context: Context): Found? = withContext(Dispatchers.IO) {
        if (!ForeignRoot.isRooted()) return@withContext null
        val h = SlowBootCore.parse(ForeignRoot.execute(SlowBootCore.readCommand())?.output.orEmpty())
        val cpu = h.current?.cpu.orEmpty().filter { it.key % 100_000 >= 10_000 && it.value >= 300 }
        if (cpu.isEmpty()) return@withContext Found(h, emptyList())
        val pm = context.packageManager
        val names = InstalledApps.apps(context)?.groupBy { it.uid } ?: return@withContext Found(h, null)
        Found(h, cpu.mapNotNull { (uid, ms) ->
            val app = names[uid]?.minByOrNull { it.packageName.length } ?: return@mapNotNull null
            if (app.packageName == context.packageName) null else App(pm.getApplicationLabel(app).toString(), ms)
        }.sortedByDescending { it.ms }.take(15))
    }
}

private fun sec(ms: Long): String = tr(R.string.auto_slow_sec, String.format(java.util.Locale.getDefault(), if (ms < 10_000) "%.1f" else "%.0f", ms / 1000.0))

private fun partText(p: SlowBootCore.Part): String = tr(when (p) {
    SlowBootCore.Part.BOOTLOADER -> R.string.auto_slow_loader
    SlowBootCore.Part.KERNEL -> R.string.auto_slow_kernel
    SlowBootCore.Part.SYSTEM -> R.string.auto_slow_system
    SlowBootCore.Part.ANDROID -> R.string.auto_slow_android
    SlowBootCore.Part.LAST -> R.string.auto_slow_last
})

/** Boost tab: how long the phone took to start, and why. */
@Composable
fun SlowBootCard() {
    val theme = currentTheme()
    var open by remember { mutableStateOf(false) }
    InfoCard(tr(R.string.auto_slow_title)) {
        Text(tr(R.string.auto_slow_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { open = true },
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
        ) { Text(tr(R.string.auto_slow_look), fontWeight = FontWeight.Bold, color = theme.buttonText) }
    }
    if (open) SlowBootDialog { open = false }
}

@Composable
private fun SlowBootDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val theme = currentTheme()
    var found by remember { mutableStateOf<SlowBoot.Found?>(null) }
    var noRoot by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { SlowBoot.scan(context).let { found = it; noRoot = it == null } }

    @Composable
    fun Head(text: String) = Text(text, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))

    @Composable
    fun Bar(label: String, ms: Long, most: Long, color: Color) = Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row {
            Text(label, color = Color(0xFFD4D4D8), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
            Text(sec(ms), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Box(modifier = Modifier.fillMaxWidth().padding(top = 3.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFF2A2A35))) {
            Box(modifier = Modifier.fillMaxWidth((ms.toFloat() / most.coerceAtLeast(1)).coerceIn(0.01f, 1f)).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color))
        }
    }

    ScriptDialog(tr(R.string.auto_slow_title), onDismiss) {
        val f = found
        val s = f?.history?.current
        if (noRoot) Text(tr(R.string.auto_root_tool_needs_root), color = Color.Gray, fontSize = 13.sp)
        else if (f == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        else if (s == null) Text(tr(if (f.history.measuring) R.string.auto_slow_measuring else R.string.auto_slow_nothing), color = Color.Gray, fontSize = 13.sp)
        else LazyColumn(modifier = Modifier.fillMaxSize()) {
            item {
                Text(tr(R.string.auto_slow_took), color = Color.Gray, fontSize = 12.sp)
                Text(sec(s.total), color = theme.accent, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                SlowBootCore.usual(f.history)?.let { u ->
                    val more = s.total - u
                    Text(
                        if (more > 3000) tr(R.string.auto_slow_slower, sec(more)) else if (more < -3000) tr(R.string.auto_slow_faster, sec(-more)) else tr(R.string.auto_slow_usual),
                        color = if (more > 3000) Color(0xFFFBBF24) else Color(0xFFD4D4D8), fontSize = 13.sp,
                    )
                }
                Head(tr(R.string.auto_slow_parts))
                val most = s.parts.maxOfOrNull { it.second } ?: 1
                for ((p, ms) in s.parts) Bar(partText(p), ms, most, if (ms == most) Color(0xFFFBBF24) else theme.accent)

                Head(tr(R.string.auto_slow_modules))
                if (s.modules.isEmpty()) Text(tr(R.string.auto_slow_modules_none), color = Color.Gray, fontSize = 12.sp)
                else {
                    Text(tr(R.string.auto_slow_modules_desc), color = Color.Gray, fontSize = 12.sp)
                    for ((m, ms) in s.modules) Bar(m, ms, s.modules.first().second, if (ms >= 2000) Color(0xFFF87171) else theme.accent)
                }

                Head(tr(R.string.auto_slow_apps))
                when {
                    f.apps == null -> Text(tr(R.string.auto_apps_list_failed_reopen), color = Color.Gray, fontSize = 12.sp)
                    s.cpu.isEmpty() -> Text(tr(R.string.auto_slow_apps_late), color = Color.Gray, fontSize = 12.sp)
                    f.apps.isEmpty() -> Text(tr(R.string.auto_slow_apps_none), color = Color.Gray, fontSize = 12.sp)
                    else -> {
                        Text(tr(R.string.auto_slow_apps_desc), color = Color.Gray, fontSize = 12.sp)
                        for (a in f.apps) Bar(a.label, a.ms, f.apps.first().ms, theme.accent)
                    }
                }

                if (f.history.starts.size > 1) {
                    Head(tr(R.string.auto_slow_before))
                    val longest = f.history.starts.maxOf { it.total }
                    for (one in f.history.starts) Bar(
                        DateUtils.formatDateTime(context, one.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL),
                        one.total, longest, if (one.id == s.id) theme.accent else Color(0xFF6B7280),
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}
