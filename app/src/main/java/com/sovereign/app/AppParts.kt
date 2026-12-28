package com.sovereign.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.TextStyle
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
 * Tracker & autostart blocker (root). Ad and tracking kits put their own background
 * parts (services, receivers, providers) inside an app, and an app starts itself
 * through a receiver that listens for the end of a start. Android can switch off a
 * single part of an app; this does that, and remembers what the part was set to
 * before, so turning it back on is exact.
 *
 * Only apps the user installed are listed: a system app's boot part can matter for
 * the phone itself. Screens (activities) are left alone, because an app that opens
 * a screen that is off can crash.
 */
object PartsCore {
    const val DIR = "/data/adb/sovereign/parts"
    const val RECORD = "$DIR/blocked"

    /** Start of a class name to who it belongs to. Push services stay out: blocking them stops messages. */
    val TRACKERS: List<Pair<String, String>> = listOf(
        "com.google.android.gms.ads." to "Google Ads",
        "com.google.android.gms.measurement." to "Google Analytics",
        "com.google.android.gms.analytics." to "Google Analytics",
        "com.google.firebase.crashlytics." to "Firebase Crashlytics",
        "com.crashlytics." to "Crashlytics",
        "com.facebook.ads." to "Facebook Ads",
        "com.facebook.appevents." to "Facebook Analytics",
        "com.appsflyer." to "AppsFlyer",
        "com.adjust.sdk." to "Adjust",
        "com.unity3d.ads." to "Unity Ads",
        "com.unity3d.services." to "Unity Ads",
        "com.applovin." to "AppLovin",
        "com.ironsource." to "ironSource",
        "com.mopub." to "MoPub",
        "com.inmobi." to "InMobi",
        "com.vungle." to "Vungle",
        "com.chartboost.sdk." to "Chartboost",
        "com.adcolony." to "AdColony",
        "com.bytedance.sdk.openadsdk." to "Pangle",
        "com.mbridge.msdk." to "Mintegral",
        "com.startapp." to "StartApp",
        "com.flurry." to "Flurry",
        "com.mixpanel." to "Mixpanel",
        "io.branch." to "Branch",
        "com.amplitude." to "Amplitude",
        "com.segment.analytics." to "Segment",
        "com.comscore." to "comScore",
        "com.umeng." to "Umeng",
        "com.tapjoy." to "Tapjoy",
        "com.fyber." to "Fyber",
        "com.smaato." to "Smaato",
        "com.ogury." to "Ogury",
        "io.presage." to "Ogury",
        "com.yandex.metrica." to "AppMetrica",
        "io.appmetrica." to "AppMetrica",
        "com.my.tracker." to "MyTracker",
        "com.my.target." to "myTarget",
        "com.kochava." to "Kochava",
        "com.singular.sdk." to "Singular",
        "com.leanplum." to "Leanplum",
        "com.amazon.device.ads." to "Amazon Ads",
        "com.criteo." to "Criteo",
        "com.pubmatic." to "PubMatic",
        "com.digitalturbine." to "Digital Turbine",
        "com.huawei.hms.ads." to "Huawei Ads",
        "com.hyprmx." to "HyprMX",
        "net.pubnative." to "PubNative",
        "com.taboola." to "Taboola",
        "com.outbrain." to "Outbrain",
        "com.newrelic." to "New Relic",
        "com.microsoft.clarity." to "Microsoft Clarity",
        "com.smartlook." to "Smartlook",
        "com.hotjar." to "Hotjar",
        "com.bugsnag." to "Bugsnag",
    )

    val BOOT_ACTIONS = listOf(
        "android.intent.action.BOOT_COMPLETED",
        "android.intent.action.LOCKED_BOOT_COMPLETED",
        "android.intent.action.QUICKBOOT_POWERON",
        "com.htc.intent.action.QUICKBOOT_POWERON",
    )

    /** Who a part belongs to, or null. An app's own parts never count ([pkg] made by the kit's owner). */
    fun trackerOf(cls: String, pkg: String): String? =
        TRACKERS.firstOrNull { cls.startsWith(it.first) && !it.first.startsWith("$pkg.") && !pkg.startsWith(it.first.dropLast(1)) }?.second

    /**
     * Added to a record's value once the part is unblocked. Android writes the change to
     * disk about 10 seconds later, so a phone that goes down right then comes back with the
     * part still off; the record stays until the part has been seen on (AppParts.reapply).
     */
    const val FREED = 10

    fun blocked(record: Map<Id, Int>) = record.filterValues { it < FREED }

