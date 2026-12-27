package com.sovereign.app

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Laying a file of Sovereign's over a read-only system file, without a module:
 * Sovereign's early-boot script (/data/adb/post-fs-data.d, run by Magisk,
 * KernelSU and APatch before the system starts) bind-mounts it at every boot,
 * and the app applies the same bind live in the system's mount namespace.
 * Used by the boot animation changer and systemless hosts.
 */
object SovBind {
    fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    fun b64(s: String): String = java.util.Base64.getEncoder().encodeToString(s.toByteArray())

    /** Unmount every bind on [targets], then (when [file] exists) bind it over each real one. */
    fun body(file: String, targets: List<String>): String = """
        |F=$file
        |for t in ${targets.joinToString(" ")}; do
        |    while grep -qF " ${'$'}t " /proc/self/mountinfo; do umount -l "${'$'}t" 2>/dev/null || break; done
        |done
        |[ -f "${'$'}F" ] || exit 0
        |for t in ${targets.joinToString(" ")}; do
        |    [ -f "${'$'}t" ] && [ ! -L "${'$'}t" ] || continue
        |    mount -o bind "${'$'}F" "${'$'}t"
        |done
        |""".trimMargin()

    /** Run [body] in the system's mount namespace (pid 1), via a script in [dir]. */
    fun inSystemNs(dir: String, body: String): String =
        "mkdir -p $dir; echo ${b64(body)} | base64 -d > $dir/.run.sh; " +
            "if command -v nsenter >/dev/null 2>&1; then nsenter -t 1 -m -- sh $dir/.run.sh; else sh $dir/.run.sh; fi; " +
            "rm -f $dir/.run.sh"

    /** Prints "yes" when the root engine runs post-fs-data.d scripts (Magisk, KernelSU, APatch). */
    const val RUNNER_COMMAND =
        "if [ -n \"$(pidof magiskd)\" ] || [ -f /data/adb/ksud ] || [ -f /data/adb/apd ]; then echo yes; else echo no; fi"
}

/** Pure parts of systemless hosts (shell text), unit tested. */
object HostsCore {
    const val DIR = "/data/adb/sovereign/hosts"
    const val FILE = "$DIR/hosts"
    const val ORIG = "$DIR/hosts.orig"
    const val TARGET = "/system/etc/hosts"
    const val PFD_PATH = "/data/adb/post-fs-data.d/sovereign_hosts.sh"
    const val SCRIPT_TAG = "Sovereign Systemless Hosts v1"
    const val MAGISK_MODULE = "/data/adb/modules/hosts"
    const val AD_MARK = "# ---- Sovereign ad block (StevenBlack list) ----"
    /** Spy Catcher's list; always the last part of the file, so each list can change without the other. */
    const val SCAM_MARK = "# ---- Sovereign Spy Catcher (HaGeZi Fake list) ----"
    private const val WITHOUT_SCAM = "sed '/^$SCAM_MARK$/,\$d' $FILE"
    private const val ONLY_SCAM = "sed -n '/^$SCAM_MARK$/,\$p' $FILE"
    private const val GUARD_TRIPPED = "/data/adb/sovereign/bootguard/tripped"

    private val BIND = SovBind.body(FILE, listOf(TARGET))

    val PFD_SCRIPT = """
        |#!/system/bin/sh
        |# $SCRIPT_TAG - installed by the Sovereign app.
        |# Lays Sovereign's hosts file ($FILE) over $TARGET
        |# for this boot, so ad blocking works without a module. Nothing on the
        |# system partitions is changed. Delete this file and $DIR to go back.
        |# Skipped while Sovereign's Bootloop Guard has turned modules off.
        |[ -f $GUARD_TRIPPED ] && exit 0
        |""".trimMargin() + "\n" + BIND + "exit 0\n"

    /**
     * Turn on: keep a copy of the system's hosts (once, so a ROM's own entries
     * survive), start ours from it, write the boot script, bind now. "@@OK" at the end.
     */
    fun enableCommand(): String =
        "set -e; mkdir -p $DIR; chmod 0755 $DIR; " +
            "if [ ! -f $ORIG ]; then if grep -qF ' $TARGET ' /proc/1/mountinfo; then echo '127.0.0.1 localhost' > $ORIG; echo '::1 ip6-localhost' >> $ORIG; else cat $TARGET > $ORIG; fi; fi; " +
            "[ -f $FILE ] || cat $ORIG > $FILE; " +
            "chown 0:0 $FILE $ORIG; chmod 0644 $FILE $ORIG; chcon u:object_r:system_file:s0 $FILE; " +
            "mkdir -p /data/adb/post-fs-data.d; echo ${SovBind.b64(PFD_SCRIPT)} | base64 -d > $PFD_PATH; chmod 0755 $PFD_PATH; " +
            "set +e; " + SovBind.inSystemNs(DIR, BIND) + "; sync; echo @@OK"

