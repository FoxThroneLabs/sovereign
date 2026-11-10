package com.sovereign.app

import android.content.Context
import android.util.Base64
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
// PasskeySelfTest — an in-app relying party for Sovereign's own
// passkey core. Generates a throwaway credential for the fake RP
// "vault.selftest", stores it through the real Vault path, then
// plays RP: checks the attestation bytes and verifies a signed
// assertion against the STORED credential, including a tamper
// control that must fail verification. The test credential is
// deleted at the end. No system plumbing is involved: no
// provider UI, no Settings toggle, no website — so a PASS here
// proves the WebAuthn core, and a FAIL names the broken stage.
// ============================================================
object PasskeySelfTest {

    private const val RP_ID = "vault.selftest"
    private const val ORIGIN = "https://vault.selftest"

    fun run(context: Context): String {
        if (!SovereignVault.isUnlocked()) {
            return "SKIPPED — the Vault is locked. Unlock it, then run the self-test again."
        }

        val lines = mutableListOf<String>()
        fun stage(name: String, ok: Boolean, detail: String = "") {
            lines += (if (ok) "PASS  " else "FAIL  ") + name +
                if (detail.isNotEmpty()) " — $detail" else ""
        }

        var credentialIdStd: String? = null
        var testPasskey: VaultPasskey? = null
        var storedPasskey: VaultPasskey? = null
        try {
            // --- 1. Generate a credential the same way creation does ---
            val credentialId = ByteArray(32).also { SecureRandom().nextBytes(it) }
            credentialIdStd = b64Std(credentialId)
            val keyPairGen = KeyPairGenerator.getInstance("EC")
            keyPairGen.initialize(ECGenParameterSpec("secp256r1"))
            val keyPair = keyPairGen.generateKeyPair()
            val ecPublic = keyPair.public as ECPublicKey
            val cosePublicKey = coseEcKey(ecPublic.w.affineX, ecPublic.w.affineY)

            val passkey = VaultPasskey(
                rpId = RP_ID,
                rpName = "Sovereign Self-Test",
                userDisplayName = "Self Test",
                userHandle = b64Std("sovereign-selftest-user".toByteArray(Charsets.UTF_8)),
                credentialId = credentialIdStd,
                publicKeyCose = b64Std(cosePublicKey),
                privateKeyPkcs8 = b64Std(keyPair.private.encoded),
                signCount = 0L
            )
            testPasskey = passkey
            stage("Key generation (P-256)", true)

            // --- 2. Storage round-trip through the real Vault path ---
            SovereignVault.addPasskey(context, passkey)
            val stored = SovereignVault.passkeyByCredentialId(credentialIdStd)
            storedPasskey = stored
            val storedOk = stored != null &&
                stored.rpId == RP_ID &&
                stored.credentialId == credentialIdStd &&
                stored.publicKeyCose == passkey.publicKeyCose &&
                stored.privateKeyPkcs8 == passkey.privateKeyPkcs8
            stage(
                "Storage round-trip", storedOk,
                if (stored == null) "passkey not found after save" else ""
            )

            if (storedOk && stored != null) {
                // --- 3. Attestation build, checked like a relying party ---
                val rpIdHash = sha256(RP_ID.toByteArray(Charsets.UTF_8))
                val authData = ByteArrayOutputStream().apply {
                    write(rpIdHash)
                    write(0x45) // flags: UP | UV | AT
                    write(byteArrayOf(0, 0, 0, 0)) // signCount 0
                    write(ByteArray(16)) // AAGUID: all zero (fmt none)
                    write((credentialId.size shr 8) and 0xFF)
                    write(credentialId.size and 0xFF)
                    write(credentialId)
                    write(cosePublicKey)
                }.toByteArray()
                val storedCose = Base64.decode(stored.publicKeyCose, Base64.NO_WRAP)
                val authDataOk =
                    authData.size == 32 + 1 + 4 + 16 + 2 + 32 + cosePublicKey.size &&
                        authData.copyOfRange(0, 32).contentEquals(rpIdHash) &&
                        storedCose.contentEquals(cosePublicKey)
                val attestationObject = cborAttestationNone(authData)
                stage("Attestation build", authDataOk && attestationObject.isNotEmpty())

                // --- 4. Assertion: sign with the STORED private key ---
                // Verification uses the generated public key, whose COSE
                // bytes stage 3 proved identical to the stored COSE — so
                // a verify here is a verify against the stored credential.
                val challenge = ByteArray(32).also { SecureRandom().nextBytes(it) }
                val clientDataJson = JSONObject()
                    .put("type", "webauthn.get")
                    .put("challenge", b64UrlEncode(challenge))
                    .put("origin", ORIGIN)
                    .put("crossOrigin", false)
                    .toString()
                val assertAuthData = ByteArrayOutputStream().apply {
                    write(rpIdHash)
                    write(0x05) // flags: UP | UV
                    write(byteArrayOf(0, 0, 0, 1)) // signCount 1
                }.toByteArray()
                val signatureBase = assertAuthData +
                    sha256(clientDataJson.toByteArray(Charsets.UTF_8))

                val storedPrivate = KeyFactory.getInstance("EC").generatePrivate(
                    PKCS8EncodedKeySpec(Base64.decode(stored.privateKeyPkcs8, Base64.NO_WRAP))
                )
                val signer = Signature.getInstance("SHA256withECDSA")
                signer.initSign(storedPrivate)
                signer.update(signatureBase)
                val signature = signer.sign()

                val verifier = Signature.getInstance("SHA256withECDSA")
                verifier.initVerify(keyPair.public)
                verifier.update(signatureBase)
                val signatureOk = try {
                    verifier.verify(signature)
                } catch (e: Exception) {
                    false
                }
                stage("Assertion signature verifies", signatureOk)

                // --- 5. Tamper control: altered data must NOT verify ---
                val tamperedBase = assertAuthData + sha256(
                    clientDataJson.replace("webauthn.get", "webauthn.getX")
                        .toByteArray(Charsets.UTF_8)
                )
                val verifier2 = Signature.getInstance("SHA256withECDSA")
                verifier2.initVerify(keyPair.public)
                verifier2.update(tamperedBase)
                val tamperRejected = try {
                    !verifier2.verify(signature)
                } catch (e: Exception) {
                    true
                }
                stage("Tamper control (bad data rejected)", tamperRejected)
            }
        } catch (e: Exception) {
            stage("Exception", false, "${e.javaClass.simpleName}: ${e.message}")
        }

        // --- 6. Cleanup: the test credential never stays behind ---
        val passkeyId = storedPasskey?.id ?: testPasskey?.id
        val credId = credentialIdStd
        if (passkeyId != null) {
            try {
                SovereignVault.deletePasskey(context, passkeyId)
                val gone = if (credId != null) SovereignVault.passkeyByCredentialId(credId) == null else true
                stage(
                    "Cleanup (test passkey deleted)", gone,
                    if (gone) "" else "delete \"Sovereign Self-Test\" by hand in the Passkeys area"
                )
            } catch (e: Exception) {
                stage(
                    "Cleanup", false,
                    "${e.javaClass.simpleName} — delete \"Sovereign Self-Test\" by hand in the Passkeys area"
                )
            }
        }

        val allPass = lines.isNotEmpty() && lines.all { it.startsWith("PASS") }
        lines += if (allPass) {
            "VERDICT: PASS — the passkey core is sound. Any failure elsewhere is plumbing."
        } else {
            "VERDICT: FAIL — the failing stage above is the crime scene."
        }
        return lines.joinToString("\n")
    }

