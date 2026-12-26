package com.sovereign.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Display tweaks: display size (density), resolution and refresh rate, changed through
 * the system shell (root, Shizuku or Foxlink) the way `wm` and Android's own settings do.
 *
 * Every change is a trial: Sovereign asks "keep these settings?" for 15 seconds and puts
 * the previous values back if nobody answers. A shell-side watchdog does the same after
 * 25 seconds, so even a display Sovereign can no longer be used on (or Sovereign being
 * killed) can't leave the phone stuck.
 *
 * This object holds the parsing and script building, free of Android types for unit tests.
 */
object DisplayCore {
    data class Size(val w: Int, val h: Int) {
        override fun toString() = "${w}x$h"
    }

    /** What the phone is set to right now. Null overrides / rates mean "Android's default". */
    data class Snapshot(
        val physDensity: Int,
        val density: Int?,
        val physSize: Size,
        val size: Size?,
        val peak: String?,
        val min: String?,
    )

    /** What the user picked: size and resolution as percent of the phone's own, rate in Hz (null = phone decides). */
    data class Target(val densityPct: Int, val resPct: Int, val rate: Int?)

    val RES_STEPS = listOf(100, 90, 75)
    const val DENSITY_MIN = 70
    const val DENSITY_MAX = 150
    const val DENSITY_STEP = 5

    private val PHYS_D = Regex("""Physical density:\s*(\d+)""")
    private val OVR_D = Regex("""Override density:\s*(\d+)""")
    private val PHYS_S = Regex("""Physical size:\s*(\d+)x(\d+)""")
    private val OVR_S = Regex("""Override size:\s*(\d+)x(\d+)""")

    fun parseDensity(out: String): Pair<Int?, Int?> =
        PHYS_D.find(out)?.groupValues?.get(1)?.toIntOrNull() to OVR_D.find(out)?.groupValues?.get(1)?.toIntOrNull()

    fun parseSize(out: String): Pair<Size?, Size?> {
        fun m(r: Regex) = r.find(out)?.groupValues?.let { Size(it[1].toInt(), it[2].toInt()) }
        return m(PHYS_S) to m(OVR_S)
    }

    /** `settings get` prints "null" for an unset key. */
    fun parseSetting(v: String?): String? = v?.trim()?.takeUnless { it.isEmpty() || it == "null" || it.startsWith("Error") }

    fun rateValue(hz: Int) = "$hz.0"

    /** Shell lines that put the phone back exactly to [s]. */
    fun restoreScript(s: Snapshot): String = listOf(
        if (s.size == null) "wm size reset" else "wm size ${s.size}",
        if (s.density == null) "wm density reset" else "wm density ${s.density}",
        if (s.peak == null) "settings delete system peak_refresh_rate" else "settings put system peak_refresh_rate ${s.peak}",
        if (s.min == null) "settings delete system min_refresh_rate" else "settings put system min_refresh_rate ${s.min}",
    ).joinToString("\n")

    private fun even(x: Double) = ((x / 2).roundToInt() * 2)

    fun sizeFor(phys: Size, resPct: Int): Size? =
        if (resPct >= 100) null else Size(even(phys.w * resPct / 100.0), even(phys.h * resPct / 100.0))

    /** Density keeps text the same size when the resolution drops, then scales by the size choice. */
    fun densityFor(physDensity: Int, t: Target): Int? {
        if (t.densityPct == 100 && t.resPct >= 100) return null
        return (physDensity * (t.resPct / 100.0) * (t.densityPct / 100.0)).roundToInt()
    }

    /**
     * Shell lines that apply [t]. [rateFallback] is what "phone decides" means: the refresh
     * settings as they were before Sovereign first changed them.
     */
    fun applyScript(s: Snapshot, t: Target, rateFallback: Pair<String?, String?>): String {
        val size = sizeFor(s.physSize, t.resPct)
        val density = densityFor(s.physDensity, t)
        val (peak, min) = if (t.rate != null) rateValue(t.rate) to rateValue(t.rate) else rateFallback
        return restoreScript(s.copy(size = size, density = density, peak = peak, min = min))
    }

