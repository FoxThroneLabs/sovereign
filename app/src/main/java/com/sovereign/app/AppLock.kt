package com.sovereign.app

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit

/**
 * App Lock: chosen apps open behind the phone's own fingerprint / screen-lock check.
 *
 * An accessibility service that listens only for "a new window came to the front"
 * (it cannot read window content) tells Sovereign which app opened. When that app
 * is on the locked list and not unlocked yet, [AppLockActivity] covers it and asks
 * for the fingerprint or screen lock through Android's own prompt. Works on any
 * phone without root; root or Shizuku only make turning the service on one tap.
 *
 * This object holds the decision logic, kept free of Android types so it is unit-tested.
 */
object AppLockCore {
    enum class Relock { LEAVE, SCREEN_OFF, TIMEOUT }

    /** How long an app stays unlocked after you leave it, in [Relock.TIMEOUT] mode. */
    const val TIMEOUT_MS = 5L * 60 * 1000

    /**
     * Windows that come and go over an app without meaning you left it: the system
     * UI, share sheets, permission dialogs. They never change which app is current.
     */
    val TRANSIENT = setOf(
        "com.android.systemui",
        "android",
        "com.android.intentresolver",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
    )

    class State {
        /** Unlocked package -> last time (elapsed ms) it was in front or was unlocked. */
        val unlocked = HashMap<String, Long>()
        var current: String? = null
    }

    /**
     * [pkg] came to the front. Returns true when it must be covered by the lock screen.
     * Leaving an app relocks it in [Relock.LEAVE] mode; in [Relock.TIMEOUT] mode it
     * starts its five-minute clock.
     */
    fun onForeground(s: State, pkg: String, now: Long, locked: Set<String>, mode: Relock): Boolean {
        val prev = s.current
        if (prev != null && prev != pkg && s.unlocked.containsKey(prev)) {
            when (mode) {
                Relock.LEAVE -> s.unlocked.remove(prev)
                Relock.TIMEOUT -> s.unlocked[prev] = now
                Relock.SCREEN_OFF -> Unit
            }
        }
        s.current = pkg
        if (pkg !in locked) return false
        val t = s.unlocked[pkg] ?: return true
        if (mode == Relock.TIMEOUT && prev != pkg && now - t > TIMEOUT_MS) {
            s.unlocked.remove(pkg)
            return true
        }
        return false
    }

    fun onUnlocked(s: State, pkg: String, now: Long) {
        s.unlocked[pkg] = now
    }

    /** Screen off locks everything again, whatever the mode. */
    fun onScreenOff(s: State) {
        s.unlocked.clear()
        s.current = null
    }

    fun relockFrom(name: String?): Relock = Relock.entries.firstOrNull { it.name == name } ?: Relock.LEAVE
}

/** App Lock settings and the live lock state shared by the service and the lock screen. */
object AppLock {
    const val PREFS = "sovereign_app_lock"
    private const val K_ENABLED = "enabled"
    private const val K_LOCKED = "locked"
    private const val K_RELOCK = "relock"
    const val EXTRA_PKG = "pkg"
    const val EXTRA_CONFIRM = "confirm"

    data class Config(val enabled: Boolean, val locked: Set<String>, val relock: AppLockCore.Relock)

    @Volatile private var cached: Config? = null
    private val state = AppLockCore.State()

    /** The package the lock screen is covering right now, if any. */
    @Volatile var showingFor: String? = null
    /** The package whose cover is actually on screen (between the cover's onResume and onPause). */
    @Volatile var coverResumedFor: String? = null
    /** True while Android's fingerprint / PIN prompt is up, so its windows don't relock anything. */
    @Volatile var authInProgress = false

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun config(c: Context): Config = cached ?: prefs(c).let { p ->
        Config(
            p.getBoolean(K_ENABLED, true),
            p.getStringSet(K_LOCKED, emptySet())?.toSet() ?: emptySet(),
            AppLockCore.relockFrom(p.getString(K_RELOCK, null)),
        )
    }.also { cached = it }

    private fun save(c: Context, cfg: Config) {
        prefs(c).edit()
            .putBoolean(K_ENABLED, cfg.enabled)
            .putStringSet(K_LOCKED, cfg.locked)
            .putString(K_RELOCK, cfg.relock.name)
            .apply()
        cached = cfg
    }

    fun setEnabled(c: Context, on: Boolean) = save(c, config(c).copy(enabled = on))
    fun setRelock(c: Context, mode: AppLockCore.Relock) = save(c, config(c).copy(relock = mode))
    fun setLocked(c: Context, pkg: String, lock: Boolean) {
        val cfg = config(c)
        save(c, cfg.copy(locked = if (lock) cfg.locked + pkg else cfg.locked - pkg))
    }

