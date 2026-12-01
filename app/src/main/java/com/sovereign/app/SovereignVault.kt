package com.sovereign.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import com.lambdapioneer.argon2kt.Argon2Kt
import com.lambdapioneer.argon2kt.Argon2Mode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class VaultEntry(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val notes: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

data class VaultPasskey(
    val id: String = UUID.randomUUID().toString(),
    val rpId: String,
    val rpName: String = "",
    val userDisplayName: String = "",
    val userHandle: String = "",       // Base64 (raw user.id bytes)
    val credentialId: String = "",     // Base64 (raw credential id)
    val publicKeyCose: String = "",    // Base64 (COSE public key)
    val privateKeyPkcs8: String = "",  // Base64 (PKCS8) — encrypted at rest by the vault payload; never displayed
    val signCount: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long = 0L
)

data class VaultTotp(
    val id: String = UUID.randomUUID().toString(),
    val issuer: String = "",
    val accountName: String,
    val secret: String,              // Base32 — encrypted at rest by the vault payload; never displayed in full
    val type: String = "TOTP",       // TOTP | HOTP
    val algorithm: String = "SHA1",  // SHA1 | SHA256 | SHA512
    val digits: Int = 6,
    val period: Int = 30,            // TOTP only
    val counter: Long = 0,           // HOTP only
    val createdAt: Long = System.currentTimeMillis()
)

data class VaultMetadata(
    var salt: String,
    var passwordWrapper: String? = null,
    var biometricWrapper: String? = null,
    var recoveryWrapper: String? = null,
    var lastPasswordUnlockAt: Long = 0L
) {
    fun toJson(): String {
        val obj = JSONObject()
        obj.put("salt", salt)
        passwordWrapper?.let { obj.put("passwordWrapper", it) }
        biometricWrapper?.let { obj.put("biometricWrapper", it) }
        recoveryWrapper?.let { obj.put("recoveryWrapper", it) }
        obj.put("lastPasswordUnlockAt", lastPasswordUnlockAt)
        return obj.toString()
    }

    companion object {
        fun fromJson(jsonStr: String): VaultMetadata {
            val obj = JSONObject(jsonStr)
            fun optNullableString(key: String): String? {
                if (!obj.has(key) || obj.isNull(key)) return null
                val value = obj.optString(key, "")
                return if (value.isEmpty() || value == "null") null else value
            }
            return VaultMetadata(
                salt = obj.optString("salt", ""),
                passwordWrapper = optNullableString("passwordWrapper"),
                biometricWrapper = optNullableString("biometricWrapper"),
                recoveryWrapper = optNullableString("recoveryWrapper"),
                lastPasswordUnlockAt = obj.optLong("lastPasswordUnlockAt", 0L)
            )
        }
    }
}

enum class UnlockResult {
    SUCCESS,
    INVALID_CREDENTIALS,
    REQUIRES_PASSWORD
}

object SovereignVault {
    private const val VAULT_FILE_NAME = "sovereign_vault.bin"
    private const val AUTO_BACKUP_FILE_NAME = "vault-auto-backup.svault"
    private const val PRE_MIGRATION_FILE_NAME = "vault-pre-migration.svault"
    private const val VERSION_V1: Byte = 0x01
    private const val VERSION_V2: Byte = 0x02

    private val secureRandom = SecureRandom()
    private val argon2 = Argon2Kt()

    private var inMemoryKey: ByteArray? = null
    private var currentMetadata: VaultMetadata? = null
    private val inMemoryEntries = mutableListOf<VaultEntry>()
    private val inMemoryPasskeys = mutableListOf<VaultPasskey>()
    private val inMemoryTotps = mutableListOf<VaultTotp>()
    private var unlocked: Boolean = false

    fun vaultExists(context: Context): Boolean {
        return File(context.filesDir, VAULT_FILE_NAME).exists()
    }
    
    fun hasRecoveryPhrase(context: Context): Boolean {
        val file = File(context.filesDir, VAULT_FILE_NAME)
        if (!file.exists()) return false
        val bytes = file.readBytes()
        if (bytes.isEmpty() || bytes[0] != VERSION_V2) return false
        return try {
            val (metadata, _, _) = parseV2(bytes)
            metadata.recoveryWrapper != null
        } catch (e: Exception) {
            false
        }
    }
    
    fun hasBiometricsEnabled(context: Context): Boolean {
        val file = File(context.filesDir, VAULT_FILE_NAME)
        if (!file.exists()) return false
        val bytes = file.readBytes()
        if (bytes.isEmpty() || bytes[0] != VERSION_V2) return false
        return try {
            val (metadata, _, _) = parseV2(bytes)
            metadata.biometricWrapper != null
        } catch (e: Exception) {
            false
        }
    }

    fun isUnlocked(): Boolean = unlocked

    fun entries(): List<VaultEntry> {
        synchronized(this) {
            return inMemoryEntries.toList()
        }
    }

    private fun deriveKey(password: String, salt: ByteArray): ByteArray {
        val result = argon2.hash(
            mode = Argon2Mode.ARGON2_ID,
            password = password.toByteArray(Charsets.UTF_8),
            salt = salt,
            tCostInIterations = 3,
            mCostInKibibyte = 65536,
            parallelism = 1,
            hashLengthInBytes = 32
        )
        val hashBytes = ByteArray(result.rawHash.remaining())
        result.rawHash.get(hashBytes)
        return hashBytes
    }

    private fun encrypt(plaintext: ByteArray, key: ByteArray): Pair<ByteArray, ByteArray> {
        val iv = ByteArray(12)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val secretKey = SecretKeySpec(key, "AES")
        val gcmSpec = GCMParameterSpec(128, iv)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, gcmSpec)
        val ciphertext = cipher.doFinal(plaintext)
        return Pair(iv, ciphertext)
    }

    private fun decrypt(ciphertext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val secretKey = SecretKeySpec(key, "AES")
        val gcmSpec = GCMParameterSpec(128, iv)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, gcmSpec)
        return cipher.doFinal(ciphertext)
    }

    private fun wrapKey(mk: ByteArray, kek: ByteArray): String {
        val (iv, ct) = encrypt(mk, kek)
        val combined = ByteBuffer.allocate(iv.size + ct.size).put(iv).put(ct).array()
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun unwrapKey(wrapper: String, kek: ByteArray): ByteArray {
        val combined = Base64.decode(wrapper, Base64.NO_WRAP)
        val iv = combined.copyOfRange(0, 12)
        val ct = combined.copyOfRange(12, combined.size)
        return decrypt(ct, kek, iv)
    }

    private fun saveVaultV2(context: Context) {
        if (!unlocked || inMemoryKey == null || currentMetadata == null) return
        val mk = inMemoryKey!!
        val jsonStr = payloadToJson()
        val (dataIv, dataCiphertext) = encrypt(jsonStr.toByteArray(Charsets.UTF_8), mk)

        val metadataBytes = currentMetadata!!.toJson().toByteArray(Charsets.UTF_8)
        val buffer = ByteBuffer.allocate(1 + 4 + metadataBytes.size + 12 + dataCiphertext.size)
        buffer.put(VERSION_V2)
        buffer.putInt(metadataBytes.size)
        buffer.put(metadataBytes)
        buffer.put(dataIv)
        buffer.put(dataCiphertext)

        val bytes = buffer.array()
        File(context.filesDir, VAULT_FILE_NAME).writeBytes(bytes)
        File(context.filesDir, AUTO_BACKUP_FILE_NAME).writeBytes(bytes)
    }

    private fun updateMetadataOnly(context: Context, metadata: VaultMetadata, iv: ByteArray, ciphertext: ByteArray) {
        val metadataBytes = metadata.toJson().toByteArray(Charsets.UTF_8)
        val buffer = ByteBuffer.allocate(1 + 4 + metadataBytes.size + 12 + ciphertext.size)
        buffer.put(VERSION_V2)
        buffer.putInt(metadataBytes.size)
        buffer.put(metadataBytes)
        buffer.put(iv)
        buffer.put(ciphertext)
        val bytes = buffer.array()
        File(context.filesDir, VAULT_FILE_NAME).writeBytes(bytes)
        File(context.filesDir, AUTO_BACKUP_FILE_NAME).writeBytes(bytes)
    }

    private fun parseV2(bytes: ByteArray): Triple<VaultMetadata, ByteArray, ByteArray> {
        val buffer = ByteBuffer.wrap(bytes)
        val version = buffer.get()
        if (version != VERSION_V2) throw IllegalArgumentException("Not V2 format")
        val metaLen = buffer.getInt()
        if (metaLen < 0 || metaLen > buffer.remaining() - 12) {
            throw IllegalArgumentException("Corrupt V2 metadata length")
        }
        val metaBytes = ByteArray(metaLen)
        buffer.get(metaBytes)
        val metaJson = String(metaBytes, Charsets.UTF_8)
        val metadata = VaultMetadata.fromJson(metaJson)
        val iv = ByteArray(12)
        buffer.get(iv)
        val ctLen = buffer.remaining()
        val ct = ByteArray(ctLen)
        buffer.get(ct)
        return Triple(metadata, iv, ct)
    }

    fun createVault(context: Context, password: String) {
        synchronized(this) {
            lock()
            val mk = ByteArray(32)
            secureRandom.nextBytes(mk)
            
            val salt = ByteArray(16)
            secureRandom.nextBytes(salt)
            val kek = deriveKey(password, salt)
            
            currentMetadata = VaultMetadata(
                salt = Base64.encodeToString(salt, Base64.NO_WRAP),
                passwordWrapper = wrapKey(mk, kek),
                lastPasswordUnlockAt = System.currentTimeMillis()
            )
            inMemoryKey = mk
            inMemoryEntries.clear()
            unlocked = true
            saveVaultV2(context)
        }
    }

    fun unlockWithPassword(context: Context, password: String): UnlockResult {
        synchronized(this) {
            val file = File(context.filesDir, VAULT_FILE_NAME)
            if (!file.exists()) return UnlockResult.INVALID_CREDENTIALS

            val bytes = file.readBytes()
            if (bytes.isEmpty()) return UnlockResult.INVALID_CREDENTIALS
            if (bytes[0] == VERSION_V1) {
                val salt = bytes.copyOfRange(1, 17)
                val iv = bytes.copyOfRange(17, 29)
                val ciphertext = bytes.copyOfRange(29, bytes.size)

                val derivedKey = deriveKey(password, salt)
                try {
                    val decrypted = decrypt(ciphertext, derivedKey, iv)
                    val (entriesList, passkeyList, totpList) = parsePayload(String(decrypted, Charsets.UTF_8))

                    // Migration
                    File(context.filesDir, PRE_MIGRATION_FILE_NAME).writeBytes(bytes)

                    val mk = ByteArray(32)
                    secureRandom.nextBytes(mk)

                    val newSalt = ByteArray(16)
                    secureRandom.nextBytes(newSalt)
                    val newKek = deriveKey(password, newSalt)

                    val metadata = VaultMetadata(
                        salt = Base64.encodeToString(newSalt, Base64.NO_WRAP),
                        passwordWrapper = wrapKey(mk, newKek),
                        lastPasswordUnlockAt = System.currentTimeMillis()
                    )

                    lock()
                    inMemoryKey = mk
                    inMemoryEntries.addAll(entriesList)
                    inMemoryPasskeys.addAll(passkeyList)
                    inMemoryTotps.addAll(totpList)
                    currentMetadata = metadata
                    unlocked = true
                    saveVaultV2(context)
                    return UnlockResult.SUCCESS
                } catch (e: Exception) {
                    derivedKey.fill(0)
                    return UnlockResult.INVALID_CREDENTIALS
                }
            } else if (bytes[0] == VERSION_V2) {
                try {
                    val (metadata, iv, ciphertext) = parseV2(bytes)
                    val pwdWrapper = metadata.passwordWrapper ?: return UnlockResult.INVALID_CREDENTIALS
                    val kek = deriveKey(password, Base64.decode(metadata.salt, Base64.NO_WRAP))
                    val mk = unwrapKey(pwdWrapper, kek)
                    val decrypted = decrypt(ciphertext, mk, iv)
                    val (entriesList, passkeyList, totpList) = parsePayload(String(decrypted, Charsets.UTF_8))

                    metadata.lastPasswordUnlockAt = System.currentTimeMillis()

                    lock()
                    inMemoryKey = mk
                    inMemoryEntries.addAll(entriesList)
                    inMemoryPasskeys.addAll(passkeyList)
                    inMemoryTotps.addAll(totpList)
                    currentMetadata = metadata
                    unlocked = true
                    updateMetadataOnly(context, metadata, iv, ciphertext)
                    return UnlockResult.SUCCESS
                } catch (e: Exception) {
                    return UnlockResult.INVALID_CREDENTIALS
                }
            }
            return UnlockResult.INVALID_CREDENTIALS
        }
    }

    fun getBiometricCipherForEncryption(): Cipher {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

        fun createBiometricKey() {
            val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            val builder = KeyGenParameterSpec.Builder(
                "sovereign_biometric_key",
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUserAuthenticationRequired(true)

            if (android.os.Build.VERSION.SDK_INT >= 30) {
                builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            }
            kg.init(builder.build())
            kg.generateKey()
        }

        if (!ks.containsAlias("sovereign_biometric_key")) {
            createBiometricKey()
        }

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        try {
            val key = ks.getKey("sovereign_biometric_key", null) as javax.crypto.SecretKey
            cipher.init(Cipher.ENCRYPT_MODE, key)
        } catch (e: KeyPermanentlyInvalidatedException) {
            ks.deleteEntry("sovereign_biometric_key")
            createBiometricKey()
            val key = ks.getKey("sovereign_biometric_key", null) as javax.crypto.SecretKey
            cipher.init(Cipher.ENCRYPT_MODE, key)
        }
        return cipher
    }

    fun getBiometricCipherForDecryption(context: Context): Cipher? {
        val file = File(context.filesDir, VAULT_FILE_NAME)
        if (!file.exists()) return null
        val bytes = file.readBytes()
        if (bytes[0] != VERSION_V2) return null
        val (metadata, _, _) = parseV2(bytes)
        val wrapper = metadata.biometricWrapper ?: return null
        val combined = Base64.decode(wrapper, Base64.NO_WRAP)
        val iv = combined.copyOfRange(0, 12)

        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = ks.getKey("sovereign_biometric_key", null) as? javax.crypto.SecretKey ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        try {
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        } catch (e: KeyPermanentlyInvalidatedException) {
            return null
        }
        return cipher
    }

    fun enrollBiometric(context: Context, cipher: Cipher) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) throw IllegalStateException("Vault is locked")
            val mk = inMemoryKey!!
            val iv = cipher.iv
            val ct = cipher.doFinal(mk)
            val combined = ByteBuffer.allocate(iv.size + ct.size).put(iv).put(ct).array()

            currentMetadata?.biometricWrapper = Base64.encodeToString(combined, Base64.NO_WRAP)
            saveVaultV2(context)
        }
    }
    
    fun disableBiometric(context: Context) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            try {
                val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                ks.deleteEntry("sovereign_biometric_key")
            } catch (e: Exception) {}
            currentMetadata?.biometricWrapper = null
            saveVaultV2(context)
        }
    }

    fun unlockWithBiometric(context: Context, cipher: Cipher): UnlockResult {
        synchronized(this) {
            val file = File(context.filesDir, VAULT_FILE_NAME)
            if (!file.exists()) return UnlockResult.INVALID_CREDENTIALS
            val bytes = file.readBytes()
            if (bytes[0] != VERSION_V2) return UnlockResult.INVALID_CREDENTIALS

            val (metadata, iv, ciphertext) = parseV2(bytes)
            if (metadata.biometricWrapper == null) return UnlockResult.INVALID_CREDENTIALS

            if (System.currentTimeMillis() - metadata.lastPasswordUnlockAt > 30L * 24 * 60 * 60 * 1000) {
                return UnlockResult.REQUIRES_PASSWORD
            }

            try {
                val combined = Base64.decode(metadata.biometricWrapper!!, Base64.NO_WRAP)
                val ct = combined.copyOfRange(12, combined.size)
                val mk = cipher.doFinal(ct)

                val decrypted = decrypt(ciphertext, mk, iv)
                val (entriesList, passkeyList, totpList) = parsePayload(String(decrypted, Charsets.UTF_8))

                lock()
                inMemoryKey = mk
                inMemoryEntries.addAll(entriesList)
                inMemoryPasskeys.addAll(passkeyList)
                inMemoryTotps.addAll(totpList)
                currentMetadata = metadata
                unlocked = true
                return UnlockResult.SUCCESS
            } catch (e: KeyPermanentlyInvalidatedException) {
                metadata.biometricWrapper = null
                updateMetadataOnly(context, metadata, iv, ciphertext)
                return UnlockResult.INVALID_CREDENTIALS
            } catch (e: Exception) {
                return UnlockResult.INVALID_CREDENTIALS
            }
        }
    }

    private fun loadWordList(context: Context): List<String> {
        val words = mutableListOf<String>()
        context.assets.open("bip39_english.txt").use { inputStream ->
            InputStreamReader(inputStream, Charsets.UTF_8).useLines { lines ->
                lines.forEach { words.add(it.trim()) }
            }
        }
        return words
    }

    fun generateRecoveryPhrase(context: Context): List<String> {
        val entropy = ByteArray(32)
        secureRandom.nextBytes(entropy)
        val digest = MessageDigest.getInstance("SHA-256").digest(entropy)

        val bitArray = BooleanArray(264)
        for (i in 0 until 32) {
            val b = entropy[i].toInt()
            for (j in 0..7) {
                bitArray[i * 8 + j] = (b and (1 shl (7 - j))) != 0
            }
        }
        val b = digest[0].toInt()
        for (j in 0..7) {
            bitArray[256 + j] = (b and (1 shl (7 - j))) != 0
        }

        val words = loadWordList(context)
        val phrase = mutableListOf<String>()
        for (i in 0 until 24) {
            var index = 0
            for (j in 0..10) {
                if (bitArray[i * 11 + j]) {
                    index = index or (1 shl (10 - j))
                }
            }
            phrase.add(words[index])
        }
        return phrase
    }

    fun validateRecoveryPhrase(context: Context, phrase: List<String>): Boolean {
        if (phrase.size != 24) return false
        val words = loadWordList(context)
        val bitArray = BooleanArray(264)
        for (i in 0 until 24) {
            val index = words.indexOf(phrase[i])
            if (index == -1) return false
            for (j in 0..10) {
                bitArray[i * 11 + j] = (index and (1 shl (10 - j))) != 0
            }
        }

        val entropy = ByteArray(32)
        for (i in 0 until 32) {
            var b = 0
            for (j in 0..7) {
                if (bitArray[i * 8 + j]) {
                    b = b or (1 shl (7 - j))
                }
            }
            entropy[i] = b.toByte()
        }

        val digest = MessageDigest.getInstance("SHA-256").digest(entropy)
        var checksumMatch = true
        val b = digest[0].toInt()
        for (j in 0..7) {
            val expected = (b and (1 shl (7 - j))) != 0
            if (bitArray[256 + j] != expected) {
                checksumMatch = false
            }
        }
        return checksumMatch
    }

    private fun deriveRecoveryKey(phrase: List<String>): ByteArray {
        val mnemonic = phrase.joinToString(" ").toCharArray()
        val salt = "mnemonic".toByteArray(Charsets.UTF_8)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512")
        val spec = PBEKeySpec(mnemonic, salt, 2048, 256)
        return factory.generateSecret(spec).encoded
    }

    fun enrollRecovery(context: Context, phrase: List<String>) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) throw IllegalStateException("Vault is locked")
            val rk = deriveRecoveryKey(phrase)
            currentMetadata?.recoveryWrapper = wrapKey(inMemoryKey!!, rk)
            saveVaultV2(context)
        }
    }

    fun resetPasswordWithRecovery(context: Context, phrase: List<String>, newPassword: String): Boolean {
        synchronized(this) {
            val file = File(context.filesDir, VAULT_FILE_NAME)
            if (!file.exists()) return false
            val bytes = file.readBytes()
            if (bytes[0] != VERSION_V2) return false

            val (metadata, iv, ciphertext) = parseV2(bytes)
            if (metadata.recoveryWrapper == null) return false

            if (!validateRecoveryPhrase(context, phrase)) return false

            val rk = deriveRecoveryKey(phrase)
            try {
                val mk = unwrapKey(metadata.recoveryWrapper!!, rk)
                val decrypted = decrypt(ciphertext, mk, iv)
                val (entriesList, passkeyList, totpList) = parsePayload(String(decrypted, Charsets.UTF_8))

                val newSalt = ByteArray(16)
                secureRandom.nextBytes(newSalt)
                val newKek = deriveKey(newPassword, newSalt)

                metadata.salt = Base64.encodeToString(newSalt, Base64.NO_WRAP)
                metadata.passwordWrapper = wrapKey(mk, newKek)
                metadata.lastPasswordUnlockAt = System.currentTimeMillis()
                metadata.biometricWrapper = null

                try {
                    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                    ks.deleteEntry("sovereign_biometric_key")
                } catch (e: Exception) {}

                lock()
                inMemoryKey = mk
                inMemoryEntries.addAll(entriesList)
                inMemoryPasskeys.addAll(passkeyList)
                inMemoryTotps.addAll(totpList)
                currentMetadata = metadata
                unlocked = true
                saveVaultV2(context)
                return true
            } catch (e: Exception) {
                return false
            }
        }
    }

    fun exportBackup(context: Context, passphrase: String): ByteArray {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) throw IllegalStateException("Vault is locked")
            // v59: the backup also carries Sage's API keys, inside the same
            // passphrase-encrypted envelope as the vault payload itself.
            val wrapper = JSONObject()
            wrapper.put("vaultPayload", payloadToJson())
            val keysObj = JSONObject()
            for (name in listOf(SageKeyStore.CLAUDE_KEY, SageKeyStore.GEMINI_KEY, SageKeyStore.GROQ_KEY)) {
                val v = SageKeyStore.get(context, name)
                if (v.isNotBlank()) keysObj.put(name, v)
            }
            wrapper.put("sageKeys", keysObj)
            val jsonStr = wrapper.toString()
            val salt = ByteArray(16)
            secureRandom.nextBytes(salt)
            val kek = deriveKey(passphrase, salt)
            val (iv, ct) = encrypt(jsonStr.toByteArray(Charsets.UTF_8), kek)

            val buffer = ByteBuffer.allocate(4 + 1 + 16 + 12 + ct.size)
            buffer.put("SVLT".toByteArray(Charsets.UTF_8))
            buffer.put(1.toByte())
            buffer.put(salt)
            buffer.put(iv)
            buffer.put(ct)
            return buffer.array()
        }
    }

    fun restoreBackup(context: Context, backupData: ByteArray, passphrase: String): Boolean {
        synchronized(this) {
            if (backupData.size < 4 + 1 + 16 + 12) return false
            val header = backupData.copyOfRange(0, 4)
            if (!header.contentEquals("SVLT".toByteArray(Charsets.UTF_8))) return false
            val version = backupData[4]
            if (version != 1.toByte()) return false

            val salt = backupData.copyOfRange(5, 21)
            val iv = backupData.copyOfRange(21, 33)
            val ct = backupData.copyOfRange(33, backupData.size)

            val kek = deriveKey(passphrase, salt)
            try {
                val decrypted = decrypt(ct, kek, iv)
                // v59 backups wrap the vault payload together with the Sage
                // keys; older backups are the bare payload. Read both.
                val plainText = String(decrypted, Charsets.UTF_8)
                var payloadText = plainText
                var sageKeys: JSONObject? = null
                try {
                    val w = JSONObject(plainText)
                    if (w.has("vaultPayload")) {
                        payloadText = w.getString("vaultPayload")
                        sageKeys = w.optJSONObject("sageKeys")
                    }
                } catch (e: Exception) { /* legacy bare payload */ }
                val (entriesList, passkeyList, totpList) = parsePayload(payloadText)

                val mk = ByteArray(32)
                secureRandom.nextBytes(mk)

                val newVaultSalt = ByteArray(16)
                secureRandom.nextBytes(newVaultSalt)
                val newKek = deriveKey(passphrase, newVaultSalt)

                val metadata = VaultMetadata(
                    salt = Base64.encodeToString(newVaultSalt, Base64.NO_WRAP),
                    passwordWrapper = wrapKey(mk, newKek),
                    lastPasswordUnlockAt = System.currentTimeMillis()
                )

                lock()
                inMemoryKey = mk
                inMemoryEntries.addAll(entriesList)
                inMemoryPasskeys.addAll(passkeyList)
                inMemoryTotps.addAll(totpList)
                currentMetadata = metadata
                unlocked = true
                saveVaultV2(context)
                if (sageKeys != null) {
                    val keyNames = sageKeys.keys()
                    while (keyNames.hasNext()) {
                        val n = keyNames.next()
                        val v = sageKeys.optString(n)
                        if (v.isNotBlank()) SageKeyStore.put(context, n, v)
                    }
                }
                return true
            } catch (e: Exception) {
                return false
            }
        }
    }

    fun lock() {
        synchronized(this) {
            inMemoryKey?.fill(0)
            inMemoryKey = null
            currentMetadata = null
            inMemoryEntries.clear()
            inMemoryPasskeys.clear()
            inMemoryTotps.clear()
            unlocked = false
        }
    }

    fun deleteVault(context: Context) {
        synchronized(this) {
            lock()
            val file = File(context.filesDir, VAULT_FILE_NAME)
            if (file.exists()) file.delete()
            val autoBackup = File(context.filesDir, AUTO_BACKUP_FILE_NAME)
            if (autoBackup.exists()) autoBackup.delete()
        }
    }

    fun addEntry(context: Context, entry: VaultEntry) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemoryEntries.add(entry)
            saveVaultV2(context)
        }
    }

    fun updateEntry(context: Context, entry: VaultEntry) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            val index = inMemoryEntries.indexOfFirst { it.id == entry.id }
            if (index != -1) {
                inMemoryEntries[index] = entry
            } else {
                inMemoryEntries.add(entry)
            }
            saveVaultV2(context)
        }
    }

    fun deleteEntry(context: Context, id: String) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemoryEntries.removeAll { it.id == id }
            saveVaultV2(context)
        }
    }

    fun passkeys(): List<VaultPasskey> {
        synchronized(this) {
            return inMemoryPasskeys.toList()
        }
    }

    fun addPasskey(context: Context, passkey: VaultPasskey) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemoryPasskeys.removeAll { it.credentialId == passkey.credentialId }
            inMemoryPasskeys.add(passkey)
            saveVaultV2(context)
        }
    }

    fun deletePasskey(context: Context, id: String) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemoryPasskeys.removeAll { it.id == id }
            saveVaultV2(context)
        }
    }

    fun totps(): List<VaultTotp> {
        synchronized(this) {
            return inMemoryTotps.toList()
        }
    }

    fun addTotp(context: Context, totp: VaultTotp) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemoryTotps.add(totp)
            saveVaultV2(context)
        }
    }

    fun updateTotp(context: Context, totp: VaultTotp) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            val index = inMemoryTotps.indexOfFirst { it.id == totp.id }
            if (index != -1) {
                inMemoryTotps[index] = totp
            } else {
                inMemoryTotps.add(totp)
            }
            saveVaultV2(context)
        }
    }

    fun deleteTotp(context: Context, id: String) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemoryTotps.removeAll { it.id == id }
            saveVaultV2(context)
        }
    }

    fun passkeysForRp(rpId: String): List<VaultPasskey> {
        synchronized(this) {
            return inMemoryPasskeys.filter { it.rpId == rpId }
        }
    }

    fun passkeyByCredentialId(credentialId: String): VaultPasskey? {
        synchronized(this) {
            return inMemoryPasskeys.firstOrNull { it.credentialId == credentialId }
        }
    }

    fun recordPasskeyUse(context: Context, id: String) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            val index = inMemoryPasskeys.indexOfFirst { it.id == id }
            if (index != -1) {
                val old = inMemoryPasskeys[index]
                inMemoryPasskeys[index] = old.copy(
                    signCount = old.signCount + 1,
                    lastUsedAt = System.currentTimeMillis()
                )
                saveVaultV2(context)
            }
        }
    }

    private fun payloadToJson(): String {
        val root = JSONObject()
        root.put("entries", JSONArray(entriesToJson(inMemoryEntries)))
        val pkArr = JSONArray()
        for (pk in inMemoryPasskeys) {
            val obj = JSONObject().apply {
                put("id", pk.id)
                put("rpId", pk.rpId)
                put("rpName", pk.rpName)
                put("userDisplayName", pk.userDisplayName)
                put("userHandle", pk.userHandle)
                put("credentialId", pk.credentialId)
                put("publicKeyCose", pk.publicKeyCose)
                put("privateKeyPkcs8", pk.privateKeyPkcs8)
                put("signCount", pk.signCount)
                put("createdAt", pk.createdAt)
                put("lastUsedAt", pk.lastUsedAt)
            }
            pkArr.put(obj)
        }
        root.put("passkeys", pkArr)
        val totpArr = JSONArray()
        for (tp in inMemoryTotps) {
            val obj = JSONObject().apply {
                put("id", tp.id)
                put("issuer", tp.issuer)
                put("accountName", tp.accountName)
                put("secret", tp.secret)
                put("type", tp.type)
                put("algorithm", tp.algorithm)
                put("digits", tp.digits)
                put("period", tp.period)
                put("counter", tp.counter)
                put("createdAt", tp.createdAt)
            }
            totpArr.put(obj)
        }
        root.put("totps", totpArr)
        return root.toString()
    }

    private fun parsePayload(jsonStr: String): Triple<List<VaultEntry>, List<VaultPasskey>, List<VaultTotp>> {
        val trimmed = jsonStr.trim()
        if (trimmed.startsWith("[")) {
            // Legacy payload: bare entries array, no passkeys.
            return Triple(jsonToEntries(trimmed), emptyList(), emptyList())
        }
        val root = JSONObject(trimmed)
        val entriesList = root.optJSONArray("entries")?.let { jsonToEntries(it.toString()) } ?: emptyList()
        val passkeyList = mutableListOf<VaultPasskey>()
        val pkArr = root.optJSONArray("passkeys")
        if (pkArr != null) {
            for (i in 0 until pkArr.length()) {
                val obj = pkArr.getJSONObject(i)
                passkeyList.add(
                    VaultPasskey(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        rpId = obj.optString("rpId", ""),
                        rpName = obj.optString("rpName", ""),
                        userDisplayName = obj.optString("userDisplayName", ""),
                        userHandle = obj.optString("userHandle", ""),
                        credentialId = obj.optString("credentialId", ""),
                        publicKeyCose = obj.optString("publicKeyCose", ""),
                        privateKeyPkcs8 = obj.optString("privateKeyPkcs8", ""),
                        signCount = obj.optLong("signCount", 0L),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                        lastUsedAt = obj.optLong("lastUsedAt", 0L)
                    )
                )
            }
        }
        val totpList = mutableListOf<VaultTotp>()
        val totpArr = root.optJSONArray("totps")
        if (totpArr != null) {
            for (i in 0 until totpArr.length()) {
                val obj = totpArr.getJSONObject(i)
                totpList.add(
                    VaultTotp(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        issuer = obj.optString("issuer", ""),
                        accountName = obj.optString("accountName", ""),
                        secret = obj.optString("secret", ""),
                        type = obj.optString("type", "TOTP"),
                        algorithm = obj.optString("algorithm", "SHA1"),
                        digits = obj.optInt("digits", 6),
                        period = obj.optInt("period", 30),
                        counter = obj.optLong("counter", 0L),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                    )
                )
            }
        }
        return Triple(entriesList, passkeyList, totpList)
    }

    private fun entriesToJson(entries: List<VaultEntry>): String {
        val arr = JSONArray()
        for (entry in entries) {
            val obj = JSONObject().apply {
                put("id", entry.id)
                put("name", entry.name)
                put("url", entry.url)
                put("username", entry.username)
                put("password", entry.password)
                put("notes", entry.notes)
                put("updatedAt", entry.updatedAt)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun jsonToEntries(jsonStr: String): List<VaultEntry> {
        val arr = JSONArray(jsonStr)
        val list = mutableListOf<VaultEntry>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            list.add(
                VaultEntry(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    name = obj.optString("name", ""),
                    url = obj.optString("url", ""),
                    username = obj.optString("username", ""),
                    password = obj.optString("password", ""),
                    notes = obj.optString("notes", ""),
                    updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                )
            )
        }
        return list
    }
}