    /** Turn off: the system's own hosts file is back right away. "@@OK" at the end. */
    fun disableCommand(): String =
        "rm -f $PFD_PATH $FILE; " + SovBind.inSystemNs(DIR, BIND) + "; rm -rf $DIR; sync; echo @@OK"

    /** Lines: "on", "live", "module" (Magisk's hosts module), "blocked N" (ads), "scam N" (Spy Catcher). */
    fun statusCommand(): String =
        "[ -f $FILE ] && grep -q '$SCRIPT_TAG' $PFD_PATH 2>/dev/null && echo on; " +
            "grep -qF ' $TARGET ' /proc/1/mountinfo 2>/dev/null && echo live; " +
            "[ -d $MAGISK_MODULE ] && [ ! -f $MAGISK_MODULE/disable ] && [ ! -f $MAGISK_MODULE/remove ] && echo module; " +
            "[ -f $FILE ] && echo \"blocked $($WITHOUT_SCAM | grep -c '^0\\.0\\.0\\.0 ')\" && " +
            "echo \"scam $($ONLY_SCAM | grep '^0\\.0\\.0\\.0 ' | grep -vc '^0\\.0\\.0\\.0 www\\.')\" && " +
            // Compared as text, so a list from AdAway or typed by hand counts whatever its style.
            "[ \"$($WITHOUT_SCAM | grep -v '^$' | md5sum)\" = \"$(grep -v '^$' $ORIG | md5sum)\" ] && echo untouched; true"

    /**
     * Ours = the system's original entries + the ad list + Spy Catcher's list when
     * there is one. Written in place
     * (same file), so the live bind sees it at once. "@@OK" at the end.
     */
    fun writeAdsCommand(src: String): String =
        "set -e; [ -f $ORIG ]; { cat $ORIG; echo; echo '$AD_MARK'; cat ${SovBind.q(src)}; echo; $ONLY_SCAM; } > $DIR/hosts.new; " +
            "cat $DIR/hosts.new > $FILE; rm -f $DIR/hosts.new; sync; echo @@OK"

    /** Back to the system's original entries (and Spy Catcher's list, if on). "@@OK" at the end. */
    fun clearAdsCommand(): String =
        "set -e; [ -f $ORIG ]; { cat $ORIG; echo; $ONLY_SCAM; } > $DIR/hosts.new; " +
            "cat $DIR/hosts.new > $FILE; rm -f $DIR/hosts.new; sync; echo @@OK"

    /** Put Spy Catcher's list last, replacing the one there; everything before it stays. "@@OK" at the end. */
    fun writeScamCommand(src: String): String =
        "set -e; [ -f $FILE ]; [ -s ${SovBind.q(src)} ]; $WITHOUT_SCAM > $DIR/hosts.new; " +
            "if [ -n \"$(tail -c 1 $DIR/hosts.new)\" ]; then echo >> $DIR/hosts.new; fi; " +
            "{ echo '$SCAM_MARK'; cat ${SovBind.q(src)}; } >> $DIR/hosts.new; " +
            "cat $DIR/hosts.new > $FILE; rm -f $DIR/hosts.new; sync; echo @@OK"

    /** Take Spy Catcher's list out; everything before it stays. "@@OK" at the end. */
    fun clearScamCommand(): String =
        "set -e; [ -f $FILE ]; $WITHOUT_SCAM > $DIR/hosts.new; " +
            "cat $DIR/hosts.new > $FILE; rm -f $DIR/hosts.new; sync; echo @@OK"

    data class Status(val on: Boolean, val live: Boolean, val module: Boolean, val blocked: Int, val scam: Int = 0, val untouched: Boolean = false)

    fun parseStatus(out: String): Status {
        val lines = out.lines().map { it.trim() }
        return Status(
            on = "on" in lines,
            live = "live" in lines,
            module = "module" in lines,
            blocked = lines.firstOrNull { it.startsWith("blocked ") }?.removePrefix("blocked ")?.trim()?.toIntOrNull() ?: 0,
            scam = lines.firstOrNull { it.startsWith("scam ") }?.removePrefix("scam ")?.trim()?.toIntOrNull() ?: 0,
            untouched = "untouched" in lines,
        )
    }
}

