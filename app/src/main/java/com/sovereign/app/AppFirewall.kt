package com.sovereign.app

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Per-app internet blocker (root). Rules live in a small file Sovereign owns;
 * one script turns them into firewall rules: a chain of Sovereign's own,
 * jumped to first from OUTPUT, that rejects the chosen apps' traffic on Wi-Fi,
 * mobile data or everything. Firewall rules don't survive a restart, so a
 * late-boot script (service.d, run by Magisk, KernelSU and APatch once the
 * network stack is up) puts them back. Nothing on the system is changed.
 *
 * Android gives the same app a different uid in each user or profile (user
 * number * 100000 + the app's own number), so every block is written once per
 * user: a work profile or second-user copy of a blocked app is blocked too.
 */
object FirewallCore {
    const val DIR = "/data/adb/sovereign/firewall"
    const val RULES = "$DIR/rules"
    const val APPLY = "$DIR/apply.sh"
    const val BOOT_PATH = "/data/adb/service.d/sovereign_firewall.sh"
    /** The users the live rules were written for; a new work profile makes the rules out of date. */
    const val USERS = "$DIR/users"
    const val SCRIPT_TAG = "Sovereign App Firewall v1"
    const val CHAIN = "sov_fw"

    /** Interface name patterns, iptables style ("+" = any suffix). v4-* are the IPv4-on-IPv6 (clat) links. */
    val WIFI_IFS = listOf("wlan+", "v4-wlan+")
    val DATA_IFS = listOf("rmnet+", "v4-rmnet+", "ccmni+", "v4-ccmni+", "pdp+", "v4-pdp+", "seth+", "v4-seth+", "ppp+", "r_rmnet+")

    /** Apps people installed, per running user other than the main one: "package:/path/base.apk=name". */
    const val OTHER_APPS_COMMAND =
        "for u in \$(pm list users 2>/dev/null | grep running | sed 's/.*UserInfo{//; s/:.*//'); do " +
            "[ \"\$u\" = 0 ] || cmd package list packages -3 -f --user \"\$u\" 2>/dev/null; done; true"

    /** Package name to its app file, from [OTHER_APPS_COMMAND]. */
    fun parseOtherApps(out: String): Map<String, String> {
        val res = linkedMapOf<String, String>()
        for (raw in out.lines()) {
            val l = raw.trim()
            if (!l.startsWith("package:/")) continue
            val body = l.removePrefix("package:")
            val pkg = body.substringAfterLast('=', "")
            val apk = body.substringBeforeLast('=')
            if (validPackage(pkg) && apk.endsWith(".apk")) res[pkg] = apk
        }
        return res
    }

    data class Rule(val pkg: String, val wifi: Boolean, val data: Boolean)

    private val PKG = Regex("^[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+$")

    fun validPackage(p: String) = PKG.matches(p)

    fun serialize(rules: Collection<Rule>): String =
        rules.filter { validPackage(it.pkg) && (it.wifi || it.data) }
            .sortedBy { it.pkg }
            .joinToString("") { "${it.pkg} ${if (it.wifi) 1 else 0} ${if (it.data) 1 else 0}\n" }

    fun parse(text: String): Map<String, Rule> {
        val out = linkedMapOf<String, Rule>()
        for (raw in text.lines()) {
            val parts = raw.trim().split(Regex("\\s+"))
            if (parts.size != 3 || !validPackage(parts[0])) continue
            val r = Rule(parts[0], parts[1] == "1", parts[2] == "1")
            if (r.wifi || r.data) out[r.pkg] = r
        }
        return out
    }

    /** Every user and profile on the phone, as "0 10 ". Readable before the first unlock too. */
    private const val LIST_USERS =
        "for f in /data/system/users/[0-9]*.xml; do u=\${f##*/}; u=\${u%.xml}; " +
            "case \"\$u\" in ''|*[!0-9]*) ;; *) printf '%s ' \"\$u\" ;; esac; done"

    /**
     * Rebuilds the chain from the rules file. Each app's uid is read from its
     * data folder at run time (it changes if the app is reinstalled). The rules
     * go in with one iptables-restore per table; if a ROM's iptables can't take
     * that, they are added one at a time instead. Prints "@@OK" at the end.
     */
    val APPLY_SCRIPT: String
        get() = """
        |#!/system/bin/sh
        |# $SCRIPT_TAG - written by the Sovereign app. Rebuilds the chain
        |# $CHAIN from $RULES. Delete $DIR and $BOOT_PATH to remove it.
        |R=$RULES
        |W="${WIFI_IFS.joinToString(" ")}"
        |D="${DATA_IFS.joinToString(" ")}"
        |T4=$DIR/.rules.tmp
        |: > "${'$'}T4"
        |U=${'$'}($LIST_USERS)
        |[ -n "${'$'}U" ] || U="0"
        |if [ -f "${'$'}R" ]; then
        |  while read -r pkg wifi data; do
        |    case "${'$'}pkg" in ''|\#*) continue ;; esac
        |    # packages.list first: it can be read at boot before the phone is
        |    # unlocked, when each app's own data folder is still locked away.
        |    uid=""
        |    if [ -r /data/system/packages.list ]; then
        |      while read -r n u rest; do
        |        [ "${'$'}n" = "${'$'}pkg" ] && { uid="${'$'}u"; break; }
        |      done < /data/system/packages.list
        |    fi
        |    [ -n "${'$'}uid" ] || uid=${'$'}(stat -c %u "/data/data/${'$'}pkg" 2>/dev/null)
        |    [ -n "${'$'}uid" ] || uid=${'$'}(cmd package list packages -U --user all 2>/dev/null | grep "^package:${'$'}pkg uid:" | head -n 1 | sed 's/.* uid://; s/,.*//')
        |    [ -n "${'$'}uid" ] || uid=${'$'}(cmd package list packages -U 2>/dev/null | grep "^package:${'$'}pkg uid:" | sed 's/.* uid://; s/,.*//')
        |    [ -n "${'$'}uid" ] || continue
        |    app=${'$'}((uid % 100000))
        |    [ "${'$'}app" -ge 10000 ] 2>/dev/null || continue
        |    for user in ${'$'}U; do
        |    uid=${'$'}((user * 100000 + app))
        |    if [ "${'$'}wifi" = 1 ] && [ "${'$'}data" = 1 ]; then
        |      echo "-A $CHAIN ! -o lo -m owner --uid-owner ${'$'}uid -j @J@" >> "${'$'}T4"
        |    else
        |      ifs=""
        |      [ "${'$'}wifi" = 1 ] && ifs="${'$'}W"
        |      [ "${'$'}data" = 1 ] && ifs="${'$'}D"
        |      for i in ${'$'}ifs; do echo "-A $CHAIN -o ${'$'}i -m owner --uid-owner ${'$'}uid -j @J@" >> "${'$'}T4"; done
        |    fi
        |    done
        |  done < "${'$'}R"
        |fi
        |rc=0
        |for T in iptables ip6tables; do
        |  ${'$'}T -w -N $CHAIN 2>/dev/null
        |  ${'$'}T -w -C OUTPUT -j $CHAIN 2>/dev/null || ${'$'}T -w -I OUTPUT 1 -j $CHAIN || rc=1
        |  J=REJECT
        |  ${'$'}T -w -A $CHAIN -m owner --uid-owner 99999 -j REJECT 2>/dev/null || J=DROP
        |  if ! { echo '*filter'; echo ':$CHAIN - [0:0]'; sed "s/@J@/${'$'}J/" "${'$'}T4"; echo COMMIT; } | ${'$'}{T}-restore -w --noflush 2>/dev/null; then
        |    ${'$'}T -w -F $CHAIN
        |    sed "s/@J@/${'$'}J/" "${'$'}T4" | while read -r line; do ${'$'}T -w ${'$'}line || rc=1; done
        |  fi
        |  ${'$'}T -w -D $CHAIN -m owner --uid-owner 99999 -j ${'$'}J 2>/dev/null
        |done
        |rm -f "${'$'}T4"
        |[ ${'$'}rc = 0 ] && { echo "${'$'}U" > $USERS; echo @@OK; }
        |""".trimMargin() + "\n"

    /** Late-boot script: wait for the network stack's own chains, then apply. */
    val BOOT_SCRIPT: String
        get() = """
        |#!/system/bin/sh
        |# $SCRIPT_TAG - installed by the Sovereign app. Puts your app
        |# internet blocks back after a restart. Delete this file and $DIR
        |# to remove them.
        |[ -f $APPLY ] || exit 0
        |i=0
        |while [ ${'$'}i -lt 90 ]; do
        |  iptables -w -S fw_OUTPUT >/dev/null 2>&1 && break
        |  sleep 2; i=${'$'}((i + 1))
        |done
        |sh $APPLY >$DIR/boot.log 2>&1
        |exit 0
        |""".trimMargin() + "\n"

    /** Save [rules], make sure both scripts are in place, and apply now. "@@OK" at the end. */
    fun saveCommand(rules: Collection<Rule>): String =
        "set -e; mkdir -p $DIR; chmod 0700 $DIR; " +
            "echo ${SovBind.b64(serialize(rules))} | base64 -d > $RULES; " +
            "echo ${SovBind.b64(APPLY_SCRIPT)} | base64 -d > $APPLY; chmod 0700 $APPLY; " +
            "mkdir -p /data/adb/service.d; echo ${SovBind.b64(BOOT_SCRIPT)} | base64 -d > $BOOT_PATH; chmod 0755 $BOOT_PATH; " +
            "set +e; $RUN_APPLY"

    /**
     * Run the apply script in the system's mount namespace: inside the app's own
     * namespace (where an app's root shell lands) Android hides other apps' data
     * folders, so the uid lookup would find nothing.
     */
    private const val RUN_APPLY =
        "if command -v nsenter >/dev/null 2>&1; then nsenter -t 1 -m -- sh $APPLY; else sh $APPLY; fi"

    /** Remove every block, the chain and both scripts. "@@OK" at the end. */
    fun removeAllCommand(): String =
        "for T in iptables ip6tables; do " +
            "while ${'$'}T -w -D OUTPUT -j $CHAIN 2>/dev/null; do :; done; " +
            "${'$'}T -w -F $CHAIN 2>/dev/null; ${'$'}T -w -X $CHAIN 2>/dev/null; done; " +
            "rm -f $BOOT_PATH; rm -rf $DIR; echo @@OK"

    /** Rules file, then "@@LIVE n" (rules in the live IPv4 chain) and "@@BOOT" when the boot script is there. */
    fun statusCommand(): String =
        "cat $RULES 2>/dev/null; " +
            "echo \"@@LIVE $(iptables -w -S $CHAIN 2>/dev/null | grep -c '^-A')\"; " +
            "grep -q '$SCRIPT_TAG' $BOOT_PATH 2>/dev/null && echo @@BOOT; " +
            "[ \"\$(cat $USERS 2>/dev/null)\" = \"\$($LIST_USERS)\" ] || echo @@STALE; true"

    /** [stale]: the live rules don't cover every user on the phone (new profile, or rules from an older Sovereign). */
    data class Status(val rules: Map<String, Rule>, val liveRules: Int, val boot: Boolean, val stale: Boolean = false)

    fun parseStatus(out: String): Status {
        val body = out.lines().filterNot { it.startsWith("@@") }.joinToString("\n")
        val live = out.lines().firstOrNull { it.startsWith("@@LIVE ") }?.removePrefix("@@LIVE ")?.trim()?.toIntOrNull() ?: 0
        return Status(parse(body), live, out.lines().any { it.trim() == "@@BOOT" }, out.lines().any { it.trim() == "@@STALE" })
    }
}

object AppFirewall {
    enum class Lane { READY, NO_ROOT, NO_BOOT_SCRIPTS }

    data class State(val lane: Lane, val status: FirewallCore.Status)

    data class AppRow(val pkg: String, val label: String, val system: Boolean, val otherProfile: Boolean = false)

    private fun ok(out: String?) = out?.trim()?.endsWith("@@OK") == true

    suspend fun state(): State = withContext(Dispatchers.IO) {
        val none = FirewallCore.Status(emptyMap(), 0, false)
        if (!ForeignRoot.isRooted()) return@withContext State(Lane.NO_ROOT, none)
        val runner = ForeignRoot.execute(SovBind.RUNNER_COMMAND)?.output?.trim()?.lines()?.lastOrNull()?.trim()
        val st = FirewallCore.parseStatus(ForeignRoot.execute(FirewallCore.statusCommand())?.output.orEmpty())
        State(if (runner == "yes") Lane.READY else Lane.NO_BOOT_SCRIPTS, st)
    }

    suspend fun save(rules: Collection<FirewallCore.Rule>): Boolean = withContext(Dispatchers.IO) {
        ok(ForeignRoot.execute(FirewallCore.saveCommand(rules))?.output)
    }

    suspend fun removeAll(): Boolean = withContext(Dispatchers.IO) {
        ok(ForeignRoot.execute(FirewallCore.removeAllCommand())?.output)
    }

    fun installedPackages(context: Context): Set<String> = try {
        context.packageManager.getInstalledPackages(0).mapTo(HashSet()) { it.packageName }
    } catch (_: Exception) {
        emptySet()
    }

    /** At app start: rewrite the blocks when they don't cover every profile on the phone yet. */
    suspend fun refreshIfStale() = withContext(Dispatchers.IO) {
        if (!ForeignRoot.isRooted()) return@withContext
        val st = FirewallCore.parseStatus(ForeignRoot.execute(FirewallCore.statusCommand())?.output.orEmpty())
        if (st.stale && st.rules.isNotEmpty()) save(st.rules.values)
    }

    /**
     * Apps that are only in a work profile or another user. Android hides those from
     * a normal app, so root lists them; the name comes from the app's own file. Only
     * users that are running are asked, so a locked private space stays private.
     */
    suspend fun otherProfileApps(context: Context, known: Set<String>): List<AppRow> = withContext(Dispatchers.IO) {
        val out = ForeignRoot.execute(FirewallCore.OTHER_APPS_COMMAND)?.output.orEmpty()
        val pm = context.packageManager
        FirewallCore.parseOtherApps(out).filterKeys { it !in known && it != context.packageName }.mapNotNull { (pkg, apk) ->
            try {
                @Suppress("DEPRECATION")
                val pi = pm.getPackageArchiveInfo(apk, PackageManager.GET_PERMISSIONS)
                if (pi != null && pi.requestedPermissions?.contains(Manifest.permission.INTERNET) != true) return@mapNotNull null
                val label = pi?.applicationInfo?.let { ai ->
                    ai.sourceDir = apk
                    ai.publicSourceDir = apk
                    pm.getApplicationLabel(ai).toString()
                }
                AppRow(pkg, label ?: pkg, system = false, otherProfile = true)
            } catch (_: Exception) {
                AppRow(pkg, pkg, system = false, otherProfile = true)
            }
        }
    }

    /** Apps that ask for internet access (an app without it can't go online anyway). */
    fun internetApps(context: Context): List<AppRow> {
        val pm = context.packageManager
        return try {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
                .asSequence()
                .filter { it.packageName != context.packageName }
                .filter { it.requestedPermissions?.contains(Manifest.permission.INTERNET) == true }
                .mapNotNull { pi ->
                    val ai = pi.applicationInfo ?: return@mapNotNull null
                    AppRow(pi.packageName, pm.getApplicationLabel(ai).toString(), (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
                }
                .sortedBy { it.label.lowercase() }
                .toList()
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/** Tweaks tab: block chosen apps from Wi-Fi, mobile data or both. */
@Composable
fun AppFirewallCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var state by remember { mutableStateOf<AppFirewall.State?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    suspend fun reload() { state = AppFirewall.state() }
    LaunchedEffect(Unit) { reload() }

    InfoCard(tr(R.string.fw_title)) {
        Text(tr(R.string.fw_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        val s = state
        when {
            s == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            s.lane == AppFirewall.Lane.NO_ROOT -> Text(tr(R.string.fw_needs_root), color = theme.mutedText, fontSize = 13.sp)
            else -> {
                val n = s.status.rules.size
                Text(
                    if (n == 0) tr(R.string.fw_none_blocked) else tr(R.string.fw_n_blocked, n),
                    color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                )
                if (s.lane == AppFirewall.Lane.NO_BOOT_SCRIPTS && n > 0) {
                    Text(tr(R.string.fw_no_boot), color = theme.mutedText, fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { showPicker = true },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                    ) { Text(tr(R.string.fw_choose_apps), fontWeight = FontWeight.Bold, color = theme.buttonText) }
                    if (n > 0) {
                        Button(
                            onClick = { confirmClear = true },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText),
                        ) { Text(tr(R.string.fw_unblock_all), color = theme.bodyText) }
                    }
                }
            }
        }
        if (busy) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
        }
    }

    if (showPicker) {
        AppFirewallDialog(
            initial = state?.status?.rules ?: emptyMap(),
            onDismiss = {
                showPicker = false
                scope.launch { reload() }
            },
        )
    }
    if (confirmClear) {
        ConfirmActionDialog(
            title = tr(R.string.fw_unblock_all),
            message = tr(R.string.fw_unblock_all_confirm),
            onConfirm = {
                confirmClear = false
                busy = true
                scope.launch {
                    val ok = AppFirewall.removeAll()
                    Toast.makeText(context, context.getString(if (ok) R.string.fw_all_unblocked else R.string.fw_failed), Toast.LENGTH_LONG).show()
                    reload()
                    busy = false
                }
            },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun AppFirewallDialog(initial: Map<String, FirewallCore.Rule>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var apps by remember { mutableStateOf<List<AppFirewall.AppRow>?>(null) }
    var rules by remember { mutableStateOf(initial) }
    var showSystem by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val own = withContext(Dispatchers.IO) { AppFirewall.internetApps(context) }
        apps = own
        val all = withContext(Dispatchers.IO) { AppFirewall.installedPackages(context) }
        val more = AppFirewall.otherProfileApps(context, all)
        if (more.isNotEmpty()) apps = (own + more).sortedBy { it.label.lowercase() }
    }

    fun toggle(pkg: String, wifi: Boolean) {
        if (saving) return
        val old = rules[pkg] ?: FirewallCore.Rule(pkg, wifi = false, data = false)
        val next = if (wifi) old.copy(wifi = !old.wifi) else old.copy(data = !old.data)
        val updated = rules.toMutableMap().apply {
            if (next.wifi || next.data) put(pkg, next) else remove(pkg)
        }
        val before = rules
        rules = updated
        saving = true
        scope.launch {
            if (!AppFirewall.save(updated.values)) {
                rules = before
                Toast.makeText(context, context.getString(R.string.fw_failed), Toast.LENGTH_LONG).show()
            }
            saving = false
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.85f)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF14141A))
                .padding(16.dp),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        tr(R.string.fw_title), color = theme.accent, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) {
                        Text(tr(R.string.done), color = theme.accent, fontWeight = FontWeight.Bold)
                    }
                }
                Text(tr(R.string.fw_dialog_hint), color = Color.Gray, fontSize = 12.sp)
                Text(tr(R.string.auto_fw_all_profiles), color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(tr(R.string.fw_search), color = Color.Gray) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(tr(R.string.fw_show_system), color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(checked = showSystem, onCheckedChange = { showSystem = it })
                }
                if (saving) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
                val list = apps
                if (list == null) {
                    Text(tr(R.string.ba_checking), color = Color.Gray, fontSize = 13.sp)
                } else {
                    val q = query.trim().lowercase()
                    val shown = list.filter { (showSystem || !it.system || rules.containsKey(it.pkg)) }
                        .filter { q.isEmpty() || it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q) }
                    if (shown.isEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(tr(if (showSystem || q.isNotEmpty()) R.string.fw_no_match else R.string.fw_no_user_apps), color = Color.Gray, fontSize = 13.sp)
                    }
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(shown, key = { it.pkg }) { app ->
                            val r = rules[app.pkg]
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(app.label, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (app.otherProfile) Text(tr(R.string.auto_fw_other_profile), color = theme.accent, fontSize = 11.sp)
                                    Text(app.pkg, color = Color.Gray, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                FirewallChip(tr(R.string.fw_wifi), r?.wifi == true) { toggle(app.pkg, wifi = true) }
                                Spacer(modifier = Modifier.width(6.dp))
                                FirewallChip(tr(R.string.fw_data), r?.data == true) { toggle(app.pkg, wifi = false) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A chip that reads "blocked" in red when on. */
@Composable
private fun FirewallChip(label: String, blocked: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (blocked) Color(0xFF7F1D1D) else Color(0xFF2A2A35))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (blocked) "✕ $label" else label,
            color = if (blocked) Color(0xFFFCA5A5) else Color(0xFFD4D4D8),
            fontSize = 12.sp,
            fontWeight = if (blocked) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