    /** [cls] is always the full class name. */
    data class Id(val pkg: String, val cls: String) {
        override fun toString() = "$pkg/$cls"
    }

    private val CLS = Regex("^[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*$")

    fun valid(id: Id) = FirewallCore.validPackage(id.pkg) && CLS.matches(id.cls)

    fun parseRecord(text: String): Map<Id, Int> {
        val out = linkedMapOf<Id, Int>()
        for (raw in text.lines()) {
            val p = raw.trim().split(' ')
            if (p.size != 2) continue
            val id = Id(p[0].substringBefore('/'), p[0].substringAfter('/', ""))
            val was = p[1].toIntOrNull() ?: continue
            if (valid(id)) out[id] = was
        }
        return out
    }

    fun serialize(record: Map<Id, Int>): String =
        record.filterKeys(::valid).entries.joinToString("") { "${it.key} ${it.value}\n" }

    private const val USERS = "U=$(pm list users 2>/dev/null | sed -n 's/.*UserInfo{\\([0-9]*\\):.*/\\1/p'); [ -n \"\$U\" ] || U=0; "

    /** Switches parts in every user and profile; a profile without the app just says no. */
    private fun each(verb: String, ids: Collection<Id>) =
        if (ids.isEmpty()) "" else "for c in ${ids.joinToString(" ") { SovBind.q(it.toString()) }}; do for u in \$U; do pm $verb --user \$u \"\$c\"; done; done >/dev/null 2>&1; "

    private fun write(record: Map<Id, Int>) =
        "mkdir -p $DIR && chmod 0700 $DIR && echo ${SovBind.b64(serialize(record))} | base64 -d > $RECORD.new && mv $RECORD.new $RECORD && "

    /** Writes [record], but not within half a minute of the last change. */
    fun forgetCommand(record: Map<Id, Int>): String =
        "[ $(($(date +%s) - $(stat -c %Y $RECORD))) -gt 30 ] && " + write(record) + "echo @@OK"

    /** Record first, then switch off: a part that is off without a record could not be found again. */
    fun blockCommand(ids: Collection<Id>, record: Map<Id, Int>): String {
        val good = ids.filter(::valid)
        return USERS + write(record) + "{ " + each("disable", good) + "echo @@OK; }"
    }

    /** Back to exactly what each part was: set on by the app itself (1), or the app's default. */
    fun unblockCommand(ids: Map<Id, Int>, record: Map<Id, Int>): String {
        val good = ids.filterKeys(::valid)
        val on = good.filterValues { it == PackageManager.COMPONENT_ENABLED_STATE_ENABLED }.keys
        return USERS + each("enable", on) + each("default-state", good.keys - on) + write(record) + "echo @@OK"
    }
}

object AppParts {
    data class Part(val id: PartsCore.Id, val tracker: String?, val boot: Boolean, val blocked: Boolean)

    data class App(val pkg: String, val label: String, val parts: List<Part>)

    /** A command line holds about 128 KB; stay far below. */
    private const val AT_ONCE = 200

    /** Parts the user blocked and what each was set to before. */
    suspend fun record(): Map<PartsCore.Id, Int> = PartsCore.blocked(fullRecord())

    private suspend fun fullRecord(): Map<PartsCore.Id, Int> = withContext(Dispatchers.IO) {
        PartsCore.parseRecord(ForeignRoot.execute("cat ${PartsCore.RECORD} 2>/dev/null")?.output.orEmpty())
    }

    private fun setting(pm: PackageManager, id: PartsCore.Id): Int? =
        try { pm.getComponentEnabledSetting(ComponentName(id.pkg, id.cls)) } catch (_: Exception) { null }

    private fun off(setting: Int?) = setting != null && setting >= PackageManager.COMPONENT_ENABLED_STATE_DISABLED