    /** Reads the current settings back as the user's choice. */
    fun targetOf(s: Snapshot): Target {
        val resPct = s.size?.let { (it.w * 100.0 / s.physSize.w).roundToInt() }?.coerceAtMost(100) ?: 100
        val base = s.physDensity * resPct / 100.0
        val densityPct = s.density?.let { (it * 100.0 / base).roundToInt() } ?: 100
        val p = s.peak?.toFloatOrNull()
        val m = s.min?.toFloatOrNull()
        // "Infinity" (always the highest rate) and other non-numbers count as the phone's own choice.
        val rate = if (p != null && m != null && p == m && p.isFinite() && p in 1f..1000f) p.roundToInt() else null
        return Target(densityPct, resPct, rate)
    }

    /** Distinct refresh rates (Hz, whole numbers) the screen supports at its own resolution. */
    fun rates(modes: List<Triple<Int, Int, Float>>, phys: Size): List<Int> {
        val same = modes.filter { (w, h, _) -> (w == phys.w && h == phys.h) || (w == phys.h && h == phys.w) }
        return (same.ifEmpty { modes }).map { it.third.roundToInt() }.distinct().sorted()
    }

    /**
     * Android's one-handed mode crashes System UI when the resolution changes: the display
     * change reaches it with an unknown rotation (-1), which it uses as an index
     * (OneHandedController -> DisplayCutout.getSideOverride). It only runs while one-handed
     * mode is on, so a resolution change switches it off for that moment and back on after,
     * only if it was on. The switch back runs on its own, so it happens even if Sovereign
     * is closed meanwhile.
     */
    fun guardResize(script: String, from: Size?, to: Size?): String {
        if (from == to) return script
        return listOf(
            "sov_oh=${'$'}(settings get secure one_handed_mode_enabled)",
            "if [ \"${'$'}sov_oh\" = 1 ]; then settings put secure one_handed_mode_enabled 0; fi",
            script,
            "if [ \"${'$'}sov_oh\" = 1 ]; then (sleep 3; settings put secure one_handed_mode_enabled 1) </dev/null >/dev/null 2>&1 & fi",
        ).joinToString("\n")
    }

    /** The watchdog: undoes the trial unless the marker still names another (newer) trial or was removed. */
    fun watchdogScript(marker: String, token: String, restore: String, seconds: Int): String = """
        sleep $seconds
        [ "${'$'}(cat $marker 2>/dev/null)" = "$token" ] || { rm -f "${'$'}0"; exit 0; }
        $restore
        rm -f $marker "${'$'}0"
    """.trimIndent()
}

object DisplayTweaks {
    private const val PREFS = "sovereign_display_tweaks"
    private const val K_SAVED = "saved"
    private const val K_DENSITY = "density"
    private const val K_SIZE = "size"
    private const val K_PEAK = "peak"
    private const val K_MIN = "min"
    const val TRIAL_SECONDS = 15
    /** The backstop if Sovereign is gone; long enough that a slow phone still gets its full countdown. */
    private const val WATCHDOG_SECONDS = 40
    /** Waits before the next resolution change: each one makes every open app redraw, and many in a row can overload a phone low on memory. */
    const val RESIZE_COOLDOWN_MS = 10_000L
    /** If the Keep screen hasn't shown by then, the countdown starts anyway. */
    private const val SHOW_TIMEOUT_MS = 8_000L
    private const val MARKER = "/data/local/tmp/.sov_display_trial"
    private const val WATCHDOG_DIR = "/data/local/tmp"

    /** [deadline] is null until the Keep screen is on show: the countdown starts once the phone has settled. */
    data class Pending(val token: String, val deadline: Long?, val restore: String, val resize: Boolean)

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending
    private val _resizedAt = MutableStateFlow(0L)
    /** When the resolution last changed (elapsedRealtime), for the cool-down. */
    val resizedAt: StateFlow<Long> = _resizedAt
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var timer: Job? = null

