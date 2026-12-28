package com.sovereign.app

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Per-app settings: refresh rate, brightness and screen rotation of its own for each app
 * you pick, put back when you leave it. App Lock's service says which app is in front;
 * root, Shizuku or Foxlink writes Android's own settings.
 *
 * What the settings were before is stored before anything is changed, so they come back
 * even if Sovereign or the phone stops in the middle.
 */
object AppSettingsCore {
    enum class Rotation { AUTO, PORTRAIT, LANDSCAPE }

    /** Null means "leave it as it is". [brightness] is 1 to 100, like the slider. */
    data class Rule(val rate: Int? = null, val brightness: Int? = null, val rotation: Rotation? = null) {
        val empty get() = rate == null && brightness == null && rotation == null
    }

    fun serialize(rules: Map<String, Rule>): Set<String> =
        rules.filter { FirewallCore.validPackage(it.key) && !it.value.empty }
            .map { (p, r) -> "$p ${r.rate ?: "-"} ${r.brightness ?: "-"} ${r.rotation ?: "-"}" }.toSet()

    fun parse(lines: Collection<String>): Map<String, Rule> = lines.mapNotNull { l ->
        val f = l.split(' ')
        if (f.size != 4 || !FirewallCore.validPackage(f[0])) return@mapNotNull null
        val r = Rule(
            f[1].toIntOrNull()?.takeIf { it in 1..1000 },
            f[2].toIntOrNull()?.takeIf { it in 1..100 },
            Rotation.entries.firstOrNull { it.name == f[3] },
        )
        if (r.empty) null else f[0] to r
    }.toMap()

    /**
     * Android's slider is not even: half way is far less than half the light. This is
     * its own curve, from the slider's place to the stored 1 to 255.
     */
    fun light(percent: Int): Int {
        val x = percent.coerceIn(1, 100) / 100.0
        val v = if (x <= 0.5) (x / 0.5) * (x / 0.5) else exp((x - 0.55991073) / 0.17883277) + 0.28466892
        return (1 + v / 12.0 * 254).roundToInt().coerceIn(1, 255)
    }

    /** Android's own settings (table "system") that make up [r], in the order to write them. */
    fun values(r: Rule): Map<String, String> = buildMap {
        r.rate?.let { put("peak_refresh_rate", DisplayCore.rateValue(it)); put("min_refresh_rate", DisplayCore.rateValue(it)) }
        r.brightness?.let { put("screen_brightness_mode", "0"); put("screen_brightness", light(it).toString()) }
        r.rotation?.let {
            put("accelerometer_rotation", if (it == Rotation.AUTO) "1" else "0")
            if (it != Rotation.AUTO) put("user_rotation", if (it == Rotation.LANDSCAPE) "1" else "0")
        }
    }

    private val VALUE = Regex("[A-Za-z0-9.+-]{1,40}")

    fun readScript(keys: Collection<String>) = keys.joinToString("\n") { "echo \"$it=\$(settings get system $it)\"" }

    /** Null when an answer is missing or not a plain value: then nothing may be changed. */
    fun parseRead(out: String, keys: Collection<String>): Map<String, String>? {
        val got = out.lines().filter { '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
        return keys.associateWith { k -> got[k]?.takeIf { VALUE.matches(it) } ?: return null }
    }

    /** `settings get` says "null" for a setting that isn't there. */
    private fun put(key: String, value: String) =
        if (value == "null") "settings delete system $key" else "settings put system $key $value"

    /**
     * From an app with settings in [before] (the values to go back to, for all it changed)
     * to one that [want]s its own. [before] already holds the old value of all in [want].
     */
    fun switchScript(before: Map<String, String>, want: Map<String, String>): String =
        ((before - want.keys).map { put(it.key, it.value) } + want.map { put(it.key, it.value) } + "echo @@OK").joinToString("\n")

    private val TOP = Regex("ResumedActivity[:=].*? u\\d+ ([A-Za-z0-9_.]+)/")
    const val TOP_COMMAND = "dumpsys activity activities | grep -m1 -E '(topResumedActivity=|mResumedActivity:|ResumedActivity:)'"
    fun parseTop(out: String): String? = TOP.find(out)?.groupValues?.get(1)
}

object AppSettings {
    private const val PREFS = "sovereign_app_settings"
    private const val K_ON = "on"
    private const val K_RULES = "rules"
    /** Not part of a settings backup: these belong to this phone, right now. */
    const val BEFORE_PREFS = "sovereign_app_settings_before"

    data class Config(val on: Boolean, val rules: Map<String, AppSettingsCore.Rule>)

