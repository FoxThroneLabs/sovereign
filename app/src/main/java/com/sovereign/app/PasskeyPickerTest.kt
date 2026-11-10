package com.sovereign.app

import android.content.Context
import android.util.Base64
import androidx.credentials.CredentialManager
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

// ============================================================
// PasskeyPickerTest — asks Android Credential Manager, as a
// client, to create a passkey for a dummy RP (example.com).
// The point is not the credential; it is the system picker:
// whether Sovereign Vault is OFFERED as a provider when the
// request goes through the framework directly, with no Chrome
// and no Google hybrid flow in between. The founder watches
// the picker; this function only fires the request and reports
// how it ended.
// ============================================================
object PasskeyPickerTest {

    suspend fun run(context: Context): String {
        val credentialManager = CredentialManager.create(context)
        val request = CreatePublicKeyCredentialRequest(
            requestJson = buildRequestJson(),
            preferImmediatelyAvailableCredentials = false
        )
        return try {
            val response = credentialManager.createCredential(context, request)
            "COMPLETED — the system returned a credential (type: ${response.type}). " +
                "A provider was chosen and finished creation. If a test passkey for " +
                "example.com now exists in the Vault, delete it in the Passkeys area."
        } catch (e: CreateCredentialCancellationException) {
            "CANCELLED — the picker was dismissed or backed out of. That still " +
                "answers the test IF the picker appeared: what it listed is the result."
        } catch (e: CreateCredentialException) {
            "ERROR — ${e.javaClass.simpleName} (type: ${e.type}): ${e.message}"
        } catch (e: Exception) {
            "ERROR — ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    private fun buildRequestJson(): String {
        val challenge = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val userId = "sovereign-picker-test".toByteArray(Charsets.UTF_8)
        val json = JSONObject()
        json.put(
            "rp", JSONObject()
                .put("name", "Sovereign Picker Test")
                .put("id", "example.com")
        )
        json.put(
            "user", JSONObject()
                .put("id", b64Url(userId))
                .put("name", "picker-test")
                .put("displayName", "Picker Test")
        )
        json.put("challenge", b64Url(challenge))
        json.put(
            "pubKeyCredParams", JSONArray()
                .put(JSONObject().put("type", "public-key").put("alg", -7))
                .put(JSONObject().put("type", "public-key").put("alg", -257))
        )
        json.put(
            "authenticatorSelection", JSONObject()
                .put("authenticatorAttachment", "platform")
                .put("residentKey", "required")
                .put("requireResidentKey", true)
                .put("userVerification", "preferred")
        )
        json.put("timeout", 60000)
        json.put("attestation", "none")
        return json.toString()
    }

    private fun b64Url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}