    private fun shizukuUsable(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    private fun shizukuExec(cmd: String): String = try {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", "{ $cmd\n} 2>&1"), null, null) as Process
        p.outputStream.close()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(30, TimeUnit.SECONDS)) {
            p.destroy(); "Error: timeout"
        } else if (p.exitValue() != 0) "Error: exit ${p.exitValue()}: ${out.trim()}" else out.trim()
    } catch (e: Throwable) {
        "Error: " + (e.cause?.message ?: e.message ?: e.javaClass.simpleName)
    }

    /** Root first, then Shizuku, then the Foxlink lane (RootShell falls through to it). */
    suspend fun hasShell(): Boolean = withContext(Dispatchers.IO) {
        RootShell.isRooted() || shizukuUsable() || FoxlinkLane.isConnected()
    }

    internal suspend fun sh(cmd: String): String = withContext(Dispatchers.IO) {
        when {
            RootShell.isRooted() -> RootShell.execute(cmd)
            shizukuUsable() -> shizukuExec(cmd)
            FoxlinkLane.isConnected() -> RootShell.execute(cmd)
            else -> "Error: no shell"
        }
    }

    suspend fun snapshot(): DisplayCore.Snapshot? {
        val out = sh("wm density; echo ===; wm size; echo ===; settings get system peak_refresh_rate; echo ===; settings get system min_refresh_rate")
        if (out.startsWith("Error")) return null
        val parts = out.split("===").map { it.trim() }
        if (parts.size < 4) return null
        val (pd, od) = DisplayCore.parseDensity(parts[0])
        val (ps, os) = DisplayCore.parseSize(parts[1])
        if (pd == null || ps == null) return null
        return DisplayCore.Snapshot(pd, od, ps, os, DisplayCore.parseSetting(parts[2]), DisplayCore.parseSetting(parts[3]))
    }

