package com.sovereign.app

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Root Doctor: looks at everything root needs to work and says in plain words what is
 * wrong. [diagnose] decides, from facts that one read-only root command collects; a
 * finding only carries a [Fix] when the fix can be undone or is one Sovereign makes
 * elsewhere too.
 */
object DoctorCore {
    enum class Level { OK, NOTE, WARN, BAD }

    enum class Check {
        ROOT, ROOT_LOST_UPDATE, NO_ROOT, MAGISK_FILES, SU_HIDDEN, TWO_ENGINES, SELINUX, GUARD,
        ZYGISK, ZYGISK_RESTART, ZYGISK_NEEDED, ZYGISK_NONE,
        SYSUI, SYSUI_MISSING, SYSUI_OLD, SYSUI_RESTART, SYSUI_TRIPPED,
        MODULES, MODULE_BROKEN, MODULE_WRONG_CPU, MODULES_OFF, MODULES_RESTART,
        SCRIPTS, SCRIPTS_PAUSED, SCRIPT_FAILED, STORAGE, NOTIFICATIONS,
    }

    enum class Fix { PATCH, MAGISK_FILES, GUARD, ZYGISK, SYSUI_INSTALL, SYSUI_REARM, SCRIPTS_RESUME, NOTIFICATIONS }

    data class Finding(val check: Check, val level: Level, val fix: Fix? = null, val args: List<String> = emptyList())

    data class Module(
        val id: String, val name: String, val off: Boolean, val removing: Boolean, val waiting: Boolean,
        val broken: Boolean, val zygisk: Boolean, val rightCpu: Boolean,
    )

    data class Facts(
        val rooted: Boolean,
        val engine: EngineBootGuard.Engine = EngineBootGuard.Engine.NONE,
        /** This Android build is another one than when root was last seen. */
        val updatedSinceRoot: Boolean = false,
        val suForApps: Boolean = true,
        val magiskFiles: Boolean = true,
        val engines: Int = 1,
        val enforcing: Boolean = true,
        val guardTripped: Boolean = false,
        val zygiskSet: Boolean = false,
        val zygiskRuns: Boolean = false,
        val zygiskPossible: Boolean = true,
        val sysui: PowerMenuIntegration.Status? = null,
        val modules: List<Module> = emptyList(),
        val scriptsPaused: Boolean = false,
        val scriptsOn: Int = 0,
        val scriptsFailed: List<String> = emptyList(),
        val freeMb: Long? = null,
        val notifications: Boolean = true,
    )

    private const val MODULES = MagiskModuleEngine.MODULES_DIR

    /** Only reads. [abi] is the phone's own processor type, as modules name it. */
    fun command(abi: String): String {
        require(Regex("^[A-Za-z0-9_-]+$").matches(abi))
        return "echo \"@@SE|\$(getenforce 2>/dev/null)\"; " +
            "[ -f ${MagiskEnv.DATABIN}/busybox ] && echo '@@ENV|1'; " +
            "echo \"@@ENG|\$(pidof magiskd >/dev/null && echo m)|\$([ -f /data/adb/ksud ] && echo k)|\$([ -f /data/adb/apd ] && echo a)\"; " +
            "echo \"@@ZY|\$(getprop ro.dalvik.vm.native.bridge)\"; " +
            "echo \"@@FREE|\$(df -k /data 2>/dev/null | tail -1 | awk '{print \$4}')\"; " +
            "for d in $MODULES/*/; do [ -d \"\$d\" ] || continue; d=\${d%/}; i=\${d##*/}; " +
            "[ \"\$i\" = lost+found ] && continue; " +
            "f=; [ -f \$d/disable ] && f=\${f}d; [ -f \$d/remove ] && f=\${f}r; [ -f \$d/update ] && f=\${f}u; " +
            "[ -s \$d/module.prop ] || { [ -d /data/adb/modules_update/\$i ] || f=\${f}b; }; " +
            "[ -d \$d/zygisk ] && f=\${f}z; [ -f \$d/zygisk/$abi.so ] && f=\${f}c; " +
            "echo \"@@MOD|\$i|\$f|\$(sed -n 's/^name=//p' \$d/module.prop 2>/dev/null | head -1)\"; done; echo @@END"
    }

