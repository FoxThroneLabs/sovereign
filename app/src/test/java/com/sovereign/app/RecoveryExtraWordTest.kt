package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The optional 25th word on vault recovery.
 *
 * The word is never stored — it joins the phrase material as the final
 * token of the same PBKDF2 derivation enrollment and recovery share
 * ([RecoveryPhraseRules.deriveKey]). Only a boolean (recoveryExtraSet)
 * is recorded. With no word set, derivation is byte-identical to before
 * the feature existed, so existing enrollments keep recovering.
 */
class RecoveryExtraWordTest {

    /** The BIP39 test vector for 32 zero bytes of entropy. */
    private val listPhrase: List<String> = List(23) { "abandon" } + "art"

    private val typedPhrase: List<String> = listOf(
        "flibberty", "gibbet", "moonlight", "pickle", "wizard", "banana",
        "correct", "horse", "battery", "staple", "purple", "monkey",
        "dishwasher", "sunset", "galaxy", "pancake", "velvet", "thunder",
        "waffle", "cactus", "melody", "harbor", "willow", "zephyr"
    )

    private val extraWord = "swordfish"

    // -- Normalization ------------------------------------------------------

    @Test
    fun extraNormalization() {
        assertEquals("", RecoveryPhraseRules.normalizeExtra(null))
        assertEquals("", RecoveryPhraseRules.normalizeExtra("   "))
        assertEquals("swordfish", RecoveryPhraseRules.normalizeExtra("  SwordFish "))
        assertEquals("two words", RecoveryPhraseRules.normalizeExtra("  Two   Words "))
        assertFalse(RecoveryPhraseRules.hasExtra(null))
        assertFalse(RecoveryPhraseRules.hasExtra("  "))
        assertTrue(RecoveryPhraseRules.hasExtra(" word "))
    }

    // -- Derivation ---------------------------------------------------------

    @Test
    fun derivationWithoutWordIsByteIdenticalToLegacy() {
        val legacy = RecoveryPhraseRules.deriveKey(listPhrase)
        assertTrue(legacy.contentEquals(RecoveryPhraseRules.deriveKey(listPhrase, null)))
        assertTrue(legacy.contentEquals(RecoveryPhraseRules.deriveKey(listPhrase, "")))
        assertTrue(legacy.contentEquals(RecoveryPhraseRules.deriveKey(listPhrase, "   ")))
        val typedLegacy = RecoveryPhraseRules.deriveKey(typedPhrase)
        assertTrue(typedLegacy.contentEquals(RecoveryPhraseRules.deriveKey(typedPhrase, null)))
        assertTrue(typedLegacy.contentEquals(RecoveryPhraseRules.deriveKey(typedPhrase, "")))
    }

    @Test
    fun derivationWithWordDiffersFromWithout() {
        val without = RecoveryPhraseRules.deriveKey(listPhrase)
        val with = RecoveryPhraseRules.deriveKey(listPhrase, extraWord)
        assertFalse(without.contentEquals(with))
        assertFalse(with.contentEquals(RecoveryPhraseRules.deriveKey(listPhrase, "otherword")))
        // The extra word is normalized like the phrase: case/space slop is free.
        assertTrue(with.contentEquals(RecoveryPhraseRules.deriveKey(listPhrase, "  SWORDFISH ")))
    }

    // -- Round-trip: the wrap/unwrap recovery relies on ---------------------

    /** AES-GCM wrap with a 12-byte IV prepended — the same shape as SovereignVault.wrapKey. */
    private fun wrap(masterKey: ByteArray, kek: ByteArray): ByteArray {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(128, iv))
        return iv + cipher.doFinal(masterKey)
    }

    private fun unwrap(wrapped: ByteArray, kek: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(kek, "AES"),
            GCMParameterSpec(128, wrapped.copyOfRange(0, 12))
        )
        return cipher.doFinal(wrapped.copyOfRange(12, wrapped.size))
    }

    private fun assertUnwrapFails(wrapped: ByteArray, kek: ByteArray) {
        try {
            unwrap(wrapped, kek)
            fail("The wrong key material must not unwrap the vault key")
        } catch (expected: Exception) {
            // GCM authentication failure — exactly what recovery relies on.
        }
    }

    @Test
    fun enrollmentWithoutWordRecoversAsBefore() {
        val masterKey = ByteArray(32) { (it * 3 + 11).toByte() }
        val wrapped = wrap(masterKey, RecoveryPhraseRules.deriveKey(listPhrase))
        val recovered = unwrap(wrapped, RecoveryPhraseRules.deriveKey(listPhrase, null))
        assertTrue(masterKey.contentEquals(recovered))
    }

    @Test
    fun enrollmentWithWordAndCorrectWordRecovers() {
        val masterKey = ByteArray(32) { (it * 7 + 3).toByte() }
        val wrapped = wrap(masterKey, RecoveryPhraseRules.deriveKey(listPhrase, extraWord))
        // Recovery types the word back sloppily — normalization makes it match.
        val recovered = unwrap(wrapped, RecoveryPhraseRules.deriveKey(listPhrase, " Swordfish  "))
        assertTrue(masterKey.contentEquals(recovered))
    }

    @Test
    fun enrollmentWithWordAndMissingWordFails() {
        val masterKey = ByteArray(32) { (it * 5 + 1).toByte() }
        val wrapped = wrap(masterKey, RecoveryPhraseRules.deriveKey(listPhrase, extraWord))
        assertUnwrapFails(wrapped, RecoveryPhraseRules.deriveKey(listPhrase))
        assertUnwrapFails(wrapped, RecoveryPhraseRules.deriveKey(listPhrase, null))
    }

    @Test
    fun enrollmentWithWordAndWrongWordFails() {
        val masterKey = ByteArray(32) { (it * 11 + 7).toByte() }
        val wrapped = wrap(masterKey, RecoveryPhraseRules.deriveKey(typedPhrase, extraWord))
        assertUnwrapFails(wrapped, RecoveryPhraseRules.deriveKey(typedPhrase, "swordfish2"))
        assertUnwrapFails(wrapped, RecoveryPhraseRules.deriveKey(typedPhrase, "swordfis"))
    }

    @Test
    fun typedPhraseWithWordRoundTrips() {
        val masterKey = ByteArray(32) { (it * 13 + 2).toByte() }
        val wrapped = wrap(masterKey, RecoveryPhraseRules.deriveKey(typedPhrase, extraWord))
        val recovered = unwrap(wrapped, RecoveryPhraseRules.deriveKey(typedPhrase, extraWord))
        assertTrue(masterKey.contentEquals(recovered))
    }
}
