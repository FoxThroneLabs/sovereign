package com.sovereign.app

import androidx.compose.ui.res.stringResource
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher

/** The minimum grace when the vault itself sent the user to a system picker. */
private const val PICKER_GRACE_MS = 5 * 60_000L
/** A stop this soon after opening a picker counts as going to it. */
private const val PICKER_LAUNCH_WINDOW_MS = 5_000L

sealed class VaultScreenState {
    object Lock : VaultScreenState()
    object List : VaultScreenState()
    object Passkeys : VaultScreenState()
    object Codes : VaultScreenState()
    object Cards : VaultScreenState()
    data class CardEditor(val cardId: String?) : VaultScreenState()
    object SecurityKeys : VaultScreenState()
    data class SecurityKeyEditor(val keyId: String?) : VaultScreenState()
    object TotpScan : VaultScreenState()
    data class Editor(val entryUi: VaultEntryUi) : VaultScreenState()
    data class TotpEditor(val totpId: String?, val draft: VaultTotp? = null) : VaultScreenState()
    object Settings : VaultScreenState()
    object RecoverySetup : VaultScreenState()
    object RecoveryEntry : VaultScreenState()
}

/**
 * Hand-off slot for the native-camera door: MainActivity drops the raw
 * otpauth link here when Android delivers one (the user scanned a 2FA QR
 * with the phone's own camera app and picked Sovereign). VaultHost
 * consumes it after unlock. Plain in-process memory only — never stored.
 */
object OtpAuthInbox {
    var pending by mutableStateOf<String?>(null)
    var openRequested by mutableStateOf(false)
}

fun VaultEntry.toUi(): VaultEntryUi {
    val dateStr = SimpleDateFormat("MMM dd, yyyy", Locale.US).format(Date(updatedAt))
    return VaultEntryUi(
        id = id,
        name = name,
        url = url,
        username = username,
        password = password,
        notes = notes,
        updatedLabel = dateStr
    )
}

fun VaultPasskey.toUi(): VaultPasskeyUi {
    val created = SimpleDateFormat("MMM dd, yyyy", Locale.US).format(Date(createdAt))
    val lastUsed = if (lastUsedAt > 0L) {
        SimpleDateFormat("MMM dd, yyyy", Locale.US).format(Date(lastUsedAt))
    } else {
        "Never"
    }
    return VaultPasskeyUi(
        id = id,
        rpId = rpId,
        rpName = rpName,
        userDisplayName = userDisplayName,
        credentialId = credentialId,
        createdLabel = created,
        lastUsedLabel = lastUsed
    )
}

fun VaultEntryUi.toDomain(): VaultEntry {
    return VaultEntry(
        id = if (id.isBlank()) UUID.randomUUID().toString() else id,
        name = name,
        url = url,
        username = username,
        password = password,
        notes = notes,
        updatedAt = System.currentTimeMillis()
    )
}

fun copyToClipboard(context: Context, label: String, text: String) {
    if (text.isBlank()) return
    val clipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clipData = ClipData.newPlainText(label, text)
    if (Build.VERSION.SDK_INT >= 33) {
        clipData.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
    }
    clipboardManager.setPrimaryClip(clipData)
    Toast.makeText(context, "$label copied to clipboard (clears in 30s)", Toast.LENGTH_SHORT).show()

    CoroutineScope(Dispatchers.Main).launch {
        delay(30_000L)
        try {
            val primaryClip = clipboardManager.primaryClip
            if (primaryClip != null && primaryClip.itemCount > 0) {
                val currentText = primaryClip.getItemAt(0).text?.toString()
                if (currentText == text) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        clipboardManager.clearPrimaryClip()
                    } else {
                        clipboardManager.setPrimaryClip(ClipData.newPlainText("", ""))
                    }
                }
            }
        } catch (e: Exception) { }
    }
}

fun showBiometricPrompt(
    context: Context,
    cipher: Cipher,
    onSuccess: (Cipher) -> Unit,
    onError: (String) -> Unit
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val prompt = android.hardware.biometrics.BiometricPrompt.Builder(context)
            .setTitle("Unlock Sovereign Vault")
            .setNegativeButton("Cancel", context.mainExecutor, { _, _ -> })
            .build()

        prompt.authenticate(
            android.hardware.biometrics.BiometricPrompt.CryptoObject(cipher),
            android.os.CancellationSignal(),
            context.mainExecutor,
            object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult) {
                    val authCipher = result.cryptoObject?.cipher
                    if (authCipher != null) {
                        onSuccess(authCipher)
                    } else {
                        onError("Biometric error: cipher is null")
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    onError(errString?.toString() ?: "Authentication error")
                }
            }
        )
    } else {
        onError("Biometrics not supported on this device")
    }
}

