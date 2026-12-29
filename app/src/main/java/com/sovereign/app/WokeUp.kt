package com.sovereign.app

import android.content.Context
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.launch

/**
 * What woke my phone. Android writes down who turned the screen on and why (battery
 * history) and, since Android 14, what woke the processor from sleep. This only reads
 * those records when asked: no service, nothing kept by Sovereign.
 */
object WokeCore {
    const val COMMAND = "dumpsys batterystats --history 2>/dev/null | grep -E 'screenwake=| (RESET:)?TIME:'; echo @@W; " +
        "dumpsys batterystats --wakeups 2>/dev/null; echo @@A; dumpsys batterystats --checkin 2>/dev/null | grep -F ',l,wua,'; echo @@END"

    enum class By { PICKUP, TAP, POWER, CHARGER, OTHER_YOU, ANDROID, APP }

    /** [time] is null when this Android writes the history without dates. */
    data class Screen(val time: Long?, val uid: Int, val reason: String) {
        val by: By get() = when {
            "PLUGGED" in reason -> By.CHARGER
            reason.startsWith("com.android.systemui:") -> when {
                "pickup" in reason -> By.PICKUP
                "tap" in reason.lowercase() -> By.TAP
                else -> By.OTHER_YOU
            }
            reason == "android.policy:POWER" -> By.POWER
            reason.startsWith("android.policy:") -> By.OTHER_YOU
            uid % 100_000 < 10_000 || reason.startsWith("android.server.") -> By.ANDROID
            else -> By.APP
        }
    }

    /**
     * [sleep]: how often each uid woke the processor in the last day, by what did it
     * ("Alarm", "Wifi", ...). [alarms]: wake-up alarms since the last full charge, only
     * for phones without the first. [woken] counts every wake-up, also the unexplained.
     */
    data class Report(
        val since: Long?, val screens: List<Screen>, val sleep: Map<Int, Map<String, Int>>,
        val woken: Int, val hasSleep: Boolean, val alarms: Map<Int, Int>,
    )

    private val APP_UID = Regex("u([0-9]+)a([0-9]+)")

    /** "u0a743" or "1000"; null for the short-lived uids that no app list knows. */
    fun uid(text: String): Int? = APP_UID.matchEntire(text)?.let { m ->
        val user = m.groupValues[1].toIntOrNull() ?: return null
        val app = m.groupValues[2].toIntOrNull() ?: return null
        user * 100_000 + 10_000 + app
    } ?: text.toIntOrNull()

    private val WHEN = Regex("^\\s*([0-9]{2})-([0-9]{2}) ([0-9]{2}):([0-9]{2}):([0-9]{2})\\.([0-9]{3}) ")
    private val SCREEN = Regex("(?:^|[ +])screenwake=([a-z0-9]+):\"([^\"]*)\"")

    /** The history has no year: a date still to come this year was last year's. */
    fun time(line: String, now: Long, zone: TimeZone = TimeZone.getDefault()): Long? {
        val n = WHEN.find(line)?.groupValues?.drop(1)?.map { it.toInt() } ?: return null
        val c = Calendar.getInstance(zone).apply { timeInMillis = now }
        val year = c.get(Calendar.YEAR)
        fun at(y: Int): Long { c.clear(); c.set(y, n[0] - 1, n[1], n[2], n[3], n[4]); return c.timeInMillis + n[5] }
        return at(year).takeIf { it <= now + 86_400_000L } ?: at(year - 1)
    }

    private val PART = Regex("([A-Za-z_]+) \\[([^\\]]*)\\]")

