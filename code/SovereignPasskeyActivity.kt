package com.sovereign.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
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
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.CallingAppInfo
import androidx.credentials.provider.PendingIntentHandler
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec

// ============================================================
// SovereignPasskeyActivity — Steps 3d + 4: passkey CREATION
// and SIGN-IN (assertion).
// Creation (Step 3, fixed in 3d): generates a P-256 keypair,
// stores it in the encrypted Vault (VaultPasskey), and returns
// a WebAuthn attestation response (fmt "none") through
// Credential Manager. Native-app callers arrive with no
// origin; the origin is derived from the signing info the
// system parcels into CallingAppInfo instead of a
// PackageManager lookup, which package-visibility rules
// silently blocked for apps Sovereign cannot see.
// Sign-in (Step 4): when the user picks a Sovereign passkey
// entry (or unlocks the Vault from the sign-in selector),
// this activity signs the relying party's challenge with the
// stored private key and returns the WebAuthn assertion.
// That is what desktop-browser QR (hybrid) sign-ins send:
// a getAssertion that only a real assertion can answer.
// If the Vault is locked when a request arrives, this
// activity asks for the unlock itself (password field, or
// fingerprint when biometrics are enrolled). That unlock is
// the user verification behind the UV flag. Nothing is read
// or signed while the Vault is locked.
// ============================================================
class SovereignPasskeyActivity : Activity() {

    private var pendingPasskey: VaultPasskey? = null
    private val tag = "SovereignPasskey"
    private var pendingResponseJson: String? = null
    private var biometricWantsPassword = false

    // Unlock continuation: whichever flow needed the Vault
    // stores its completion here before prompting. Defaults
    // keep the original creation wording.
    private var onUnlockSuccess: (() -> Unit)? = null
    private var unlockMessage = "Unlock your vault to save this passkey in it."
    private var unlockSubtitle = "Save passkey to your vault"
    private var unlockCancelMessage = "Unlock canceled — passkey not created."