    fun rates(context: Context, phys: DisplayCore.Size): List<Int> {
        val d: Display? = try {
            if (Build.VERSION.SDK_INT >= 30) context.display
            else @Suppress("DEPRECATION") (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
        } catch (e: Exception) { null }
        val modes = d?.supportedModes?.map { Triple(it.physicalWidth, it.physicalHeight, it.refreshRate) }.orEmpty()
        return DisplayCore.rates(modes, phys)
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The settings from before Sovereign first changed anything; saved once, used by "Back to how it was". */
    private fun saveOriginals(c: Context, s: DisplayCore.Snapshot) {
        val p = prefs(c)
        if (p.getBoolean(K_SAVED, false)) return
        p.edit()
            .putBoolean(K_SAVED, true)
            .putString(K_DENSITY, s.density?.toString())
            .putString(K_SIZE, s.size?.toString())
            .putString(K_PEAK, s.peak)
            .putString(K_MIN, s.min)
            .apply()
    }

    fun hasOriginals(c: Context) = prefs(c).getBoolean(K_SAVED, false)

    private fun originals(c: Context, s: DisplayCore.Snapshot): DisplayCore.Snapshot {
        val p = prefs(c)
        if (!p.getBoolean(K_SAVED, false)) return s
        val size = p.getString(K_SIZE, null)?.split('x')?.let { DisplayCore.Size(it[0].toInt(), it[1].toInt()) }
        return s.copy(
            density = p.getString(K_DENSITY, null)?.toIntOrNull(),
            size = size,
            peak = p.getString(K_PEAK, null),
            min = p.getString(K_MIN, null),
        )
    }

    /** Starts a trial of [t]: the change is live at once and goes back unless [keep] is called. */
    /**
     * Runs [block] in DisplayTweaks' own scope, not the screen's: a new density restarts
     * Sovereign's screen, which would cancel a job tied to it halfway through the trial.
     */
    fun launchTrial(c: Context, block: suspend (Context) -> Boolean, onDone: (Boolean) -> Unit) {
        val app = c.applicationContext
        scope.launch {
            val ok = block(app)
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    suspend fun tryTarget(c: Context, s: DisplayCore.Snapshot, t: DisplayCore.Target): Boolean {
        saveOriginals(c, s)
        val orig = originals(c, s)
        val newSize = DisplayCore.sizeFor(s.physSize, t.resPct)
        return startTrial(
            c,
            DisplayCore.guardResize(DisplayCore.restoreScript(s), newSize, s.size),
            DisplayCore.guardResize(DisplayCore.applyScript(s, t, orig.peak to orig.min), s.size, newSize),
            resize = newSize != s.size,
        )
    }

    /** Puts back the settings from before Sovereign's first change, also as a trial. */
    suspend fun tryOriginals(c: Context, s: DisplayCore.Snapshot): Boolean {
        val orig = originals(c, s)
        return startTrial(
            c,
            DisplayCore.guardResize(DisplayCore.restoreScript(s), orig.size, s.size),
            DisplayCore.guardResize(DisplayCore.restoreScript(orig), s.size, orig.size),
            resize = orig.size != s.size,
        )
    }

    /** Whether "Back to how it was" would change the resolution. */
    fun restoreResizes(c: Context, s: DisplayCore.Snapshot) = originals(c, s).size != s.size

    private suspend fun startTrial(c: Context, restore: String, apply: String, resize: Boolean): Boolean {
        val token = UUID.randomUUID().toString().take(8)
        val watchdog = DisplayCore.watchdogScript(MARKER, token, restore, WATCHDOG_SECONDS)
        // One script file per trial: a running watchdog must never have its file rewritten.
        val file = "$WATCHDOG_DIR/.sov_display_revert_$token.sh"
        val script = listOf(
            "cat > $file <<'SOVEOF'",
            watchdog,
            "SOVEOF",
            "echo $token > $MARKER",
            "if command -v setsid >/dev/null 2>&1; then setsid sh $file </dev/null >/dev/null 2>&1 &",
            "else nohup sh $file </dev/null >/dev/null 2>&1 & fi",
            apply,
        ).joinToString("\n")
        val out = sh(script)
        if (out.startsWith("Error")) {
            sh("rm -f $MARKER; $restore")
            return false
        }
        if (resize) _resizedAt.value = SystemClock.elapsedRealtime()
        _pending.value = Pending(token, null, restore, resize)
        timer?.cancel()
        timer = scope.launch {
            delay(SHOW_TIMEOUT_MS)
            startCountdown(token)
        }
        withContext(Dispatchers.Main) {
            try {
                c.startActivity(Intent(c, DisplayConfirmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                android.util.Log.w("SovDisplay", "confirm screen did not open", e)
            }
        }
        return true
    }

    fun keep(c: Context) {
        val p = _pending.value ?: return
        _pending.value = null
        timer?.cancel()
        scope.launch {
            sh("[ \"$(cat $MARKER 2>/dev/null)\" = \"${p.token}\" ] && rm -f $MARKER")
        }
        // A kept "back to how it was" leaves nothing of Sovereign's to remember.
        scope.launch {
            val s = snapshot() ?: return@launch
            if (s.density == originals(c, s).density && s.size == originals(c, s).size &&
                s.peak == originals(c, s).peak && s.min == originals(c, s).min
            ) prefs(c).edit().clear().apply()
        }
    }

    /** Called when the Keep screen is on show (or after [SHOW_TIMEOUT_MS]); starts the countdown once. */
    fun startCountdown(token: String? = _pending.value?.token) {
        val p = _pending.value ?: return
        if (p.token != token || p.deadline != null) return
        _pending.value = p.copy(deadline = SystemClock.elapsedRealtime() + TRIAL_SECONDS * 1000L)
        timer?.cancel()
        timer = scope.launch {
            delay(TRIAL_SECONDS * 1000L)
            if (_pending.value?.token == p.token) revertNow()
        }
    }

    fun revertNow() {
        val p = _pending.value ?: return
        _pending.value = null
        timer?.cancel()
        if (p.resize) _resizedAt.value = SystemClock.elapsedRealtime()
        scope.launch { sh("${p.restore}\nrm -f $MARKER") }
    }
}

/**
 * "Keep these display settings?" with a countdown. Handles every display change itself
 * (configChanges), so a new density or resolution doesn't restart it mid-count.
 */
class DisplayConfirmActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(try { AutoTranslate.wrap(LocaleHelper.wrap(newBase)) } catch (e: Exception) { newBase })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                DisplayTweaks.revertNow()
            }
        })
        setContent {
            val pending by DisplayTweaks.pending.collectAsState()
            LaunchedEffect(Unit) { DisplayTweaks.startCountdown() }
            var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
            LaunchedEffect(Unit) {
                while (true) { delay(250); now = SystemClock.elapsedRealtime() }
            }
            val p = pending
            LaunchedEffect(p) { if (p == null) finish() }
            val left = p?.deadline?.let { ((it - now + 999) / 1000).coerceAtLeast(0) } ?: DisplayTweaks.TRIAL_SECONDS.toLong()
            ConfirmScreen(
                secondsLeft = left.toInt(),
                onKeep = {
                    DisplayTweaks.keep(applicationContext)
                    Toast.makeText(this, getString(R.string.dt_kept), Toast.LENGTH_SHORT).show()
                },
                onRevert = { DisplayTweaks.revertNow() },
            )
        }
    }
}

@Composable
private fun ConfirmScreen(secondsLeft: Int, onKeep: () -> Unit, onRevert: () -> Unit) {
    val c = LocalContext.current
    val accent = Color(0xFFF97316)
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0E0E13)).padding(28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(c.getString(R.string.dt_keep_title), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(10.dp))
            Text(c.getString(R.string.dt_keep_countdown, secondsLeft), color = Color.Gray, fontSize = 16.sp, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(28.dp))
            Button(
                onClick = onKeep,
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(0.8f).height(56.dp),
            ) { Text(c.getString(R.string.dt_keep), fontWeight = FontWeight.Bold, fontSize = 18.sp) }
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = onRevert,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(0.8f).height(56.dp),
            ) { Text(c.getString(R.string.dt_go_back), color = Color.White, fontSize = 18.sp) }
        }
    }
}

