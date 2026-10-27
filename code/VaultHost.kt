package com.sovereign.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher

sealed class VaultScreenState {
    object Lock : VaultScreenState()
    object List : VaultScreenState()
    object Passkeys : VaultScreenState()
    object Codes : VaultScreenState()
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

    // FLAG_SECURE management
    DisposableEffect(Unit) {
        if (!BuildConfig.DEBUG) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (!BuildConfig.DEBUG) {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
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
    var backgroundedAt by remember { mutableStateOf<Long?>(null) }
    var didAutoPromptBiometric by remember { mutableStateOf(false) }
    
    // Dialog state for SAF backups
    var exportUri by remember { mutableStateOf<Uri?>(null) }
    var showExportPasswordDialog by remember { mutableStateOf(false) }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var showRestorePasswordDialog by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current

    // Auto-lock observer
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (SovereignVault.isUnlocked()) {
                        backgroundedAt = System.currentTimeMillis()
                    }
                }
                Lifecycle.Event.ON_START -> {
                    val bgTime = backgroundedAt
                    if (bgTime != null) {
                        if (System.currentTimeMillis() - bgTime >= 60_000L) {
                            SovereignVault.lock()
                            currentScreen = VaultScreenState.Lock
                        }
                        backgroundedAt = null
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
            Toast.makeText(context, "That QR isn't a 2FA code — nothing was added.", Toast.LENGTH_LONG).show()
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

    when (val screen = currentScreen) {
        is VaultScreenState.Lock -> {
            var isNew by remember(currentScreen) { mutableStateOf(!SovereignVault.vaultExists(context)) }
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
                                currentScreen = VaultScreenState.List
                            } else if (res == UnlockResult.REQUIRES_PASSWORD) {
                                Toast.makeText(context, "Monthly password check-in — enter your vault password to continue.", Toast.LENGTH_LONG).show()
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
                            lockError = null
                            currentScreen = VaultScreenState.List
                        } else {
                            lockError = "Invalid master password."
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
                    Toast.makeText(context, "Vault deleted", Toast.LENGTH_SHORT).show()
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
                onEntryClick = { entryUi ->
                    currentScreen = VaultScreenState.Editor(entryUi)
                },
                onCopyUsername = { username ->
                    copyToClipboard(context, "Username", username)
                },
                onCopyPassword = { password ->
                    copyToClipboard(context, "Password", password)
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
                                    Toast.makeText(context, "Biometric unlock enabled", Toast.LENGTH_SHORT).show()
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
                    exportLauncher.launch("vault-backup.svault")
                },
                onRestoreBackup = {
                    restoreLauncher.launch(arrayOf("*/*"))
                },
                autoBackupStatus = "Never", // You could read real auto-backup status here if implemented
                onBack = {
                    currentScreen = VaultScreenState.List
                }
            )
        }
        is VaultScreenState.RecoverySetup -> {
            val phrase = remember { SovereignVault.generateRecoveryPhrase(context) }
            VaultRecoverySetupScreen(
                phrase = phrase,
                accent = sovereignAccent,
                onConfirmComplete = {
                    try {
                        SovereignVault.enrollRecovery(context, phrase)
                        Toast.makeText(context, "Recovery phrase set!", Toast.LENGTH_SHORT).show()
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
                onRestore = { phrase, newPassword ->
                    val ok = SovereignVault.resetPasswordWithRecovery(context, phrase, newPassword)
                    if (ok) {
                        Toast.makeText(context, "Password reset successfully!", Toast.LENGTH_LONG).show()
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

    // Passphrase Dialogs
    if (showExportPasswordDialog && exportUri != null) {
        var pwd by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showExportPasswordDialog = false },
            title = { Text("Export Backup", color = currentTheme().headingText) },
            text = {
                OutlinedTextField(
                    value = pwd,
                    onValueChange = { pwd = it },
                    label = { Text("Backup Passphrase") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    colors = vaultTextFieldColors()
                )
            },
            containerColor = currentTheme().cardFill,
            confirmButton = {
                TextButton(onClick = {
                    showExportPasswordDialog = false
                    try {
                        val backupData = SovereignVault.exportBackup(pwd)
                        context.contentResolver.openOutputStream(exportUri!!)?.use { out ->
                            out.write(backupData)
                        }
                        Toast.makeText(context, "Backup exported", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(context, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }) { Text("Export", color = currentTheme().accent) }
            },
            dismissButton = {
                TextButton(onClick = { showExportPasswordDialog = false }) { Text("Cancel", color = currentTheme().bodyText) }
            }
        )
    }

    if (showRestorePasswordDialog && restoreUri != null) {
        var pwd by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showRestorePasswordDialog = false },
            title = { Text("Restore Backup", color = currentTheme().headingText) },
            text = {
                OutlinedTextField(
                    value = pwd,
                    onValueChange = { pwd = it },
                    label = { Text("Backup Passphrase") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    colors = vaultTextFieldColors()
                )
            },
            containerColor = currentTheme().cardFill,
            confirmButton = {
                TextButton(onClick = {
                    showRestorePasswordDialog = false
                    try {
                        val backupData = context.contentResolver.openInputStream(restoreUri!!)?.use { it.readBytes() }
                        if (backupData != null) {
                            val success = SovereignVault.restoreBackup(context, backupData, pwd)
                            if (success) {
                                Toast.makeText(context, "Backup restored", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "Invalid passphrase or corrupt backup", Toast.LENGTH_LONG).show()
                            }
                        }
                    } catch (e: Exception) {
                        Toast.makeText(context, "Restore failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = { showRestorePasswordDialog = false }) { Text("Cancel", color = currentTheme().bodyText) }
            }
        )
    }
}