    fun parse(out: String, now: Long, zone: TimeZone = TimeZone.getDefault()): Report? {
        val lines = out.lines()
        val w = lines.indexOf("@@W"); val a = lines.indexOf("@@A"); val end = lines.indexOf("@@END")
        if (w < 0 || a < w || end < a) return null

        val history = lines.subList(0, w)
        val screens = history.flatMap { line ->
            SCREEN.findAll(line).mapNotNull { m -> uid(m.groupValues[1])?.let { Screen(time(line, now, zone), it, m.groupValues[2]) } }.toList()
        }
        val since = history.mapNotNull { time(it, now, zone) }.minOrNull()

        val sleep = HashMap<Int, HashMap<String, Int>>()
        var woken = 0
        val from = lines.subList(w, a).indexOfFirst { it.trim() == "Wakeup events:" }
        if (from >= 0) {
            var real = false
            for (l in lines.subList(w + from + 1, a).map { it.trim() }) {
                if (l.startsWith("Attribution stats")) break
                // Type 2 is a sleep that did not start: nothing was woken.
                if (l.startsWith("Wakeup{")) { real = "mType=" !in l || "mType=1," in l; if (real) woken++ }
                if (real && l.startsWith("Attribution:")) for (m in PART.findAll(l)) {
                    val by = m.groupValues[2].split(',').mapNotNull { uid(it.trim().substringBefore(' ')) }.toSet()
                    for (u in by) sleep.getOrPut(u) { HashMap() }.merge(m.groupValues[1], 1, Int::plus)
                }
            }
        }

        val alarms = HashMap<Int, Int>()
        for (l in lines.subList(a, end)) {
            val f = l.trim().split(',')
            if (f.getOrNull(3) != "wua") continue
            alarms.merge(f[1].toIntOrNull() ?: continue, f.last().toIntOrNull() ?: continue, Int::plus)
        }
        if (since == null && screens.isEmpty() && from < 0 && alarms.isEmpty()) return null
        return Report(since, screens.reversed(), sleep, woken, from >= 0, if (from >= 0) emptyMap() else alarms)
    }
}

object WokeUp {
    data class Row(
        val app: WakeBlock.App, val screens: List<WokeCore.Screen>, val sleep: Map<String, Int>, val alarms: Int,
    )

    /** [rows] is null when Android didn't give the list of apps. */
    data class Found(val report: WokeCore.Report, val rows: List<Row>?)

    suspend fun scan(context: Context): Found? {
        val report = WokeCore.parse(RootShell.execute(WokeCore.COMMAND), System.currentTimeMillis()) ?: return null
        val screens = report.screens.filter { it.by == WokeCore.By.APP || it.by == WokeCore.By.ANDROID }.groupBy { it.uid }
        val uids = screens.keys + report.sleep.keys + report.alarms.keys
        val apps = (WakeBlock.list(context, uids.associateWith { 0L }) ?: return Found(report, null)).filter { it.uid in uids }.distinctBy { it.uid }
        return Found(report, apps.map { app ->
            val u = app.uid
            Row(app, screens[u].orEmpty(), report.sleep[u].orEmpty(), report.alarms[u] ?: 0)
        }.sortedWith(compareByDescending<Row> { it.screens.size }.thenByDescending { it.sleep.values.sum() + it.alarms }.thenBy { it.app.label.lowercase() }))
    }
}

private fun kindText(kind: String): String = when {
    kind == "Alarm" -> tr(R.string.auto_woke_by_alarm)
    kind == "Wifi" -> tr(R.string.auto_woke_by_wifi)
    kind.startsWith("Cellular") -> tr(R.string.auto_woke_by_cell)
    kind == "Sensor" -> tr(R.string.auto_woke_by_sensor)
    kind == "Sound_trigger" -> tr(R.string.auto_woke_by_sound)
    kind == "Bluetooth" -> tr(R.string.auto_woke_by_bluetooth)
    else -> tr(R.string.auto_woke_by_other)
}

private fun timeText(context: Context, time: Long): String =
    DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL)

