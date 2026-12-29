package com.sovereign.app

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Process
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The blocker in Wakelock Detective. Guides tell people to set the WAKE_LOCK app-op to
 * "ignore", but Android only writes that op down and never acts on it (Notifier.java:
 * "need to deal with disabled operations"). What does work is Android's own background
 * limit, the one behind "Restricted" in the battery settings: the app can't run, and so
 * can't hold the phone awake, unless it is open. It survives a restart, and Android's
 * settings show it too.
 */
object WakeCore {
    const val STATS_COMMAND = "dumpsys batterystats --checkin | grep -E '^[0-9]+,[0-9]+,l,a?wl,'"
    fun blockedCommand(user: Int) = "cmd appops query-op --user $user RUN_ANY_IN_BACKGROUND ignore"

    /** Milliseconds each uid kept the processor awake since the last full charge. */
    fun parse(checkin: String): Map<Int, Long> {
        val total = HashMap<Int, Long>()
        val summed = HashMap<Int, Long>()
        for (line in checkin.lineSequence()) {
            val f = line.trim().split(',')
            val uid = f.getOrNull(1)?.toIntOrNull() ?: continue
            when (f.getOrNull(3)) {
                // Overlapping wakelocks counted once.
                "awl" -> total[uid] = f.getOrNull(4)?.toLongOrNull() ?: 0L
                // name, full ms,f,5 fields, partial ms,p,...
                "wl" -> {
                    val p = f.indexOf("p")
                    if (p > 4) summed[uid] = (summed[uid] ?: 0L) + (f[p - 1].toLongOrNull() ?: 0L)
                }
            }
        }
        return (total.keys + summed.keys).associateWith { total[it]?.takeIf { t -> t > 0 } ?: summed[it] ?: 0L }.filterValues { it > 0 }
    }

    fun parseBlocked(out: String): Set<String> =
        out.lineSequence().map { it.trim() }.filter(FirewallCore::validPackage).toSet()

    /**
     * An app that may ignore battery saving is let through by Android even when limited,
     * so that has to go too; [exempt] says whether it had that.
     */
    fun command(pkg: String, user: Int, block: Boolean, exempt: Boolean, old: Boolean): String {
        val mode = if (block) "ignore" else "default"
        val ops = listOfNotNull("RUN_ANY_IN_BACKGROUND", "RUN_IN_BACKGROUND".takeIf { old })
        return ops.joinToString(" && ") { "cmd appops set --user $user $pkg $it $mode" } +
            (if (exempt) " && cmd deviceidle whitelist ${if (block) "-" else "+"}$pkg >/dev/null" else "") +
            // The limit keeps things from starting; what already runs with a notification has to be
            // closed. stop-app came with Android 13 and, unlike force-stop, leaves the app's alarms alone.
            (if (block) " && { cmd activity stop-app --user $user $pkg || cmd activity make-uid-idle --user $user $pkg; true; } >/dev/null 2>&1" else "") + " && echo @@OK"
    }

    fun parseExempt(out: String): Set<String> =
        out.lineSequence().mapNotNull { l -> l.trim().split(',').takeIf { it.size == 3 && it[0] == "user" }?.get(1) }.toSet()
}

object WakeBlock {
    private const val EXEMPT_PREF = "wake_block_was_exempt"

    /** [can]: the user may limit it. Parts of the system and the apps the phone needs are only shown. */
    data class App(val pkg: String, val label: String, val uid: Int, val awake: Long, val blocked: Boolean, val can: Boolean, val system: Boolean)

    private val user get() = Process.myUid() / 100_000