@Composable
fun VaultHost(
    onCloseVaultHost: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val rootView = LocalView.current

    // FLAG_SECURE on every Vault screen in the PUBLIC build: no
    // screenshots, no screen recording, blank in the app switcher.
    // The BETA build leaves the flag off (BuildConfig.SECURE_VAULT_SCREEN
    // is false there) so Vault screens can be captured when reporting a
    // problem. The vault still locks on dispose in every build.
    //
    // Tapjacking guard: while a Vault screen is up we drop any touch that
    // arrives through an overlay window drawn on top of us, so an invisible
    // overlay can't trick a tap onto a reveal/copy/delete control. Paired
    // with FLAG_SECURE so it only applies to the hardened public build.
    DisposableEffect(Unit) {
        if (BuildConfig.SECURE_VAULT_SCREEN) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            rootView.filterTouchesWhenObscured = true
        }
        onDispose {
            if (BuildConfig.SECURE_VAULT_SCREEN) {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                rootView.filterTouchesWhenObscured = false
            }
            SovereignVault.lock()
        }
    }

    var currentScreen by remember {
        mutableStateOf<VaultScreenState>(
            if (SovereignVault.isUnlocked()) VaultScreenState.List else VaultScreenState.Lock
        )
    }

    var lockError by remember { mutableStateOf<String?>(null) }
    var recoveryError by remember { mutableStateOf<String?>(null) }
    var recoveryAttempts by remember { mutableStateOf(0) }
    var recoveryBackoffRemaining by remember { mutableStateOf(0) }
    // Wall-clock time by which a backgrounded vault must be locked.
    var lockDeadline by remember { mutableStateOf<Long?>(null) }
    var backgroundLockJob by remember { mutableStateOf<Job?>(null) }
    // When the vault last opened a system picker (export, restore,
    // photo import): leaving for one of those gets the longer grace.
    var pickerOpenedAt by remember { mutableStateOf(0L) }
    val lockScope = rememberCoroutineScope()
    var didAutoPromptBiometric by remember { mutableStateOf(false) }
    
    // Dialog state for SAF backups
    var exportUri by remember { mutableStateOf<Uri?>(null) }
    var showExportPasswordDialog by remember { mutableStateOf(false) }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var showRestorePasswordDialog by remember { mutableStateOf(false) }
    // A backup that opened, waiting for "Replace" or "Cancel". Memory only.
    var pendingRestore by remember { mutableStateOf<VaultBackupContents?>(null) }
    // Automatic-backup setup (Security & Privacy): passphrase + name
    // dialogs, and whether finishing setup should switch it on.
    var showAutoBackupPassphraseDialog by remember { mutableStateOf(false) }
    var showAutoBackupNameDialog by remember { mutableStateOf(false) }
    var pendingAutoBackupEnable by remember { mutableStateOf(false) }

    // Re-auth gate (Security & Privacy): revealing a stored secret or
    // exporting a backup needs a fresh biometric or password check —
    // one check covers exactly one action, no grace window.
    var pendingReauth by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showReauthPassword by remember { mutableStateOf(false) }

    // Decoy PIN dialogs (set / change / remove), driven from Settings.
    var showDecoySet by remember { mutableStateOf(false) }
    var showDecoyChange by remember { mutableStateOf(false) }
    var showDecoyRemove by remember { mutableStateOf(false) }
    var showDeleteVault by remember { mutableStateOf(false) }
    var showDeleteDecoy by remember { mutableStateOf(false) }
    // Bumped whenever vault-level state changes outside the Settings
    // branch (decoy dialogs) so Settings re-reads its values.
    var vaultUiTick by remember { mutableStateOf(0) }

    fun runPendingReauth() {
        val action = pendingReauth
        pendingReauth = null
        showReauthPassword = false
        VaultSecurity.touch()
        action?.invoke()
    }

    fun requestReauth(action: () -> Unit) {
        pendingReauth = action
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val bm = context.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
                if (bm != null && bm.canAuthenticate() == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS) {
                    val prompt = android.hardware.biometrics.BiometricPrompt.Builder(context)
                        .setTitle("Confirm it's you")
                        .setDescription("This action needs a fresh check before it runs.")
                        .setNegativeButton("Use password", context.mainExecutor) { _, _ ->
                            showReauthPassword = true
                        }
                        .build()
                    prompt.authenticate(
                        android.os.CancellationSignal(),
                        context.mainExecutor,
                        object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                            override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult) {
                                runPendingReauth()
                            }

                            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                                when (errorCode) {
                                    // 13 = negative button (androidx's
                                    // ERROR_NEGATIVE_BUTTON; the framework
                                    // class has no constant for it). The
                                    // prompt's negative-button listener
                                    // opens the password fallback.
                                    13 -> {
                                    }
                                    android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED,
                                    android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_CANCELED -> {
                                        pendingReauth = null
                                    }
                                    else -> {
                                        pendingReauth = null
                                        Toast.makeText(context, errString ?: "Check failed", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                    )
                    return
                }
            } catch (e: Exception) {
                // Fall through to the password check.
            }
        }
        showReauthPassword = true
    }

    val lifecycleOwner = LocalLifecycleOwner.current

    // Auto-lock. Leaving the app starts a timer that really locks the
    // vault (wiping the key from memory) rather than only checking on
    // return. The grace is the Security & Privacy auto-lock setting;
    // a trip to a system picker the vault itself opened gets at least
    // the picker grace, so an export or restore is never cut off
    // mid-flow. The main-thread timer stops while the phone sleeps,
    // so coming back also checks the wall clock against the deadline.
    // Another part of this process (the passkey activity) may also
    // have locked the vault meanwhile: on return, any locked vault
    // shows the lock screen. "When I leave" mode sets no background
    // timer at all — leaving the Vault screens locks via BackHandler.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (SovereignVault.isUnlocked()) {
                        val now = System.currentTimeMillis()
                        val userTimeout = VaultSecurity.autoLockMillis(context)
                        val pickerRecent = now - pickerOpenedAt < PICKER_LAUNCH_WINDOW_MS
                        val grace: Long? = when {
                            pickerRecent -> maxOf(userTimeout ?: 0L, PICKER_GRACE_MS)
                            else -> userTimeout
                        }
                        if (grace != null) {
                            lockDeadline = now + grace
                            backgroundLockJob?.cancel()
                            backgroundLockJob = lockScope.launch {
                                delay(grace)
                                SovereignVault.lock()
                                currentScreen = VaultScreenState.Lock
                            }
                        }
                    }
                }
                Lifecycle.Event.ON_START -> {
                    backgroundLockJob?.cancel()
                    backgroundLockJob = null
                    val deadline = lockDeadline
                    lockDeadline = null
                    if (deadline != null && System.currentTimeMillis() >= deadline) {
                        SovereignVault.lock()
                    }
                    val screen = currentScreen
                    if (!SovereignVault.isUnlocked() &&
                        screen !is VaultScreenState.Lock && screen !is VaultScreenState.RecoveryEntry
                    ) {
                        currentScreen = VaultScreenState.Lock
                    }
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    BackHandler {
        when (currentScreen) {
            is VaultScreenState.List, is VaultScreenState.Lock -> {
                SovereignVault.lock()
                onCloseVaultHost()
            }
            else -> {
                currentScreen = VaultScreenState.List
            }
        }
    }

    // One handler for every QR door: in-vault scanner, photo import, and
    // (via MainActivity) the phone's own camera app handing us an otpauth
    // link. A draft lives only inside the TotpEditor screen state, so any
    // lock or navigation away discards it; nothing is stored until Save.
    fun handleOtpAuthRaw(raw: String?) {
        val parsed = raw?.let { OtpAuthParser.parse(it) }
        if (parsed == null) {
            Toast.makeText(context, context.getString(R.string.that_qr_isn_t_a_2fa_code_nothing_was_added), Toast.LENGTH_LONG).show()
            currentScreen = VaultScreenState.Codes
        } else {
            currentScreen = VaultScreenState.TotpEditor(
                null,
                VaultTotp(
                    issuer = parsed.issuer,
                    accountName = parsed.accountName,
                    secret = parsed.secret,
                    type = parsed.type,
                    algorithm = parsed.algorithm,
                    digits = parsed.digits,
                    period = parsed.period,
                    counter = parsed.counter
                )
            )
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            exportUri = uri
            showExportPasswordDialog = true
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            restoreUri = uri
            showRestorePasswordDialog = true
        }
    }

    // CSV import: pick a password-manager export, parse it off the UI thread,
    // batch-add the logins to the unlocked vault, then show the outcome.
    var csvResult by remember { mutableStateOf<VaultCsvImport.Result?>(null) }
    var csvAdded by remember { mutableStateOf(0) }
    val csvImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            lockScope.launch {
                val result = withContext(Dispatchers.IO) {
                    val text = try {
                        context.contentResolver.openInputStream(uri)?.use {
                            it.readBytes().toString(Charsets.UTF_8)
                        }
                    } catch (e: Exception) { null }
                    if (text == null) {
                        VaultCsvImport.Result(emptyList(), error = "Couldn't read that file.")
                    } else {
                        VaultCsvImport.parse(text)
                    }
                }
                val added = if (result.error == null) {
                    SovereignVault.addEntries(context, result.entries)
                } else {
                    0
                }
                csvAdded = added
                csvResult = result
                if (added > 0) vaultUiTick++
            }
        }
    }
    csvResult?.let { res ->
        AlertDialog(
            onDismissRequest = { csvResult = null },
            containerColor = currentTheme().opaqueCardFill(),
            title = {
                Text(
                    if (res.error != null) "Import failed" else "Import complete",
                    color = currentTheme().headingText
                )
            },
            text = {
                Text(
                    if (res.error != null) {
                        res.error!!
                    } else {
                        buildString {
                            append("Imported ").append(csvAdded)
                                .append(if (csvAdded == 1) " login" else " logins")
                            if (res.detected.isNotBlank() && res.detected != "CSV") {
                                append(" from ").append(res.detected)
                            }
                            append(".")
                            val dupes = res.entries.size - csvAdded
                            if (dupes > 0) {
                                append(" Skipped ").append(dupes).append(" already in your vault.")
                            }
                            if (res.skippedBlank > 0) {
                                append(" Skipped ").append(res.skippedBlank).append(" row(s) with no password.")
                            }
                            append("\n\n⚠ That CSV is an unencrypted copy of every password in it. Delete it now that your logins are in the vault.")
                        }
                    },
                    color = currentTheme().mutedText,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { csvResult = null }) {
                    Text(stringResource(R.string.done), color = currentTheme().accent)
                }
            }
        )
    }

    // Automatic backup's folder: the store that is unlocked right now
    // owns this pick — its URI goes to that store's settings only.
    val autoBackupTreeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) { }
            val decoy = SovereignVault.isDecoySession()
            VaultSecurity.setAutoBackupTreeUri(context, decoy, uri.toString())
            if (pendingAutoBackupEnable) {
                pendingAutoBackupEnable = false
                VaultSecurity.setAutoBackupEnabled(context, decoy, true)
                SovereignVault.requestAutoBackupNow(context)
                Toast.makeText(context, context.getString(R.string.automatic_backup_is_on), Toast.LENGTH_SHORT).show()
            } else if (VaultSecurity.autoBackupEnabled(context, decoy)) {
                SovereignVault.requestAutoBackupNow(context)
            }
            vaultUiTick++
        } else {
            pendingAutoBackupEnable = false
        }
    }

    val importPhotoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val raw = try {
                context.contentResolver.openInputStream(uri)?.use { decodeQrFromStream(it) }
            } catch (e: Exception) {
                null
            }
            handleOtpAuthRaw(raw)
        }
    }

    // Native-camera door: consume a pending otpauth link the moment the
    // vault reaches its List screen (after unlock). Before unlock, the
    // raw link simply waits in the inbox.
    LaunchedEffect(currentScreen, OtpAuthInbox.pending) {
        if (currentScreen == VaultScreenState.List) {
            val rawPending = OtpAuthInbox.pending
            if (rawPending != null) {
                OtpAuthInbox.pending = null
                handleOtpAuthRaw(rawPending)
            }
        }
    }

    // Inactivity auto-lock: any pointer activity inside the Vault
    // counts as activity; a slow ticker locks once the configured
    // timeout passes with no activity.
    LaunchedEffect(currentScreen) {
        VaultSecurity.touch()
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000L)
            if (SovereignVault.isUnlocked()) {
                val timeout = VaultSecurity.autoLockMillis(context)
                if (timeout != null &&
                    System.currentTimeMillis() - VaultSecurity.lastActivityAt >= timeout
                ) {
                    SovereignVault.lock()
                    currentScreen = VaultScreenState.Lock
                }
            }
        }
    }

    val activityObserver = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial)
                VaultSecurity.touch()
            }
        }
    }

    Box(modifier = activityObserver.fillMaxSize()) {
    when (val screen = currentScreen) {
        is VaultScreenState.Lock -> {
            var isNew by remember(currentScreen) {
                mutableStateOf(!SovereignVault.vaultExists(context) && !SovereignVault.decoyExists(context))
            }
            val hasBiometrics = remember(currentScreen) { SovereignVault.hasBiometricsEnabled(context) }
            
            val doBiometricUnlock = {
                val cipher = SovereignVault.getBiometricCipherForDecryption(context)
                if (cipher != null) {
                    showBiometricPrompt(
                        context = context,
                        cipher = cipher,
                        onSuccess = { unlockedCipher ->
                            val res = SovereignVault.unlockWithBiometric(context, unlockedCipher)
                            if (res == UnlockResult.SUCCESS) {
                                VaultSecurity.resetFailures(context)
                                currentScreen = VaultScreenState.List
                            } else if (res == UnlockResult.REQUIRES_PASSWORD) {
                                Toast.makeText(context, context.getString(R.string.monthly_password_check_in_enter_your_vault_passw), Toast.LENGTH_LONG).show()
                            } else {
                                lockError = "Biometric unlock failed."
                            }
                        },
                        onError = { err ->
                            lockError = err
                        }
                    )
                } else {
                    lockError = "Biometric configuration missing. Please use password."
                }
            }
            
            LaunchedEffect(hasBiometrics, didAutoPromptBiometric) {
                if (hasBiometrics && !didAutoPromptBiometric && !isNew) {
                    didAutoPromptBiometric = true
                    doBiometricUnlock()
                }
            }

            VaultLockScreen(
                accent = sovereignAccent,
                isNewVault = isNew,
                error = lockError,
                showBiometricOption = hasBiometrics,
                onUnlock = { pwd ->
                    if (isNew) {
                        SovereignVault.createVault(context, pwd)
                        lockError = null
                        currentScreen = VaultScreenState.List
                    } else {
                        val res = SovereignVault.unlockWithPassword(context, pwd)
                        if (res == UnlockResult.SUCCESS) {
                            VaultSecurity.resetFailures(context)
                            lockError = null
                            currentScreen = VaultScreenState.List
                        } else if (SovereignVault.decoyExists(context) &&
                            SovereignVault.unlockWithDecoy(context, pwd) == UnlockResult.SUCCESS
                        ) {
                            // Decoy unlock: never counted as a failed
                            // attempt, never touches the real counter.
                            lockError = null
                            currentScreen = VaultScreenState.List
                        } else {
                            val attempts = VaultSecurity.recordFailure(context)
                            when {
                                VaultSecurity.wipeEnabled(context) &&
                                    attempts >= VaultSecurity.WIPE_THRESHOLD -> {
                                    SovereignVault.deleteVault(context)
                                    VaultSecurity.resetFailures(context)
                                    isNew = true
                                    lockError = null
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.too_many_wrong_passwords_the_vault_has_been_wipe),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                VaultSecurity.wipeEnabled(context) -> {
                                    lockError = "Invalid master password. " +
                                        "${VaultSecurity.WIPE_THRESHOLD - attempts} tries left before the vault wipes."
                                }
                                else -> {
                                    lockError = "Invalid master password."
                                }
                            }
                        }
                    }
                },
                onBiometricUnlock = doBiometricUnlock,
                onForgotPassword = {
                    currentScreen = VaultScreenState.RecoveryEntry
                },
                onResetVault = {
                    SovereignVault.deleteVault(context)
                    isNew = true
                    lockError = null
                    Toast.makeText(context, context.getString(R.string.vault_deleted), Toast.LENGTH_SHORT).show()
                }
            )
        }
        is VaultScreenState.List -> {
            val entriesUi = SovereignVault.entries().map { it.toUi() }
            VaultListScreen(
                entries = entriesUi,
                accent = sovereignAccent,
                onLock = {
                    SovereignVault.lock()
                    currentScreen = VaultScreenState.Lock
                },
                onAddEntry = {
                    currentScreen = VaultScreenState.Editor(VaultEntryUi(name = ""))
                },
                onImportCsv = {
                    pickerOpenedAt = System.currentTimeMillis()
                    csvImportLauncher.launch(
                        arrayOf(
                            "text/csv",
                            "text/comma-separated-values",
                            "text/plain",
                            "application/vnd.ms-excel",
                            "application/octet-stream"
                        )
                    )
                },
                onSettings = {
                    currentScreen = VaultScreenState.Settings
                },
                onPasskeys = {
                    currentScreen = VaultScreenState.Passkeys
                },
                passkeyCount = SovereignVault.passkeys().size,
                onCodes = {
                    currentScreen = VaultScreenState.Codes
                },
                totpCount = SovereignVault.totps().size,
                onCards = {
                    currentScreen = VaultScreenState.Cards
                },
                cardCount = SovereignVault.cards().size,
                onSecurityKeys = {
                    currentScreen = VaultScreenState.SecurityKeys
                },
                securityKeyCount = SovereignVault.securityKeys().size,
                onEntryClick = { entryUi ->
                    currentScreen = VaultScreenState.Editor(entryUi)
                },
                onCopyUsername = { username ->
                    copyToClipboard(context, "Username", username)
                },
                onCopyPassword = { password ->
                    requestReauth { copyToClipboard(context, "Password", password) }
                }
            )
        }
        is VaultScreenState.Passkeys -> {
            val passkeyUiList = SovereignVault.passkeys().map { it.toUi() }
            VaultPasskeysScreen(
                passkeys = passkeyUiList,
                accent = sovereignAccent,
                onBack = {
                    currentScreen = VaultScreenState.List
                },
                onDelete = { id ->
                    SovereignVault.deletePasskey(context, id)
                }
            )
        }
        is VaultScreenState.Codes -> {
            VaultCodesScreen(
                totps = SovereignVault.totps(),
                accent = sovereignAccent,
                onBack = {
                    currentScreen = VaultScreenState.List
                },
                onAddTotp = {
                    currentScreen = VaultScreenState.TotpEditor(null)
                },
                onScanQr = {
                    currentScreen = VaultScreenState.TotpScan
                },
                onImportPhoto = {
                    pickerOpenedAt = System.currentTimeMillis()
                    importPhotoLauncher.launch(
                        PickVisualMediaRequest.Builder()
                            .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            .build()
                    )
                },
                onEditTotp = { id ->
                    currentScreen = VaultScreenState.TotpEditor(id)
                },
                onCopyCode = { code ->
                    copyToClipboard(context, "2FA code", code)
                },
                onDelete = { id ->
                    SovereignVault.deleteTotp(context, id)
                },
                onAdvanceHotp = { totp ->
                    SovereignVault.updateTotp(context, totp.copy(counter = totp.counter + 1))
                }
            )
        }
        is VaultScreenState.Cards -> {
            VaultCardsScreen(
                cards = SovereignVault.cards(),
                accent = sovereignAccent,
                onBack = {
                    currentScreen = VaultScreenState.List
                },
                onAddCard = {
                    currentScreen = VaultScreenState.CardEditor(null)
                },
                onEditCard = { id ->
                    currentScreen = VaultScreenState.CardEditor(id)
                },
                onCopyNumber = { card ->
                    requestReauth { copyToClipboard(context, "Card number", card.number) }
                },
                onDelete = { id ->
                    SovereignVault.deleteCard(context, id)
                },
                onRevealRequest = { grant -> requestReauth(grant) }
            )
        }
        is VaultScreenState.CardEditor -> {
            val existingCard = screen.cardId?.let { id -> SovereignVault.cards().firstOrNull { it.id == id } }
            VaultCardEditorScreen(
                existing = existingCard,
                accent = sovereignAccent,
                onSave = { card ->
                    if (existingCard == null) {
                        SovereignVault.addCard(context, card)
                    } else {
                        SovereignVault.updateCard(context, card)
                    }
                    currentScreen = VaultScreenState.Cards
                },
                onDelete = { id ->
                    SovereignVault.deleteCard(context, id)
                    currentScreen = VaultScreenState.Cards
                },
                onBack = {
                    currentScreen = VaultScreenState.Cards
                }
            )
        }
        is VaultScreenState.SecurityKeys -> {
            VaultSecurityKeysScreen(
                keys = SovereignVault.securityKeys(),
                accent = sovereignAccent,
                onBack = {
                    currentScreen = VaultScreenState.List
                },
                onAddKey = {
                    currentScreen = VaultScreenState.SecurityKeyEditor(null)
                },
                onEditKey = { id ->
                    currentScreen = VaultScreenState.SecurityKeyEditor(id)
                },
                onDelete = { id ->
                    SovereignVault.deleteSecurityKey(context, id)
                },
                onRevealRequest = { grant -> requestReauth(grant) }
            )
        }
        is VaultScreenState.SecurityKeyEditor -> {
            val existingKey = screen.keyId?.let { id -> SovereignVault.securityKeys().firstOrNull { it.id == id } }
            VaultSecurityKeyEditorScreen(
                existing = existingKey,
                accent = sovereignAccent,
                onSave = { key ->
                    if (existingKey == null) {
                        SovereignVault.addSecurityKey(context, key)
                    } else {
                        SovereignVault.updateSecurityKey(context, key)
                    }
                    currentScreen = VaultScreenState.SecurityKeys
                },
                onDelete = { id ->
                    SovereignVault.deleteSecurityKey(context, id)
                    currentScreen = VaultScreenState.SecurityKeys
                },
                onBack = {
                    currentScreen = VaultScreenState.SecurityKeys
                }
            )
        }
        is VaultScreenState.TotpScan -> {
            VaultQrScannerScreen(
                accent = sovereignAccent,
                onBack = {
                    currentScreen = VaultScreenState.Codes
                },
                onScanned = { raw ->
                    handleOtpAuthRaw(raw)
                }
            )
        }
        is VaultScreenState.TotpEditor -> {
            val existingTotp = screen.totpId?.let { id -> SovereignVault.totps().firstOrNull { it.id == id } }
            VaultTotpEditorScreen(
                existing = existingTotp ?: screen.draft,
                accent = sovereignAccent,
                onSave = { totp ->
                    if (existingTotp == null) {
                        SovereignVault.addTotp(context, totp)
                    } else {
                        SovereignVault.updateTotp(context, totp)
                    }
                    currentScreen = VaultScreenState.Codes
                },
                onDelete = { id ->
                    SovereignVault.deleteTotp(context, id)
                    currentScreen = VaultScreenState.Codes
                },
                onBack = {
                    currentScreen = VaultScreenState.Codes
                }
            )
        }
        is VaultScreenState.Editor -> {
            VaultEditorScreen(
                entry = screen.entryUi,
                accent = sovereignAccent,
                onRevealRequest = { grant -> requestReauth(grant) },
                onSave = { updatedUi ->
                    val domain = updatedUi.toDomain()
                    if (updatedUi.id.isBlank()) {
                        SovereignVault.addEntry(context, domain)
                    } else {
                        SovereignVault.updateEntry(context, domain)
                    }
                    currentScreen = VaultScreenState.List
                },
                onDelete = { id ->
                    SovereignVault.deleteEntry(context, id)
                    currentScreen = VaultScreenState.List
                },
                onBack = {
                    currentScreen = VaultScreenState.List
                }
            )
        }
        is VaultScreenState.Settings -> {
            var hasBiometrics by remember { mutableStateOf(SovereignVault.hasBiometricsEnabled(context)) }
            var selfTestReport by remember { mutableStateOf<String?>(null) }
            var pickerTestReport by remember { mutableStateOf<String?>(null) }
            val pickerTestScope = rememberCoroutineScope()
            val hasRecovery = remember { SovereignVault.hasRecoveryPhrase(context) }
            var settingsTick by remember { mutableStateOf(0) }
            val decoyMode = SovereignVault.isDecoySession()
            val autoLockMode = remember(settingsTick, vaultUiTick) { VaultSecurity.autoLockMode(context) }
            val wipeOn = remember(settingsTick, vaultUiTick) { VaultSecurity.wipeEnabled(context) }
            val decoySet = remember(settingsTick, vaultUiTick) { SovereignVault.decoyExists(context) }
            val abEnabled = remember(settingsTick, vaultUiTick) { VaultSecurity.autoBackupEnabled(context, decoyMode) }
            val abTreeUri = remember(settingsTick, vaultUiTick) { VaultSecurity.autoBackupTreeUri(context, decoyMode) }
            val abFolderName = remember(settingsTick, vaultUiTick) {
                abTreeUri?.let { uriStr ->
                    try {
                        val docId = android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(uriStr))
                        docId.substringAfterLast('/').substringAfterLast(':').ifBlank { "Chosen folder" }
                    } catch (e: Exception) { "Chosen folder" }
                }
            }
            val abPassphraseSet = remember(settingsTick, vaultUiTick) { SovereignVault.backupPassphrase() != null }
            val abBaseName = remember(settingsTick, vaultUiTick) { VaultSecurity.autoBackupBaseName(context, decoyMode) }
            val abLastText = remember(settingsTick, vaultUiTick) {
                val at = VaultSecurity.autoBackupLastAt(context, decoyMode)
                if (at > 0L) java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.US).format(java.util.Date(at)) else null
            }
            val abError = remember(settingsTick, vaultUiTick) { VaultSecurity.autoBackupLastError(context, decoyMode) }
            val abStatus = when {
                !abEnabled -> "Off"
                abTreeUri == null || !abPassphraseSet -> "Not set up"
                abLastText != null -> "On - last $abLastText"
                else -> "On"
            }

            VaultSettingsScreen(
                accent = sovereignAccent,
                hasBiometricsEnabled = hasBiometrics,
                onToggleBiometrics = { enable ->
                    if (enable) {
                        try {
                            val cipher = SovereignVault.getBiometricCipherForEncryption()
                            showBiometricPrompt(
                                context = context,
                                cipher = cipher,
                                onSuccess = { authCipher ->
                                    SovereignVault.enrollBiometric(context, authCipher)
                                    hasBiometrics = true
                                    Toast.makeText(context, context.getString(R.string.biometric_unlock_enabled), Toast.LENGTH_SHORT).show()
                                },
                                onError = { err ->
                                    Toast.makeText(context, "Failed to enable: $err", Toast.LENGTH_SHORT).show()
                                }
                            )
                        } catch (e: Exception) {
                            android.util.Log.e("SovereignVault", "Biometric setup failed", e)
                            Toast.makeText(context, "Biometric setup failed: ${e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
                        }
                    } else {
                        SovereignVault.disableBiometric(context)
                        hasBiometrics = false
                    }
                },
                onRunPasskeySelfTest = { selfTestReport = PasskeySelfTest.run(context) },
                passkeySelfTestReport = selfTestReport,
                onRunPickerTest = {
                    pickerTestScope.launch {
                        pickerTestReport = "Picker opened — watch what the system offers, then complete or cancel it."
                        pickerTestReport = PasskeyPickerTest.run(context)
                    }
                },
                pickerTestReport = pickerTestReport,
                hasRecoveryPhrase = hasRecovery,
                onSetupRecovery = {
                    currentScreen = VaultScreenState.RecoverySetup
                },
                onExportBackup = {
                    pickerOpenedAt = System.currentTimeMillis()
                    requestReauth { exportLauncher.launch("vault-backup.svault") }
                },
                isDecoySession = decoyMode,
                autoLockMode = autoLockMode,
                onCycleAutoLock = {
                    val next = (VaultSecurity.autoLockMode(context) + 1) % 4
                    VaultSecurity.setAutoLockMode(context, next)
                    settingsTick++
                },
                wipeEnabled = wipeOn,
                onToggleWipe = { enabled ->
                    VaultSecurity.setWipeEnabled(context, enabled)
                    settingsTick++
                },
                decoySet = decoySet,
                onSetDecoy = { showDecoySet = true },
                onChangeDecoy = { showDecoyChange = true },
                onRemoveDecoy = { showDecoyRemove = true },
                onDeleteVaultRequest = { showDeleteVault = true },
                onDeleteDecoyRequest = { showDeleteDecoy = true },
                onRestoreBackup = {
                    pickerOpenedAt = System.currentTimeMillis()
                    restoreLauncher.launch(arrayOf("*/*"))
                },
                autoBackupStatus = abStatus,
                autoBackupEnabled = abEnabled,
                autoBackupFolderName = abFolderName,
                autoBackupPassphraseSet = abPassphraseSet,
                autoBackupBaseName = abBaseName,
                autoBackupLastText = abLastText,
                autoBackupError = abError,
                onToggleAutoBackup = { wantOn ->
                    if (!wantOn) {
                        VaultSecurity.setAutoBackupEnabled(context, decoyMode, false)
                        VaultAutoBackup.onStoreDisabled(decoyMode)
                        settingsTick++
                    } else if (SovereignVault.backupPassphrase() == null) {
                        pendingAutoBackupEnable = true
                        showAutoBackupPassphraseDialog = true
                    } else if (VaultSecurity.autoBackupTreeUri(context, decoyMode) == null) {
                        pendingAutoBackupEnable = true
                        pickerOpenedAt = System.currentTimeMillis()
                        autoBackupTreeLauncher.launch(null)
                    } else {
                        VaultSecurity.setAutoBackupEnabled(context, decoyMode, true)
                        SovereignVault.requestAutoBackupNow(context)
                        settingsTick++
                    }
                },
                onPickAutoBackupFolder = {
                    pickerOpenedAt = System.currentTimeMillis()
                    autoBackupTreeLauncher.launch(null)
                },
                onSetAutoBackupPassphrase = { showAutoBackupPassphraseDialog = true },
                onEditAutoBackupName = { showAutoBackupNameDialog = true },
                onBack = {
                    currentScreen = VaultScreenState.List
                }
            )
        }
        is VaultScreenState.RecoverySetup -> {
            VaultRecoverySetupRoot(
                accent = sovereignAccent,
                onConfirmComplete = { phrase, kind, extraWord ->
                    try {
                        SovereignVault.enrollRecovery(context, phrase, kind, extraWord)
                        Toast.makeText(context, context.getString(R.string.recovery_phrase_set), Toast.LENGTH_SHORT).show()
                        currentScreen = VaultScreenState.Settings
                    } catch (e: Exception) {
                        Toast.makeText(context, "Failed to enroll: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                },
                onBack = {
                    currentScreen = VaultScreenState.Settings
                }
            )
        }
        is VaultScreenState.RecoveryEntry -> {
            LaunchedEffect(recoveryBackoffRemaining) {
                if (recoveryBackoffRemaining > 0) {
                    delay(1000L)
                    recoveryBackoffRemaining -= 1
                }
            }
            VaultRecoveryEntryScreen(
                accent = sovereignAccent,
                error = recoveryError,
                backoffRemainingSeconds = recoveryBackoffRemaining,
                extraRequired = remember { SovereignVault.recoveryExtraRequired(context) },
                onRestore = { phrase, newPassword, extraWord ->
                    val ok = SovereignVault.resetPasswordWithRecovery(context, phrase, newPassword, extraWord)
                    if (ok) {
                        Toast.makeText(context, context.getString(R.string.password_reset_successfully), Toast.LENGTH_LONG).show()
                        recoveryError = null
                        recoveryAttempts = 0
                        recoveryBackoffRemaining = 0
                        currentScreen = VaultScreenState.List
                    } else {
                        recoveryAttempts++
                        recoveryBackoffRemaining = minOf(60, 1 shl (recoveryAttempts - 1))
                        recoveryError = "That phrase doesn't open this vault."
                    }
                },
                onBack = {
                    recoveryError = null
                    currentScreen = VaultScreenState.Lock
                }
            )
        }
    }
    }

    // Passphrase Dialogs
    if (showExportPasswordDialog && exportUri != null) {
        var pwd by remember { mutableStateOf("") }
        var pwdConfirm by remember { mutableStateOf("") }
        var exportError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showExportPasswordDialog = false },
            title = { Text(stringResource(R.string.export_backup), color = currentTheme().headingText) },
            text = {
                Column {
                    Text(
                        "Anyone with the file and this passphrase can open everything in your vault. Use at least ${PassphrasePolicy.MIN_LENGTH} characters, and keep it safe: without it the file can't be opened.",
                        color = currentTheme().mutedText, fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pwd,
                        onValueChange = { pwd = it; exportError = null },
                        label = { Text(stringResource(R.string.backup_passphrase)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = vaultTextFieldColors()
                    )
                    OutlinedTextField(
                        value = pwdConfirm,
                        onValueChange = { pwdConfirm = it; exportError = null },
                        label = { Text(stringResource(R.string.confirm_passphrase)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = vaultTextFieldColors()
                    )
                    exportError?.let {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(it, color = Color(0xFFF87171), fontSize = 13.sp)
                    }
                }
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    val weak = PassphrasePolicy.problem(pwd)
                    if (weak != null) { exportError = weak; return@TextButton }
                    if (pwd != pwdConfirm) { exportError = "Passphrases do not match."; return@TextButton }
                    showExportPasswordDialog = false
                    try {
                        val backupData = SovereignVault.exportBackup(context, pwd)
                        context.contentResolver.openOutputStream(exportUri!!)?.use { out ->
                            out.write(backupData)
                        }
                        Toast.makeText(context, context.getString(R.string.backup_exported), Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(context, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }) { Text(stringResource(R.string.export), color = currentTheme().accent) }
            },
            dismissButton = {
                TextButton(onClick = { showExportPasswordDialog = false }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }

    if (showAutoBackupPassphraseDialog) {
        var abPwd by remember { mutableStateOf("") }
        var abPwdConfirm by remember { mutableStateOf("") }
        var abPwdError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showAutoBackupPassphraseDialog = false; pendingAutoBackupEnable = false },
            title = { Text(stringResource(R.string.backup_passphrase), color = currentTheme().headingText) },
            text = {
                Column {
                    Text(
                        "Automatic backups of this vault are encrypted under this passphrase, and it is stored only inside this vault's encrypted data. Use at least ${PassphrasePolicy.MIN_LENGTH} characters — without it, a backup file cannot be opened.",
                        color = currentTheme().mutedText, fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = abPwd,
                        onValueChange = { abPwd = it; abPwdError = null },
                        label = { Text(stringResource(R.string.backup_passphrase)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = vaultTextFieldColors()
                    )
                    OutlinedTextField(
                        value = abPwdConfirm,
                        onValueChange = { abPwdConfirm = it; abPwdError = null },
                        label = { Text(stringResource(R.string.confirm_passphrase)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = vaultTextFieldColors()
                    )
                    abPwdError?.let {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(it, color = Color(0xFFF87171), fontSize = 13.sp)
                    }
                }
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    val weak = PassphrasePolicy.problem(abPwd)
                    if (weak != null) { abPwdError = weak; return@TextButton }
                    if (abPwd != abPwdConfirm) { abPwdError = "Passphrases do not match."; return@TextButton }
                    try {
                        SovereignVault.setBackupPassphrase(context, abPwd)
                    } catch (e: Exception) {
                        abPwdError = e.message ?: "Could not save the passphrase."
                        return@TextButton
                    }
                    showAutoBackupPassphraseDialog = false
                    if (pendingAutoBackupEnable) {
                        val decoy = SovereignVault.isDecoySession()
                        if (VaultSecurity.autoBackupTreeUri(context, decoy) == null) {
                            pickerOpenedAt = System.currentTimeMillis()
                            autoBackupTreeLauncher.launch(null)
                        } else {
                            pendingAutoBackupEnable = false
                            VaultSecurity.setAutoBackupEnabled(context, decoy, true)
                            SovereignVault.requestAutoBackupNow(context)
                            Toast.makeText(context, context.getString(R.string.automatic_backup_is_on), Toast.LENGTH_SHORT).show()
                        }
                    }
                    vaultUiTick++
                }) { Text(stringResource(R.string.save), color = currentTheme().accent) }
            },
            dismissButton = {
                TextButton(onClick = { showAutoBackupPassphraseDialog = false; pendingAutoBackupEnable = false }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }

    if (showAutoBackupNameDialog) {
        var abName by remember { mutableStateOf(VaultSecurity.autoBackupBaseName(context, SovereignVault.isDecoySession())) }
        var abNameError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showAutoBackupNameDialog = false },
            title = { Text(stringResource(R.string.backup_file_name), color = currentTheme().headingText) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.new_backups_of_this_vault_are_named_with_this_pl),
                        color = currentTheme().mutedText, fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = abName,
                        onValueChange = { abName = it; abNameError = null },
                        label = { Text(stringResource(R.string.file_name)) },
                        singleLine = true,
                        colors = vaultTextFieldColors()
                    )
                    abNameError?.let {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(it, color = Color(0xFFF87171), fontSize = 13.sp)
                    }
                }
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    val clean = VaultBackupNames.sanitizeBase(abName)
                    if (clean == null) { abNameError = "That name has nothing usable in it — try letters or numbers."; return@TextButton }
                    VaultSecurity.setAutoBackupBaseName(context, SovereignVault.isDecoySession(), clean)
                    showAutoBackupNameDialog = false
                    vaultUiTick++
                }) { Text(stringResource(R.string.save), color = currentTheme().accent) }
            },
            dismissButton = {
                TextButton(onClick = { showAutoBackupNameDialog = false }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }

    if (showRestorePasswordDialog && restoreUri != null) {
        var pwd by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showRestorePasswordDialog = false },
            title = { Text(stringResource(R.string.restore_backup), color = currentTheme().headingText) },
            text = {
                OutlinedTextField(
                    value = pwd,
                    onValueChange = { pwd = it },
                    label = { Text(stringResource(R.string.backup_passphrase)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    colors = vaultTextFieldColors()
                )
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    showRestorePasswordDialog = false
                    try {
                        val backupData = context.contentResolver.openInputStream(restoreUri!!)?.use { it.readBytes() }
                        if (backupData != null) {
                            val contents = SovereignVault.readBackup(backupData, pwd)
                            if (contents != null) {
                                pendingRestore = contents
                            } else {
                                Toast.makeText(context, context.getString(R.string.invalid_passphrase_or_corrupt_backup), Toast.LENGTH_LONG).show()
                            }
                        }
                    } catch (e: Exception) {
                        Toast.makeText(context, "Restore failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }) { Text(stringResource(R.string.next)) }
            },
            dismissButton = {
                TextButton(onClick = { showRestorePasswordDialog = false }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }
    pendingRestore?.let { contents ->
        val now = "${SovereignVault.entries().size} logins, ${SovereignVault.passkeys().size} passkeys, ${SovereignVault.totps().size} 2FA codes, ${SovereignVault.cards().size} cards"
        val incoming = "${contents.entries.size} logins, ${contents.passkeys.size} passkeys, ${contents.totps.size} 2FA codes, ${contents.cards.size} cards"
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text(stringResource(R.string.replace_vault_contents), color = currentTheme().headingText) },
            text = {
                Text(
                    "Your vault now holds $now.\n\nThe backup holds $incoming. Restoring replaces everything in the vault with the backup; anything not in the backup is lost." +
                        (if (contents.sageKeys.isNotEmpty()) "\n\nThe backup's Sage API keys replace the ones on this phone." else "") +
                        "\n\nYour vault password, fingerprint unlock and recovery phrase stay the same.",
                    color = currentTheme().bodyText
                )
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    pendingRestore = null
                    try {
                        if (SovereignVault.applyBackup(context, contents)) {
                            Toast.makeText(context, context.getString(R.string.backup_restored), Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, context.getString(R.string.vault_is_locked_nothing_was_restored), Toast.LENGTH_LONG).show()
                        }
                    } catch (e: Exception) {
                        Toast.makeText(context, "Restore failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }) { Text(stringResource(R.string.replace), color = Color(0xFFF87171)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestore = null }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }

    // Delete vault: the master password is the confirmation — a
    // borrowed unlocked phone can't erase the vault with one tap.
    // The decoy vault is separate and is never deleted from here.
    if (showDeleteVault) {
        var pwd by remember { mutableStateOf("") }
        var deleteError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showDeleteVault = false },
            title = { Text(stringResource(R.string.delete_this_vault), color = currentTheme().headingText) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.every_login_passkey_and_2fa_code_in_this_vault_i),
                        color = currentTheme().bodyText
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pwd,
                        onValueChange = { pwd = it; deleteError = null },
                        label = { Text(stringResource(R.string.master_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = vaultTextFieldColors()
                    )
                    deleteError?.let {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(it, color = Color(0xFFF87171), fontSize = 13.sp)
                    }
                }
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    if (SovereignVault.verifyPassword(pwd)) {
                        showDeleteVault = false
                        SovereignVault.deleteVault(context)
                        VaultSecurity.resetFailures(context)
                        Toast.makeText(context, context.getString(R.string.vault_deleted), Toast.LENGTH_SHORT).show()
                        currentScreen = VaultScreenState.Lock
                    } else {
                        deleteError = "That password doesn't match this vault."
                    }
                }) { Text(stringResource(R.string.delete_vault), color = Color(0xFFF87171)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteVault = false }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }

    // Delete the decoy vault from inside the decoy session: its own
    // PIN is the confirmation. The copy stays in-fiction — nothing
    // here names the real vault.
    if (showDeleteDecoy) {
        var pwd by remember { mutableStateOf("") }
        var deleteError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showDeleteDecoy = false },
            title = { Text(stringResource(R.string.delete_this_vault), color = currentTheme().headingText) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.every_login_passkey_and_2fa_code_in_this_vault_i_2),
                        color = currentTheme().bodyText
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pwd,
                        onValueChange = { pwd = it; deleteError = null },
                        label = { Text(stringResource(R.string.vault_pin)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = vaultTextFieldColors()
                    )
                    deleteError?.let {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(it, color = Color(0xFFF87171), fontSize = 13.sp)
                    }
                }
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    if (SovereignVault.verifyPassword(pwd)) {
                        showDeleteDecoy = false
                        SovereignVault.deleteDecoy(context)
                        SovereignVault.lock()
                        Toast.makeText(context, context.getString(R.string.vault_deleted), Toast.LENGTH_SHORT).show()
                        currentScreen = VaultScreenState.Lock
                    } else {
                        deleteError = "That PIN doesn't match this vault."
                    }
                }) { Text(stringResource(R.string.delete_vault), color = Color(0xFFF87171)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDecoy = false }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }

    // Re-auth password fallback (biometric prompt declined or absent)
    if (showReauthPassword && pendingReauth != null) {
        var pwd by remember { mutableStateOf("") }
        var reauthError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = {
                showReauthPassword = false
                pendingReauth = null
            },
            title = { Text(stringResource(R.string.confirm_it_s_you), color = currentTheme().headingText) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.enter_your_vault_password_to_continue_this_check),
                        color = currentTheme().bodyText, fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = pwd,
                        onValueChange = { pwd = it; reauthError = null },
                        label = { Text(stringResource(R.string.vault_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = vaultTextFieldColors()
                    )
                    if (reauthError != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(reauthError!!, color = Color(0xFFF87171), fontSize = 12.sp)
                    }
                }
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    if (SovereignVault.verifyPassword(pwd)) {
                        runPendingReauth()
                    } else {
                        reauthError = "That's not the vault password."
                    }
                }) { Text(stringResource(R.string.confirm), color = currentTheme().accent) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showReauthPassword = false
                    pendingReauth = null
                }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }

    // Decoy PIN: set
    if (showDecoySet) {
        var pin by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        var decoyError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showDecoySet = false },
            title = { Text(stringResource(R.string.set_decoy_pin), color = currentTheme().headingText) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.the_decoy_pin_opens_a_separate_vault_with_its_ow),
                        color = currentTheme().bodyText, fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it; decoyError = null },
                        label = { Text(stringResource(R.string.decoy_pin)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = vaultTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it; decoyError = null },
                        label = { Text(stringResource(R.string.confirm_decoy_pin)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = vaultTextFieldColors()
                    )
                    if (decoyError != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(decoyError!!, color = Color(0xFFF87171), fontSize = 12.sp)
                    }
                }
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    when {
                        pin.isEmpty() -> decoyError = "Decoy PIN cannot be empty."
                        pin != confirm -> decoyError = "Decoy PINs do not match."
                        SovereignVault.verifyPassword(pin) ->
                            decoyError = "Decoy PIN must be different from your master password."
                        else -> {
                            SovereignVault.createDecoy(context, pin)
                            showDecoySet = false
                            vaultUiTick++
                            Toast.makeText(context, context.getString(R.string.decoy_pin_set_it_opens_a_separate_vault), Toast.LENGTH_LONG).show()
                        }
                    }
                }) { Text(stringResource(R.string.set_pin), color = currentTheme().accent) }
            },
            dismissButton = {
                TextButton(onClick = { showDecoySet = false }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }

    // Decoy PIN: change
    if (showDecoyChange) {
        var oldPin by remember { mutableStateOf("") }
        var newPin by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        var decoyError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showDecoyChange = false },
            title = { Text(stringResource(R.string.change_decoy_pin), color = currentTheme().headingText) },
            text = {
                Column {
                    OutlinedTextField(
                        value = oldPin,
                        onValueChange = { oldPin = it; decoyError = null },
                        label = { Text(stringResource(R.string.current_decoy_pin)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = vaultTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newPin,
                        onValueChange = { newPin = it; decoyError = null },
                        label = { Text(stringResource(R.string.new_decoy_pin)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = vaultTextFieldColors()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it; decoyError = null },
                        label = { Text(stringResource(R.string.confirm_new_decoy_pin)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = vaultTextFieldColors()
                    )
                    if (decoyError != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(decoyError!!, color = Color(0xFFF87171), fontSize = 12.sp)
                    }
                }
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    when {
                        newPin.isEmpty() -> decoyError = "New decoy PIN cannot be empty."
                        newPin != confirm -> decoyError = "New decoy PINs do not match."
                        newPin == oldPin -> decoyError = "New decoy PIN must differ from the current one."
                        SovereignVault.verifyPassword(newPin) ->
                            decoyError = "Decoy PIN must be different from your master password."
                        SovereignVault.changeDecoyPin(context, oldPin, newPin) -> {
                            showDecoyChange = false
                            vaultUiTick++
                            Toast.makeText(context, context.getString(R.string.decoy_pin_changed), Toast.LENGTH_SHORT).show()
                        }
                        else -> decoyError = "Current decoy PIN is wrong."
                    }
                }) { Text(stringResource(R.string.change_pin), color = currentTheme().accent) }
            },
            dismissButton = {
                TextButton(onClick = { showDecoyChange = false }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }

    // Decoy PIN: remove
    if (showDecoyRemove) {
        AlertDialog(
            onDismissRequest = { showDecoyRemove = false },
            title = { Text(stringResource(R.string.remove_decoy_pin), color = currentTheme().headingText) },
            text = {
                Text(
                    stringResource(R.string.this_deletes_the_separate_vault_and_everything_i),
                    color = currentTheme().bodyText
                )
            },
            containerColor = currentTheme().opaqueCardFill(),
            confirmButton = {
                TextButton(onClick = {
                    SovereignVault.deleteDecoy(context)
                    showDecoyRemove = false
                    vaultUiTick++
                    Toast.makeText(context, context.getString(R.string.decoy_vault_removed), Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(R.string.remove), color = Color(0xFFF87171)) }
            },
            dismissButton = {
                TextButton(onClick = { showDecoyRemove = false }) { Text(stringResource(R.string.cancel), color = currentTheme().bodyText) }
            }
        )
    }
}
