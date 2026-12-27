package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class ModuleSigningTest {

    private fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun sign(privateKey: java.security.PrivateKey, bytes: ByteArray): String {
        val sig = Signature.getInstance(ModuleSigning.ALGORITHM)
        sig.initSign(privateKey)
        sig.update(bytes)
        return Base64.getEncoder().encodeToString(sig.sign())
    }

    private val zipBytes = "sovereign module zip bytes".toByteArray()

    private fun infoFor(pair: KeyPair, bytes: ByteArray = zipBytes): ModuleSigning.Info =
        ModuleSigning.Info(
            algorithm = ModuleSigning.ALGORITHM,
            signatureBase64 = sign(pair.private, bytes),
            signerFingerprint = ModuleSigning.fingerprintOf(pair.public.encoded)
        )

    @Test
    fun validSignatureVerifies() {
        val pair = newKeyPair()
        val fp = ModuleSigning.fingerprintOf(pair.public.encoded)
        val info = infoFor(pair)
        assertTrue(ModuleSigning.verify(zipBytes, info, pair.public, fp))
        assertEquals(
            ModuleSigning.State.VERIFIED,
            ModuleSigning.stateFor(info, zipBytes, pair.public, fp)
        )
    }

    @Test
    fun tamperedBytesFail() {
        val pair = newKeyPair()
        val fp = ModuleSigning.fingerprintOf(pair.public.encoded)
        val info = infoFor(pair)
        val tampered = zipBytes + byteArrayOf(0x01)
        assertFalse(ModuleSigning.verify(tampered, info, pair.public, fp))
        assertEquals(
            ModuleSigning.State.MISMATCH,
            ModuleSigning.stateFor(info, tampered, pair.public, fp)
        )
    }

    @Test
    fun missingSignatureIsUnsigned() {
        assertEquals(
            ModuleSigning.State.UNSIGNED,
            ModuleSigning.stateFor(null, zipBytes)
        )
        assertNull(ModuleSigning.fromFields(null, null, null))
        assertNull(ModuleSigning.fromFields("", "abc", "def"))
        assertNull(ModuleSigning.fromFields(ModuleSigning.ALGORITHM, "", "def"))
        assertNull(ModuleSigning.fromFields(ModuleSigning.ALGORITHM, "abc", "  "))
    }

    @Test
    fun wrongSignerIsMismatch() {
        val pair = newKeyPair()
        val other = newKeyPair()
        val fp = ModuleSigning.fingerprintOf(pair.public.encoded)
        // Catalog claims a different signer than the pinned key.
        val info = infoFor(other)
        assertFalse(ModuleSigning.verify(zipBytes, info, pair.public, fp))
        assertEquals(
            ModuleSigning.State.MISMATCH,
            ModuleSigning.stateFor(info, zipBytes, pair.public, fp)
        )
    }

    @Test
    fun signatureFromAnotherKeyFails() {
        val pair = newKeyPair()
        val other = newKeyPair()
        val fp = ModuleSigning.fingerprintOf(pair.public.encoded)
        // Signer field names the pinned key, but the signature was
        // made by a different private key.
        val forged = ModuleSigning.Info(
            algorithm = ModuleSigning.ALGORITHM,
            signatureBase64 = sign(other.private, zipBytes),
            signerFingerprint = fp
        )
        assertFalse(ModuleSigning.verify(zipBytes, forged, pair.public, fp))
        assertEquals(
            ModuleSigning.State.MISMATCH,
            ModuleSigning.stateFor(forged, zipBytes, pair.public, fp)
        )
    }

    @Test
    fun signedButNotDownloadedIsSignedUnverified() {
        val pair = newKeyPair()
        val fp = ModuleSigning.fingerprintOf(pair.public.encoded)
        val info = infoFor(pair)
        assertEquals(
            ModuleSigning.State.SIGNED_UNVERIFIED,
            ModuleSigning.stateFor(info, null, pair.public, fp)
        )
    }

    @Test
    fun storeStateDownloadsWhenNoLocalCopy() {
        val pair = newKeyPair()
        val fp = ModuleSigning.fingerprintOf(pair.public.encoded)
        val info = infoFor(pair)
        // No local copy: the downloaded bytes decide — a genuine
        // package verifies on a fresh store open.
        assertEquals(
            ModuleSigning.State.VERIFIED,
            ModuleSigning.stateForStore(info, null, zipBytes, pair.public, fp)
        )
        // No local copy and the download produced nothing (offline):
        // only then is the row "signed, not yet verified".
        assertEquals(
            ModuleSigning.State.SIGNED_UNVERIFIED,
            ModuleSigning.stateForStore(info, null, null, pair.public, fp)
        )
        // A tampered download shows the mismatch, not a shrug.
        assertEquals(
            ModuleSigning.State.MISMATCH,
            ModuleSigning.stateForStore(
                info, null, zipBytes + byteArrayOf(0x02), pair.public, fp
            )
        )
    }

    @Test
    fun storeStatePrefersLocalCopy() {
        val pair = newKeyPair()
        val fp = ModuleSigning.fingerprintOf(pair.public.encoded)
        val info = infoFor(pair)
        // Local bytes present: they decide, download never consulted.
        assertEquals(
            ModuleSigning.State.VERIFIED,
            ModuleSigning.stateForStore(info, zipBytes, null, pair.public, fp)
        )
        assertEquals(
            ModuleSigning.State.MISMATCH,
            ModuleSigning.stateForStore(
                info, zipBytes + byteArrayOf(0x03), zipBytes, pair.public, fp
            )
        )
        // Unsigned stays unsigned however the bytes arrive.
        assertEquals(
            ModuleSigning.State.UNSIGNED,
            ModuleSigning.stateForStore(null, null, zipBytes, pair.public, fp)
        )
    }

    @Test
    fun pinnedKeyMatchesPinnedFingerprint() {
        // Guards the shipped constants: the pinned public key in the
        // app must hash to the pinned fingerprint, or every real
        // module would report a mismatch.
        assertEquals(
            ModuleSigning.PINNED_FINGERPRINT,
            ModuleSigning.fingerprintOf(ModuleSigning.pinnedPublicKey().encoded)
        )
    }

    @Test
    fun labelsSayWhatTheyMean() {
        assertEquals(
            "Signed by Sovereign — signature verified",
            englishLabel(ModuleSigning.State.VERIFIED)
        )
        assertEquals(
            "Signature does not match",
            englishLabel(ModuleSigning.State.MISMATCH)
        )
        assertEquals(
            "Unsigned — no signature published",
            englishLabel(ModuleSigning.State.UNSIGNED)
        )
        assertEquals(
            "Signed by Sovereign — verifies on download",
            englishLabel(ModuleSigning.State.SIGNED_UNVERIFIED)
        )
    }

    /** The English text behind a label, read from the resource file (unit tests have no phone resources). */
    private fun englishLabel(state: ModuleSigning.State): String {
        val name = R.string::class.java.fields.first { it.getInt(null) == ModuleSigning.labelRes(state) }.name
        val file = listOf("src/main", "app/src/main").map { java.io.File(it, "res/values/phone_translated.xml") }.first { it.exists() }
        return Regex("<string name=\"$name\">(.*?)</string>").find(file.readText())!!.groupValues[1]
    }
}