    @Volatile private var cached: Config? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private class Front(val context: Context, val pkg: String?, val sure: Boolean)
    /** Only the newest matters when apps change quickly. */
    private val fronts = Channel<Front>(Channel.CONFLATED)
    /** What is set right now by us; null when that isn't known (Sovereign just started). */
    private var applied: Map<String, String>? = null

    init {
        scope.launch { for (f in fronts) try { switch(f) } catch (_: Exception) { applied = null } }
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun beforePrefs(c: Context) = c.getSharedPreferences(BEFORE_PREFS, Context.MODE_PRIVATE)

    fun config(c: Context): Config = cached ?: prefs(c).let {
        Config(it.getBoolean(K_ON, true), AppSettingsCore.parse(it.getStringSet(K_RULES, emptySet()).orEmpty()))
    }.also { cached = it }

    private fun save(c: Context, cfg: Config) {
        prefs(c).edit().putBoolean(K_ON, cfg.on).putStringSet(K_RULES, AppSettingsCore.serialize(cfg.rules)).apply()
        cached = cfg
    }

    fun setOn(c: Context, on: Boolean) = save(c, config(c).copy(on = on))

    fun setRule(c: Context, pkg: String, rule: AppSettingsCore.Rule) {
        val cfg = config(c)
        save(c, cfg.copy(rules = if (rule.empty) cfg.rules - pkg else cfg.rules + (pkg to rule)))
    }

    /** [sure] is false when the window may only be something floating over another app. */
    fun front(c: Context, pkg: String, sure: Boolean) { fronts.trySend(Front(c.applicationContext, pkg, sure)) }

    /** The service starts or stops: whatever is still changed goes back. */
    fun reset(c: Context) { fronts.trySend(Front(c.applicationContext, null, true)) }

    /** Force-stopping Sovereign takes the service away without a word; then this puts things back. */
    fun leftovers(c: Context) { if (before(c).isNotEmpty() && !AppLock.isServiceRunning(c)) reset(c) }

    @Suppress("UNCHECKED_CAST")
    private fun before(c: Context): Map<String, String> = beforePrefs(c).all.filterValues { it is String } as Map<String, String>

    private suspend fun switch(f: Front) {
        val c = f.context
        val cfg = config(c)
        val old = before(c)
        if (old.isEmpty() && (!cfg.on || cfg.rules.isEmpty())) return
        val pkg = if (f.sure) f.pkg else AppSettingsCore.parseTop(DisplayTweaks.sh(AppSettingsCore.TOP_COMMAND)) ?: return
        val want = if (cfg.on) cfg.rules[pkg]?.let(AppSettingsCore::values).orEmpty() else emptyMap()
        if (want.isEmpty() && old.isEmpty()) { applied = want; return }
        if (want == applied) return
        val new = want.keys - old.keys
        val all = if (new.isEmpty()) old
        else old + (AppSettingsCore.parseRead(DisplayTweaks.sh(AppSettingsCore.readScript(new)), new) ?: return)
        if (!store(c, all)) return
        applied = null
        if (!DisplayTweaks.sh(AppSettingsCore.switchScript(all, want)).contains("@@OK")) return
        store(c, all.filterKeys { it in want })
        applied = want
    }

    /** Written to disk before going on. */
    private fun store(c: Context, values: Map<String, String>): Boolean =
        beforePrefs(c).edit().clear().apply { values.forEach { (k, v) -> putString(k, v) } }.commit()
}

/** Tweaks tab: refresh rate, brightness and rotation per app. */
@Composable
fun AppSettingsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var shell by remember { mutableStateOf<Boolean?>(null) }
    var tick by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shell = DisplayTweaks.hasShell(); AppSettings.leftovers(context) }
    val cfg = remember(tick) { AppSettings.config(context) }
    val watching = remember(tick) { AppLock.isServiceRunning(context) }

    InfoCard(tr(R.string.auto_aset_title)) {
        Text(tr(R.string.auto_aset_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        when {
            shell == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            shell == false -> Text(tr(R.string.auto_aset_needs_shell), color = theme.mutedText, fontSize = 13.sp)
            !watching -> {
                Text(tr(R.string.auto_aset_needs_service), color = theme.bodyText, fontSize = 13.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        busy = true
                        scope.launch {
                            if (!AppLock.enableWithShell(context)) Toast.makeText(context, context.getString(R.string.auto_crash_failed), Toast.LENGTH_LONG).show()
                            busy = false
                            tick++
                        }
                    },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                ) { Text(tr(R.string.auto_aset_turn_on), fontWeight = FontWeight.Bold) }
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(tr(R.string.auto_aset_count, cfg.rules.size), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Switch(checked = cfg.on, onCheckedChange = { AppSettings.setOn(context, it); tick++ })
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = { open = true },
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.buttonText),
                ) { Text(tr(R.string.fw_choose_apps), fontWeight = FontWeight.Bold) }
            }
        }
    }
    if (open) AppSettingsDialog { open = false; tick++ }
}