/** Boost tab, under Wakelock Detective: what turned the screen on or woke the phone up. */
@Composable
fun WokeUpCard() {
    val theme = currentTheme()
    var open by remember { mutableStateOf(false) }
    InfoCard(tr(R.string.auto_woke_title)) {
        Text(tr(R.string.auto_woke_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { open = true },
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
        ) { Text(tr(R.string.auto_woke_look), fontWeight = FontWeight.Bold, color = theme.buttonText) }
    }
    if (open) WokeDialog { open = false }
}

@Composable
private fun WokeDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var found by remember { mutableStateOf<WokeUp.Found?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf<Int?>(null) }
    var ask by remember { mutableStateOf<WakeBlock.App?>(null) }
    LaunchedEffect(Unit) { WokeUp.scan(context).let { found = it; failed = it == null } }

    fun set(app: WakeBlock.App, block: Boolean) {
        busy = true
        scope.launch {
            if (!WakeBlock.set(context, app.pkg, block)) Toast.makeText(context, context.getString(R.string.auto_wake_failed), Toast.LENGTH_LONG).show()
            else found = found?.let { f -> f.copy(rows = f.rows?.map { if (it.app.pkg == app.pkg) it.copy(app = it.app.copy(blocked = block)) else it }) }
            busy = false
        }
    }

    ScriptDialog(tr(R.string.auto_woke_title), onDismiss) {
        val f = found
        if (failed) Text(tr(R.string.auto_woke_failed), color = Color.Gray, fontSize = 13.sp)
        else if (f == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        else {
            val r = f.report
            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    val count = r.screens.groupingBy { it.by }.eachCount()
                    r.since?.let { Text(tr(R.string.auto_woke_since, timeText(context, it)), color = Color.Gray, fontSize = 12.sp) }
                    Text(tr(R.string.auto_woke_screen_total, r.screens.size), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                    for ((by, text) in listOf(
                        WokeCore.By.PICKUP to R.string.auto_woke_pickup, WokeCore.By.TAP to R.string.auto_woke_tap,
                        WokeCore.By.POWER to R.string.auto_woke_power, WokeCore.By.CHARGER to R.string.auto_woke_charger,
                        WokeCore.By.OTHER_YOU to R.string.auto_woke_other_you, WokeCore.By.ANDROID to R.string.auto_woke_android,
                        WokeCore.By.APP to R.string.auto_woke_apps,
                    )) count[by]?.let {
                        Text(tr(text, it), color = if (by == WokeCore.By.APP) Color(0xFFFBBF24) else Color(0xFFD4D4D8), fontSize = 13.sp)
                    }
                    if (r.hasSleep) Text(tr(R.string.auto_woke_sleep_total, r.woken), color = Color(0xFFD4D4D8), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                    Text(tr(R.string.auto_woke_who), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
                    Text(tr(if (f.rows == null) R.string.auto_apps_list_failed_reopen else if (f.rows.isEmpty()) R.string.auto_woke_none else R.string.auto_woke_who_desc), color = Color.Gray, fontSize = 12.sp)
                }
                items(f.rows.orEmpty(), key = { it.app.uid }) { row ->
                    val app = row.app
                    Column(modifier = Modifier.fillMaxWidth().clickable { expanded = if (expanded == app.uid) null else app.uid }.padding(vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(app.label, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (row.screens.isNotEmpty()) Text(tr(R.string.auto_woke_screen_times, row.screens.size), color = Color(0xFFFBBF24), fontSize = 12.sp)
                                if (row.sleep.isNotEmpty()) Text(tr(R.string.auto_woke_sleep_times, row.sleep.values.sum()), color = Color.Gray, fontSize = 12.sp)
                                if (row.alarms > 0) Text(tr(R.string.auto_woke_alarm_times, row.alarms), color = Color.Gray, fontSize = 12.sp)
                            }
                            if (app.can) Text(
                                tr(if (app.blocked) R.string.auto_wake_blocked else R.string.auto_wake_block),
                                color = if (app.blocked) Color(0xFFFCA5A5) else Color(0xFFD4D4D8), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (app.blocked) Color(0xFF7F1D1D) else Color(0xFF2A2A35))
                                    .clickable(enabled = !busy) { if (app.blocked) set(app, false) else ask = app }.padding(horizontal = 10.dp, vertical = 6.dp),
                            ) else Text(tr(if (app.system) R.string.auto_wake_system else R.string.auto_wake_needed), color = Color.Gray, fontSize = 12.sp)
                        }
                        if (expanded == app.uid) Column(modifier = Modifier.padding(start = 8.dp, top = 4.dp)) {
                            for ((kind, n) in row.sleep.entries.sortedByDescending { it.value }) Text("${kindText(kind)}: $n", color = Color(0xFFD4D4D8), fontSize = 12.sp)
                            for (s in row.screens.take(15)) Text(
                                listOfNotNull(s.time?.let { timeText(context, it) }, s.reason).joinToString(" · "),
                                color = Color(0xFFD4D4D8), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(12.dp)) }
            }
        }
    }
    ask?.let { app ->
        ConfirmActionDialog(
            title = app.label, message = tr(R.string.auto_wake_confirm), confirmText = tr(R.string.auto_wake_block),
            onConfirm = { ask = null; set(app, true) }, onDismiss = { ask = null },
        )
    }
}
