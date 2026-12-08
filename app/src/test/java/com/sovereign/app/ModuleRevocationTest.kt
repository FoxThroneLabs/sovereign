package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class ModuleRevocationTest {

    private fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun sign(privateKey: java.security.PrivateKey, bytes: ByteArray): String {
        val sig = Signature.getInstance(ModuleSigning.ALGORITHM)
        sig.initSign(privateKey)
        sig.update(bytes)
        return Base64.getEncoder().encodeToString(sig.sign())
    }

    private fun infoFor(pair: KeyPair, bytes: ByteArray): ModuleSigning.Info =
        ModuleSigning.Info(
            algorithm = ModuleSigning.ALGORITHM,
            signatureBase64 = sign(pair.private, bytes),
            signerFingerprint = ModuleSigning.fingerprintOf(pair.public.encoded)
        )

    /** Runs the same verify-then-parse pipeline the client runs. */
    private fun verifiedStatus(
        pair: KeyPair,
        listJson: String,
        sigInfo: ModuleSigning.Info = infoFor(pair, listJson.toByteArray())
    ): ModuleRevocation.Status? {
        val bytes = listJson.toByteArray()
        if (!ModuleRevocation.verifyList(bytes, sigInfo, pair.public, sigInfo.signerFingerprint)) {
            return null
        }
        val entries = ModuleRevocation.parseEntries(listJson) ?: return null
        return ModuleRevocation.Status(entries, ModuleRevocation.Source.LIVE)
    }

    private val emptyList = """
        {
          "format": 1,
          "updated": "2026-12-08",
          "revocations": []
        }
    """.trimIndent()

    private val oneEntryList = """
        {
          "format": 1,
          "updated": "2026-12-08",
          "revocations": [
            {
              "id": "sovereign-core",
              "version_code": 1,
              "reason": "Test revocation.",
              "date": "2026-12-08"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun signedEmptyListVerifiesAndRevokesNothing() {
        val pair = newKeyPair()
        val status = verifiedStatus(pair, emptyList)
        assertNotNull(status)
        assertTrue(status!!.verified)
        assertTrue(status.entries.isEmpty())
        assertNull(status.revocationFor("sovereign-core", 1))
        assertNull(status.revocationFor("sovereign-battery-guardian", 3))
        assertTrue(ModuleRevocation.installAllowed(status.revocationFor("sovereign-core", 1)))
    }

    @Test
    fun matchingEntryRevokes() {
        val pair = newKeyPair()
        val status = verifiedStatus(pair, oneEntryList)
        assertNotNull(status)
        val hit = status!!.revocationFor("sovereign-core", 1)
        assertNotNull(hit)
        assertEquals("Test revocation.", hit!!.reason)
        assertEquals("2026-12-08", hit.date)
    }

    @Test
    fun nonMatchingIdOrVersionDoesNotRevoke() {
        val pair = newKeyPair()
        val status = verifiedStatus(pair, oneEntryList)
        assertNotNull(status)
        // Same id, different release: not revoked.
        assertNull(status!!.revocationFor("sovereign-core", 2))
        // Different module entirely: not revoked.
        assertNull(status.revocationFor("sovereign-battery-guardian", 1))
        assertNull(status.revocationFor("some-foreign-module", 1))
    }

    @Test
    fun revokedModuleInstallIsBlocked() {
        val pair = newKeyPair()
        val status = verifiedStatus(pair, oneEntryList)
        assertNotNull(status)
        val revocation = status!!.revocationFor("sovereign-core", 1)
        assertFalse(ModuleRevocation.installAllowed(revocation))
        // And the un-revoked neighbor stays installable.
        assertTrue(
            ModuleRevocation.installAllowed(
                status.revocationFor("sovereign-battery-guardian", 3)
            )
        )
    }

    @Test
    fun tamperedListIsRejected() {
        val pair = newKeyPair()
        val bytes = oneEntryList.toByteArray()
        val info = infoFor(pair, bytes)
        // Change one byte of the published list after signing.
        val tampered = oneEntryList.replace("Test revocation.", "Test revocation!")
        assertFalse(
            ModuleRevocation.verifyList(
                tampered.toByteArray(), info, pair.public, info.signerFingerprint
            )
        )
        assertNull(verifiedStatus(pair, tampered, info))
    }

    @Test
    fun wrongKeySignatureIsRejected() {
        val signer = newKeyPair()
        val other = newKeyPair()
        val bytes = oneEntryList.toByteArray()
        val info = infoFor(signer, bytes)
        // The pinned key is a different key than the one that signed.
        assertFalse(
            ModuleRevocation.verifyList(
                bytes, info, other.public,
                ModuleSigning.fingerprintOf(other.public.encoded)
            )
        )
        // A signer fingerprint that isn't the expected one fails too.
        assertFalse(
            ModuleRevocation.verifyList(
                bytes, info, signer.public,
                ModuleSigning.fingerprintOf(other.public.encoded)
            )
        )
    }

    @Test
    fun uncheckedStatusRevokesNothing() {
        // Fail-safe: with no verified list the status claims no
        // check and every lookup resolves to null, even for an id
        // that a real list would name.
        val status = ModuleRevocation.NOT_CHECKED
        assertFalse(status.verified)
        assertNull(status.revocationFor("sovereign-core", 1))
        assertTrue(ModuleRevocation.installAllowed(status.revocationFor("sovereign-core", 1)))
    }

    @Test
    fun malformedListDoesNotParse() {
        assertNull(ModuleRevocation.parseEntries("not json"))
        assertNull(ModuleRevocation.parseEntries("{}"))
        assertNull(
            ModuleRevocation.parseEntries(
                """{"revocations": [{"version_code": 1, "reason": "no id"}]}"""
            )
        )
        assertNull(
            ModuleRevocation.parseEntries(
                """{"revocations": [{"id": "sovereign-core", "reason": "no version"}]}"""
            )
        )
    }

    @Test
    fun signatureDocumentParses() {
        val pair = newKeyPair()
        val fp = ModuleSigning.fingerprintOf(pair.public.encoded)
        val sigJson = """
            {
              "algorithm": "SHA256withRSA",
              "value": "${sign(pair.private, oneEntryList.toByteArray())}",
              "signer": "$fp"
            }
        """.trimIndent()
        val info = ModuleRevocation.parseSignature(sigJson)
        assertNotNull(info)
        assertEquals(fp, info!!.signerFingerprint)
        assertTrue(
            ModuleRevocation.verifyList(oneEntryList.toByteArray(), info, pair.public, fp)
        )
        assertNull(ModuleRevocation.parseSignature("{}"))
        assertNull(ModuleRevocation.parseSignature("not json"))
    }
}
