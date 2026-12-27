package com.sovereign.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.text.InputType
import android.util.Base64
import android.util.Log
import android.widget.EditText
import android.widget.Toast
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.provider.CallingAppInfo
import androidx.credentials.provider.PendingIntentHandler
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

// ============================================================
// SovereignPasskeyActivity — Step 3c: passkey CREATION.
// Replaces the Step 1 stub wholesale.
// Generates a P-256 keypair, stores it in the encrypted Vault
// (VaultPasskey), and returns a WebAuthn attestation response
// (fmt "none") through Credential Manager.
// Assertion (sign-in) is Step 4 — not in this file.
// Every creation request asks for the unlock itself (password
// field, or fingerprint when biometrics are enrolled), even when
// the Vault is already unlocked elsewhere in the app, and only
// then stores the key. That fresh unlock is the user
// verification behind the UV flag. Nothing is ever stored while
// the Vault is locked, and the activity locks the Vault again
// when it finishes.
// ============================================================
class SovereignPasskeyActivity : Activity() {

    private var pendingPasskey: VaultPasskey? = null
    private val tag = "SovereignPasskey"
    private var pendingResponseJson: String? = null
    private var biometricWantsPassword = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            createPasskey()
        } catch (e: Exception) {
            cancelWith(tr(R.string.pk_passkey_creation_failed, e.message ?: e.javaClass.simpleName))
        }
    }

    private fun createPasskey() {
        val providerRequest = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)
            ?: return cancelWith(tr(R.string.pk_no_passkey_request_received))
        val request = providerRequest.callingRequest as? CreatePublicKeyCredentialRequest
            ?: return cancelWith(tr(R.string.pk_that_was_not_a_passkey_request))
        val callingAppInfo: CallingAppInfo? = providerRequest.callingAppInfo

        val options = JSONObject(request.requestJson)

        val challenge = options.optString("challenge")
        if (challenge.isEmpty()) return cancelWith(tr(R.string.pk_request_had_no_challenge))

        val rp = options.optJSONObject("rp") ?: return cancelWith("Request had no rp.")
        var rpId = rp.optString("id")
        val rpName = rp.optString("name").ifEmpty { rpId }
        val user = options.optJSONObject("user") ?: return cancelWith("Request had no user.")
        val userHandleRaw = user.optString("id")
        if (userHandleRaw.isEmpty()) return cancelWith(tr(R.string.pk_request_had_no_user_id))
        val userHandle = b64UrlDecode(userHandleRaw)
        val userName = user.optString("name")
        val userDisplayName = user.optString("displayName").ifEmpty { userName }

        // Only ES256 (-7) is supported in this build. If the RP did
        // not offer it, refuse instead of returning a key it rejects.
        val params = options.optJSONArray("pubKeyCredParams")
        if (params != null && params.length() > 0) {
            var offersEs256 = false
            for (i in 0 until params.length()) {
                if (params.getJSONObject(i).optInt("alg", 0) == -7) offersEs256 = true
            }
            if (!offersEs256) return cancelWith(tr(R.string.pk_site_does_not_offer_es256_7))
        }

        // Origin: the one the privileged caller (e.g. Chrome) set on
        // the request; otherwise the native-app origin derived from
        // the calling app's signing certificate.
        val origin = request.origin
            ?: callingAppInfo?.packageName?.let { apkKeyHashOrigin(it) }
            ?: return cancelWith(tr(R.string.pk_could_not_determine_the_request_origin))

        if (BuildConfig.DEBUG) Log.d(tag, "create: rpId=$rpId origin=$origin clientDataHash=${request.clientDataHash != null} caller=${callingAppInfo?.packageName}")

        if (rpId.isEmpty()) {
            // Spec default: rp.id defaults to the origin's domain.
            rpId = origin.removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore(':')
            if (rpId.isEmpty()) return cancelWith(tr(R.string.pk_request_had_no_rp_id))
        }

        // RP binding: a site may only register passkeys for its own
        // domain (or a parent registrable domain of it).
        if (origin.startsWith("https://")) {
            val host = origin.removePrefix("https://").substringBefore('/').substringBefore(':')
            if (host != rpId && !host.endsWith(".$rpId")) {
                return cancelWith(tr(R.string.pk_origin_may_not_create_passkeys_for, host, rpId))
            }
        }

        // Duplicate guard: if this RP excludes a credential we hold,
        // creating another would violate the exclusion.
        val exclude = options.optJSONArray("excludeCredentials")
        if (exclude != null) {
            for (i in 0 until exclude.length()) {
                val excludedId = exclude.getJSONObject(i).optString("id")
                if (excludedId.isNotEmpty()) {
                    val existing = SovereignVault.passkeyByCredentialId(b64Std(b64UrlDecode(excludedId)))
                    if (existing != null && existing.rpId == rpId) {
                        return cancelWith(tr(R.string.pk_a_sovereign_passkey_for_this_account))
                    }
                }
            }
        }

        // --- Generate the credential ---
        val credentialId = ByteArray(32)
        SecureRandom().nextBytes(credentialId)

        val keyPairGen = KeyPairGenerator.getInstance("EC")
        keyPairGen.initialize(ECGenParameterSpec("secp256r1"))
        val keyPair = keyPairGen.generateKeyPair()
        val ecPublic = keyPair.public as ECPublicKey
        val cosePublicKey = coseEcKey(ecPublic.w.affineX, ecPublic.w.affineY)

        val rpIdHash = MessageDigest.getInstance("SHA-256").digest(rpId.toByteArray(Charsets.UTF_8))
        // Flags: UP (0x01) | UV (0x04, the Vault unlock above) | AT (0x40)
        val flags = 0x45
        val authData = ByteArrayOutputStream().apply {
            write(rpIdHash)
            write(flags)
            write(byteArrayOf(0, 0, 0, 0)) // signCount 0 (assertions increment in Step 4)
            write(ByteArray(16)) // AAGUID: all zero (fmt none, no vendor attestation)
            write((credentialId.size shr 8) and 0xFF)
            write(credentialId.size and 0xFF)
            write(credentialId)
            write(cosePublicKey)
        }.toByteArray()

        val attestationObject = cborAttestationNone(authData)

        val clientDataJson = JSONObject()
            .put("type", "webauthn.create")
            .put("challenge", challenge)
            .put("origin", origin)
            .put("crossOrigin", false)
            .toString()

        // Diagnostic: when the caller supplied a clientDataHash, it
        // must equal SHA-256 of the clientDataJSON we return. Log
        // whether ours matches — a mismatch here is the system's
        // stated reason to reject the response after we finish.
        val suppliedHash = request.clientDataHash
        if (suppliedHash != null) {
            val ourHash = MessageDigest.getInstance("SHA-256")
                .digest(clientDataJson.toByteArray(Charsets.UTF_8))
            if (BuildConfig.DEBUG) Log.d(tag, "clientDataHash match=${suppliedHash.contentEquals(ourHash)}")
        }

        // --- Build the registration response ---
        val responseJson = JSONObject()
            .put("id", b64UrlEncode(credentialId))
            .put("rawId", b64UrlEncode(credentialId))
            .put("type", "public-key")
            .put("authenticatorAttachment", "platform")
            .put(
                "response", JSONObject()
                    .put("clientDataJSON", b64UrlEncode(clientDataJson.toByteArray(Charsets.UTF_8)))
                    .put("attestationObject", b64UrlEncode(attestationObject))
                    .put("authenticatorData", b64UrlEncode(authData))
                    .put("publicKey", b64UrlEncode(cosePublicKey))
                    .put("publicKeyAlgorithm", -7)
                    .put("transports", JSONArray().put("internal"))
            )
            .put("clientExtensionResults", JSONObject())
            .toString()

        // --- Keep the finished credential ready, then store it ---
        // Storing needs the encrypted Vault. If it is already
        // unlocked, store now; if not, ask for the unlock here.
        pendingPasskey = VaultPasskey(
            rpId = rpId,
            rpName = rpName,
            userDisplayName = userDisplayName.ifEmpty { userName },
            userHandle = b64Std(userHandle),
            credentialId = b64Std(credentialId),
            publicKeyCose = b64Std(cosePublicKey),
            privateKeyPkcs8 = b64Std(keyPair.private.encoded),
            signCount = 0L
        )
        pendingResponseJson = responseJson
        storeOrUnlock()
    }

    // Always a fresh unlock: an open Vault in the app, or one left
    // unlocked in the background, must not vouch for a new passkey.
    private fun storeOrUnlock() {
        promptUnlock(null)
    }

    override fun onDestroy() {
        // The unlock above was for this one passkey. Locking here also
        // locks a vault left open in the app (same process); its screen
        // shows the lock screen when the user returns to it.
        if (isFinishing) SovereignVault.lock()
        super.onDestroy()
    }

    private fun completeCreation() {
        try {
            val passkey = pendingPasskey ?: return cancelWith(tr(R.string.pk_nothing_to_store))
            val responseJson = pendingResponseJson ?: return cancelWith(tr(R.string.pk_nothing_to_store))
            SovereignVault.addPasskey(this, passkey)
            if (SovereignVault.passkeyByCredentialId(passkey.credentialId) == null) {
                return cancelWith(tr(R.string.pk_vault_locked_before_the_passkey_could))
            }
            if (BuildConfig.DEBUG) Log.d(tag, "stored passkey for ${passkey.rpId}; returning response (${responseJson.length} chars)")
            val result = Intent()
            PendingIntentHandler.setCreateCredentialResponse(
                result,
                CreatePublicKeyCredentialResponse(responseJson)
            )
            Toast.makeText(this, this.getString(R.string.passkey_saved_to_sovereign_vault), Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK, result)
            finish()
        } catch (e: Exception) {
            Log.e(tag, "completeCreation failed", e)
            cancelWith(tr(R.string.pk_passkey_creation_failed, e.message ?: e.javaClass.simpleName))
        }
    }

    private fun promptUnlock(errorText: String?) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = tr(R.string.spa_vault_password)
            setPadding(56, 40, 56, 24)
        }
        val builder = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(tr(R.string.vu_unlock_sovereign_vault))
            .setMessage(errorText ?: tr(R.string.pk_confirm_it_s_you_to_save))
            .setView(input)
            .setCancelable(false)
            .setPositiveButton(tr(R.string.pk_unlock)) { _, _ ->
                val result = SovereignVault.unlockWithPassword(this, input.text.toString())
                if (result == UnlockResult.SUCCESS) {
                    completeCreation()
                } else {
                    promptUnlock(tr(R.string.pk_wrong_password_try_again))
                }
            }
            .setNegativeButton(tr(R.string.cancel)) { _, _ ->
                cancelWith(tr(R.string.pk_unlock_canceled_passkey_not_created))
            }
        if (SovereignVault.hasBiometricsEnabled(this)) {
            builder.setNeutralButton(tr(R.string.pk_fingerprint)) { _, _ -> launchBiometricUnlock() }
        }
        builder.show()
    }

    private fun launchBiometricUnlock() {
        if (Build.VERSION.SDK_INT < 28) {
            promptUnlock(null)
            return
        }
        val cipher = try {
            SovereignVault.getBiometricCipherForDecryption(this)
        } catch (e: Exception) {
            null
        }
        if (cipher == null) {
            promptUnlock(tr(R.string.pk_fingerprint_unavailable_use_your_password))
            return
        }
        biometricWantsPassword = false
        val prompt = BiometricPrompt.Builder(this)
            .setTitle(tr(R.string.vu_unlock_sovereign_vault))
            .setSubtitle(tr(R.string.pk_save_passkey_to_your_vault))
            .setNegativeButton(tr(R.string.vh_use_password), mainExecutor) { _, _ ->
                biometricWantsPassword = true
            }
            .build()
        prompt.authenticate(
            BiometricPrompt.CryptoObject(cipher),
            CancellationSignal(),
            mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authCipher = result.cryptoObject?.cipher
                    if (authCipher != null &&
                        SovereignVault.unlockWithBiometric(this@SovereignPasskeyActivity, authCipher) == UnlockResult.SUCCESS
                    ) {
                        completeCreation()
                    } else {
                        promptUnlock(tr(R.string.pk_fingerprint_unlock_failed_use_your_password))
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (biometricWantsPassword) {
                        promptUnlock(null)
                    } else {
                        cancelWith(tr(R.string.pk_unlock_canceled_passkey_not_created))
                    }
                }
            }
        )
    }

    private fun cancelWith(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        setResult(RESULT_CANCELED)
        finish()
    }

    private fun apkKeyHashOrigin(packageName: String): String? {
        return try {
            val certBytes: ByteArray = if (Build.VERSION.SDK_INT >= 28) {
                val info = packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray() ?: return null
            } else {
                @Suppress("DEPRECATION")
                val info = packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray() ?: return null
            }
            val hash = MessageDigest.getInstance("SHA-256").digest(certBytes)
            "android:apk-key-hash:" + Base64.encodeToString(hash, Base64.NO_WRAP)
        } catch (e: Exception) {
            null
        }
    }

    // ---------- Base64 helpers ----------
    // Vault-internal fields use standard Base64 (NO_WRAP), matching
    // the Vault's existing storage convention. WebAuthn JSON uses
    // base64url without padding.

    private fun b64Std(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun b64UrlEncode(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP).trimEnd('=')

    private fun b64UrlDecode(value: String): ByteArray {
        val padded = value + "=".repeat((4 - value.length % 4) % 4)
        return try {
            Base64.decode(padded, Base64.URL_SAFE or Base64.NO_WRAP)
        } catch (e: IllegalArgumentException) {
            Base64.decode(padded, Base64.NO_WRAP)
        }
    }

    // ---------- CBOR (minimal encoder: ints, bytes, text, maps) ----------

    private fun cborHead(major: Int, value: Long, out: ByteArrayOutputStream) {
        val mt = major shl 5
        when {
            value < 24L -> out.write(mt or value.toInt())
            value < 256L -> {
                out.write(mt or 24)
                out.write(value.toInt())
            }
            value < 65536L -> {
                out.write(mt or 25)
                out.write((value shr 8).toInt())
                out.write(value.toInt())
            }
            value < 4294967296L -> {
                out.write(mt or 26)
                for (shift in 24 downTo 0 step 8) out.write((value shr shift).toInt())
            }
            else -> {
                out.write(mt or 27)
                for (shift in 56 downTo 0 step 8) out.write((value shr shift).toInt())
            }
        }
    }

    private fun cborInt(value: Int, out: ByteArrayOutputStream) {
        if (value >= 0) cborHead(0, value.toLong(), out)
        else cborHead(1, (-1 - value).toLong(), out)
    }

    private fun cborBytes(bytes: ByteArray, out: ByteArrayOutputStream) {
        cborHead(2, bytes.size.toLong(), out)
        out.write(bytes)
    }

    private fun cborText(text: String, out: ByteArrayOutputStream) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        cborHead(3, bytes.size.toLong(), out)
        out.write(bytes)
    }

    private fun bigIntTo32(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(32)
        val len = minOf(32, raw.size)
        System.arraycopy(raw, raw.size - len, out, 32 - len, len)
        return out
    }

    private fun coseEcKey(x: BigInteger, y: BigInteger): ByteArray {
        val out = ByteArrayOutputStream()
        cborHead(5, 5, out) // map(5)
        cborInt(1, out); cborInt(2, out) // kty: EC2
        cborInt(3, out); cborInt(-7, out) // alg: ES256
        cborInt(-1, out); cborInt(1, out) // crv: P-256
        cborInt(-2, out); cborBytes(bigIntTo32(x), out) // x
        cborInt(-3, out); cborBytes(bigIntTo32(y), out) // y
        return out.toByteArray()
    }

    private fun cborAttestationNone(authData: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        cborHead(5, 3, out) // map(3)
        cborText("fmt", out); cborText("none", out)
        cborText("attStmt", out); cborHead(5, 0, out) // empty map
        cborText("authData", out); cborBytes(authData, out)
        return out.toByteArray()
    }
}
