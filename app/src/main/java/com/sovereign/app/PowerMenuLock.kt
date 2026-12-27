package com.sovereign.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Sovereign's own lock for the Foxgate on the lock screen. When the power button is held
 * on a locked phone, every Foxgate action (Power off, the reboots, Safe Mode Ward) asks
 * for this code, or the fingerprint if the user turned that on. Emergency never asks.
 * No code set: the lock screen gets Android's own menu instead (PowerMenuActivity).
 *
 * Only a salted PBKDF2 hash of the code is kept, in its own prefs file. Wrong tries
 * are slowed down: from the 5th wrong code, a wait that doubles each time (max 15 min).
 */
object PowerMenuLock {
    private const val PREFS = "powermenu_lock"
    private const val ITERATIONS = 120_000
    const val MIN_LEN = 4
    const val MAX_LEN = 12

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun hasCode(c: Context): Boolean = prefs(c).getString("hash", null) != null

    private fun hash(code: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(code.toCharArray(), salt, ITERATIONS, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    fun setCode(c: Context, code: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs(c).edit()
            .putString("salt", hex(salt))
            .putString("hash", hex(hash(code, salt)))
            .putInt("fails", 0).putLong("wait_until", 0L)
            .apply()
    }

    fun clear(c: Context) {
        prefs(c).edit().clear().apply()
    }

    var Context.fingerprintOn: Boolean
        get() = prefs(this).getBoolean("fingerprint", false)
        set(v) { prefs(this).edit().putBoolean("fingerprint", v).apply() }

    fun fingerprintAvailable(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val bm = c.getSystemService(BiometricManager::class.java) ?: return false
        return bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    }

    /** Seconds left before another try is allowed, 0 when a try is allowed now. */
    fun waitSeconds(c: Context): Int {
        val left = prefs(c).getLong("wait_until", 0L) - System.currentTimeMillis()
        return if (left <= 0) 0 else ((left + 999) / 1000).toInt()
    }

    /** Checks a code. Call off the main thread: the hash takes a moment on purpose. */
    fun check(c: Context, code: String): Boolean {
        val p = prefs(c)
        if (waitSeconds(c) > 0) return false
        val salt = p.getString("salt", null) ?: return false
        val want = p.getString("hash", null) ?: return false
        val ok = MessageDigest.isEqual(unhex(want), hash(code, unhex(salt)))
        if (ok) {
            p.edit().putInt("fails", 0).putLong("wait_until", 0L).apply()
        } else {
            val fails = p.getInt("fails", 0) + 1
            val waitMs = if (fails < 5) 0L else minOf(30_000L shl minOf(fails - 5, 5), 15 * 60_000L)
            p.edit().putInt("fails", fails).putLong("wait_until", System.currentTimeMillis() + waitMs).apply()
        }
        return ok
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Asks for the fingerprint with the system prompt. onResult(false) on cancel or error. */
private fun askFingerprint(activity: Activity, title: String, onResult: (Boolean) -> Unit) {
    if (Build.VERSION.SDK_INT < 30) { onResult(false); return }
    try {
        BiometricPrompt.Builder(activity)
            .setTitle(title)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButton(activity.getString(R.string.pml_use_code), activity.mainExecutor) { _, _ -> onResult(false) }
            .build()
            .authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = onResult(true)
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = onResult(false)
            })
    } catch (e: Exception) {
        onResult(false)
    }
}

/** A number pad that collects a code; onDone gets the digits typed. */
@Composable
private fun CodePad(
    prompt: String,
    error: String?,
    enabled: Boolean,
    onDone: (String) -> Unit,
    extra: @Composable () -> Unit = {}
) {
    var code by remember { mutableStateOf("") }
    val accent = currentTheme().accent
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Text(prompt, color = Color.Gray, fontSize = 13.sp, textAlign = TextAlign.Center)
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            if (code.isEmpty()) " " else "●".repeat(code.length),
            color = Color.White, fontSize = 22.sp, letterSpacing = 4.sp
        )
        Text(error ?: " ", color = Color(0xFFEF4444), fontSize = 12.sp, textAlign = TextAlign.Center)
        Spacer(modifier = Modifier.height(8.dp))
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "✓")
        keys.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { k ->
                    Box(
                        modifier = Modifier
                            .padding(vertical = 5.dp)
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(if (k == "✓") accent else Color.White.copy(alpha = 0.08f))
                            .clickable(enabled = enabled) {
                                when (k) {
                                    "⌫" -> code = code.dropLast(1)
                                    "✓" -> if (code.length >= PowerMenuLock.MIN_LEN) { val c = code; code = ""; onDone(c) }
                                    else -> if (code.length < PowerMenuLock.MAX_LEN) code += k
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(k, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        extra()
    }
}

@Composable
private fun LockDialogFrame(title: String, onCancel: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .padding(24.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(currentTheme().cardFill)
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(10.dp))
            content()
            TextButton(onClick = onCancel) { Text(tr(R.string.cancel), color = Color.Gray) }
        }
    }
}

/**
 * The lock in front of a Foxgate action on the lock screen. onPass runs the action;
 * onCancel leaves it undone. With fingerprint on, the system prompt opens first.
 */
@Composable
internal fun FoxgateLockDialog(title: String, onPass: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val useFingerprint = remember { with(PowerMenuLock) { context.fingerprintOn } && PowerMenuLock.fingerprintAvailable(context) }
    var error by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var tryCode by remember { mutableStateOf<String?>(null) }
    var wait by remember { mutableIntStateOf(PowerMenuLock.waitSeconds(context)) }

    fun fingerprint() {
        val act = context.findActivity() ?: return
        askFingerprint(act, title) { ok -> if (ok) onPass() }
    }
    LaunchedEffect(Unit) { if (useFingerprint) fingerprint() }
    LaunchedEffect(wait) {
        if (wait > 0) {
            error = tr(R.string.pml_wait, wait)
            delay(1000)
            wait = PowerMenuLock.waitSeconds(context)
            if (wait == 0) error = null
        }
    }
    LaunchedEffect(tryCode) {
        val code = tryCode ?: return@LaunchedEffect
        checking = true
        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { PowerMenuLock.check(context, code) }
        checking = false
        tryCode = null
        if (ok) onPass() else {
            wait = PowerMenuLock.waitSeconds(context)
            if (wait == 0) error = tr(R.string.pml_wrong)
        }
    }

    LockDialogFrame(title, onCancel) {
        CodePad(
            prompt = tr(R.string.pml_enter),
            error = error,
            enabled = !checking && wait == 0,
            onDone = { tryCode = it }
        ) {
            if (useFingerprint) {
                TextButton(onClick = { fingerprint() }) {
                    Text(tr(R.string.pml_use_fp), color = currentTheme().accent)
                }
            }
        }
    }
}

/** Choose a new code: type it, then type it again. */
@Composable
private fun SetCodeDialog(onDone: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    var first by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LockDialogFrame(tr(R.string.pml_set), onCancel) {
        CodePad(
            prompt = tr(if (first == null) R.string.pml_new else R.string.pml_again),
            error = error,
            enabled = true,
            onDone = { code ->
                val f = first
                when {
                    f == null -> { first = code; error = null }
                    f == code -> { PowerMenuLock.setCode(context, code); onDone() }
                    else -> { first = null; error = tr(R.string.pml_mismatch) }
                }
            }
        )
    }
}

/** The lock-screen part of the Foxgate power menu card in Throne. */
@Composable
internal fun PowerMenuLockSection() {
    val context = LocalContext.current
    var hasCode by remember { mutableStateOf(PowerMenuLock.hasCode(context)) }
    var fingerprint by remember { mutableStateOf(with(PowerMenuLock) { context.fingerprintOn }) }
    var setting by remember { mutableStateOf(false) }
    val fpAvailable = remember { PowerMenuLock.fingerprintAvailable(context) }

    Spacer(modifier = Modifier.height(8.dp))
    Text(tr(R.string.pml_title), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Spacer(modifier = Modifier.height(2.dp))
    Text(tr(if (hasCode) R.string.pml_on else R.string.pml_none), color = Color.Gray, fontSize = 12.sp)
    Spacer(modifier = Modifier.height(6.dp))
    if (!hasCode) {
        Button(
            onClick = { setting = true },
            colors = ButtonDefaults.buttonColors(containerColor = currentTheme().accent)
        ) { Text(tr(R.string.pml_set), color = Color.White) }
    } else {
        if (fpAvailable) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr(R.string.pml_fingerprint), color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(checked = fingerprint, onCheckedChange = {
                    fingerprint = it
                    with(PowerMenuLock) { context.fingerprintOn = it }
                })
            }
        }
        FlowRow {
            TextButton(onClick = { setting = true }) { Text(tr(R.string.pml_change), color = currentTheme().accent) }
            TextButton(onClick = { PowerMenuLock.clear(context); hasCode = false; fingerprint = false }) {
                Text(tr(R.string.pml_remove), color = Color.Gray)
            }
        }
    }
    if (setting) {
        SetCodeDialog(
            onDone = { setting = false; hasCode = true },
            onCancel = { setting = false }
        )
    }
}
