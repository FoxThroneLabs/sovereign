package com.sovereign.app

// ============================================================================
// OtpAuthParser — reads otpauth:// URIs (the contents of 2FA QR codes, per
// the Key URI Format used by Google Authenticator and every compatible
// service) into the fields the Vault stores for a 2FA code.
//
// Authored by Anon for Sovereign (founder-approved 2026-10-27: QR scanning
// is the simple enrollment path; manual setup-key entry stays for advanced
// users). Pure JVM — no Android imports — so it is proven on a plain JVM
// against hand-checked cases (see OtpAuthParserTest) and drops into the
// app unchanged.
//
// Contract: parse() is TOTAL — it never throws. Anything that is not a
// well-formed otpauth URI returns null, so a scanned code that is not a
// 2FA code fails closed and nothing is stored.
// ============================================================================

/** A parsed otpauth URI, shaped exactly like [VaultTotp]'s stored fields. */
data class OtpAuthEntry(
    val issuer: String,
    val accountName: String,
    val secret: String,
    val type: String,       // "TOTP" or "HOTP"
    val algorithm: String,  // "SHA1", "SHA256" or "SHA512"
    val digits: Int,        // 6..8
    val period: Int,        // seconds, TOTP only
    val counter: Long       // HOTP only
)

object OtpAuthParser {

    private fun percentDecode(s: String): String {
        if (!s.contains('%')) return s
        val bytes = ArrayList<Byte>(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 3 <= s.length) {
                val hex = s.substring(i + 1, i + 3)
                val v = hex.toIntOrNull(16)
                if (v != null) {
                    bytes.add(v.toByte())
                    i += 3
                    continue
                }
            }
            for (b in c.toString().toByteArray(Charsets.UTF_8)) bytes.add(b)
            i++
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    fun parse(raw: String): OtpAuthEntry? {
        return try {
            parseOrNull(raw.trim())
        } catch (e: Exception) {
            null
        }
    }

    private fun parseOrNull(input: String): OtpAuthEntry? {
        if (!input.startsWith("otpauth://", ignoreCase = true)) return null
        var rest = input.substring("otpauth://".length)

        // Type segment up to the first '/'.
        val slash = rest.indexOf('/')
        if (slash <= 0) return null
        val type = when (rest.substring(0, slash).uppercase()) {
            "TOTP" -> "TOTP"
            "HOTP" -> "HOTP"
            else -> return null
        }
        rest = rest.substring(slash + 1)

        // Label up to '?', then the query string.
        val q = rest.indexOf('?')
        val labelRaw = if (q >= 0) rest.substring(0, q) else rest
        val queryRaw = if (q >= 0) rest.substring(q + 1) else ""
        if (labelRaw.isBlank()) return null
        val label = percentDecode(labelRaw)

        val params = HashMap<String, String>()
        if (queryRaw.isNotBlank()) {
            for (pair in queryRaw.split('&')) {
                if (pair.isBlank()) continue
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val key = percentDecode(pair.substring(0, eq)).lowercase()
                val value = percentDecode(pair.substring(eq + 1))
                params[key] = value
            }
        }

        // Secret is required and must be valid Base32 that decodes non-empty.
        val secret = params["secret"]?.takeIf { it.isNotBlank() } ?: return null
        val decoded = Base32.decode(secret) ?: return null
        if (decoded.isEmpty()) return null

        // Label: "Issuer:account" or just "account". The issuer parameter,
        // when present, is authoritative for the issuer.
        var labelIssuer = ""
        var account = label
        val colon = label.indexOf(':')
        if (colon >= 0) {
            labelIssuer = label.substring(0, colon).trim()
            account = label.substring(colon + 1).trim()
        }
        if (account.isBlank()) return null
        val issuer = params["issuer"]?.takeIf { it.isNotBlank() } ?: labelIssuer

        val algorithm = when ((params["algorithm"] ?: "SHA1").uppercase()) {
            "SHA1" -> "SHA1"
            "SHA256" -> "SHA256"
            "SHA512" -> "SHA512"
            else -> return null
        }

        val digitsRaw = params["digits"]
        val digits = if (digitsRaw == null) 6 else digitsRaw.toIntOrNull() ?: return null
        if (digits !in 6..8) return null

        val periodRaw = params["period"]
        val period = if (periodRaw == null) 30 else periodRaw.toIntOrNull() ?: return null
        if (type == "TOTP" && period <= 0) return null

        // The Key URI Format marks counter REQUIRED for HOTP: without it the
        // first code would be a guess, so fail closed.
        val counterRaw = params["counter"]
        val counter: Long = if (type == "HOTP") {
            counterRaw?.toLongOrNull() ?: return null
        } else {
            counterRaw?.toLongOrNull() ?: 0L
        }
        if (counter < 0L) return null

        return OtpAuthEntry(
            issuer = issuer,
            accountName = account,
            secret = secret,
            type = type,
            algorithm = algorithm,
            digits = digits,
            period = period,
            counter = counter
        )
    }
}