    /** Service side: should [pkg], just brought to the front, be covered? */
    fun needsLock(c: Context, pkg: String): Boolean {
        val cfg = config(c)
        if (!cfg.enabled) return false
        return synchronized(state) {
            AppLockCore.onForeground(state, pkg, SystemClock.elapsedRealtime(), cfg.locked, cfg.relock)
        }
    }

    fun markUnlocked(pkg: String) = synchronized(state) {
        AppLockCore.onUnlocked(state, pkg, SystemClock.elapsedRealtime())
    }

    fun screenOff() = synchronized(state) { AppLockCore.onScreenOff(state) }

    /** [pkg] is the app in front, is locked, and hasn't been unlocked. Read-only. */
    fun stillNeedsCover(c: Context, pkg: String): Boolean {
        val cfg = config(c)
        if (!cfg.enabled || pkg !in cfg.locked) return false
        return synchronized(state) { state.current == pkg && !state.unlocked.containsKey(pkg) }
    }

    fun component(c: Context) = ComponentName(c.packageName, AppLockService::class.java.name)

    /** True when the App Lock service is switched on in Android's accessibility settings. */
    fun isServiceEnabled(c: Context): Boolean {
        val mine = component(c)
        val list = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return list.split(':').any { ComponentName.unflattenFromString(it.trim()) == mine }
    }

    /**
     * True when Android has actually started the service, not just switched it on in
     * settings. The two can differ for a moment after an app update.
     */
    fun isServiceRunning(c: Context): Boolean = try {
        val mine = component(c)
        (c.getSystemService(Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager)
            .getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo?.serviceInfo?.let { si -> ComponentName(si.packageName, si.name) } == mine }
    } catch (e: Exception) {
        false
    }