    /** Null when the command was cut off: half a list would hide a broken module. */
    fun parse(out: String, base: Facts): Facts? {
        val lines = out.lines().map { it.trim() }
        if ("@@END" !in lines) return null
        fun v(key: String) = lines.firstOrNull { it.startsWith("@@$key|") }?.substringAfter('|')
        return base.copy(
            enforcing = !v("SE").orEmpty().equals("Permissive", ignoreCase = true),
            magiskFiles = base.engine != EngineBootGuard.Engine.MAGISK || v("ENV") == "1",
            engines = v("ENG").orEmpty().split('|').count { it.isNotBlank() },
            zygiskRuns = "zygisk" in v("ZY").orEmpty() || base.zygiskRuns,
            freeMb = v("FREE")?.toLongOrNull()?.div(1024),
            modules = lines.filter { it.startsWith("@@MOD|") }.mapNotNull { l ->
                val p = l.split('|', limit = 4)
                if (p.size < 4) return@mapNotNull null
                val f = p[2]
                Module(p[1], p[3].ifBlank { p[1] }, 'd' in f, 'r' in f, 'u' in f, 'b' in f, 'z' in f, 'z' !in f || 'c' in f)
            },
        )
    }

    private const val LOW_MB = 1024L

    fun diagnose(f: Facts): List<Finding> {
        if (!f.rooted) return listOf(
            if (f.updatedSinceRoot) Finding(Check.ROOT_LOST_UPDATE, Level.BAD, Fix.PATCH) else Finding(Check.NO_ROOT, Level.BAD, Fix.PATCH)
        )
        val out = mutableListOf<Finding>()
        fun add(c: Check, l: Level, fix: Fix? = null, vararg args: String) { out += Finding(c, l, fix, args.toList()) }

        add(Check.ROOT, Level.OK, null, engineName(f.engine))
        val magisk = f.engine == EngineBootGuard.Engine.MAGISK
        if (magisk && !f.magiskFiles) add(Check.MAGISK_FILES, Level.BAD, Fix.MAGISK_FILES)
        else if (magisk && !f.suForApps) add(Check.SU_HIDDEN, Level.WARN)
        if (f.engines > 1) add(Check.TWO_ENGINES, Level.WARN)
        if (f.guardTripped) add(Check.GUARD, Level.BAD, Fix.GUARD)
        if (!f.enforcing) add(Check.SELINUX, Level.WARN)

        val live = f.modules.filter { !it.removing && !it.broken }
        val on = live.filter { !it.off }
        val zygisk = on.filter { it.zygisk }
        when {
            f.zygiskRuns -> add(Check.ZYGISK, Level.OK)
            f.zygiskSet -> add(Check.ZYGISK_RESTART, Level.WARN)
            !f.zygiskPossible -> if (zygisk.isNotEmpty()) add(Check.ZYGISK_NONE, Level.WARN, null, names(zygisk))
            zygisk.isNotEmpty() -> add(Check.ZYGISK_NEEDED, Level.WARN, Fix.ZYGISK, names(zygisk))
        }

        f.sysui?.let { s ->
            when {
                // While the guard is up every module is off; that is said once, above.
                f.guardTripped -> {}
                !s.installed -> if (f.zygiskRuns) add(Check.SYSUI_MISSING, Level.NOTE, Fix.SYSUI_INSTALL)
                s.tripped -> add(Check.SYSUI_TRIPPED, Level.WARN, Fix.SYSUI_REARM)
                s.outdated -> add(Check.SYSUI_OLD, Level.WARN, Fix.SYSUI_INSTALL)
                s.waitingForRestart -> add(Check.SYSUI_RESTART, Level.WARN)
                on.none { it.id == PowerMenuIntegration.MODULE_ID } -> {}   // switched off: listed with the others
                f.zygiskRuns -> add(Check.SYSUI, Level.OK)
            }
        }

        val broken = f.modules.filter { it.broken && !it.removing }
        if (broken.isNotEmpty()) add(Check.MODULE_BROKEN, Level.BAD, null, names(broken))
        val wrong = zygisk.filter { !it.rightCpu }
        if (wrong.isNotEmpty()) add(Check.MODULE_WRONG_CPU, Level.WARN, null, names(wrong))
        val waiting = f.modules.filter { (it.waiting || it.removing) && it.id != PowerMenuIntegration.MODULE_ID }
        if (waiting.isNotEmpty()) add(Check.MODULES_RESTART, Level.NOTE, null, names(waiting))
        val off = live.filter { it.off }
        if (off.isNotEmpty() && !f.guardTripped) add(Check.MODULES_OFF, Level.NOTE, null, names(off))
        if (on.isNotEmpty() && broken.isEmpty() && wrong.isEmpty()) add(Check.MODULES, Level.OK, null, on.size.toString())

        if (f.scriptsPaused) add(Check.SCRIPTS_PAUSED, Level.WARN, Fix.SCRIPTS_RESUME)
        if (f.scriptsFailed.isNotEmpty()) add(Check.SCRIPT_FAILED, Level.WARN, null, f.scriptsFailed.joinToString())
        if (f.scriptsOn > 0 && !f.scriptsPaused && f.scriptsFailed.isEmpty()) add(Check.SCRIPTS, Level.OK, null, f.scriptsOn.toString())

        if (f.freeMb != null && f.freeMb < LOW_MB) add(Check.STORAGE, Level.WARN, null, f.freeMb.toString())
        if (magisk && !f.notifications) add(Check.NOTIFICATIONS, Level.WARN, Fix.NOTIFICATIONS)
        return out.sortedByDescending { it.level }
    }