object SystemlessHosts {
    enum class Lane { READY, NO_ROOT, NO_BOOT_SCRIPTS }

    data class State(val lane: Lane, val status: HostsCore.Status)

    private fun ok(out: String?) = out?.trim()?.endsWith("@@OK") == true

    suspend fun state(): State = withContext(Dispatchers.IO) {
        val none = HostsCore.Status(false, false, false, 0)
        if (!ForeignRoot.isRooted()) return@withContext State(Lane.NO_ROOT, none)
        val runner = ForeignRoot.execute(SovBind.RUNNER_COMMAND)?.output?.trim()?.lines()?.lastOrNull()?.trim()
        val st = HostsCore.parseStatus(ForeignRoot.execute(HostsCore.statusCommand())?.output.orEmpty())
        State(if (runner == "yes") Lane.READY else Lane.NO_BOOT_SCRIPTS, st)
    }

    suspend fun enable(): Boolean = withContext(Dispatchers.IO) { ok(ForeignRoot.execute(HostsCore.enableCommand())?.output) }

    suspend fun disable(): Boolean = withContext(Dispatchers.IO) { ok(ForeignRoot.execute(HostsCore.disableCommand())?.output) }

    /**
     * Where ad blocking writes. Magisk's own hosts module when the user turned
     * that on (as before); otherwise Sovereign's systemless hosts, turned on here
     * when the root engine can run its boot script. Null when neither works.
     */
    suspend fun adTarget(): String? = withContext(Dispatchers.IO) {
        val s = state()
        when {
            s.lane == Lane.NO_ROOT -> null
            s.status.module -> "module"
            s.status.on -> "ours"
            s.lane == Lane.READY && enable() -> "ours"
            else -> null
        }
    }

    suspend fun writeAds(src: String): Boolean = withContext(Dispatchers.IO) {
        ok(ForeignRoot.execute(HostsCore.writeAdsCommand(src))?.output)
    }

    suspend fun writeScam(src: String): Boolean = withContext(Dispatchers.IO) {
        ok(ForeignRoot.execute(HostsCore.writeScamCommand(src))?.output)
    }

    suspend fun clearScam(): Boolean = withContext(Dispatchers.IO) {
        ok(ForeignRoot.execute(HostsCore.clearScamCommand())?.output)
    }

    suspend fun clearAds(): Boolean = withContext(Dispatchers.IO) {
        ok(ForeignRoot.execute(HostsCore.clearAdsCommand())?.output)
    }
}

/** Tweaks tab: turn Sovereign's systemless hosts on or off. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SystemlessHostsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var state by remember { mutableStateOf<SystemlessHosts.State?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { state = SystemlessHosts.state() }

    fun run(work: suspend () -> Boolean, okMsg: Int) {
        if (busy) return
        busy = true
        scope.launch {
            val ok = work()
            Toast.makeText(context, context.getString(if (ok) okMsg else R.string.sh_failed), Toast.LENGTH_LONG).show()
            state = SystemlessHosts.state()
            busy = false
        }
    }

    InfoCard(tr(R.string.sh_title)) {
        Text(tr(R.string.sh_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        val s = state
        when {
            s == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            s.lane == SystemlessHosts.Lane.NO_ROOT -> Text(tr(R.string.sh_needs_root), color = theme.mutedText, fontSize = 13.sp)
            s.status.module && !s.status.on ->
                Text(tr(R.string.sh_magisk_module), color = theme.bodyText, fontSize = 13.sp)
            s.lane == SystemlessHosts.Lane.NO_BOOT_SCRIPTS && !s.status.on ->
                Text(tr(R.string.ba_needs_engine), color = theme.mutedText, fontSize = 13.sp)
            else -> {
                val line = when {
                    !s.status.on -> tr(R.string.sh_off)
                    s.status.blocked > 0 -> tr(R.string.sh_on_blocking, s.status.blocked)
                    else -> tr(R.string.sh_on)
                }
                Text(line, color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                if (s.status.on && !s.status.live) {
                    Text(tr(R.string.ba_after_restart), color = theme.mutedText, fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!s.status.on) {
                        Button(
                            onClick = { run({ SystemlessHosts.enable() }, R.string.sh_turned_on) },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                        ) { Text(tr(R.string.sh_turn_on), fontWeight = FontWeight.Bold, color = theme.buttonText) }
                    } else {
                        Button(
                            onClick = { run({ SystemlessHosts.disable() }, R.string.sh_turned_off) },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText),
                        ) { Text(tr(R.string.sh_turn_off), color = theme.bodyText) }
                    }
                }
            }
        }
        if (busy) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        }
    }
}