    /** A PIN, pattern or password is set, so there is something to unlock with. */
    fun hasScreenLock(c: Context): Boolean =
        (c.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure

    /** Intent for the "confirm it's you" check before App Lock settings change. */
    fun confirmIntent(c: Context) = Intent(c, AppLockActivity::class.java).putExtra(EXTRA_CONFIRM, true)

    /**
     * Turns the service on directly when Sovereign has root or Shizuku (both can write
     * Android's secure settings). Also lifts Android 13+'s "restricted setting" block for
     * sideloaded apps. Returns false when neither is available or the write didn't stick.
     */
    suspend fun enableWithShell(c: Context): Boolean = withContext(Dispatchers.IO) {
        val cn = component(c).flattenToString()
        val pkg = c.packageName
        val script = """
            cur=${'$'}(settings get secure enabled_accessibility_services)
            case ":${'$'}cur:" in
              *":$cn:"*) settings put secure enabled_accessibility_services "${'$'}cur" ;;
              ":null:"|"::") settings put secure enabled_accessibility_services '$cn' ;;
              *) settings put secure enabled_accessibility_services "${'$'}cur:$cn" ;;
            esac
            settings put secure accessibility_enabled 1
            appops set $pkg ACCESS_RESTRICTED_SETTINGS allow 2>/dev/null
            true
        """.trimIndent()
        val viaRoot = RootShell.isRooted() && !RootShell.execute(script).startsWith("Error:")
        if (!viaRoot && shizukuUsable()) shizukuExec(script)
        // Android binds the service a moment after the setting changes.
        repeat(15) {
            if (isServiceRunning(c)) return@withContext true
            Thread.sleep(200)
        }
        false
    }

    private fun shizukuUsable(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    private fun shizukuExec(cmd: String): Boolean = try {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
        p.outputStream.close()
        p.inputStream.bufferedReader().readText()
        p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0
    } catch (e: Throwable) {
        false
    }

    data class AppRow(val pkg: String, val label: String, val icon: ImageBitmap?)

    /** Apps with a home-screen icon, minus Sovereign itself (its Vault has its own lock). */
    fun launchableApps(c: Context): List<AppRow> {
        val pm = c.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val infos = try {
            @Suppress("DEPRECATION") pm.queryIntentActivities(main, 0)
        } catch (e: Exception) { emptyList() }
        return infos.asSequence()
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != c.packageName }
            .map { ai ->
                AppRow(ai.packageName, pm.getApplicationLabel(ai).toString(), iconOf(c, ai.packageName, 72))
            }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    fun iconOf(c: Context, pkg: String, px: Int): ImageBitmap? = try {
        val d = c.packageManager.getApplicationIcon(pkg)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, px, px)
        d.draw(Canvas(bmp))
        bmp.asImageBitmap()
    } catch (e: Exception) { null }

    fun labelOf(c: Context, pkg: String): String = try {
        val pm = c.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }
}

/**
 * Watches only for window changes (typeWindowStateChanged, no window content) to learn
 * which app is in front, and covers locked apps with [AppLockActivity].
 */
class AppLockService : AccessibilityService() {
    private val activityCache = HashMap<String, Boolean>()
    private var imes: Set<String> = emptySet()
    private var lastLaunch = 0L
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) AppLock.screenOff()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenOffReceiver, filter)
        refreshImes()
        AppSettings.reset(this)
    }

    override fun onDestroy() {
        AppSettings.reset(this)
        try { unregisterReceiver(screenOffReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun refreshImes() {
        imes = try {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .enabledInputMethodList.map { it.packageName }.toSet()
        } catch (e: Exception) { emptySet() }
    }

    /** Only real activities count as "this app is in front"; popups and keyboards don't. */
    private fun isActivity(pkg: String, cls: String): Boolean = activityCache.getOrPut("$pkg/$cls") {
        try {
            packageManager.getActivityInfo(ComponentName(pkg, cls), 0)
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Does this window event mean [pkg] came to the front? A real activity always does.
     * An app brought back from the background is often reported only as its bare window
     * ("android.widget.FrameLayout", seen on Android 17), so that counts too. Sovereign's
     * own windows count only as its real screens: the lock cover never changes which app
     * is current, but going to the rest of Sovereign is leaving the locked app.
     */
    private fun isForeground(pkg: String, cls: String): Boolean {
        if (pkg == packageName) return cls != AppLockActivity::class.java.name && isActivity(pkg, cls)
        return isActivity(pkg, cls) || cls == "android.widget.FrameLayout"
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: return
        if (BuildConfig.DEBUG) android.util.Log.d("SovAppLock", "window $pkg/$cls activity=${isActivity(pkg, cls)} auth=${AppLock.authInProgress}")
        // While Android's prompt is up its own screens must not count as leaving the app.
        if (AppLock.authInProgress) return
        if (pkg in AppLockCore.TRANSIENT || pkg in imes) return
        if (!isForeground(pkg, cls)) return
        AppSettings.front(this, pkg, isActivity(pkg, cls))
        if (!AppLock.needsLock(this, pkg)) return
        cover(pkg, retries = 3)
    }

    /**
     * Puts the cover over [pkg]. An app that is still opening can land on top of the
     * cover a moment later (its own launch finishing), which closes the cover; so look
     * again shortly after and cover it again if it is still in front and still locked.
     */
    private fun cover(pkg: String, retries: Int) {
        if (AppLock.coverResumedFor == pkg || AppLock.authInProgress) return
        val now = SystemClock.elapsedRealtime()
        if (AppLock.showingFor == pkg && now - lastLaunch < 400) return
        lastLaunch = now
        AppLock.showingFor = pkg
        if (retries > 0) {
            handler.postDelayed({
                if (AppLock.stillNeedsCover(this, pkg)) cover(pkg, retries - 1)
            }, 900)
        }
        try {
            startActivity(
                Intent(this, AppLockActivity::class.java)
                    .putExtra(AppLock.EXTRA_PKG, pkg)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                    )
            )
        } catch (e: Exception) {
            AppLock.showingFor = null
        }
    }

    override fun onInterrupt() {}
}

/**
 * The cover over a locked app, and the "confirm it's you" check for App Lock settings
 * ([AppLock.EXTRA_CONFIRM]). Unlocking uses Android's own prompt: fingerprint or face
 * where enrolled, otherwise the PIN, pattern or password.
 */
class AppLockActivity : ComponentActivity() {
    private var target: String? = null
    private var confirmMode = false
    private var authing = false
    private var cancelSignal: CancellationSignal? = null

    // Android 8-9: no BiometricPrompt with screen-lock fallback, so use the keyguard check.
    private val credentialCheck = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        authDone(it.resultCode == Activity.RESULT_OK)
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(try { AutoTranslate.wrap(LocaleHelper.wrap(newBase)) } catch (e: Exception) { newBase })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        confirmMode = intent.getBooleanExtra(AppLock.EXTRA_CONFIRM, false)
        target = intent.getStringExtra(AppLock.EXTRA_PKG)
        val pkg = target
        if (!confirmMode && pkg == null) { finish(); return }
        if (pkg != null) AppLock.showingFor = pkg

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = cancel()
        })

        val label = pkg?.let { AppLock.labelOf(this, it) }
        val icon = pkg?.let { AppLock.iconOf(this, it, 192) }
        setContent {
            AppLockScreen(
                title = if (label != null) getString(R.string.al_locked_title, label) else getString(R.string.al_confirm_title),
                icon = icon,
                onUnlock = { authenticate() },
                onCancel = { cancel() },
            )
        }
        if (savedInstanceState == null) window.decorView.post { authenticate() }
    }

    private fun authenticate() {
        if (authing) return
        if (!AppLock.hasScreenLock(this)) {
            // No screen lock left to check against: nothing can be verified, so let it through
            // rather than locking the user out of their own apps. The card warns about this.
            authDone(true)
            return
        }
        authing = true
        AppLock.authInProgress = true
        val label = target?.let { AppLock.labelOf(this, it) }
        val title = if (label != null) getString(R.string.al_prompt_title, label) else getString(R.string.al_confirm_title)
        val sub = getString(if (confirmMode) R.string.al_confirm_sub else R.string.al_prompt_sub)
        if (Build.VERSION.SDK_INT >= 29) {
            val b = BiometricPrompt.Builder(this).setTitle(title).setSubtitle(sub)
            if (Build.VERSION.SDK_INT >= 30) {
                b.setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
            } else {
                @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
            }
            val cancel = CancellationSignal().also { cancelSignal = it }
            try {
                b.build().authenticate(cancel, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = authDone(true)
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = authDone(false)
                })
            } catch (e: Exception) {
                authDone(false)
            }
        } else {
            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            @Suppress("DEPRECATION")
            val i = km.createConfirmDeviceCredentialIntent(title, sub)
            if (i == null) authDone(false) else credentialCheck.launch(i)
        }
    }

    private fun authDone(ok: Boolean) {
        authing = false
        AppLock.authInProgress = false
        cancelSignal = null
        if (!ok) return  // the cover stays; tap Unlock to try again, or Back to leave
        target?.let { if (!confirmMode) AppLock.markUnlocked(it) }
        setResult(Activity.RESULT_OK)
        close()
    }

    private fun cancel() {
        if (confirmMode) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {}
        close()
    }

    private fun close() {
        if (confirmMode) finish() else finishAndRemoveTask()
    }

    override fun onResume() {
        super.onResume()
        if (!confirmMode) AppLock.coverResumedFor = target
    }

    override fun onPause() {
        if (!confirmMode && AppLock.coverResumedFor == target) AppLock.coverResumedFor = null
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        // Pressed Home or switched away while covered: drop the cover. The app stays
        // locked, so it is covered again when it comes back.
        if (!confirmMode && !authing && !isFinishing && !isChangingConfigurations) close()
    }

    override fun onDestroy() {
        cancelSignal?.cancel()
        if (authing) AppLock.authInProgress = false
        if (!confirmMode && AppLock.showingFor == target) AppLock.showingFor = null
        super.onDestroy()
    }
}

