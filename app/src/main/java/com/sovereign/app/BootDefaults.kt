package com.sovereign.app

import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The ready-made boot scripts. The scripts are files in assets/boot; here are the
 * commands around them. They live next to the user's own scripts and run the same way
 * (ScriptsCore), each with its choices in "<name>.conf".
 */
object DefaultsCore {
    const val SETTINGS = "sov-settings"
    const val APPS = "sov-apps"
    const val CHARGE = "sov-charge"
    const val PERF = "sov-perf"
    const val LOGS = "sov-logs"
    val ALL = listOf(SETTINGS, APPS, CHARGE, PERF, LOGS)

    val CHARGE_LEVELS = listOf(80, 85, 90)
    private const val DIR = ScriptsCore.DIR
    private val PKG = Regex("^[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+$")
    private val MODE = Regex("^[A-Za-z0-9_-]{1,32}$")

    fun validPackage(p: String) = PKG.matches(p)

    /** What the phone offers and what was chosen. [charge]: the level in use now, null without a control. */
    data class Extra(
        val conf: Map<String, String> = emptyMap(), val charge: Int? = null,
        val governors: List<String> = emptyList(), val schedulers: List<String> = emptyList(),
    ) {
        val apps: List<String> get() = conf[APPS].orEmpty().lines().map { it.trim() }.filter { validPackage(it) }
        val chargeLevel: Int? get() = conf[CHARGE]?.trim()?.toIntOrNull()
        val governor: String? get() = choice("gov")
        val scheduler: String? get() = choice("io")
        private fun choice(key: String) = conf[PERF].orEmpty().lines().firstOrNull { it.startsWith("$key ") }?.substringAfter(' ')?.trim()
    }

    fun extraCommand(): String =
        ALL.joinToString("; ") { "[ -f $DIR/$it.conf ] && echo \"@@C|$it|\$(base64 $DIR/$it.conf | tr -d '\\n')\"" } +
            "; for f in /sys/devices/platform/google,charger/charge_stop_level /sys/class/power_supply/*/charge_control_end_threshold; do " +
            "[ -f \"\$f\" ] && { echo \"@@CHG|\$(cat \"\$f\")\"; break; }; done; " +
            "echo \"@@GOV|\$(cat /sys/devices/system/cpu/cpufreq/policy0/scaling_available_governors 2>/dev/null)\"; " +
            "for f in /sys/block/sd?/queue/scheduler /sys/block/mmcblk?/queue/scheduler; do " +
            "[ -f \"\$f\" ] && { echo \"@@IO|\$(cat \"\$f\")\"; break; }; done; true"

    fun parseExtra(out: String): Extra {
        val lines = out.lines().map { it.trim() }
        fun v(key: String) = lines.firstOrNull { it.startsWith("@@$key|") }?.substringAfter('|')
        fun words(s: String?) = s.orEmpty().replace("[", "").replace("]", "").split(' ').filter { MODE.matches(it) }
        val conf = lines.filter { it.startsWith("@@C|") }.mapNotNull { l ->
            val p = l.split('|')
            if (p.size != 3 || p[1] !in ALL) null
            else runCatching { p[1] to String(java.util.Base64.getDecoder().decode(p[2])) }.getOrNull()
        }.toMap()
        return Extra(
            conf, v("CHG")?.toIntOrNull()?.takeIf { it in 1..100 },
            // "userspace" hands the speed to a program that isn't there: the processor would stay stuck.
            words(v("GOV")).filter { it != "userspace" }, words(v("IO")),
        )
    }

    fun perfConf(governor: String?, scheduler: String?): String {
        require(listOfNotNull(governor, scheduler).all { MODE.matches(it) })
        return listOfNotNull(governor?.let { "gov $it" }, scheduler?.let { "io $it" }).joinToString("") { "$it\n" }
    }

    fun appsConf(apps: Collection<String>): String {
        require(apps.all { validPackage(it) })
        return apps.distinct().sorted().joinToString("") { "$it\n" }
    }

    /** Sets a script up with its choices. The switch is left as it is. */
    fun installCommand(id: String, script: String, conf: String? = null): String {
        require(id in ALL)
        return "${ScriptsCore.SETUP} && ${ScriptsCore.put(script, "$DIR/$id.sh", "0700")}" +
            (if (conf != null) " && ${ScriptsCore.put(conf, "$DIR/$id.conf", "0600")}" else "")
    }

    /** Runs [id] with [arg] now and keeps its output, as after a start. The result is in "$r". */
    private fun with(id: String, arg: String) =
        "date +%s > $DIR/$id.time; sh $DIR/$id.sh $arg > $DIR/$id.log 2>&1 </dev/null; r=\$?; echo \$r > $DIR/$id.rc; "