    /** The user's own apps that have a tracking part or start themselves. */
    @Suppress("DEPRECATION")
    suspend fun scan(context: Context): List<App> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val rec = fullRecord()
        val all = PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE
        val boot = PartsCore.BOOT_ACTIONS.flatMapTo(HashSet()) { a ->
            runCatching { pm.queryBroadcastReceivers(Intent(a), all) }.getOrDefault(emptyList())
                .mapNotNull { it.activityInfo }.map { PartsCore.Id(it.packageName, it.name) }
        }
        val apps = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
        apps.filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != context.packageName }.mapNotNull { ai ->
            val found = ArrayList<ComponentInfo>()
            // One kind at a time: a very big app doesn't fit in one answer.
            for (kind in listOf(PackageManager.GET_SERVICES, PackageManager.GET_RECEIVERS, PackageManager.GET_PROVIDERS)) {
                val pi = runCatching { pm.getPackageInfo(ai.packageName, kind or all) }.getOrNull() ?: continue
                pi.services?.let(found::addAll); pi.receivers?.let(found::addAll); pi.providers?.let(found::addAll)
            }
            val parts = found.mapNotNull { ci ->
                val id = PartsCore.Id(ai.packageName, ci.name)
                val tracker = PartsCore.trackerOf(ci.name, ai.packageName)
                val starts = id in boot
                if (tracker == null && !starts || !PartsCore.valid(id)) return@mapNotNull null
                val set = setting(pm, id) ?: return@mapNotNull null
                val isOff = off(set) || set == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && !ci.enabled
                // Off, but not by us: the app itself keeps it off.
                if (isOff && id !in rec) null else Part(id, tracker, starts, blocked = isOff)
            }.distinctBy { it.id }.sortedBy { it.id.cls }
            if (parts.isEmpty()) null else App(ai.packageName, pm.getApplicationLabel(ai).toString(), parts)
        }.sortedBy { it.label.lowercase() }
    }

    /** Returns true when every part ended up as asked. */
    suspend fun set(context: Context, ids: Collection<PartsCore.Id>, block: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext true
        val pm = context.packageManager
        var rec = fullRecord()
        for (some in ids.chunked(AT_ONCE)) {
            val cmd = if (block) {
                rec = rec + some.associateWith {
                    rec[it]?.rem(PartsCore.FREED)
                        ?: (setting(pm, it) ?: 0).takeIf { s -> s == PackageManager.COMPONENT_ENABLED_STATE_ENABLED }
                        ?: PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                }
                PartsCore.blockCommand(some, rec)
            } else {
                val was = some.associateWith { rec[it]?.rem(PartsCore.FREED) ?: PackageManager.COMPONENT_ENABLED_STATE_DEFAULT }
                rec = rec + was.mapValues { it.value + PartsCore.FREED }
                PartsCore.unblockCommand(was, rec)
            }
            if (ForeignRoot.execute(cmd)?.output?.trim()?.endsWith("@@OK") != true) return@withContext false
        }
        ids.all { off(setting(pm, it)) == block }
    }

    /** Unblock everything, parts of apps that are gone included. */
    suspend fun clear(context: Context): Boolean {
        val rec = record()
        set(context, rec.keys, block = false)
        return record().isEmpty()
    }

    /**
     * At app start: an app can switch its own part back on, so switch it off again. And
     * finish unblocking what a sudden restart undid, then forget the parts that are on.
     */
    suspend fun reapply(context: Context) = withContext(Dispatchers.IO) {
        if (!ForeignRoot.isRooted()) return@withContext
        val pm = context.packageManager
        val all = fullRecord()
        val back = PartsCore.blocked(all).keys.filter { id -> setting(pm, id)?.let { !off(it) } == true }
        if (back.isNotEmpty()) set(context, back, block = true)
        val freed = all.keys - PartsCore.blocked(all).keys
        if (freed.isEmpty()) return@withContext
        val (still, on) = freed.partition { off(setting(pm, it)) }
        if (still.isNotEmpty()) set(context, still, block = false)
        // Only once the change is surely on disk.
        if (on.isNotEmpty()) ForeignRoot.execute(PartsCore.forgetCommand(fullRecord() - on.toSet()))
    }
}