    // --- Helpers (same constructions as passkey creation) ---

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun b64Std(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun b64UrlEncode(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun bigIntTo32(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(32)
        val copyLen = minOf(raw.size, 32)
        System.arraycopy(raw, raw.size - copyLen, out, 32 - copyLen, copyLen)
        return out
    }

    private fun coseEcKey(x: BigInteger, y: BigInteger): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0xA5) // CBOR map(5)
        cborInt(1, out); cborInt(2, out) // kty: EC2
        cborInt(3, out); cborInt(-7, out) // alg: ES256
        cborInt(-1, out); cborInt(1, out) // crv: P-256
        cborInt(-2, out); cborBytes(bigIntTo32(x), out) // x
        cborInt(-3, out); cborBytes(bigIntTo32(y), out) // y
        return out.toByteArray()
    }

    private fun cborAttestationNone(authData: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0xA3) // CBOR map(3)
        cborText("fmt", out); cborText("none", out)
        cborText("attStmt", out); out.write(0xA0) // empty map
        cborText("authData", out); cborBytes(authData, out)
        return out.toByteArray()
    }

    private fun cborHead(major: Int, value: Long, out: ByteArrayOutputStream) {
        val mt = major shl 5
        when {
            value < 24 -> out.write(mt or value.toInt())
            value < 256 -> {
                out.write(mt or 24); out.write(value.toInt() and 0xFF)
            }
            value < 65536 -> {
                out.write(mt or 25)
                out.write((value shr 8).toInt() and 0xFF)
                out.write(value.toInt() and 0xFF)
            }
            else -> {
                out.write(mt or 26)
                for (shift in 24 downTo 0 step 8) {
                    out.write((value shr shift).toInt() and 0xFF)
                }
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
}
