package com.sovereign.app

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Module signing — how a user tells a genuine Sovereign module from
 * a repacked copy.
 *
 * Sovereign's own modules are signed with a DEDICATED module signing
 * key (RSA-3072, held outside the repo next to — but separate from —
 * the APK release keystore). The signature covers the exact zip
 * bytes the store serves, and the catalog (sovereign-modules'
 * repo.json) publishes it per module as an additive "signature"
 * object: { algorithm, value (Base64), signer (key fingerprint) }.
 *
 * The app pins the module key's public half below. Verification is
 * a check against THAT key only: a signature from any other key, a
 * signature over different bytes, or a tampered zip all fail, and a
 * repacked module loses the "Signed by Sovereign" badge.
 *
 * What the badge means, stated plainly everywhere it shows:
 * provenance — the package is genuine and untampered. It is NOT a
 * guarantee that a module is safe; the code viewer exists so users
 * can read what a module does.
 *
 * Pure JVM (java.security + java.util.Base64, both fine on the
 * app's minSdk), so the whole thing is unit-tested.
 */
object ModuleSigning {

    const val ALGORITHM = "SHA256withRSA"

    /** Base64 X.509 SubjectPublicKeyInfo of the module signing key. */
    const val PINNED_PUBLIC_KEY_BASE64 =
        "MIIBojANBgkqhkiG9w0BAQEFAAOCAY8AMIIBigKCAYEAtP2eCuK8FBrMrbZuQmLsj4220/fTgC7q42vgDTSZvCwkYZsJxgndOkgLD9bCmRZdP3/K6LtvqjDy9mwGMMUk3vdD4xTAvhOBCpLx9LTJ/U0ujgNxSCd5zX2zFg0Q+BDcZV+hgZl+BpXG/ioKZrSP3aRxq92naz+E5ms54g3TPv+PxJSWctq4JsnCFb9wHeKPA/8y5K2wlvXy6+DD1En+orSvtsFMk+n/+0QooEFz+UwDUqKMHzJH/rbIbCk424Cn16y7bOfjyyLJSs//74x4zm9Ska5kwO5L19SdGX54dVcEXndxNqe8JzjuFqKq2uuLlZ+rVCgewoQv2myScc17fayGkHNG3V4S5T4X4HeKamnXrZlXeK+MfxyiXCMzB8JbWeWco6Ejyvq5Z1AdZluL+dafx9c0cQNLxof9o2hL0S/gQC154zd+/UbAeBvuW0zd/+HoIK++X0s4QoSVpqM1r77aTerpnZVi/MJ2P5XnnIybNFLGlh6RkudknZFAaF2pAgMBAAE="

    /** SHA-256 (hex) of the pinned public key above. */
    const val PINNED_FINGERPRINT =
        "4dd5c616ed33f637a31e5110c25124c1991e137912f1dec6e24af4ae54d0bbcb"

    /** The catalog's published signature material for one module. */
    data class Info(
        val algorithm: String,
        val signatureBase64: String,
        val signerFingerprint: String
    )

    enum class State {
        /** Signature present and checks out against the pinned key. */
        VERIFIED,

        /** Signature data exists but does not check out. */
        MISMATCH,

        /** The catalog publishes no signature for this module. */
        UNSIGNED,

        /** Signed per the catalog, but no package bytes on this device to check yet. */
        SIGNED_UNVERIFIED
    }

    /** Builds an Info from catalog fields; null when any field is absent or blank. */
    fun fromFields(
        algorithm: String?,
        signatureBase64: String?,
        signerFingerprint: String?
    ): Info? {
        val a = algorithm?.trim().orEmpty()
        val s = signatureBase64?.trim().orEmpty()
        val f = signerFingerprint?.trim()?.lowercase().orEmpty()
        if (a.isEmpty() || s.isEmpty() || f.isEmpty()) return null
        return Info(a, s, f)
    }

    fun fingerprintOf(publicKeyEncoded: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(publicKeyEncoded)
            .joinToString("") { "%02x".format(it) }

    fun pinnedPublicKey(): PublicKey =
        KeyFactory.getInstance("RSA").generatePublic(
            X509EncodedKeySpec(Base64.getDecoder().decode(PINNED_PUBLIC_KEY_BASE64))
        )

    /**
     * True only when [info] names the expected signer AND the
     * signature verifies over [zipBytes] with [publicKey] — which
     * must itself be the expected key, so a caller can't pass a
     * different key and a matching fingerprint claim.
     */
    fun verify(
        zipBytes: ByteArray,
        info: Info,
        publicKey: PublicKey = pinnedPublicKey(),
        expectedFingerprint: String = PINNED_FINGERPRINT
    ): Boolean {
        if (info.algorithm != ALGORITHM) return false
        if (info.signerFingerprint != expectedFingerprint) return false
        if (fingerprintOf(publicKey.encoded) != expectedFingerprint) return false
        return try {
            val sig = Signature.getInstance(ALGORITHM)
            sig.initVerify(publicKey)
            sig.update(zipBytes)
            sig.verify(Base64.getDecoder().decode(info.signatureBase64))
        } catch (e: Exception) {
            false
        }
    }

    /** The verification state for a module, given its catalog info and (when downloaded) its zip bytes. */
    fun stateFor(
        info: Info?,
        zipBytes: ByteArray?,
        publicKey: PublicKey = pinnedPublicKey(),
        expectedFingerprint: String = PINNED_FINGERPRINT
    ): State = when {
        info == null -> State.UNSIGNED
        info.signerFingerprint != expectedFingerprint -> State.MISMATCH
        zipBytes == null -> State.SIGNED_UNVERIFIED
        verify(zipBytes, info, publicKey, expectedFingerprint) -> State.VERIFIED
        else -> State.MISMATCH
    }

    /**
     * The store-row state. The row prefers the package copy already
     * on the device ([localBytes]); when the catalog publishes a
     * signature but no copy is on the device, the caller downloads
     * the package (the same download View code makes) and passes
     * those bytes as [downloadedBytes]. SIGNED_UNVERIFIED is reached
     * only when neither source produced bytes — i.e. the download
     * genuinely could not complete — never merely because the user
     * hasn't opened the module yet.
     */
    fun stateForStore(
        info: Info?,
        localBytes: ByteArray?,
        downloadedBytes: ByteArray?,
        publicKey: PublicKey = pinnedPublicKey(),
        expectedFingerprint: String = PINNED_FINGERPRINT
    ): State = stateFor(info, localBytes ?: downloadedBytes, publicKey, expectedFingerprint)

    /** The short user-facing line for a state. Provenance, never a safety claim. */
    fun labelFor(state: State): String = tr(labelRes(state))

    internal fun labelRes(state: State): Int = when (state) {
        State.VERIFIED -> R.string.auto_signed_by_sovereign_signature_verified
        State.MISMATCH -> R.string.auto_signature_does_not_match
        State.UNSIGNED -> R.string.auto_unsigned_no_signature_published
        State.SIGNED_UNVERIFIED -> R.string.auto_signed_by_sovereign_verifies_on_download
    }
}