    /** Switches a script on. What it can do right away is done now, not only at the next start. */
    fun onCommand(id: String, script: String, conf: String? = null): String =
        installCommand(id, script, conf) + " && { " + when (id) {
            // On only when the phone really took it.
            CHARGE, PERF -> with(id, "") + "[ \$r = 0 ] || { rm -f $DIR/$id.on; echo @@REFUSED; false; } && "
            SETTINGS -> with(id, "save")
            APPS -> with(id, "")
            else -> ""
        } + "touch $DIR/$id.on && sync && echo @@OK; }"

    /** Switches it off, and gives charging and speed back to the phone. */
    fun offCommand(id: String): String {
        require(id in ALL)
        val undo = when (id) {
            CHARGE -> with(id, "100")
            PERF -> with(id, "off")
            else -> ""
        }
        return "rm -f $DIR/$id.on; [ -f $DIR/$id.sh ] && { $undo true; }; sync; [ ! -f $DIR/$id.on ] && echo @@OK"
    }

    /** One line per script that is on: "@@M|<name>|<md5>", and one for the script that starts them. */
    fun sumsCommand(): String =
        "for f in $DIR/sov-*.on; do [ -f \"\$f\" ] || continue; s=\${f%.on}; echo \"@@M|\${s##*/}|\$(md5sum < \$s.sh | cut -c1-32)\"; done; " +
            "[ -f ${ScriptsCore.BOOT_PATH} ] && echo \"@@M|boot|\$(md5sum < ${ScriptsCore.BOOT_PATH} | cut -c1-32)\"; true"

    fun parseSums(out: String): Map<String, String> =
        out.lines().map { it.trim().split('|') }.filter { it.size == 3 && it[0] == "@@M" }.associate { it[1] to it[2] }

    fun forgetCommand(pkg: String): String {
        require(validPackage(pkg))
        return "[ -f $DIR/$APPS.conf ] && sed -i '/^${pkg.replace(".", "\\.")}\$/d' $DIR/$APPS.conf; echo @@OK"
    }

    /** Uses [percent] now; the boot script follows when it is on, so a restart doesn't undo the choice. */
    fun chargeCommand(script: String, percent: Int): String {
        require(percent in 50..100)
        val follow = if (percent < 100) "[ -f $DIR/$CHARGE.on ] && echo $percent > $DIR/$CHARGE.conf" else "rm -f $DIR/$CHARGE.on"
        return "echo ${SovBind.b64(script)} | base64 -d | sh -s $percent && { $follow; echo @@OK; }"
    }
}

object BootDefaults {
    fun script(context: Context, id: String): String =
        context.assets.open("boot/$id.sh").use { String(it.readBytes()) }

    /** After an app update: the scripts that are on get this version's text. */
    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        if (!ForeignRoot.isRooted()) return@withContext
        val have = DefaultsCore.parseSums(ForeignRoot.execute(DefaultsCore.sumsCommand())?.output.orEmpty())
        if (have.isEmpty()) return@withContext
        fun md5(s: String) = java.security.MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        if (have["boot"] != md5(ScriptsCore.BOOT_SCRIPT)) ForeignRoot.execute(ScriptsCore.SETUP)
        for (id in DefaultsCore.ALL) {
            val text = script(context, id)
            if (have[id] != null && have[id] != md5(text)) ForeignRoot.execute(DefaultsCore.installCommand(id, text))
        }
    }

    /** Unfrozen for good in Sovereign, so it shouldn't be frozen again at the next start. */
    suspend fun forgetApp(pkg: String) = withContext(Dispatchers.IO) {
        if (DefaultsCore.validPackage(pkg) && ForeignRoot.isRooted()) ForeignRoot.execute(DefaultsCore.forgetCommand(pkg))
        Unit
    }

    data class OffApp(val pkg: String, val label: String, val off: Boolean)

    /** The apps switched off by the user on this phone, and the [chosen] ones even when they are on. */
    suspend fun offApps(context: Context, chosen: List<String>): List<OffApp>? = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        InstalledApps.apps(context, PackageManager.MATCH_DISABLED_COMPONENTS)?.mapNotNull { a ->
            val state = runCatching { pm.getApplicationEnabledSetting(a.packageName) }.getOrNull() ?: return@mapNotNull null
            val off = state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if (!off && a.packageName !in chosen) null
            else OffApp(a.packageName, runCatching { pm.getApplicationLabel(a).toString() }.getOrDefault(a.packageName), off)
        }?.sortedBy { it.label.lowercase() }
    }

    /** Switches a frozen app on and opens it. It stays on until the next start. */
    suspend fun open(context: Context, pkg: String): Boolean {
        if (!DefaultsCore.validPackage(pkg)) return false
        val out = withContext(Dispatchers.IO) { ForeignRoot.execute("pm enable --user 0 $pkg")?.output.orEmpty() }
        if (!out.contains("new state")) return false
        val start = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return runCatching { context.startActivity(start) }.isSuccess
    }
}

