package com.sovereign.app

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Installs the running custom ROM's updates from inside Sovereign.
 *
 * The update comes from the ROM's own feed ([RomFeed]) and is handed to
 * Android's own A/B installer, update_engine, which streams payload.bin from
 * the ROM's server, checks it against the ROM's signing key and writes the
 * OTHER slot while the phone keeps running. The running slot is never
 * touched; on success update_engine marks the other slot to boot next.
 * Before the restart, root is carried over by patching the new slot's boot
 * image with Sovereign's Magisk engine (the same step as "Patch other slot").
 */
object OtaInstaller {

    sealed interface State {
        data object Idle : State
        data object Checking : State
        /** The ROM publishes no feed Sovereign can read. */
        data object NoFeed : State
        data class CheckFailed(val reason: String) : State
        data class UpToDate(val latest: RomFeed.Build?) : State
        data class Available(val build: RomFeed.Build) : State
        data object Starting : State
        data class Installing(val percent: Int, val phase: Phase) : State
        data object KeepingRoot : State
        /** Installed; [rootNote] says whether root comes along. */
        data class Ready(val rootNote: String) : State
        data class Failed(val reason: String) : State
    }

    enum class Phase { DOWNLOADING, VERIFYING, FINALIZING }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /** Every build the feed lists, newest first (for the ROM Hub). */
    private val _builds = MutableStateFlow<List<RomFeed.Build>>(emptyList())
    val builds: StateFlow<List<RomFeed.Build>> = _builds

    /** The ROM's changelog for this device (or the newest build's notes), when published. */
    private val _changelog = MutableStateFlow<String?>(null)
    val changelog: StateFlow<String?> = _changelog

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private const val SCRIPT = "/data/local/tmp/sovereign_ota.sh"
    private const val LOG = "/data/local/tmp/sovereign_ota.log"
    private const val MIN_BATTERY = 30

    private fun busy() = _state.value.let { it is State.Starting || it is State.Installing || it is State.KeepingRoot }

    /** Reads the feed; if an install is already running (or done), picks it up. */
    fun check(context: Context) {
        if (busy() || job?.isActive == true) return
        val app = context.applicationContext
        job = scope.launch {
            _state.value = State.Checking
            if (resumeIfRunning(app)) return@launch
            val props = RomDetect.runningProps()
            val url = RomFeed.feedUrl(app, props)
            if (url == null) { _state.value = State.NoFeed; return@launch }
            val list = try {
                RomFeed.fetch(url)
            } catch (e: Exception) {
                android.util.Log.w(TAG, "feed $url: $e")
                _state.value = State.CheckFailed(tr(R.string.ota_feed_error)); return@launch
            }
            _builds.value = list
            _changelog.value = RomFeed.changelogUrl(app, props)?.let { RomFeed.fetchText(it) }
                ?: list.firstOrNull()?.changes
            val current = props["ro.build.date.utc"]?.toLongOrNull() ?: 0L
            val newest = list.firstOrNull { !it.isIncremental || it.sourceIncremental == props["ro.build.version.incremental"] }
            _state.value = if (newest != null && newest.datetime > current) State.Available(newest)
                           else State.UpToDate(list.firstOrNull())
        }
    }

    /** True when update_engine is already busy or finished, and state now follows it. */
    private suspend fun resumeIfRunning(app: Context): Boolean {
        if (!rootReady()) return false
        val st = engineStatus()
        return when (st?.first) {
            "DOWNLOADING", "VERIFYING", "FINALIZING" -> { follow(app); true }
            "UPDATED_NEED_REBOOT" -> { finish(app); true }
            else -> false
        }
    }

    fun install(context: Context, build: RomFeed.Build) {
        if (busy()) return
        val app = context.applicationContext
        job?.cancel()
        job = scope.launch {
            _state.value = State.Starting
            val err = preflight(app, build) ?: start(app, build)
            if (err != null) fail(err) else follow(app)
        }
    }