/** Tweaks tab: switch off ad and tracking parts, and what starts itself. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AppPartsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var rooted by remember { mutableStateOf<Boolean?>(null) }
    var blocked by remember { mutableStateOf(0) }
    var open by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    suspend fun reload() {
        val r = ForeignRoot.isRooted()
        blocked = if (r) AppParts.record().size else 0
        rooted = r
    }
    LaunchedEffect(Unit) { reload() }

    InfoCard(tr(R.string.auto_parts_title)) {
        Text(tr(R.string.auto_parts_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        when (rooted) {
            null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            false -> Text(tr(R.string.auto_root_tool_needs_root), color = theme.mutedText, fontSize = 13.sp)
            else -> {
                Text(
                    if (blocked == 0) tr(R.string.auto_parts_none) else tr(R.string.auto_parts_n, blocked),
                    color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { open = true }, enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                    ) { Text(tr(R.string.auto_parts_choose), fontWeight = FontWeight.Bold, color = theme.buttonText) }
                    if (blocked > 0) Button(
                        onClick = { confirmClear = true }, enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = theme.cardFill, contentColor = theme.bodyText),
                    ) { Text(tr(R.string.auto_parts_clear), color = theme.bodyText) }
                }
            }
        }
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), color = theme.accent)
    }

    if (open) AppPartsDialog { open = false; scope.launch { reload() } }
    if (confirmClear) ConfirmActionDialog(
        title = tr(R.string.auto_parts_clear), message = tr(R.string.auto_parts_clear_confirm),
        onConfirm = {
            confirmClear = false
            busy = true
            scope.launch {
                if (!AppParts.clear(context)) Toast.makeText(context, context.getString(R.string.auto_parts_failed), Toast.LENGTH_LONG).show()
                reload()
                busy = false
            }
        },
        onDismiss = { confirmClear = false },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AppPartsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var apps by remember { mutableStateOf<List<AppParts.App>?>(null) }
    var query by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { apps = AppParts.scan(context) }

    fun set(parts: List<AppParts.Part>, block: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            if (!AppParts.set(context, parts.filter { it.blocked != block }.map { it.id }, block)) {
                Toast.makeText(context, context.getString(R.string.auto_parts_failed), Toast.LENGTH_LONG).show()
            }
            apps = AppParts.scan(context)
            busy = false
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.85f).clip(RoundedCornerShape(18.dp)).background(Color(0xFF14141A)).padding(16.dp)) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(R.string.auto_parts_title), color = theme.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text(tr(R.string.done), color = theme.accent, fontWeight = FontWeight.Bold) }
                }
                Text(tr(R.string.auto_parts_hint), color = Color.Gray, fontSize = 12.sp)
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true, textStyle = TextStyle(color = Color.White),
                    placeholder = { Text(tr(R.string.fw_search), color = Color.Gray) }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                )
                val list = apps
                if (busy || list == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = theme.accent)
                if (list != null) {
                    val everyTracker = list.flatMap { it.parts }.filter { it.tracker != null }
                    if (everyTracker.any { !it.blocked }) TextButton(enabled = !busy, onClick = { set(everyTracker, true) }) {
                        Text(tr(R.string.auto_parts_all_trackers, everyTracker.count { !it.blocked }), color = theme.accent, fontWeight = FontWeight.Bold)
                    }
                    val q = query.trim().lowercase()
                    val shown = list.filter { q.isEmpty() || it.label.lowercase().contains(q) || it.pkg.contains(q) }
                    if (shown.isEmpty()) Text(tr(R.string.auto_parts_nothing), color = Color.Gray, fontSize = 13.sp)
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(shown, key = { it.pkg }) { app ->
                            Column(modifier = Modifier.fillMaxWidth().clickable { expanded = if (expanded == app.pkg) null else app.pkg }.padding(vertical = 8.dp)) {
                                Text(app.label, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val trackers = app.parts.filter { it.tracker != null }
                                val starts = app.parts.filter { it.boot }
                                if (trackers.isNotEmpty()) Text(trackers.mapNotNull { it.tracker }.distinct().joinToString(), color = Color.Gray, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                                    if (trackers.isNotEmpty()) PartChip(tr(R.string.auto_parts_trackers, trackers.count { it.blocked }, trackers.size), trackers.all { it.blocked }) { set(trackers, !trackers.all { it.blocked }) }
                                    if (starts.isNotEmpty()) PartChip(tr(R.string.auto_parts_autostart), starts.all { it.blocked }) { set(starts, !starts.all { it.blocked }) }
                                }
                                if (expanded == app.pkg) for (p in app.parts) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 6.dp, start = 8.dp)) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(p.id.cls.substringAfterLast('.'), color = Color(0xFFD4D4D8), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(listOfNotNull(p.tracker, if (p.boot) tr(R.string.auto_parts_autostart) else null).joinToString(), color = Color.Gray, fontSize = 11.sp)
                                        }
                                        PartChip(tr(if (p.blocked) R.string.auto_parts_blocked else R.string.auto_parts_block), p.blocked) { set(listOf(p), !p.blocked) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Reads "blocked" in red when on, like the internet blocker's. */
@Composable
private fun PartChip(label: String, blocked: Boolean, onClick: () -> Unit) {
    Text(
        if (blocked) "✕ $label" else label,
        color = if (blocked) Color(0xFFFCA5A5) else Color(0xFFD4D4D8), fontSize = 12.sp,
        fontWeight = if (blocked) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (blocked) Color(0xFF7F1D1D) else Color(0xFF2A2A35))
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
    )
}
