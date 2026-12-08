package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Choose-your-own-words recovery phrases.
 *
 * List path: full BIP39 wordlist + checksum validation, unchanged.
 * Typed path (the founder's explicit call): any 24 words are accepted,
 * on-list or not — the recovery key is derived from the normalized phrase
 * material itself, so enrollment and recovery round-trip for both kinds.
 */
class RecoveryPhraseChoiceTest {

    private val wordList: List<String> by lazy {
        val candidates = listOf(
            File("src/main/assets/bip39_english.txt"),
            File("app/src/main/assets/bip39_english.txt")
        )
        val found = candidates.firstOrNull { it.exists() }
        assertNotNull("bip39_english.txt not found from ${File("").absolutePath}", found)
        found!!.readLines().map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** The BIP39 test vector for 32 zero bytes of entropy. */
    private val listPhrase: List<String> = List(23) { "abandon" } + "art"

    private val typedOffListPhrase: List<String> = listOf(
        "flibberty", "gibbet", "moonlight", "pickle", "wizard", "banana",
        "correct", "horse", "battery", "staple", "purple", "monkey",
        "dishwasher", "sunset", "galaxy", "pancake", "velvet", "thunder",
        "waffle", "cactus", "melody", "harbor", "willow", "zephyr"
    )

    // -- List path ----------------------------------------------------------

    @Test
    fun listPhraseAccepted() {
        assertEquals(2048, wordList.size)
        assertTrue(RecoveryPhraseRules.validate(wordList, listPhrase))
        assertNull(RecoveryPhraseRules.listPhraseProblem(wordList, listPhrase))
    }

    @Test
    fun validFinalWordsCompleteThePhrase() {
        val finals = RecoveryPhraseRules.validFinalWords(wordList, List(23) { "abandon" })
        assertTrue(finals.contains("art"))
        assertEquals(8, finals.size)
        assertTrue(finals.all { RecoveryPhraseRules.validate(wordList, List(23) { "abandon" } + it) })
    }

    @Test
    fun nonWordlistWordRejectedOnListPath() {
        val phrase = List(23) { "abandon" } + "flibberty"
        assertFalse(RecoveryPhraseRules.validate(wordList, phrase))
        assertNotNull(RecoveryPhraseRules.listPhraseProblem(wordList, phrase))
    }

    @Test
    fun badChecksumRejectedOnListPath() {
        val phrase = List(24) { "abandon" } // all real words, wrong checksum
        assertTrue(phrase.all { it in wordList })
        assertFalse(RecoveryPhraseRules.validate(wordList, phrase))
        assertNotNull(RecoveryPhraseRules.listPhraseProblem(wordList, phrase))
    }

    // -- Typed path ---------------------------------------------------------

    @Test
    fun typedOnListPhraseAccepted() {
        assertNull(RecoveryPhraseRules.typedPhraseProblem(listPhrase))
    }

    @Test
    fun typedOffListPhraseAccepted() {
        assertTrue(typedOffListPhrase.any { it !in wordList })
        assertNull(RecoveryPhraseRules.typedPhraseProblem(typedOffListPhrase))
    }

    @Test
    fun wrongWordCountRejected() {
        val short = typedOffListPhrase.dropLast(1)
        assertEquals(23, short.size)
        assertNotNull(RecoveryPhraseRules.typedPhraseProblem(short))
        assertNotNull(RecoveryPhraseRules.listPhraseProblem(wordList, short))
        assertFalse(RecoveryPhraseRules.validate(wordList, short))
    }

    // -- Round-trip: the derivation both enrollment and recovery use --------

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

    @Test
    fun typedOffListPhraseRecoversRoundTrip() {
        val masterKey = ByteArray(32) { (it * 7 + 3).toByte() }

        // Enrollment: derive from the words as chosen.
        val enrollKey = RecoveryPhraseRules.deriveKey(typedOffListPhrase)
        val wrapped = wrap(masterKey, enrollKey)

        // Recovery: the same words typed back sloppily — capitals and stray
        // spaces normalize to the same material, so the same key comes out.
        val reentered = typedOffListPhrase.mapIndexed { i, w ->
            if (i % 3 == 0) "  ${w.uppercase()} " else w
        }
        val recoveryKey = RecoveryPhraseRules.deriveKey(reentered)
        assertTrue(enrollKey.contentEquals(recoveryKey))
        assertTrue(masterKey.contentEquals(unwrap(wrapped, recoveryKey)))
    }

    @Test
    fun listPhraseDerivationStillRoundTrips() {
        val enrollKey = RecoveryPhraseRules.deriveKey(listPhrase)
        val recoveryKey = RecoveryPhraseRules.deriveKey(listPhrase.map { " $it " })
        assertTrue(enrollKey.contentEquals(recoveryKey))
    }

    @Test
    fun wrongPhraseFailsRecovery() {
        val masterKey = ByteArray(32) { (it * 5 + 1).toByte() }
        val wrapped = wrap(masterKey, RecoveryPhraseRules.deriveKey(typedOffListPhrase))

        val wrongPhrase = typedOffListPhrase.toMutableList().also { it[0] = "different" }
        val wrongKey = RecoveryPhraseRules.deriveKey(wrongPhrase)
        try {
            unwrap(wrapped, wrongKey)
            fail("A different phrase must not unwrap the vault key")
        } catch (expected: Exception) {
            // GCM authentication failure — exactly what recovery relies on.
        }
    }
}