    // Step 4 state.
    private var pendingGetOption: GetPublicKeyCredentialOption? = null
    private var pendingGetCallingAppInfo: CallingAppInfo? = null
    private var pendingCredId: String? = null
    private var pendingBeginGetRequest: BeginGetCredentialRequest? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            when {
                // The service's "Unlock Sovereign Vault" action
                // carries this mode extra; the system attaches the
                // original begin-get request to the intent.
                intent?.getStringExtra(PasskeyIntents.EXTRA_MODE) == PasskeyIntents.MODE_UNLOCK_GET ->
                    unlockForGet()
                // Passkey entries carry the chosen credential id.
                intent?.hasExtra(PasskeyIntents.EXTRA_CRED_ID) == true ->
                    assertPasskey()
                else ->
                    createPasskey()
            }
        } catch (e: Exception) {
            Log.e(tag, "onCreate dispatch failed", e)
            cancelWith("Passkey operation failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    // ============================================================
    // Creation (Step 3d)
    // ============================================================

    private fun createPasskey() {
        val providerRequest = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)
            ?: return cancelWith("No passkey request received.")
        val request = providerRequest.callingRequest as? CreatePublicKeyCredentialRequest
            ?: return cancelWith("That was not a passkey request.")
        val callingAppInfo: CallingAppInfo? = providerRequest.callingAppInfo

        val options = JSONObject(request.requestJson)

        val challenge = options.optString("challenge")
        if (challenge.isEmpty()) return cancelWith("Request had no challenge.")

        val rp = options.optJSONObject("rp") ?: return cancelWith("Request had no rp.")
        var rpId = rp.optString("id")
        val rpName = rp.optString("name").ifEmpty { rpId }
        val user = options.optJSONObject("user") ?: return cancelWith("Request had no user.")
        val userHandleRaw = user.optString("id")
        if (userHandleRaw.isEmpty()) return cancelWith("Request had no user id.")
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
            if (!offersEs256) return cancelWith("Site does not offer ES256 (-7); Sovereign supports ES256 passkeys only.")
        }

        // Origin: the one the privileged caller (e.g. Chrome) set on
        // the request; otherwise the native-app origin derived from
        // the calling app's signing certificate as handed over by
        // the system in CallingAppInfo.
        val origin = request.origin
            ?: callingAppInfo?.let { apkKeyHashOrigin(it) }
            ?: return cancelWith("Could not determine the request origin.")

        Log.d(tag, "create: rpId=$rpId origin=$origin clientDataHash=${request.clientDataHash != null} caller=${callingAppInfo?.packageName}")

        if (rpId.isEmpty()) {
            // Spec default: rp.id defaults to the origin's domain.
            rpId = origin.removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore(':')
            if (rpId.isEmpty()) return cancelWith("Request had no rp id.")
        }

        // RP binding: a site may only register passkeys for its own
        // domain (or a parent registrable domain of it).
        if (origin.startsWith("https://")) {
            val host = origin.removePrefix("https://").substringBefore('/').substringBefore(':')
            if (host != rpId && !host.endsWith(".$rpId")) {
                return cancelWith("Origin $host may not create passkeys for $rpId.")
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
                        return cancelWith("A Sovereign passkey for this account already exists.")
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
            write(byteArrayOf(0, 0, 0, 0)) // signCount 0 (assertions increment from here)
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
            Log.d(tag, "clientDataHash match=${suppliedHash.contentEquals(ourHash)}")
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

    private fun storeOrUnlock() {
        if (SovereignVault.isUnlocked()) {
            completeCreation()
        } else {
            onUnlockSuccess = { completeCreation() }
            promptUnlock(null)
        }
    }

    private fun completeCreation() {
        try {
            val passkey = pendingPasskey ?: return cancelWith("Nothing to store.")
            val responseJson = pendingResponseJson ?: return cancelWith("Nothing to store.")
            SovereignVault.addPasskey(this, passkey)
            if (SovereignVault.passkeyByCredentialId(passkey.credentialId) == null) {
                return cancelWith("Vault locked before the passkey could be saved — nothing was stored.")
            }
            Log.d(tag, "stored passkey for ${passkey.rpId}; returning response (${responseJson.length} chars)")
            val result = Intent()
            PendingIntentHandler.setCreateCredentialResponse(
                result,
                CreatePublicKeyCredentialResponse(responseJson)
            )
            Toast.makeText(this, "Passkey saved to Sovereign Vault", Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK, result)
            finish()
        } catch (e: Exception) {
            Log.e(tag, "completeCreation failed", e)
            cancelWith("Passkey creation failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    // ============================================================
    // Sign-in (Step 4)
    // ============================================================

    // The user picked the "Unlock Sovereign Vault" action on the
    // sign-in selector. The system attached the original begin-get
    // request; after the unlock, answer it with the real entries.
    private fun unlockForGet() {
        pendingBeginGetRequest = try {
            PendingIntentHandler.retrieveBeginGetCredentialRequest(intent)
        } catch (e: Exception) {
            null
        } ?: return cancelWith("Sign-in request was lost.")
        if (SovereignVault.isUnlocked()) {
            finishUnlockGet()
        } else {
            onUnlockSuccess = { finishUnlockGet() }
            unlockMessage = "Unlock your vault to see your passkeys."
            unlockSubtitle = "See your passkeys"
            unlockCancelMessage = "Unlock canceled — sign-in canceled."
            promptUnlock(null)
        }
    }

    private fun finishUnlockGet() {
        try {
            val request = pendingBeginGetRequest ?: return cancelWith("Sign-in request was lost.")
            val entries = PasskeyGetEntries.build(this, request)
            if (entries.isEmpty()) {
                // Honest empty answer: re-surfacing the selector
                // with nothing would loop; just end canceled.
                setResult(RESULT_CANCELED)
                finish()
                return
            }
            val builder = BeginGetCredentialResponse.Builder()
            for (entry in entries) builder.addCredentialEntry(entry)
            val result = Intent()
            PendingIntentHandler.setBeginGetCredentialResponse(result, builder.build())
            setResult(RESULT_OK, result)
            finish()
        } catch (e: Exception) {
            Log.e(tag, "finishUnlockGet failed", e)
            cancelWith("Sign-in failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    // The user picked one of our passkey entries. The system
    // attached the ProviderGetCredentialRequest; the entry intent
    // carried which credential was chosen.
    private fun assertPasskey() {
        val providerRequest = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)
            ?: return cancelWith("No sign-in request received.")
        pendingGetOption = providerRequest.credentialOptions
            .filterIsInstance<GetPublicKeyCredentialOption>()
            .firstOrNull()
            ?: return cancelWith("That was not a passkey sign-in request.")
        pendingGetCallingAppInfo = providerRequest.callingAppInfo
        pendingCredId = intent.getStringExtra(PasskeyIntents.EXTRA_CRED_ID)
            ?: return cancelWith("No passkey was selected.")
        Log.d(tag, "assert: caller=${providerRequest.callingAppInfo.packageName} hybrid=${pendingGetOption?.clientDataHash != null}")
        if (SovereignVault.isUnlocked()) {
            signAssertion()
        } else {
            onUnlockSuccess = { signAssertion() }
            unlockMessage = "Unlock your vault to use this passkey."
            unlockSubtitle = "Sign in with your passkey"
            unlockCancelMessage = "Unlock canceled — sign-in canceled."
            promptUnlock(null)
        }
    }

    private fun signAssertion() {
        try {
            val option = pendingGetOption ?: return cancelWith("Sign-in request was lost.")
            val passkey = SovereignVault.passkeyByCredentialId(pendingCredId ?: "")
                ?: return cancelWith("That passkey is no longer in your Vault.")

            val options = JSONObject(option.requestJson)
            val challenge = options.optString("challenge")
            if (challenge.isEmpty()) return cancelWith("Sign-in request had no challenge.")
            val rpId = options.optString("rpId").ifEmpty { passkey.rpId }
            if (rpId != passkey.rpId) {
                return cancelWith("This passkey is for ${passkey.rpId}, not $rpId.")
            }

            // Privileged callers (browsers, and GMS driving the
            // desktop QR / hybrid flow) supply the clientDataHash
            // directly. Sign over it and return a placeholder
            // clientDataJSON — the caller already holds the real
            // one. Plain app callers get a clientDataJSON built
            // here, bound to their signing-certificate origin.
            val suppliedHash = option.clientDataHash
            val clientDataJsonBytes: ByteArray
            val clientDataHash: ByteArray
            if (suppliedHash != null) {
                clientDataHash = suppliedHash
                clientDataJsonBytes = "{}".toByteArray(Charsets.UTF_8)
            } else {
                val origin = pendingGetCallingAppInfo?.let { apkKeyHashOrigin(it) }
                    ?: return cancelWith("Could not determine the request origin.")
                val clientDataJson = JSONObject()
                    .put("type", "webauthn.get")
                    .put("challenge", challenge)
                    .put("origin", origin)
                    .put("crossOrigin", false)
                    .toString()
                clientDataJsonBytes = clientDataJson.toByteArray(Charsets.UTF_8)
                clientDataHash = MessageDigest.getInstance("SHA-256").digest(clientDataJsonBytes)
            }

            // authenticatorData: rpIdHash || flags || signCount.
            // Flags UP (0x01) | UV (0x04 — the Vault unlock). No AT:
            // assertions carry no attested credential data. The new
            // count goes in the data first; recordPasskeyUse then
            // persists exactly this count.
            val newSignCount = passkey.signCount + 1
            val rpIdHash = MessageDigest.getInstance("SHA-256").digest(rpId.toByteArray(Charsets.UTF_8))
            val authData = ByteArrayOutputStream().apply {
                write(rpIdHash)
                write(0x05)
                write(((newSignCount shr 24) and 0xFF).toInt())
                write(((newSignCount shr 16) and 0xFF).toInt())
                write(((newSignCount shr 8) and 0xFF).toInt())
                write((newSignCount and 0xFF).toInt())
            }.toByteArray()

            val privateKey = KeyFactory.getInstance("EC")
                .generatePrivate(PKCS8EncodedKeySpec(b64StdDecode(passkey.privateKeyPkcs8)))
            val signer = Signature.getInstance("SHA256withECDSA")
            signer.initSign(privateKey)
            signer.update(authData)
            signer.update(clientDataHash)
            // Java returns DER; WebAuthn wants raw R || S, 32 bytes each.
            val signature = derToRaw(signer.sign())

            val credentialIdRaw = b64StdDecode(passkey.credentialId)
            val responseJson = JSONObject()
                .put("id", b64UrlEncode(credentialIdRaw))
                .put("rawId", b64UrlEncode(credentialIdRaw))
                .put("type", "public-key")
                .put("authenticatorAttachment", "platform")
                .put(
                    "response", JSONObject()
                        .put("clientDataJSON", b64UrlEncode(clientDataJsonBytes))
                        .put("authenticatorData", b64UrlEncode(authData))
                        .put("signature", b64UrlEncode(signature))
                        .put("userHandle", b64UrlEncode(b64StdDecode(passkey.userHandle)))
                )
                .put("clientExtensionResults", JSONObject())
                .toString()

            SovereignVault.recordPasskeyUse(this, passkey.id)
            Log.d(tag, "assertion for ${passkey.rpId}; signCount=$newSignCount hybrid=${suppliedHash != null}")
            val result = Intent()
            PendingIntentHandler.setGetCredentialResponse(
                result,
                GetCredentialResponse(PublicKeyCredential(responseJson))
            )
            setResult(RESULT_OK, result)
            finish()
        } catch (e: Exception) {
            Log.e(tag, "signAssertion failed", e)
            cancelWith("Sign-in failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    // ECDSA signatures from Java are DER: SEQUENCE { INTEGER r,
    // INTEGER s }, each integer possibly zero-padded or short.
    // WebAuthn requires the fixed 64-byte raw form.
    private fun derToRaw(der: ByteArray): ByteArray {
        var offset = 0
        fun nextByte(): Int = der[offset++].toInt() and 0xFF
        require(nextByte() == 0x30) { "Bad DER signature" }
        var length = nextByte()
        if (length and 0x80 != 0) {
            val lengthBytes = length and 0x7F
            length = 0
            repeat(lengthBytes) { length = (length shl 8) or nextByte() }
        }
        fun readInteger(): ByteArray {
            require(nextByte() == 0x02) { "Bad DER integer" }
            val size = nextByte()
            val bytes = der.copyOfRange(offset, offset + size)
            offset += size
            return bytes
        }
        val r = readInteger()
        val s = readInteger()
        val out = ByteArray(64)
        fun place(intBytes: ByteArray, destOffset: Int) {
            var start = 0
            while (start < intBytes.size - 1 && intBytes[start].toInt() == 0) start++
            val trimmed = intBytes.size - start
            val copy = minOf(32, trimmed)
            System.arraycopy(intBytes, start + trimmed - copy, out, destOffset + 32 - copy, copy)
        }
        place(r, 0)
        place(s, 32)
        return out
    }

    // ============================================================
    // Vault unlock (shared by every flow via onUnlockSuccess)
    // ============================================================

    private fun runUnlockSuccess() {
        val action = onUnlockSuccess
        onUnlockSuccess = null
        if (action != null) action() else completeCreation()
    }

    private fun promptUnlock(errorText: String?) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "Vault password"
            setPadding(56, 40, 56, 24)
        }
        val builder = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Unlock Sovereign Vault")
            .setMessage(errorText ?: unlockMessage)
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("Unlock") { _, _ ->
                val result = SovereignVault.unlockWithPassword(this, input.text.toString())
                if (result == UnlockResult.SUCCESS) {
                    runUnlockSuccess()
                } else {
                    promptUnlock("Wrong password — try again.")
                }
            }
            .setNegativeButton("Cancel") { _, _ ->
                cancelWith(unlockCancelMessage)
            }
        if (SovereignVault.hasBiometricsEnabled(this)) {
            builder.setNeutralButton("Fingerprint") { _, _ -> launchBiometricUnlock() }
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
            promptUnlock("Fingerprint unavailable — use your password.")
            return
        }
        biometricWantsPassword = false
        val prompt = BiometricPrompt.Builder(this)
            .setTitle("Unlock Sovereign Vault")
            .setSubtitle(unlockSubtitle)
            .setNegativeButton("Use password", mainExecutor) { _, _ ->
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
                        runUnlockSuccess()
                    } else {
                        promptUnlock("Fingerprint unlock failed — use your password.")
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (biometricWantsPassword) {
                        promptUnlock(null)
                    } else {
                        cancelWith(unlockCancelMessage)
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

    private fun apkKeyHashOrigin(callingAppInfo: CallingAppInfo): String? {
        // The system parcels the caller's signing info into
        // CallingAppInfo. Derive the origin from that — never query
        // the PackageManager for the caller's package: without a
        // <queries> declaration, package-visibility rules hide apps
        // like Facebook and the lookup throws, which is exactly
        // what broke native-app callers while browsers worked.
        return try {
            val certBytes = callingAppInfo.signingInfoCompat.signingCertificateHistory
                .firstOrNull()?.toByteArray() ?: return null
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

    private fun b64StdDecode(value: String): ByteArray =
        Base64.decode(value, Base64.NO_WRAP)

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