@Composable
private fun AppLockScreen(title: String, icon: ImageBitmap?, onUnlock: () -> Unit, onCancel: () -> Unit) {
    val accent = Color(0xFFF97316)
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0E0E13)).padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (icon != null) {
                Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(88.dp))
            } else {
                Text("🔒", fontSize = 64.sp)
            }
            Spacer(modifier = Modifier.height(20.dp))
            Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(28.dp))
            Button(
                onClick = onUnlock,
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(0.7f),
            ) {
                Text(LocalContext.current.getString(R.string.al_unlock), fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            TextButton(onClick = onCancel) {
                Text(LocalContext.current.getString(R.string.cancel), color = Color.Gray)
            }
        }
    }
}

/** Tools tab: choose apps to lock behind the fingerprint / screen lock. */
@Composable
fun AppLockCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val theme = currentTheme()
    var tick by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    val cfg = remember(tick) { AppLock.config(context) }
    val serviceOn = remember(tick) { AppLock.isServiceRunning(context) }
    val switchedOn = remember(tick) { AppLock.isServiceEnabled(context) }
    val secure = remember(tick) { AppLock.hasScreenLock(context) }

    val confirm = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val action = pending
        pending = null
        if (r.resultCode == Activity.RESULT_OK) action?.invoke()
    }

    /** Changes to a working lock need the owner's fingerprint / PIN first. */
    fun guarded(action: () -> Unit) {
        if (serviceOn && cfg.enabled && cfg.locked.isNotEmpty() && secure) {
            pending = action
            confirm.launch(AppLock.confirmIntent(context))
        } else {
            action()
        }
    }

    fun open(intent: Intent) {
        try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    InfoCard(tr(R.string.al_title)) {
        Text(tr(R.string.al_desc), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(10.dp))

        if (!secure) {
            Text(tr(R.string.al_need_screen_lock), color = Color(0xFFF87171), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(6.dp))
            Button(onClick = { open(Intent(Settings.ACTION_SECURITY_SETTINGS)) }, modifier = Modifier.fillMaxWidth()) {
                Text(tr(R.string.al_open_security))
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        if (!serviceOn) {
            Text(tr(if (switchedOn) R.string.al_not_running else R.string.al_needs_access), color = theme.bodyText, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = {
                    if (busy) return@Button
                    busy = true
                    scope.launch {
                        val ok = AppLock.enableWithShell(context)
                        busy = false
                        tick++
                        if (ok) {
                            Toast.makeText(context, context.getString(R.string.al_turned_on), Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, context.getString(R.string.al_turn_on_manually), Toast.LENGTH_LONG).show()
                            open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                    }
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = Color.White),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(tr(R.string.al_turn_on), fontWeight = FontWeight.Bold)
            }
            if (Build.VERSION.SDK_INT >= 33) {
                Text(tr(R.string.al_restricted_hint), color = theme.mutedText, fontSize = 12.sp)
                TextButton(onClick = {
                    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)))
                }) {
                    Text(tr(R.string.al_open_app_info), color = theme.accent)
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        } else {
            StatusRow(tr(R.string.al_title), tr(if (cfg.enabled) R.string.al_on else R.string.al_paused), cfg.enabled)
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(tr(R.string.al_lock_apps), color = theme.bodyText, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Switch(checked = cfg.enabled, onCheckedChange = { on ->
                if (on) { AppLock.setEnabled(context, true); tick++ }
                else guarded { AppLock.setEnabled(context, false); tick++ }
            })
        }
        Text(tr(R.string.al_locked_count, cfg.locked.size), color = theme.mutedText, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { guarded { showPicker = true } },
            colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(tr(R.string.al_choose), fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(tr(R.string.al_relock), color = theme.bodyText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                AppLockCore.Relock.LEAVE to R.string.al_relock_leave,
                AppLockCore.Relock.TIMEOUT to R.string.al_relock_5m,
                AppLockCore.Relock.SCREEN_OFF to R.string.al_relock_screen,
            ).forEach { (mode, label) ->
                LockChip(tr(label), cfg.relock == mode, theme.accent) {
                    if (cfg.relock != mode) guarded { AppLock.setRelock(context, mode); tick++ }
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(tr(R.string.al_privacy), color = theme.mutedText, fontSize = 12.sp)
    }

    if (showPicker) AppLockDialog(onDismiss = { showPicker = false; tick++ })
}

@Composable
private fun LockChip(label: String, on: Boolean, accent: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (on) accent else Color(0xFF2A2A35))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Text(label, color = if (on) Color.White else Color(0xFFD4D4D8), fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun AppLockDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val theme = currentTheme()
    var apps by remember { mutableStateOf<List<AppLock.AppRow>?>(null) }
    var locked by remember { mutableStateOf(AppLock.config(context).locked) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { AppLock.launchableApps(context) }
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
                        tr(R.string.al_title), color = theme.accent, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) {
                        Text(tr(R.string.done), color = theme.accent, fontWeight = FontWeight.Bold)
                    }
                }
                Text(tr(R.string.al_dialog_hint), color = Color.Gray, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(tr(R.string.fw_search), color = Color.Gray) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(6.dp))
                val list = apps
                if (list == null) {
                    Text(tr(R.string.ba_checking), color = Color.Gray, fontSize = 13.sp)
                } else {
                    val q = query.trim().lowercase()
                    val shown = list.filter { q.isEmpty() || it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q) }
                    if (shown.isEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(tr(R.string.fw_no_match), color = Color.Gray, fontSize = 13.sp)
                    }
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(shown, key = { it.pkg }) { app ->
                            val isLocked = app.pkg in locked
                            fun toggle(on: Boolean) {
                                AppLock.setLocked(context, app.pkg, on)
                                locked = AppLock.config(context).locked
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable { toggle(!isLocked) }.padding(vertical = 6.dp),
                            ) {
                                if (app.icon != null) {
                                    Image(bitmap = app.icon, contentDescription = null, modifier = Modifier.size(36.dp))
                                } else {
                                    Spacer(modifier = Modifier.size(36.dp))
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(app.label, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(app.pkg, color = Color.Gray, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Switch(checked = isLocked, onCheckedChange = { toggle(it) })
                            }
                        }
                    }
                }
            }
        }
    }
}
