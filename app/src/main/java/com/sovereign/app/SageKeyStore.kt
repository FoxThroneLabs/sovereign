package com.sovereign.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypted storage for Sage's third-party API keys.
 *
 * Keys are encrypted with AES-256/GCM under a key held in the Android
 * Keystore (same cipher family SovereignVault uses for its vault data) and
 * the ciphertext lives in its own preferences file. The Keystore key needs
 * no user authentication: Sage must be able to read its keys unattended,
 * unlike the Vault, which stays locked behind the user's password.
 *
 * Legacy plaintext copies in "sovereign_prefs" are migrated into the
 * encrypted store on first access and then deleted.
 */
object SageKeyStore {
    const val CLAUDE_KEY = "claude_api_key"
    const val GEMINI_KEY = "gemini_api_key"
    const val GROQ_KEY = "groq_api_key"

    private const val KEY_ALIAS = "sovereign_sage_keys"
    private const val SECURE_PREFS = "sage_keys_secure"
    private const val LEGACY_PREFS = "sovereign_prefs"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_BYTES = 12

    private val keyNames = listOf(CLAUDE_KEY, GEMINI_KEY, GROQ_KEY)

    private fun securePrefs(context: Context) =
        context.getSharedPreferences(SECURE_PREFS, Context.MODE_PRIVATE)

    private fun keystoreKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keystoreKey())
        val packed = cipher.iv + cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    private fun decrypt(packedB64: String): String? {
        return try {
            val packed = Base64.decode(packedB64, Base64.NO_WRAP)
            if (packed.size <= IV_BYTES) return null
            val iv = packed.copyOfRange(0, IV_BYTES)
            val ciphertext = packed.copyOfRange(IV_BYTES, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * One-time move of any legacy plaintext keys out of "sovereign_prefs"
     * into the encrypted store. The plaintext entry is removed only after
     * its encrypted copy is safely stored; if encryption fails, the
     * plaintext is left in place so the user's key is never lost.
     */
    @Synchronized
    fun migrateIfNeeded(context: Context) {
        val secure = securePrefs(context)
        val legacy = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        var legacyEdit = legacy.edit()
        var legacyChanged = false
        for (name in keyNames) {
            if (!legacy.contains(name)) continue
            val plain = legacy.getString(name, "") ?: ""
            if (plain.isNotBlank() && !secure.contains(name)) {
                try {
                    secure.edit().putString(name, encrypt(plain)).commit()
                } catch (e: Exception) {
                    continue
                }
            }
            legacyEdit = legacyEdit.remove(name)
            legacyChanged = true
        }
        if (legacyChanged) legacyEdit.apply()
    }

    /** Returns the decrypted key, or "" when unset or unreadable. Never throws. */
    @Synchronized
    fun get(context: Context, name: String): String {
        migrateIfNeeded(context)
        val packed = securePrefs(context).getString(name, null) ?: return ""
        val plain = decrypt(packed)
        if (plain == null) {
            // Corrupt entry or an invalidated Keystore key: drop it rather
            // than fail on every read; the user can re-enter the key.
            securePrefs(context).edit().remove(name).apply()
            return ""
        }
        return plain
    }

    /** Encrypts and stores a key. A blank value clears the stored key. Never throws. */
    @Synchronized
    fun put(context: Context, name: String, value: String) {
        migrateIfNeeded(context)
        val secure = securePrefs(context)
        try {
            if (value.isBlank()) {
                secure.edit().remove(name).apply()
            } else {
                secure.edit().putString(name, encrypt(value)).apply()
            }
        } catch (e: Exception) {
            // Storage must never crash Settings; the field keeps its
            // in-memory value for this session regardless.
        }
    }
}