/** The charge limit of the Charge switch and the slider: the phone's own control where it has one. */
object ChargeLimit {
    /** True when the phone took it. */
    suspend fun set(context: Context, percent: Int): Boolean = withContext(Dispatchers.IO) {
        val script = BootDefaults.script(context, DefaultsCore.CHARGE)
        val taken = ForeignRoot.isRooted() &&
            ForeignRoot.execute(DefaultsCore.chargeCommand(script, percent))?.output?.trim()?.endsWith("@@OK") == true
        // Without that control some phones still follow this setting.
        if (!taken) RootShell.execute("settings put global battery_charge_limit $percent")
        taken
    }
}

/** The ready-made part of the Boot scripts card. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun BootDefaultsList(
    s: BootScripts.State, busy: Boolean, onBusy: (Boolean) -> Unit,
    reload: suspend () -> Unit, onLog: (String, String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var confirm by remember { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var hostsOn by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { hostsOn = SystemlessHosts.state().status.on }

    fun toast(id: Int) = Toast.makeText(context, context.getString(id), Toast.LENGTH_LONG).show()
    fun act(failed: Int = R.string.auto_bscr_failed, command: () -> String) {
        if (busy) return
        onBusy(true)
        scope.launch {
            if (!BootScripts.run(command())) toast(failed)
            reload()
            onBusy(false)
        }
    }
    fun text(id: String) = BootDefaults.script(context, id)
    fun isOn(id: String) = s.listing.defaults.any { it.name == id && it.on }

    /** New choices: used right away when the script is on, else only kept. */
    fun choose(id: String, conf: String) = act(R.string.auto_bdef_not_taken) {
        if (isOn(id)) DefaultsCore.onCommand(id, text(id), conf) else DefaultsCore.installCommand(id, text(id), conf) + " && echo @@OK"
    }

    @Composable
    fun Chip(label: String, on: Boolean, pick: () -> Unit) =
        FilterChip(selected = on, enabled = !busy, onClick = pick, label = { Text(label, color = theme.bodyText, fontSize = 13.sp) })

    @Composable
    fun Item(id: String, title: Int, about: Int, able: Boolean = true, choices: @Composable () -> Unit = {}) {
        val one = s.listing.defaults.firstOrNull { it.name == id }
        val name = tr(title)
        Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(name, color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(tr(about), color = theme.mutedText, fontSize = 12.sp)
                }
                Switch(checked = one?.on == true, enabled = !busy && (able || one?.on == true), onCheckedChange = {
                    if (it) confirm = id else act { DefaultsCore.offCommand(id) }
                })
            }
            choices()
            if (one?.lastRun != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(lastRunText(context, one), color = theme.mutedText, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(enabled = !busy, onClick = { onLog(name, id) }) { Text(tr(R.string.auto_bdef_log), color = theme.accent) }
            }
        }
    }

    val x = s.extra
    Text(tr(R.string.auto_bdef_ready), color = theme.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)

    Item(DefaultsCore.SETTINGS, R.string.auto_bdef_settings, R.string.auto_bdef_settings_about) {
        if (isOn(DefaultsCore.SETTINGS)) TextButton(enabled = !busy, onClick = {
            act { DefaultsCore.onCommand(DefaultsCore.SETTINGS, text(DefaultsCore.SETTINGS)) }
        }) { Text(tr(R.string.auto_bdef_settings_save), color = theme.accent) }
    }

    Item(DefaultsCore.APPS, R.string.auto_bdef_apps, R.string.auto_bdef_apps_about, able = x.apps.isNotEmpty()) {
        TextButton(enabled = !busy, onClick = { choosing = true }) {
            Text(if (x.apps.isEmpty()) tr(R.string.auto_bdef_apps_choose) else tr(R.string.auto_bdef_apps_chosen, x.apps.size), color = theme.accent)
        }
    }

    if (x.charge == null) Item(DefaultsCore.CHARGE, R.string.auto_bdef_charge, R.string.auto_bdef_charge_none, able = false)
    else Item(DefaultsCore.CHARGE, R.string.auto_bdef_charge, R.string.auto_bdef_charge_about) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val now = x.chargeLevel ?: DefaultsCore.CHARGE_LEVELS.first()
            for (n in (DefaultsCore.CHARGE_LEVELS + now).distinct().sorted()) Chip("$n%", n == now) { choose(DefaultsCore.CHARGE, "$n\n") }
        }
    }

    if (x.governors.isNotEmpty() || x.schedulers.isNotEmpty()) Item(
        DefaultsCore.PERF, R.string.auto_bdef_perf, R.string.auto_bdef_perf_about, able = x.governor != null || x.scheduler != null,
    ) {
        if (x.governors.size > 1) {
            Text(tr(R.string.auto_bdef_perf_cpu), color = theme.bodyText, fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(tr(R.string.auto_mem_own), x.governor == null) { choose(DefaultsCore.PERF, DefaultsCore.perfConf(null, x.scheduler)) }
                for (g in x.governors) Chip(g, g == x.governor) { choose(DefaultsCore.PERF, DefaultsCore.perfConf(g, x.scheduler)) }
            }
        }
        if (x.schedulers.size > 1) {
            Text(tr(R.string.auto_bdef_perf_io), color = theme.bodyText, fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(tr(R.string.auto_mem_own), x.scheduler == null) { choose(DefaultsCore.PERF, DefaultsCore.perfConf(x.governor, null)) }
                for (g in x.schedulers) Chip(g, g == x.scheduler) { choose(DefaultsCore.PERF, DefaultsCore.perfConf(x.governor, g)) }
            }
        }
    }

    Item(DefaultsCore.LOGS, R.string.auto_bdef_logs, R.string.auto_bdef_logs_about)

    Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(tr(R.string.auto_bdef_hosts), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(
            tr(when (hostsOn) {
                null -> R.string.ba_checking
                true -> R.string.auto_bdef_hosts_on
                false -> R.string.auto_bdef_hosts_off
            }), color = theme.mutedText, fontSize = 12.sp,
        )
    }

    confirm?.let { id ->
        val (title, message) = when (id) {
            DefaultsCore.SETTINGS -> R.string.auto_bdef_settings to R.string.auto_bdef_settings_confirm
            DefaultsCore.APPS -> R.string.auto_bdef_apps to R.string.auto_bdef_apps_confirm
            DefaultsCore.CHARGE -> R.string.auto_bdef_charge to R.string.auto_bdef_charge_confirm
            DefaultsCore.PERF -> R.string.auto_bdef_perf to R.string.auto_bdef_perf_confirm
            else -> R.string.auto_bdef_logs to R.string.auto_bdef_logs_confirm
        }
        ConfirmActionDialog(title = tr(title), message = tr(message), onDismiss = { confirm = null }, onConfirm = {
            confirm = null
            act(R.string.auto_bdef_not_taken) {
                DefaultsCore.onCommand(id, text(id), if (id == DefaultsCore.CHARGE) "${x.chargeLevel ?: DefaultsCore.CHARGE_LEVELS.first()}\n" else null)
            }
        })
    }

    if (choosing) {
        var apps by remember { mutableStateOf<List<BootDefaults.OffApp>?>(null) }
        var failed by remember { mutableStateOf(false) }
        var picked by remember { mutableStateOf(x.apps.toSet()) }
        LaunchedEffect(Unit) { apps = BootDefaults.offApps(context, x.apps); failed = apps == null }
        fun done() {
            choosing = false
            if (picked == x.apps.toSet()) return
            // Nothing left to do: off as well.
            if (picked.isEmpty()) act { DefaultsCore.installCommand(DefaultsCore.APPS, text(DefaultsCore.APPS), "") + " && { " + DefaultsCore.offCommand(DefaultsCore.APPS) + "; }" }
            else choose(DefaultsCore.APPS, DefaultsCore.appsConf(picked))
        }
        ScriptDialog(tr(R.string.auto_bdef_apps), onDismiss = { done() }) {
            Text(tr(R.string.auto_bdef_apps_help), color = Color.Gray, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
            val list = apps
            if (list == null) Text(tr(if (failed) R.string.auto_apps_list_failed_reopen else R.string.ba_checking), color = Color.Gray, fontSize = 13.sp)
            else if (list.isEmpty()) Text(tr(R.string.auto_bdef_apps_none), color = Color.White, fontSize = 14.sp)
            else LazyColumn(modifier = Modifier.weight(1f)) {
                items(list, key = { it.pkg }) { a ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Checkbox(checked = a.pkg in picked, onCheckedChange = { picked = if (it) picked + a.pkg else picked - a.pkg })
                        Column(modifier = Modifier.weight(1f)) {
                            Text(a.label, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(a.pkg, color = Color.Gray, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (a.pkg in picked) TextButton(onClick = {
                            scope.launch { if (!BootDefaults.open(context, a.pkg)) toast(R.string.auto_bdef_apps_cant_open) }
                        }) { Text(tr(R.string.auto_bdef_apps_open), color = theme.accent) }
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}
