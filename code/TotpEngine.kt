package com.sovereign.app

import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// ============================================================================
// TotpEngine — Sovereign Vault 2FA code generator core.
// Authored by Anon for Sovereign (founder-promoted to the board 2026-10-26).
//
// Implements RFC 4226 (HOTP), RFC 6238 (TOTP) and the RFC 4648 Base32
// decoding needed to accept typed/pasted shared secrets. Pure JVM: only
// java.* / javax.crypto — no Android imports — so this file drops into the
// app unchanged and can be proven on a plain JVM against the RFC test
// vectors (see TotpEngineTest.kt; vectors extracted from the RFC texts,
// RFC 6238 Appendix B, RFC 4226 Appendix D, RFC 4648 section 10).
//
// Contract: every public function is TOTAL — it never throws. Invalid
// input is rejected by returning null (code functions) as documented per
// function below. A code generator that is wrong by one digit is worse
// than none, so anything ambiguous fails closed.
// ============================================================================

/**
 * RFC 4648 Base32 decoding (standard alphabet, section 6).
 *
 * Tolerant of the ways real services print secrets: lowercase letters,
 * embedded spaces and hyphens, and missing '=' padding.
 *
 * Returns null for malformed input: any character outside the alphabet
 * (after normalization), '=' anywhere but a trailing padding run, or a
 * length that cannot encode whole bytes (length mod 8 of 1, 3 or 6).
 * The empty string decodes to an empty ByteArray (RFC 4648 section 10
 * vector: BASE32("") = "").
 */
object Base32 {

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    // Reverse lookup: ASCII code -> 5-bit value, -1 = not in alphabet.
    private val VALUES = IntArray(128) { -1 }.apply {
        for (i in ALPHABET.indices) this[ALPHABET[i].code] = i
    }

    fun decode(input: String): ByteArray? {
        // Normalize: drop spaces/hyphens, fold to uppercase.
        val cleaned = StringBuilder(input.length)
        for (ch in input) {
            if (ch == ' ' || ch == '-') continue
            cleaned.append(ch.uppercaseChar())
        }
        var s = cleaned.toString()

        // '=' is legal only as a trailing padding run; strip it.
        val padStart = s.indexOf('=')
        if (padStart >= 0) {
            for (i in padStart until s.length) {
                if (s[i] != '=') return null
            }
            s = s.substring(0, padStart)
        }

        // Unpadded lengths that cannot represent whole bytes.
        when (s.length % 8) {
            1, 3, 6 -> return null
        }

        val out = ArrayList<Byte>(s.length * 5 / 8)
        var buffer = 0
        var bitsInBuffer = 0
        for (ch in s) {
            val code = ch.code
            if (code >= 128) return null
            val value = VALUES[code]
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bitsInBuffer += 5
            if (bitsInBuffer >= 8) {
                bitsInBuffer -= 8
                out.add(((buffer shr bitsInBuffer) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }
}

/** HMAC algorithm for a code, per RFC 6238 section 5. */
enum class TotpAlgorithm(val jcaName: String) {
    SHA1("HmacSHA1"),
    SHA256("HmacSHA256"),
    SHA512("HmacSHA512")
}

/**
 * RFC 4226 HOTP and RFC 6238 TOTP code generation.
 *
 * Both code functions return null (never throw) on invalid input:
 * empty secret, digit count outside 6..8, negative counter, negative
 * epoch, or non-positive period.
 */
object Totp {

    /**
     * RFC 4226 HOTP: HMAC over the 8-byte big-endian counter, dynamically
     * truncated (section 5.3), reduced mod 10^[digits], zero-padded.
     */
    fun hotp(
        secret: ByteArray,
        counter: Long,
        digits: Int = 6,
        algorithm: TotpAlgorithm = TotpAlgorithm.SHA1
    ): String? {
        if (secret.isEmpty()) return null
        if (digits !in 6..8) return null
        if (counter < 0) return null

        return try {
            val message = ByteBuffer.allocate(8).putLong(counter).array()
            val mac = Mac.getInstance(algorithm.jcaName)
            mac.init(SecretKeySpec(secret, algorithm.jcaName))
            val hash = mac.doFinal(message)

            // RFC 4226 section 5.3 dynamic truncation.
            val offset = hash[hash.size - 1].toInt() and 0x0F
            val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
                ((hash[offset + 1].toInt() and 0xFF) shl 16) or
                ((hash[offset + 2].toInt() and 0xFF) shl 8) or
                (hash[offset + 3].toInt() and 0xFF)

            var modulus = 1
            repeat(digits) { modulus *= 10 }
            (binary % modulus).toString().padStart(digits, '0')
        } catch (e: Exception) {
            null
        }
    }

    /**
     * RFC 6238 TOTP: the time-step counter is floor(epochSeconds / period)
     * with T0 = 0 (the Unix epoch), per section 4.2.
     */
    fun totp(
        secret: ByteArray,
        epochSeconds: Long,
        periodSeconds: Int = 30,
        digits: Int = 6,
        algorithm: TotpAlgorithm = TotpAlgorithm.SHA1
    ): String? {
        if (periodSeconds <= 0) return null
        if (epochSeconds < 0) return null
        val counter = epochSeconds / periodSeconds
        return hotp(secret, counter, digits, algorithm)
    }

    /**
     * Seconds left in the current window, for the countdown display.
     * Returns a value in 1..periodSeconds (a timestamp exactly on a
     * boundary starts a fresh window, so it reports the full period).
     * Total like everything here: non-positive period or negative epoch
     * returns 0 rather than throwing.
     */
    fun secondsRemaining(epochSeconds: Long, periodSeconds: Int = 30): Int {
        if (periodSeconds <= 0 || epochSeconds < 0) return 0
        val elapsed = (epochSeconds % periodSeconds).toInt()
        return periodSeconds - elapsed
    }
}