    private fun needed(c: Context): Set<String> = setOfNotNull(
        c.packageName,
        runCatching { (c.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).defaultDialerPackage }.getOrNull(),
        runCatching { Telephony.Sms.getDefaultSmsPackage(c) }.getOrNull(),
        runCatching { Settings.Secure.getString(c.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/') }.getOrNull(),
        runCatching { c.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName }.getOrNull(),
    )

    private suspend fun blocked(): Set<String> = WakeCore.parseBlocked(RootShell.execute(WakeCore.blockedCommand(user)))

    suspend fun scan(context: Context): List<App>? =
        list(context, WakeCore.parse(RootShell.execute(WakeCore.STATS_COMMAND)))

    /** The apps behind these uids, plus every blocked one. Null when Android didn't give the list of apps. */
    suspend fun list(context: Context, awake: Map<Int, Long>): List<App>? = withContext(Dispatchers.IO) {
        val off = blocked()
        val needed = needed(context)
        val pm = context.packageManager
        InstalledApps.apps(context)?.filter { it.uid in awake || it.packageName in off }?.map { ai ->
            val system = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            App(
                ai.packageName, pm.getApplicationLabel(ai).toString(), ai.uid, awake[ai.uid] ?: 0L, ai.packageName in off,
                can = ai.packageName in off || !system && ai.packageName !in needed, system = system,
            )
        }?.let(::oneLineEach)?.sortedWith(compareByDescending<App> { it.awake }.thenBy { it.label.lowercase() })
    }

    /** Android counts per uid, and parts of the system share one: a line for each would show the same time again and again. */
    fun oneLineEach(apps: List<App>): List<App> {
        val (own, shared) = apps.partition { it.can }
        return own + shared.groupBy { it.uid }.values.map { same -> same.firstOrNull { it.pkg == "android" } ?: same.minBy { it.pkg.length } }
    }

    /** Asks Android afterwards: true only when it really changed. */
    suspend fun set(context: Context, pkg: String, block: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (!FirewallCore.validPackage(pkg)) return@withContext false
        val prefs = context.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
        val was = prefs.getStringSet(EXEMPT_PREF, emptySet())!!
        val exempt = if (block) pkg in WakeCore.parseExempt(RootShell.execute("cmd deviceidle whitelist")) else pkg in was
        // Remembered first, so it can be given back whatever happens next.
        if (block && exempt) prefs.edit().putStringSet(EXEMPT_PREF, was + pkg).commit()
        val old = try { context.packageManager.getApplicationInfo(pkg, 0).targetSdkVersion < 26 } catch (_: Exception) { false }
        RootShell.execute(WakeCore.command(pkg, user, block, exempt, old))
        val ok = (pkg in blocked()) == block
        if (ok && !block) prefs.edit().putStringSet(EXEMPT_PREF, was - pkg).commit()
        ok
    }
}

@Composable
private fun awakeText(ms: Long): String {
    val min = ms / 60_000
    return when {
        ms == 0L -> tr(R.string.auto_wake_nothing)
        min >= 60 -> tr(R.string.auto_wake_hours, min / 60, min % 60)
        min >= 1 -> tr(R.string.auto_wake_minutes, min)
        else -> tr(R.string.auto_wake_seconds, maxOf(1, ms / 1000))
    }
}

/** The apps part of Wakelock Detective; [round] goes up with every scan. */
@Composable
fun WakeBlockList(round: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var apps by remember { mutableStateOf<List<WakeBlock.App>?>(null) }
    var ask by remember { mutableStateOf<WakeBlock.App?>(null) }
    var busy by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf(false) }

    var failed by remember { mutableStateOf(false) }

    suspend fun load() {
        failed = false
        apps = WakeBlock.scan(context)
        failed = apps == null
    }
    LaunchedEffect(round) { load() }

    fun set(app: WakeBlock.App, block: Boolean) {
        busy = true
        scope.launch {
            if (!WakeBlock.set(context, app.pkg, block)) Toast.makeText(context, context.getString(R.string.auto_wake_failed), Toast.LENGTH_LONG).show()
            load()
            busy = false
        }
    }

    Text(tr(R.string.auto_wake_apps), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    Text(tr(R.string.auto_wake_apps_desc), color = theme.mutedText, fontSize = 12.sp)
    val list = apps
    if (failed) Text(tr(R.string.auto_apps_list_failed), color = theme.mutedText, fontSize = 13.sp, modifier = Modifier.clickable { scope.launch { load() } }.padding(vertical = 6.dp))
    else if (busy || list == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), color = theme.accent)
    if (list == null) return
    if (list.isEmpty()) Text(tr(R.string.auto_wake_none), color = theme.mutedText, fontSize = 13.sp)
    // A limited app stays in sight, also when it kept the phone awake for no time.
    val shown = if (all) list else list.filterIndexed { i, a -> i < 8 || a.blocked }
    for (app in shown) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(app.label, color = theme.bodyText, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(awakeText(app.awake), color = theme.mutedText, fontSize = 12.sp)
            }
            if (app.can) Text(
                tr(if (app.blocked) R.string.auto_wake_blocked else R.string.auto_wake_block),
                color = if (app.blocked) Color(0xFFFCA5A5) else Color(0xFFD4D4D8), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (app.blocked) Color(0xFF7F1D1D) else Color(0xFF2A2A35))
                    .clickable(enabled = !busy) { if (app.blocked) set(app, false) else ask = app }.padding(horizontal = 10.dp, vertical = 6.dp),
            ) else Text(tr(if (app.system) R.string.auto_wake_system else R.string.auto_wake_needed), color = theme.mutedText, fontSize = 12.sp)
        }
    }
    if (list.size > shown.size || all) Text(
        tr(if (all) R.string.auto_wake_less else R.string.auto_wake_more), color = theme.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clickable { all = !all }.padding(vertical = 8.dp),
    )
    Spacer(modifier = Modifier.height(8.dp))

    ask?.let { app ->
        ConfirmActionDialog(
            title = app.label, message = tr(R.string.auto_wake_confirm), confirmText = tr(R.string.auto_wake_block),
            onConfirm = { ask = null; set(app, true) }, onDismiss = { ask = null },
        )
    }
}
