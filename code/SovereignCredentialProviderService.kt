package com.sovereign.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import android.util.Base64
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.provider.AuthenticationAction
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.CredentialEntry
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import androidx.credentials.provider.PublicKeyCredentialEntry
import org.json.JSONObject
import java.time.Instant

// Intent extras shared between the provider service and
// SovereignPasskeyActivity for the Step 4 (sign-in) flow.
object PasskeyIntents {
    const val EXTRA_MODE = "com.sovereign.app.passkey.MODE"
    const val MODE_UNLOCK_GET = "unlock_get"
    const val EXTRA_CRED_ID = "com.sovereign.app.passkey.CRED_ID"
    const val ENTRY_REQUEST_CODE_BASE = 2000
    const val UNLOCK_GET_REQUEST_CODE = 3001
}

// Builds the passkey entries for a begin-get request from the
// unlocked Vault. Shared by the service (Vault already unlocked)
// and by SovereignPasskeyActivity (right after an unlock), so
// both paths offer identical entries.
object PasskeyGetEntries {

    fun build(context: Context, request: BeginGetCredentialRequest): List<CredentialEntry> {
        val entries = mutableListOf<CredentialEntry>()
        var nextCode = PasskeyIntents.ENTRY_REQUEST_CODE_BASE
        for (option in request.beginGetCredentialOptions) {
            if (option !is BeginGetPublicKeyCredentialOption) continue
            val options = try {
                JSONObject(option.requestJson)
            } catch (e: Exception) {
                continue
            }
            val rpId = options.optString("rpId")
            if (rpId.isEmpty()) continue
            val allowedIds = mutableSetOf<String>()
            val allow = options.optJSONArray("allowCredentials")
            if (allow != null) {
                for (i in 0 until allow.length()) {
                    val id = allow.getJSONObject(i).optString("id")
                    if (id.isNotEmpty()) allowedIds.add(id)
                }
            }
            for (passkey in SovereignVault.passkeysForRp(rpId)) {
                if (allowedIds.isNotEmpty() && b64UrlOfStored(passkey.credentialId) !in allowedIds) continue
                val intent = Intent(context, SovereignPasskeyActivity::class.java)
                    .putExtra(PasskeyIntents.EXTRA_CRED_ID, passkey.credentialId)
                val pendingIntent = PendingIntent.getActivity(
                    context,
                    nextCode++,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
                entries.add(
                    PublicKeyCredentialEntry(
                        context = context,
                        username = passkey.userDisplayName.ifEmpty { rpId },
                        pendingIntent = pendingIntent,
                        beginGetPublicKeyCredentialOption = option,
                        displayName = passkey.userDisplayName.ifEmpty { null },
                        lastUsedTime = if (passkey.lastUsedAt > 0) Instant.ofEpochMilli(passkey.lastUsedAt) else null
                    )
                )
            }
        }
        return entries
    }

    // Stored credential ids are standard Base64; WebAuthn JSON
    // allow-lists carry base64url. Convert for comparison.
    private fun b64UrlOfStored(storedB64: String): String {
        return try {
            val raw = Base64.decode(storedB64, Base64.NO_WRAP)
            Base64.encodeToString(raw, Base64.URL_SAFE or Base64.NO_WRAP).trimEnd('=')
        } catch (e: Exception) {
            ""
        }
    }
}

class SovereignCredentialProviderService : CredentialProviderService() {

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>
    ) {
        if (request is BeginCreatePublicKeyCredentialRequest) {
            val intent = Intent(this, SovereignPasskeyActivity::class.java)
            val pendingIntent = PendingIntent.getActivity(
                this,
                CREATE_PASSKEY_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            val entry = CreateEntry(
                accountName = "Sovereign Vault",
                pendingIntent = pendingIntent
            )
            callback.onResult(
                BeginCreateCredentialResponse.Builder()
                    .addCreateEntry(entry)
                    .build()
            )
        } else {
            callback.onError(CreateCredentialUnknownException("Sovereign creates passkeys only"))
        }
    }

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>
    ) {
        // Step 4: sign-in. If the Vault is locked, its passkeys are
        // encrypted and cannot even be listed — offer the unlock
        // action instead, per the provider contract. The system
        // attaches this request to the unlock activity's intent.
        if (!SovereignVault.isUnlocked()) {
            val intent = Intent(this, SovereignPasskeyActivity::class.java)
                .putExtra(PasskeyIntents.EXTRA_MODE, PasskeyIntents.MODE_UNLOCK_GET)
            val pendingIntent = PendingIntent.getActivity(
                this,
                PasskeyIntents.UNLOCK_GET_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            callback.onResult(
                BeginGetCredentialResponse.Builder()
                    .addAuthenticationAction(AuthenticationAction("Unlock Sovereign Vault", pendingIntent))
                    .build()
            )
            return
        }
        val builder = BeginGetCredentialResponse.Builder()
        for (entry in PasskeyGetEntries.build(this, request)) {
            builder.addCredentialEntry(entry)
        }
        callback.onResult(builder.build())
    }

    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>
    ) {
        callback.onResult(null)
    }

    companion object {
        private const val CREATE_PASSKEY_REQUEST_CODE = 1001
    }
}