    private fun names(m: List<Module>) = m.joinToString { it.name }

    fun engineName(e: EngineBootGuard.Engine) = when (e) {
        EngineBootGuard.Engine.MAGISK -> "Magisk"
        EngineBootGuard.Engine.KERNELSU -> "KernelSU"
        EngineBootGuard.Engine.APATCH -> "APatch"
        EngineBootGuard.Engine.KERNEL_PATCH -> "KernelPatch"
        EngineBootGuard.Engine.DAEMON -> "Sovereign"
        EngineBootGuard.Engine.NONE -> "su"
    }
}

object RootDoctor {
    private const val ROOTED_ON = "doctor_rooted_on"

    private fun prefs(c: Context) = c.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)

    /** Null when root answered but the check was cut off. */
    suspend fun check(context: Context): List<DoctorCore.Finding>? = withContext(Dispatchers.IO) {
        val seen = prefs(context).getString(ROOTED_ON, null)
        if (!ForeignRoot.isRooted()) {
            return@withContext DoctorCore.diagnose(DoctorCore.Facts(false, updatedSinceRoot = seen != null && seen != Build.FINGERPRINT))
        }
        prefs(context).edit().putString(ROOTED_ON, Build.FINGERPRINT).apply()
        val engine = EngineBootGuard.engine(context)
        val zygisk = runCatching { ZygiskControl.detect() }.getOrNull()
        val scripts = BootScripts.state()
        val listed = scripts.listing.scripts + scripts.listing.defaults
        val base = DoctorCore.Facts(
            rooted = true, engine = engine, suForApps = suOnPath(),
            guardTripped = BootloopGuard.currentLatch(context) != null,
            zygiskSet = zygisk?.on == true, zygiskRuns = zygisk?.state == ZygiskControl.State.ON_ZYGISKNEXT,
            zygiskPossible = zygisk?.on == true || zygisk?.canEnable == true,
            sysui = PowerMenuIntegration.detect(context),
            scriptsPaused = scripts.listing.paused,
            scriptsOn = if (scripts.listing.master) listed.count { it.on } else 0,
            scriptsFailed = listed.filter { it.on && it.exit != null && it.exit != 0 }.map { it.name },
            notifications = context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() != false,
        )
        DoctorCore.parse(ForeignRoot.execute(DoctorCore.command(Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"))?.output.orEmpty(), base)
            ?.let(DoctorCore::diagnose)
    }

    /** What any other app would find when it looks for root. */
    private fun suOnPath(): Boolean =
        System.getenv("PATH").orEmpty().split(':').any { it.isNotBlank() && java.io.File(it, "su").exists() }

    /** True when it worked. */
    suspend fun fix(context: Context, fix: DoctorCore.Fix): Boolean = withContext(Dispatchers.IO) {
        when (fix) {
            DoctorCore.Fix.MAGISK_FILES -> MagiskEnv.ensure(context)
            DoctorCore.Fix.GUARD -> BootloopGuard.currentLatch(context)?.let { BootloopGuard.recover(context, it) } ?: true
            DoctorCore.Fix.ZYGISK -> ZygiskControl.enableBuiltin()
            DoctorCore.Fix.SYSUI_INSTALL -> PowerMenuIntegration.install(context) == null
            DoctorCore.Fix.SYSUI_REARM -> { PowerMenuIntegration.rearm(); true }
            DoctorCore.Fix.SCRIPTS_RESUME -> BootScripts.run(ScriptsCore.resumeCommand())
            DoctorCore.Fix.PATCH, DoctorCore.Fix.NOTIFICATIONS -> true   // the card opens a screen
        }
    }
}

private fun title(f: DoctorCore.Finding): String = when (f.check) {
    DoctorCore.Check.ROOT -> tr(R.string.auto_doc_root, f.args.first())
    DoctorCore.Check.ROOT_LOST_UPDATE -> tr(R.string.auto_doc_lost)
    DoctorCore.Check.NO_ROOT -> tr(R.string.auto_doc_noroot)
    DoctorCore.Check.MAGISK_FILES -> tr(R.string.auto_doc_env)
    DoctorCore.Check.SU_HIDDEN -> tr(R.string.auto_doc_su)
    DoctorCore.Check.TWO_ENGINES -> tr(R.string.auto_doc_two)
    DoctorCore.Check.SELINUX -> tr(R.string.auto_doc_selinux)
    DoctorCore.Check.GUARD -> tr(R.string.auto_doc_guard)
    DoctorCore.Check.ZYGISK -> tr(R.string.auto_doc_zygisk)
    DoctorCore.Check.ZYGISK_RESTART -> tr(R.string.auto_doc_zygisk_restart)
    DoctorCore.Check.ZYGISK_NEEDED, DoctorCore.Check.ZYGISK_NONE -> tr(R.string.auto_doc_zygisk_off)
    DoctorCore.Check.SYSUI -> tr(R.string.auto_doc_sysui)
    DoctorCore.Check.SYSUI_MISSING -> tr(R.string.auto_doc_sysui_missing)
    DoctorCore.Check.SYSUI_OLD -> tr(R.string.auto_doc_sysui_old)
    DoctorCore.Check.SYSUI_RESTART -> tr(R.string.auto_doc_sysui_restart)
    DoctorCore.Check.SYSUI_TRIPPED -> tr(R.string.auto_doc_sysui_tripped)
    DoctorCore.Check.MODULES -> tr(R.string.auto_doc_modules, f.args.first())
    DoctorCore.Check.MODULE_BROKEN -> tr(R.string.auto_doc_broken)
    DoctorCore.Check.MODULE_WRONG_CPU -> tr(R.string.auto_doc_cpu)
    DoctorCore.Check.MODULES_OFF -> tr(R.string.auto_doc_off)
    DoctorCore.Check.MODULES_RESTART -> tr(R.string.auto_doc_waiting)
    DoctorCore.Check.SCRIPTS -> tr(R.string.auto_doc_scripts, f.args.first())
    DoctorCore.Check.SCRIPTS_PAUSED -> tr(R.string.auto_doc_paused)
    DoctorCore.Check.SCRIPT_FAILED -> tr(R.string.auto_doc_failed)
    DoctorCore.Check.STORAGE -> tr(R.string.auto_doc_storage)
    DoctorCore.Check.NOTIFICATIONS -> tr(R.string.auto_doc_notif)
}

/** What it means and what to do; null for everything that is fine. */
private fun advice(f: DoctorCore.Finding): String? = when (f.check) {
    DoctorCore.Check.ROOT_LOST_UPDATE -> tr(R.string.auto_doc_lost_more)
    DoctorCore.Check.NO_ROOT -> tr(R.string.auto_doc_noroot_more)
    DoctorCore.Check.MAGISK_FILES -> tr(R.string.auto_doc_env_more)
    DoctorCore.Check.SU_HIDDEN -> tr(R.string.auto_doc_su_more)
    DoctorCore.Check.TWO_ENGINES -> tr(R.string.auto_doc_two_more)
    DoctorCore.Check.SELINUX -> tr(R.string.auto_doc_selinux_more)
    DoctorCore.Check.GUARD -> tr(R.string.auto_doc_guard_more)
    DoctorCore.Check.ZYGISK_RESTART, DoctorCore.Check.SYSUI_RESTART -> tr(R.string.auto_doc_restart_more)
    DoctorCore.Check.ZYGISK_NEEDED -> tr(R.string.auto_doc_zygisk_needed_more, f.args.first())
    DoctorCore.Check.ZYGISK_NONE -> tr(R.string.auto_doc_zygisk_none_more, f.args.first())
    DoctorCore.Check.SYSUI_MISSING -> tr(R.string.auto_doc_sysui_missing_more)
    DoctorCore.Check.SYSUI_OLD -> tr(R.string.auto_doc_sysui_old_more)
    DoctorCore.Check.SYSUI_TRIPPED -> tr(R.string.auto_doc_sysui_tripped_more)
    DoctorCore.Check.MODULE_BROKEN -> tr(R.string.auto_doc_broken_more, f.args.first())
    DoctorCore.Check.MODULE_WRONG_CPU -> tr(R.string.auto_doc_cpu_more, f.args.first())
    DoctorCore.Check.MODULES_OFF -> f.args.first()
    DoctorCore.Check.MODULES_RESTART -> tr(R.string.auto_doc_waiting_more, f.args.first())
    DoctorCore.Check.SCRIPTS_PAUSED -> tr(R.string.auto_doc_paused_more)
    DoctorCore.Check.SCRIPT_FAILED -> tr(R.string.auto_doc_failed_more, f.args.first())
    DoctorCore.Check.STORAGE -> tr(R.string.auto_doc_storage_more, f.args.first())
    DoctorCore.Check.NOTIFICATIONS -> tr(R.string.auto_doc_notif_more)
    else -> null
}

private fun button(fix: DoctorCore.Fix): String = when (fix) {
    DoctorCore.Fix.PATCH -> tr(R.string.auto_doc_open_patch)
    DoctorCore.Fix.NOTIFICATIONS -> tr(R.string.auto_doc_open_settings)
    DoctorCore.Fix.SYSUI_INSTALL -> tr(R.string.auto_doc_install)
    DoctorCore.Fix.ZYGISK, DoctorCore.Fix.GUARD -> tr(R.string.auto_doc_turn_on)
    else -> tr(R.string.auto_doc_fix)
}

/** What a fix does, asked before it runs; null when it only opens a screen. */
private fun question(fix: DoctorCore.Fix): String? = when (fix) {
    DoctorCore.Fix.MAGISK_FILES -> tr(R.string.auto_doc_ask_env)
    DoctorCore.Fix.GUARD -> tr(R.string.auto_doc_ask_guard)
    DoctorCore.Fix.ZYGISK -> tr(R.string.auto_doc_ask_zygisk)
    DoctorCore.Fix.SYSUI_INSTALL -> tr(R.string.auto_doc_ask_install)
    DoctorCore.Fix.SYSUI_REARM -> tr(R.string.auto_doc_ask_rearm)
    DoctorCore.Fix.SCRIPTS_RESUME -> tr(R.string.auto_doc_ask_scripts)
    DoctorCore.Fix.PATCH, DoctorCore.Fix.NOTIFICATIONS -> null
}

private val NEEDS_RESTART = setOf(DoctorCore.Fix.MAGISK_FILES, DoctorCore.Fix.GUARD, DoctorCore.Fix.ZYGISK, DoctorCore.Fix.SYSUI_INSTALL)

private fun color(l: DoctorCore.Level) = when (l) {
    DoctorCore.Level.OK -> Color(0xFF22C55E)
    DoctorCore.Level.NOTE -> Color(0xFF60A5FA)
    DoctorCore.Level.WARN -> Color(0xFFFBBF24)
    DoctorCore.Level.BAD -> Color(0xFFF87171)
}

/** Top of the Throne: one button that checks root and everything that hangs on it. */
@Composable
fun RootDoctorCard(onPatch: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var found by remember { mutableStateOf<List<DoctorCore.Finding>?>(null) }
    var cutOff by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var restart by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<DoctorCore.Fix?>(null) }

    suspend fun check() { found = RootDoctor.check(context); cutOff = found == null }
    fun run(fix: DoctorCore.Fix) {
        busy = true
        scope.launch {
            val ok = RootDoctor.fix(context, fix)
            if (!ok) Toast.makeText(context, context.getString(R.string.auto_doc_fix_failed), Toast.LENGTH_LONG).show()
            else if (fix in NEEDS_RESTART) restart = true
            check()
            busy = false
        }
    }

    InfoCard(tr(R.string.auto_doc_title)) {
        Text(tr(R.string.auto_doc_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        val f = found
        if (cutOff) Text(tr(R.string.auto_doc_cut_off), color = color(DoctorCore.Level.BAD), fontSize = 13.sp)
        if (f != null) {
            val wrong = f.count { it.level >= DoctorCore.Level.WARN }
            Text(
                if (wrong == 0) tr(R.string.auto_doc_healthy) else if (wrong == 1) tr(R.string.auto_doc_one) else tr(R.string.auto_doc_many, wrong),
                color = color(f.maxOf { it.level }.let { if (it == DoctorCore.Level.NOTE) DoctorCore.Level.OK else it }), fontSize = 16.sp, fontWeight = FontWeight.Bold,
            )
            if (restart) Text(tr(R.string.auto_doc_restart_now), color = color(DoctorCore.Level.WARN), fontSize = 13.sp)
            Spacer(modifier = Modifier.height(4.dp))
            for (one in f) Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Spacer(modifier = Modifier.padding(top = 5.dp, end = 10.dp).size(9.dp).clip(CircleShape).background(color(one.level)))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title(one), color = theme.bodyText, fontSize = 14.sp, fontWeight = if (one.level == DoctorCore.Level.OK) FontWeight.Normal else FontWeight.Bold)
                    advice(one)?.let { Text(it, color = theme.mutedText, fontSize = 12.sp) }
                    one.fix?.let { fix ->
                        TextButton(enabled = !busy, onClick = {
                            when (fix) {
                                DoctorCore.Fix.PATCH -> onPatch()
                                DoctorCore.Fix.NOTIFICATIONS -> context.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                                else -> ask = fix
                            }
                        }) { Text(button(fix), color = theme.accent, fontWeight = FontWeight.Bold) }
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
        Button(
            onClick = { busy = true; scope.launch { check(); busy = false } }, enabled = !busy,
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
        ) { Text(tr(if (f == null) R.string.auto_doc_check else R.string.auto_doc_again), fontWeight = FontWeight.Bold, color = theme.buttonText) }
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = theme.accent)
    }
    ask?.let { fix ->
        ConfirmActionDialog(
            title = tr(R.string.auto_doc_title), message = question(fix).orEmpty(), confirmText = button(fix),
            onConfirm = { ask = null; run(fix) }, onDismiss = { ask = null },
        )
    }
}