/** Tweaks tab: display size, resolution and refresh rate, each change kept only if confirmed. */
@Composable
fun DisplayTweaksCard() {
    val context = LocalContext.current
    val theme = currentTheme()
    var shell by remember { mutableStateOf<Boolean?>(null) }
    var snap by remember { mutableStateOf<DisplayCore.Snapshot?>(null) }
    var target by remember { mutableStateOf<DisplayCore.Target?>(null) }
    var rates by remember { mutableStateOf<List<Int>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    val pending by DisplayTweaks.pending.collectAsState()

    suspend fun reload() {
        shell = DisplayTweaks.hasShell()
        if (shell != true) return
        val s = DisplayTweaks.snapshot()
        snap = s
        if (s != null) {
            target = DisplayCore.targetOf(s)
            rates = DisplayTweaks.rates(context, s.physSize)
        }
    }
    LaunchedEffect(pending) { if (pending == null) reload() }
    val resizedAt by DisplayTweaks.resizedAt.collectAsState()
    var clock by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val coolLeft = ((resizedAt + DisplayTweaks.RESIZE_COOLDOWN_MS - clock + 999) / 1000).coerceAtLeast(0).toInt()
    LaunchedEffect(resizedAt) {
        clock = SystemClock.elapsedRealtime()
        while (resizedAt + DisplayTweaks.RESIZE_COOLDOWN_MS > clock) { delay(250); clock = SystemClock.elapsedRealtime() }
    }

    fun toast(id: Int) = Toast.makeText(context.applicationContext, context.getString(id), Toast.LENGTH_SHORT).show()

    InfoCard(tr(R.string.dt_title)) {
        Text(tr(R.string.dt_desc, DisplayTweaks.TRIAL_SECONDS), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(10.dp))
        val s = snap
        val t = target
        when {
            shell == null -> Text(tr(R.string.ba_checking), color = theme.mutedText, fontSize = 13.sp)
            shell == false -> Text(tr(R.string.dt_needs_lane), color = Color(0xFFF87171), fontSize = 13.sp)
            s == null || t == null -> Text(tr(R.string.dt_failed), color = Color(0xFFF87171), fontSize = 13.sp)
            else -> {
                val current = DisplayCore.targetOf(s)

                Text(tr(R.string.dt_size), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DtChip("−", false, theme.accent) {
                        target = t.copy(densityPct = (t.densityPct - DisplayCore.DENSITY_STEP).coerceAtLeast(DisplayCore.DENSITY_MIN))
                    }
                    Text(
                        tr(R.string.dt_percent, t.densityPct), color = theme.bodyText, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(72.dp), textAlign = TextAlign.Center,
                    )
                    DtChip("+", false, theme.accent) {
                        target = t.copy(densityPct = (t.densityPct + DisplayCore.DENSITY_STEP).coerceAtMost(DisplayCore.DENSITY_MAX))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    DtChip(tr(R.string.dt_default), t.densityPct == 100, theme.accent) { target = t.copy(densityPct = 100) }
                }
                Spacer(modifier = Modifier.height(10.dp))

                Text(tr(R.string.dt_resolution), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val steps = (DisplayCore.RES_STEPS + current.resPct).distinct().sortedDescending()
                    steps.forEach { pct ->
                        val label = if (pct >= 100) tr(R.string.dt_res_full, s.physSize.w, s.physSize.h) else tr(R.string.dt_percent, pct)
                        DtChip(label, t.resPct == pct, theme.accent) { target = t.copy(resPct = pct) }
                    }
                }
                Text(tr(R.string.dt_res_note), color = theme.mutedText, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(10.dp))

                if (rates.size > 1 || current.rate != null) {
                    Text(tr(R.string.dt_refresh), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        DtChip(tr(R.string.dt_rate_auto), t.rate == null, theme.accent) { target = t.copy(rate = null) }
                        (rates + listOfNotNull(current.rate)).distinct().sorted().forEach { hz ->
                            DtChip(tr(R.string.dt_rate_fixed, hz), t.rate == hz, theme.accent) { target = t.copy(rate = hz) }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                val waitApply = if (t.resPct != current.resPct) coolLeft else 0
                Button(
                    onClick = {
                        if (busy) return@Button
                        busy = true
                        DisplayTweaks.launchTrial(context, { DisplayTweaks.tryTarget(it, s, t) }) { ok ->
                            if (!ok) toast(R.string.dt_failed)
                            busy = false
                        }
                    },
                    enabled = !busy && pending == null && t != current && waitApply == 0,
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (waitApply > 0) tr(R.string.dt_wait, waitApply) else tr(R.string.dt_apply), fontWeight = FontWeight.Bold) }

                if (DisplayTweaks.hasOriginals(context)) {
                    val waitRestore = if (DisplayTweaks.restoreResizes(context, s)) coolLeft else 0
                    OutlinedButton(
                        onClick = {
                            if (busy) return@OutlinedButton
                            busy = true
                            DisplayTweaks.launchTrial(context, { DisplayTweaks.tryOriginals(it, s) }) { ok ->
                                if (!ok) toast(R.string.dt_failed)
                                busy = false
                            }
                        },
                        enabled = !busy && pending == null && waitRestore == 0,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (waitRestore > 0) tr(R.string.dt_wait, waitRestore) else tr(R.string.dt_restore), color = theme.bodyText) }
                }
            }
        }
    }
}

@Composable
private fun DtChip(label: String, on: Boolean, accent: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (on) accent else Color(0xFF2A2A35))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(label, color = if (on) Color.White else Color(0xFFD4D4D8), fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
    }
}