    fun cancel(context: Context) {
        val app = context.applicationContext
        scope.launch {
            job?.cancel()
            root("update_engine_client --cancel >/dev/null 2>&1")
            _state.value = State.Idle
            check(app)
        }
    }

    fun restart() {
        scope.launch { root("svc power reboot || reboot") }
    }

    // ---- steps -------------------------------------------------------------

    /** Why the install can't start, or null when it can. */
    private suspend fun preflight(app: Context, build: RomFeed.Build): String? {
        if (!rootReady()) return tr(R.string.ota_needs_root)
        val bm = app.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        val level = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (level in 0 until MIN_BATTERY && !bm.isCharging) return tr(R.string.ota_low_battery, MIN_BATTERY)
        val props = RomDetect.runningProps()
        if (build.isIncremental && build.sourceIncremental != props["ro.build.version.incremental"]) {
            return tr(R.string.ota_incremental_mismatch)
        }
        val st = engineStatus()?.first
        if (st != null && st != "IDLE") return tr(R.string.ota_busy)
        return null
    }

    /** Hands the payload to update_engine. Returns an error, or null once it started. */
    private suspend fun start(app: Context, build: RomFeed.Build): String? {
        if (!build.url.matches(Regex("""https://[A-Za-z0-9._~:/?#\[\]@!$&()*+,;=%-]+""")) || '\'' in build.url) {
            return tr(R.string.ota_failed, "bad download address")
        }
        val where = try { RomFeed.locatePayload(build) } catch (e: Exception) {
            return tr(R.string.ota_failed, e.message ?: tr(R.string.auto_cant_read_the_update_file))
        }
        val payload = where["payload.bin"] ?: return tr(R.string.ota_failed, tr(R.string.auto_no_payload_bin_in_the_update))
        val propsAt = where["payload_properties.txt"] ?: return tr(R.string.ota_failed, "no payload_properties.txt in the update")
        val headers = try {
            String(RomFeed.rangeGet(build.url, propsAt.first, propsAt.second.toInt()), Charsets.UTF_8)
        } catch (e: Exception) {
            return tr(R.string.ota_feed_error)
        }
        val lines = headers.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty() || lines.any { !it.matches(Regex("[A-Z0-9_]+=[A-Za-z0-9+/=_.:-]*")) }) {
            return tr(R.string.ota_failed, "unreadable payload_properties.txt")
        }
        val script = buildString {
            append("#!/system/bin/sh\n")
            append("exec update_engine_client --update --follow")
            append(" --payload='${build.url}'")
            append(" --offset=${payload.first} --size=${payload.second}")
            append(" --headers='${lines.joinToString("\n")}'\n")
        }
        val b64 = android.util.Base64.encodeToString(script.toByteArray(), android.util.Base64.NO_WRAP)
        val r = root(
            "echo $b64 | base64 -d > $SCRIPT && chmod 0700 $SCRIPT && rm -f $LOG && " +
                "(setsid sh $SCRIPT > $LOG 2>&1 < /dev/null &) && echo SOV_OTA_STARTED"
        )
        if (!r.contains("SOV_OTA_STARTED")) return tr(R.string.ota_needs_root)
        android.util.Log.i(TAG, "started ${build.fileName} payload@${payload.first}+${payload.second}")
        return null
    }

    /** Tracks update_engine until it finishes or fails. */
    private suspend fun follow(app: Context) {
        var sawWork = false
        var idleStreak = 0
        while (scope.isActive) {
            val log = root("tail -n 4 $LOG 2>/dev/null")
            Regex("""onPayloadApplicationComplete\(ErrorCode::(\w+)""").findAll(log).lastOrNull()?.let { m ->
                val code = m.groupValues[1]
                if (code == "kSuccess") { finish(app); return }
                fail(tr(R.string.ota_failed, explain(code))); return
            }
            val st = engineStatus()
            when (st?.first) {
                "DOWNLOADING" -> { sawWork = true; idleStreak = 0; _state.value = State.Installing(st.second, Phase.DOWNLOADING) }
                "VERIFYING" -> { sawWork = true; idleStreak = 0; _state.value = State.Installing(st.second, Phase.VERIFYING) }
                "FINALIZING" -> { sawWork = true; idleStreak = 0; _state.value = State.Installing(st.second, Phase.FINALIZING) }
                "UPDATED_NEED_REBOOT" -> { finish(app); return }
                "IDLE", null -> {
                    // Idle after working, or never started: it ended without the success line.
                    if (++idleStreak >= if (sawWork) 3 else 15) {
                        val last = Regex("""ErrorCode::(\w+)""").findAll(root("tail -n 20 $LOG 2>/dev/null")).lastOrNull()?.groupValues?.get(1)
                        fail(tr(R.string.ota_failed, last?.let(::explain) ?: tr(R.string.auto_the_installer_stopped))); return
                    }
                }
                else -> idleStreak = 0
            }
            delay(2_000)
        }
    }

    /** Installed: carry root to the new slot, then wait for the restart. */
    private suspend fun finish(app: Context) {
        _state.value = State.KeepingRoot
        val magisk = root("pidof magiskd").trim().isNotEmpty()
        val note = if (!magisk) {
            tr(R.string.ota_root_not_carried)
        } else {
            val cur = root("getprop ro.boot.slot_suffix").trim()
            val target = if (cur == "_a") "B" else "A"
            val (ok, msg) = patchInactiveSlot(app, daemonRoot(), target)
            if (ok) tr(R.string.ota_root_kept) else tr(R.string.ota_root_failed, msg)
        }
        root("rm -f $SCRIPT")
        _state.value = State.Ready(note)
    }

    private fun fail(reason: String?) {
        if (reason != null) _state.value = State.Failed(reason)
    }

    private fun explain(code: String): String = when (code) {
        "kDownloadTransferError" -> tr(R.string.ota_err_download)
        "kPayloadTimestampError" -> tr(R.string.ota_err_older)
        "kNotEnoughSpace", "kInsufficientStorage" -> tr(R.string.ota_err_space)
        "kUserCanceled" -> tr(R.string.ota_err_canceled)
        "kUpdateAlreadyInstalled", "kUpdateProcessing" -> tr(R.string.ota_busy)
        "kDownloadPayloadPubKeyVerificationError", "kDownloadMetadataSignatureError",
        "kPayloadHashMismatchError", "kSignedDeltaPayloadExpectedError" -> tr(R.string.ota_err_signature)
        else -> code.removePrefix("k")
    }

    // ---- root & update_engine ---------------------------------------------

    /** update_engine's current (status, percent), read from a short --follow. */
    private suspend fun engineStatus(): Pair<String, Int>? {
        val out = root("timeout 3 update_engine_client --follow 2>&1 | tail -n 3")
        val m = Regex("""UPDATE_STATUS_(\w+) \(\d+\), ([0-9.]+)""").findAll(out).lastOrNull() ?: return null
        val pct = ((m.groupValues[2].toDoubleOrNull() ?: 0.0) * 100).toInt().coerceIn(0, 100)
        return m.groupValues[1] to pct
    }

    private var daemonCache: Pair<Long, Boolean>? = null

    /** Whether Sovereign's own daemon answers as root (checked at most once a minute). */
    private suspend fun daemonRoot(): Boolean {
        daemonCache?.let { (at, v) -> if (System.currentTimeMillis() - at < 60_000) return v }
        val r = SovereignSu.execShell("id")
        val v = r.daemonError == null && r.stdoutText.contains("uid=0")
        daemonCache = System.currentTimeMillis() to v
        return v
    }

    private suspend fun rootReady(): Boolean = root("id").contains("uid=0")

    private suspend fun root(cmd: String): String {
        if (daemonRoot()) {
            val r = SovereignSu.execShell(cmd)
            return r.stdoutText + r.stderrText
        }
        return ForeignRoot.execute(cmd)?.output.orEmpty()
    }

    private const val TAG = "SovOta"
}