@Composable
private fun AppSettingsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<AppLock.AppRow>?>(null) }
    var rates by remember { mutableStateOf<List<Int>>(emptyList()) }
    var rules by remember { mutableStateOf(AppSettings.config(context).rules) }
    var openPkg by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        DisplayTweaks.snapshot()?.let { rates = DisplayTweaks.rates(context, it.physSize) }
        // The ones that already have settings come first; that order stays while you change them.
        apps = withContext(Dispatchers.IO) { AppLock.launchableApps(context) }.sortedBy { it.pkg !in rules }
    }

    fun set(pkg: String, rule: AppSettingsCore.Rule) {
        AppSettings.setRule(context, pkg, rule)
        rules = AppSettings.config(context).rules
    }

    ScriptDialog(tr(R.string.auto_aset_title), onDismiss) {
        Text(tr(R.string.auto_aset_how), color = Color.Gray, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text(tr(R.string.fw_search), color = Color.Gray) }, modifier = Modifier.fillMaxWidth(),
        )
        val list = apps
        if (list == null) Text(tr(R.string.ba_checking), color = Color.Gray, fontSize = 13.sp)
        val q = query.trim().lowercase()
        val shown = list.orEmpty().filter { q.isEmpty() || it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q) }
        if (list != null && shown.isEmpty()) Text(tr(R.string.fw_no_match), color = Color.Gray, fontSize = 13.sp)
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(shown, key = { it.pkg }) { app ->
                val rule = rules[app.pkg] ?: AppSettingsCore.Rule()
                val expanded = openPkg == app.pkg
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { openPkg = if (expanded) null else app.pkg }.padding(vertical = 8.dp),
                    ) {
                        if (app.icon != null) Image(bitmap = app.icon, contentDescription = null, modifier = Modifier.size(36.dp))
                        else Spacer(modifier = Modifier.size(36.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(app.label, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!rule.empty) Text(ruleText(rule), color = currentTheme().accent, fontSize = 12.sp)
                        }
                    }
                    if (expanded) RuleEditor(rule, rates) { set(app.pkg, it) }
                }
            }
        }
    }
}

@Composable
private fun ruleText(r: AppSettingsCore.Rule): String = listOfNotNull(
    r.rate?.let { "$it Hz" },
    r.brightness?.let { tr(R.string.auto_aset_light_short, it) },
    r.rotation?.let { rotationText(it) },
).joinToString(" · ")

@Composable
private fun rotationText(r: AppSettingsCore.Rotation): String = tr(when (r) {
    AppSettingsCore.Rotation.AUTO -> R.string.auto_aset_rot_auto
    AppSettingsCore.Rotation.PORTRAIT -> R.string.auto_aset_rot_up
    AppSettingsCore.Rotation.LANDSCAPE -> R.string.auto_aset_rot_side
})

@Composable
private fun RuleEditor(rule: AppSettingsCore.Rule, rates: List<Int>, onChange: (AppSettingsCore.Rule) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 12.dp)) {
        if (rates.size > 1) Choice(
            tr(R.string.auto_aset_rate), listOf(null to tr(R.string.auto_aset_leave)) + rates.map { it to "$it Hz" }, rule.rate,
        ) { onChange(rule.copy(rate = it)) }
        Choice(
            tr(R.string.auto_aset_light), listOf(false to tr(R.string.auto_aset_leave), true to tr(R.string.auto_aset_own)), rule.brightness != null,
        ) { onChange(rule.copy(brightness = if (it) rule.brightness ?: 50 else null)) }
        rule.brightness?.let { saved ->
            var at by remember(saved) { mutableStateOf(saved.toFloat()) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Slider(value = at, onValueChange = { at = it }, valueRange = 1f..100f, onValueChangeFinished = { onChange(rule.copy(brightness = at.roundToInt())) }, modifier = Modifier.weight(1f))
                Text("${at.roundToInt()}%", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 10.dp))
            }
        }
        Choice(
            tr(R.string.auto_aset_rot), listOf<Pair<AppSettingsCore.Rotation?, String>>(null to tr(R.string.auto_aset_leave)) + AppSettingsCore.Rotation.entries.map { it to rotationText(it) }, rule.rotation,
        ) { onChange(rule.copy(rotation = it)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choice(title: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((value, label) in options) FilterChip(
            selected = value == selected, onClick = { onPick(value) },
            label = { Text(label, color = Color.White, fontSize = 12.sp) },
        )
    }
}
