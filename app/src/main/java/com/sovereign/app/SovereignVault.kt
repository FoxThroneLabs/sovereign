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

data class VaultCard(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val cardholderName: String = "",
    val number: String = "",          // digits only — encrypted at rest by the vault payload
    val expiry: String = "",           // MM/YY
    val cvv: String = "",              // optional; encrypted at rest, shown only in the detail view
    val note: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * A physical security key (YubiKey, etc.) — a RECOVERY RECORD, not a copy of
 * the key. The secrets on a hardware key are non-exportable by design, so this
 * never holds key material. It holds what actually gets you back in if the key
 * is lost: which accounts the key protects, and each service's backup/recovery
 * codes. [recoveryCodes] is a secret, encrypted at rest by the vault payload
 * and reveal-gated in the UI like a password.
 */
data class VaultSecurityKey(
    val id: String = UUID.randomUUID().toString(),
    val label: String,                 // "YubiKey 5C NFC (blue)"
    val serial: String = "",           // optional printed serial
    val accounts: String = "",         // services this key is registered on (one per line)
    val recoveryCodes: String = "",    // per-service backup/recovery codes — encrypted at rest; reveal-gated
    val note: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

data class VaultMetadata(
    var salt: String,
    var passwordWrapper: String? = null,
    var biometricWrapper: String? = null,
    var recoveryWrapper: String? = null,
    var recoveryKind: String? = null,
    var recoveryExtraSet: Boolean = false,
    var lastPasswordUnlockAt: Long = 0L
) {
    fun toJson(): String {
        val obj = JSONObject()
        obj.put("salt", salt)
        passwordWrapper?.let { obj.put("passwordWrapper", it) }
        biometricWrapper?.let { obj.put("biometricWrapper", it) }
        recoveryWrapper?.let { obj.put("recoveryWrapper", it) }
        recoveryKind?.let { obj.put("recoveryKind", it) }
        if (recoveryExtraSet) obj.put("recoveryExtraSet", true)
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
                recoveryKind = optNullableString("recoveryKind"),
                recoveryExtraSet = obj.optBoolean("recoveryExtraSet", false),
                lastPasswordUnlockAt = obj.optLong("lastPasswordUnlockAt", 0L)
            )
        }
    }
}

/** A decrypted backup awaiting the user's confirmation (see SovereignVault.readBackup). */
class VaultBackupContents(
    val entries: List<VaultEntry>,
    val passkeys: List<VaultPasskey>,
    val totps: List<VaultTotp>,
    val cards: List<VaultCard>,
    val securityKeys: List<VaultSecurityKey>,
    val sageKeys: Map<String, String>
)

enum class UnlockResult {
    SUCCESS,
    INVALID_CREDENTIALS,
    REQUIRES_PASSWORD
}

/**
 * Pure recovery-phrase rules — no Android dependencies, so the whole
 * enrollment/recovery contract is unit-testable.
 *
 * Two phrase kinds, recorded in VaultMetadata.recoveryKind at enrollment
 * (never in the phrase itself):
 *  - KIND_BIP39: 24 words from the BIP39 wordlist with a valid checksum —
 *    generated phrases and list-picked phrases.
 *  - KIND_TYPED: any 24 words the user typed, on-list or not (the founder's
 *    explicit call). Off-list words can't go through BIP39 index/checksum
 *    encoding, so the recovery key is derived from the normalized phrase
 *    material itself — the same PBKDF2 derivation BIP39 phrases use, which
 *    never depended on wordlist membership. Enrollment and recovery both go
 *    through [deriveKey] on [material], so typed phrases round-trip.
 */
object RecoveryPhraseRules {
    const val WORD_COUNT = 24
    const val KIND_BIP39 = "bip39"
    const val KIND_TYPED = "typed"

    /** Canonical form of a phrase: trimmed, lowercased, no empty words. */
    fun normalize(words: List<String>): List<String> =
        words.map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    /** The exact string the recovery key is derived from. */
    fun material(words: List<String>): String = normalize(words).joinToString(" ")

    /** Canonical form of the optional 25th word: trimmed, lowercased, whitespace collapsed. */
    fun normalizeExtra(extraWord: String?): String =
        extraWord?.trim()?.lowercase()?.replace(Regex("\\s+"), " ").orEmpty()

    /** True when [extraWord] actually carries a word once normalized. */
    fun hasExtra(extraWord: String?): Boolean = normalizeExtra(extraWord).isNotEmpty()

    /**
     * PBKDF2-HMAC-SHA512 over the phrase material — the BIP39 seed
     * derivation. When a 25th word is set it rides along as the material's
     * final token, so enrollment and recovery derive identically. With no
     * word set, the material is exactly what it has always been and the
     * key is byte-identical to phrases enrolled before the 25th word
     * existed — old enrollments are untouched.
     */
    fun deriveKey(words: List<String>, extraWord: String? = null): ByteArray {
        val extra = normalizeExtra(extraWord)
        val base = material(words)
        val mnemonic = (if (extra.isEmpty()) base else "$base $extra").toCharArray()
        val salt = "mnemonic".toByteArray(Charsets.UTF_8)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512")
        val spec = PBEKeySpec(mnemonic, salt, 2048, 256)
        return factory.generateSecret(spec).encoded
    }

    /** Full list-phrase validation: 24 wordlist words + valid checksum. */
    fun validate(wordList: List<String>, phrase: List<String>): Boolean {
        val words = normalize(phrase)
        if (words.size != WORD_COUNT) return false
        val bitArray = BooleanArray(264)
        for (i in 0 until WORD_COUNT) {
            val index = wordList.indexOf(words[i])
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

    /** Null when [phrase] is an enrollable list phrase; otherwise the problem, in plain words. */
    fun listPhraseProblem(wordList: List<String>, phrase: List<String>): String? {
        val words = normalize(phrase)
        if (words.size != WORD_COUNT) return "Enter all $WORD_COUNT words."
        val bad = words.firstOrNull { it !in wordList }
        if (bad != null) return "\"$bad\" isn't in the recovery word list."
        if (!validate(wordList, words)) {
            return "These words don't form a valid phrase — one of them doesn't fit the phrase's checksum. The last word is the usual suspect."
        }
        return null
    }

    /** Null when a typed phrase is enrollable: exactly 24 non-empty words, any words at all. */
    fun typedPhraseProblem(phrase: List<String>): String? {
        return if (normalize(phrase).size != WORD_COUNT) "Enter all $WORD_COUNT words." else null
    }

    /**
     * The wordlist words that can follow [first23] and still form a valid
     * phrase — the last word carries the checksum, so only a handful fit.
     */
    fun validFinalWords(wordList: List<String>, first23: List<String>): List<String> {
        val head = normalize(first23)
        if (head.size != WORD_COUNT - 1) return emptyList()
        if (head.any { it !in wordList }) return emptyList()
        return wordList.filter { validate(wordList, head + it) }
    }
}

object SovereignVault {
    private const val VAULT_FILE_NAME = VaultFiles.VAULT
    private const val DECOY_FILE_NAME = VaultFiles.DECOY
    private const val VERSION_V1: Byte = VaultFormat.V1
    private const val CHECK_IN_MS = 30L * 24 * 60 * 60 * 1000

    private val secureRandom = SecureRandom()
    private val argon2 = Argon2Kt()

    private var inMemoryKey: ByteArray? = null
    private var currentMetadata: VaultMetadata? = null
    private val inMemoryEntries = mutableListOf<VaultEntry>()
    private val inMemoryPasskeys = mutableListOf<VaultPasskey>()
    private val inMemoryTotps = mutableListOf<VaultTotp>()
    private val inMemoryCards = mutableListOf<VaultCard>()
    private val inMemorySecurityKeys = mutableListOf<VaultSecurityKey>()
    private var unlocked: Boolean = false

    // This store's automatic-backup passphrase, carried inside the
    // encrypted payload itself (payloadToJson / parsePayload), so it
    // exists only while this store is unlocked — which is exactly
    // when its automatic backups run. Null when not set.
    private var inMemoryBackupPassphrase: String? = null

    // Which vault file the current session belongs to. The decoy vault
    // is a fully separate store (own file, own master key); a session
    // opened with the decoy PIN reads and writes only the decoy file,
    // and nothing on the decoy side references the real vault.
    private var activeIsDecoy: Boolean = false

    fun isDecoySession(): Boolean = activeIsDecoy

    private fun activeFile(context: Context): File =
        File(context.filesDir, if (activeIsDecoy) DECOY_FILE_NAME else VAULT_FILE_NAME)

    fun vaultExists(context: Context): Boolean {
        return File(context.filesDir, VAULT_FILE_NAME).exists()
    }
    
    // These two read unverified metadata: fine for choosing what the
    // lock screen offers, never for a security decision.
    fun hasRecoveryPhrase(context: Context): Boolean =
        readStored(context)?.metadata?.recoveryWrapper != null

    /** True when the enrolled recovery phrase also requires its 25th word. */
    fun recoveryExtraRequired(context: Context): Boolean =
        readStored(context)?.metadata?.recoveryExtraSet == true

    fun hasBiometricsEnabled(context: Context): Boolean =
        readStored(context)?.metadata?.biometricWrapper != null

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

    // Key wraps, v1 vaults and exported backups: AES-256-GCM, no AAD.
    private fun encrypt(plaintext: ByteArray, key: ByteArray): Pair<ByteArray, ByteArray> =
        VaultFormat.seal(plaintext, key, null, secureRandom)

    private fun decrypt(ciphertext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        VaultFormat.open(ciphertext, key, iv, null)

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

    /**
     * Seal the unlocked vault and replace the file atomically. Always
     * format v3: the metadata (salt, the key wrappers, the last password
     * unlock time) is authenticated together with the payload.
     */
    private fun saveVault(context: Context) {
        if (!unlocked || inMemoryKey == null || currentMetadata == null) return
        val bytes = VaultFormat.encode(
            currentMetadata!!.toJson().toByteArray(Charsets.UTF_8),
            payloadToJson().toByteArray(Charsets.UTF_8),
            inMemoryKey!!,
            secureRandom
        )
        VaultFiles.atomicWrite(activeFile(context), bytes)
    }

    /**
     * Save after the payload changed, and tell the automatic-backup
     * engine this store changed. Unlock reseals and metadata-only
     * saves keep using plain [saveVault]: they do not change what a
     * backup of this store would hold.
     */
    private fun saveVaultAfterChange(context: Context) {
        saveVault(context)
        val pp = inMemoryBackupPassphrase ?: return
        VaultAutoBackup.onStoreChanged(context.applicationContext, activeIsDecoy, payloadToJson(), pp)
    }

    /** Re-seal after an unlock: records the metadata change and upgrades
     *  a v2 file to v3. Failing is harmless (the old file stays valid and
     *  the next save retries), so it must not fail the unlock. */
    private fun resealAfterUnlock(context: Context) {
        try {
            saveVault(context)
        } catch (e: Exception) {
        }
    }

    private class StoredVault(val container: VaultFormat.Container, val metadata: VaultMetadata)

    /**
     * The saved v2/v3 vault; null when there is none, or it is v1 or
     * unreadable. Its metadata is unverified until
     * VaultFormat.openPayload succeeds on it.
     */
    private fun readStored(context: Context, fileName: String = VAULT_FILE_NAME): StoredVault? {
        val file = File(context.filesDir, fileName)
        if (!file.exists()) return null
        return try {
            val c = VaultFormat.parse(file.readBytes())
            StoredVault(c, VaultMetadata.fromJson(String(c.metadata, Charsets.UTF_8)))
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Remove files older builds left beside the vault: the copy written
     * on every save (never read) and the pre-upgrade copy of a v1 vault.
     * Each still opens with whatever password it was made under, even
     * after a reset. Saves are atomic now, so neither adds safety.
     * Called once a vault has been saved or unlocked successfully.
     */
    private fun deleteRetiredFiles(context: Context) {
        File(context.filesDir, VaultFiles.LEGACY_AUTO_BACKUP).delete()
        File(context.filesDir, VaultFiles.LEGACY_DECOY_AUTO_BACKUP).delete()
        File(context.filesDir, VaultFiles.LEGACY_PRE_MIGRATION).delete()
    }

    fun createVault(context: Context, password: String) {
        PassphrasePolicy.require(password)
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
            saveVault(context)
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
                    val parsedPayload = parsePayload(String(decrypted, Charsets.UTF_8))
                    val (entriesList, passkeyList, totpList, cardList) = parsedPayload

                    // Migration. No pre-upgrade copy is needed: the save
                    // below is atomic, so the v1 file stays whole until
                    // the upgraded vault has fully replaced it.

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
                    inMemoryCards.addAll(cardList)
                    inMemorySecurityKeys.addAll(parsedPayload.securityKeys)
                    inMemoryBackupPassphrase = parsedPayload.backupPassphrase
                    currentMetadata = metadata
                    unlocked = true
                    saveVault(context)
                    deleteRetiredFiles(context)
                    return UnlockResult.SUCCESS
                } catch (e: Exception) {
                    derivedKey.fill(0)
                    return UnlockResult.INVALID_CREDENTIALS
                }
            } else {
                // v2 or v3; anything else fails to parse.
                try {
                    val c = VaultFormat.parse(bytes)
                    val metadata = VaultMetadata.fromJson(String(c.metadata, Charsets.UTF_8))
                    val pwdWrapper = metadata.passwordWrapper ?: return UnlockResult.INVALID_CREDENTIALS
                    val kek = deriveKey(password, Base64.decode(metadata.salt, Base64.NO_WRAP))
                    val mk = try { unwrapKey(pwdWrapper, kek) } finally { kek.fill(0) }
                    val decrypted = try {
                        VaultFormat.openPayload(c, mk)
                    } catch (e: Exception) {
                        mk.fill(0)
                        throw e
                    }
                    val parsedPayload = parsePayload(String(decrypted, Charsets.UTF_8))
                    val (entriesList, passkeyList, totpList, cardList) = parsedPayload

                    metadata.lastPasswordUnlockAt = System.currentTimeMillis()

                    lock()
                    inMemoryKey = mk
                    inMemoryEntries.addAll(entriesList)
                    inMemoryPasskeys.addAll(passkeyList)
                    inMemoryTotps.addAll(totpList)
                    inMemoryCards.addAll(cardList)
                    inMemorySecurityKeys.addAll(parsedPayload.securityKeys)
                    inMemoryBackupPassphrase = parsedPayload.backupPassphrase
                    currentMetadata = metadata
                    unlocked = true
                    resealAfterUnlock(context)
                    deleteRetiredFiles(context)
                    return UnlockResult.SUCCESS
                } catch (e: Exception) {
                    return UnlockResult.INVALID_CREDENTIALS
                }
            }
        }
    }

    // ---- Decoy vault (Security & Privacy section, approved 2026-12-06) ----

    fun decoyExists(context: Context): Boolean {
        return File(context.filesDir, DECOY_FILE_NAME).exists()
    }

    /**
     * Creates the decoy vault as a standalone file with its own master
     * key, WITHOUT touching the current session — the founder sets the
     * decoy PIN from inside the unlocked real vault. Written in the
     * current format (v3) with an atomic save, like any other vault.
     */
    fun createDecoy(context: Context, pin: String) {
        synchronized(this) {
            val mk = ByteArray(32)
            secureRandom.nextBytes(mk)
            val salt = ByteArray(16)
            secureRandom.nextBytes(salt)
            val kek = deriveKey(pin, salt)
            val metadata = VaultMetadata(
                salt = Base64.encodeToString(salt, Base64.NO_WRAP),
                passwordWrapper = wrapKey(mk, kek),
                lastPasswordUnlockAt = System.currentTimeMillis()
            )
            val emptyPayload = "{\"entries\":[],\"passkeys\":[],\"totps\":[],\"cards\":[]}"
            val bytes = VaultFormat.encode(
                metadata.toJson().toByteArray(Charsets.UTF_8),
                emptyPayload.toByteArray(Charsets.UTF_8),
                mk,
                secureRandom
            )
            VaultFiles.atomicWrite(File(context.filesDir, DECOY_FILE_NAME), bytes)
            mk.fill(0)
            kek.fill(0)
        }
    }

    fun unlockWithDecoy(context: Context, password: String): UnlockResult {
        synchronized(this) {
            val stored = readStored(context, DECOY_FILE_NAME) ?: return UnlockResult.INVALID_CREDENTIALS
            val metadata = stored.metadata
            val pwdWrapper = metadata.passwordWrapper ?: return UnlockResult.INVALID_CREDENTIALS
            return try {
                val kek = deriveKey(password, Base64.decode(metadata.salt, Base64.NO_WRAP))
                val mk = try { unwrapKey(pwdWrapper, kek) } finally { kek.fill(0) }
                val decrypted = try {
                    VaultFormat.openPayload(stored.container, mk)
                } catch (e: Exception) {
                    mk.fill(0)
                    throw e
                }
                val parsedPayload = parsePayload(String(decrypted, Charsets.UTF_8))
                val (entriesList, passkeyList, totpList, cardList) = parsedPayload

                metadata.lastPasswordUnlockAt = System.currentTimeMillis()

                lock()
                activeIsDecoy = true
                inMemoryKey = mk
                inMemoryEntries.addAll(entriesList)
                inMemoryPasskeys.addAll(passkeyList)
                inMemoryTotps.addAll(totpList)
                inMemoryCards.addAll(cardList)
                inMemorySecurityKeys.addAll(parsedPayload.securityKeys)
                inMemoryBackupPassphrase = parsedPayload.backupPassphrase
                currentMetadata = metadata
                unlocked = true
                resealAfterUnlock(context)
                deleteRetiredFiles(context)
                UnlockResult.SUCCESS
            } catch (e: Exception) {
                UnlockResult.INVALID_CREDENTIALS
            }
        }
    }

    /**
     * Re-wraps the decoy master key under a new PIN. The v3 header
     * authenticates the metadata, so the payload is re-sealed under
     * the new metadata rather than carried over byte-for-byte.
     */
    fun changeDecoyPin(context: Context, oldPin: String, newPin: String): Boolean {
        synchronized(this) {
            val stored = readStored(context, DECOY_FILE_NAME) ?: return false
            val metadata = stored.metadata
            val pwdWrapper = metadata.passwordWrapper ?: return false
            return try {
                val oldKek = deriveKey(oldPin, Base64.decode(metadata.salt, Base64.NO_WRAP))
                val mk = try { unwrapKey(pwdWrapper, oldKek) } finally { oldKek.fill(0) }
                val payload = try {
                    VaultFormat.openPayload(stored.container, mk)
                } catch (e: Exception) {
                    mk.fill(0)
                    throw e
                }

                val newSalt = ByteArray(16)
                secureRandom.nextBytes(newSalt)
                val newKek = deriveKey(newPin, newSalt)
                metadata.salt = Base64.encodeToString(newSalt, Base64.NO_WRAP)
                metadata.passwordWrapper = wrapKey(mk, newKek)
                val bytes = VaultFormat.encode(
                    metadata.toJson().toByteArray(Charsets.UTF_8),
                    payload,
                    mk,
                    secureRandom
                )
                VaultFiles.atomicWrite(File(context.filesDir, DECOY_FILE_NAME), bytes)
                mk.fill(0)
                newKek.fill(0)
                true
            } catch (e: Exception) {
                false
            }
        }
    }

    fun deleteDecoy(context: Context) {
        synchronized(this) {
            val file = File(context.filesDir, DECOY_FILE_NAME)
            file.delete()
            VaultFiles.tempFor(file).delete()
            File(context.filesDir, VaultFiles.LEGACY_DECOY_AUTO_BACKUP).delete()
            VaultAutoBackup.onStoreDeleted(context.applicationContext, true)
        }
    }

    /**
     * Checks a password against the ACTIVE session's vault (real or
     * decoy) without unlocking again. Backs the re-auth gate for
     * sensitive actions, and proves a proposed decoy PIN differs from
     * the master password.
     */
    fun verifyPassword(password: String): Boolean {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null || currentMetadata == null) return false
            val metadata = currentMetadata!!
            val wrapper = metadata.passwordWrapper ?: return false
            return try {
                val kek = deriveKey(password, Base64.decode(metadata.salt, Base64.NO_WRAP))
                val mk = unwrapKey(wrapper, kek)
                val ok = MessageDigest.isEqual(mk, inMemoryKey)
                mk.fill(0)
                kek.fill(0)
                ok
            } catch (e: Exception) {
                false
            }
        }
    }

    fun getBiometricCipherForEncryption(): Cipher {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

        // Builds the biometric-key spec. When [strongBox] is set and the device
        // has a dedicated secure element (Pixel Titan M2 / Samsung eSE), the key
        // lives in that tamper-resistant chip rather than the TEE.
        // unlockedDeviceRequired makes the key unusable while the phone is locked.
        fun biometricKeySpec(strongBox: Boolean): KeyGenParameterSpec {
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
            // Key usable only while the device itself is unlocked (API 28+).
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                builder.setUnlockedDeviceRequired(true)
            }
            if (strongBox && android.os.Build.VERSION.SDK_INT >= 28) {
                builder.setIsStrongBoxBacked(true)
            }
            return builder.build()
        }

        fun createBiometricKey() {
            // Prefer the hardware secure element (StrongBox); fall back to the TEE
            // on devices without one. The biometric key is an optional convenience
            // — password unlock always works — so this fallback can never lock
            // anyone out, and existing enrolled keys are left untouched (only a
            // fresh enroll or a re-enroll after invalidation runs this).
            try {
                val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                kg.init(biometricKeySpec(strongBox = true))
                kg.generateKey()
            } catch (e: Exception) {
                // StrongBoxUnavailableException (no secure element) or any other
                // provider failure -> regenerate in the TEE.
                try {
                    KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                        .deleteEntry("sovereign_biometric_key")
                } catch (_: Exception) {}
                val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                kg.init(biometricKeySpec(strongBox = false))
                kg.generateKey()
            }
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
        val wrapper = readStored(context)?.metadata?.biometricWrapper ?: return null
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
            if (activeIsDecoy) throw IllegalStateException("Biometrics belong to the real vault only")
            if (!unlocked || inMemoryKey == null) throw IllegalStateException("Vault is locked")
            val mk = inMemoryKey!!
            val iv = cipher.iv
            val ct = cipher.doFinal(mk)
            val combined = ByteBuffer.allocate(iv.size + ct.size).put(iv).put(ct).array()

            currentMetadata?.biometricWrapper = Base64.encodeToString(combined, Base64.NO_WRAP)
            saveVault(context)
        }
    }
    
    fun disableBiometric(context: Context) {
        synchronized(this) {
            if (activeIsDecoy) return
            if (!unlocked || inMemoryKey == null) return
            try {
                val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                ks.deleteEntry("sovereign_biometric_key")
            } catch (e: Exception) {}
            currentMetadata?.biometricWrapper = null
            saveVault(context)
        }
    }

    fun unlockWithBiometric(context: Context, cipher: Cipher): UnlockResult {
        synchronized(this) {
            val stored = readStored(context) ?: return UnlockResult.INVALID_CREDENTIALS
            val metadata = stored.metadata
            val wrapper = metadata.biometricWrapper ?: return UnlockResult.INVALID_CREDENTIALS

            // In v3 this date is authenticated: editing it to skip the
            // check-in makes openPayload below fail.
            if (System.currentTimeMillis() - metadata.lastPasswordUnlockAt > CHECK_IN_MS) {
                return UnlockResult.REQUIRES_PASSWORD
            }

            try {
                val combined = Base64.decode(wrapper, Base64.NO_WRAP)
                val ct = combined.copyOfRange(12, combined.size)
                val mk = cipher.doFinal(ct)

                val decrypted = try {
                    VaultFormat.openPayload(stored.container, mk)
                } catch (e: Exception) {
                    mk.fill(0)
                    throw e
                }
                val parsedPayload = parsePayload(String(decrypted, Charsets.UTF_8))
                val (entriesList, passkeyList, totpList, cardList) = parsedPayload

                lock()
                inMemoryKey = mk
                inMemoryEntries.addAll(entriesList)
                inMemoryPasskeys.addAll(passkeyList)
                inMemoryTotps.addAll(totpList)
                inMemoryCards.addAll(cardList)
                inMemorySecurityKeys.addAll(parsedPayload.securityKeys)
                inMemoryBackupPassphrase = parsedPayload.backupPassphrase
                currentMetadata = metadata
                unlocked = true
                if (stored.container.version != VaultFormat.V3) resealAfterUnlock(context)
                deleteRetiredFiles(context)
                return UnlockResult.SUCCESS
            } catch (e: Exception) {
                // A fingerprint key invalidated by a change of enrolled
                // fingerprints already fails in getBiometricCipherForDecryption
                // (the lock screen then asks for the password). Its stale
                // wrapper is not cleared here: that needs the master key.
                // Turning fingerprint unlock off and on in Settings replaces it.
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

    /** The BIP39 wordlist recovery phrases are drawn from (asset-backed). */
    fun recoveryWordList(context: Context): List<String> = loadWordList(context)

    fun validateRecoveryPhrase(context: Context, phrase: List<String>): Boolean =
        RecoveryPhraseRules.validate(loadWordList(context), phrase)

    private fun deriveRecoveryKey(phrase: List<String>, extraWord: String? = null): ByteArray =
        RecoveryPhraseRules.deriveKey(phrase, extraWord)

    /**
     * Enroll [phrase] as the vault's recovery phrase and record its kind in
     * the metadata. List phrases must pass full wordlist + checksum
     * validation; typed phrases (the founder's call) accept any 24 words —
     * their key comes from the phrase material itself, and recovery derives
     * it the same way (see RecoveryPhraseRules).
     *
     * The optional 25th word ([extraWord]) joins the derivation as the
     * material's final token; only the fact that one was set is recorded
     * (recoveryExtraSet) — the word itself is never stored anywhere.
     * Re-enrolling overwrites phrase, kind and flag together.
     */
    fun enrollRecovery(
        context: Context,
        phrase: List<String>,
        kind: String = RecoveryPhraseRules.KIND_BIP39,
        extraWord: String? = null
    ) {
        synchronized(this) {
            if (activeIsDecoy) throw IllegalStateException("Recovery belongs to the real vault only")
            if (!unlocked || inMemoryKey == null) throw IllegalStateException("Vault is locked")
            val words = RecoveryPhraseRules.normalize(phrase)
            when (kind) {
                RecoveryPhraseRules.KIND_TYPED -> {
                    RecoveryPhraseRules.typedPhraseProblem(words)?.let { throw IllegalArgumentException(it) }
                }
                else -> {
                    if (!validateRecoveryPhrase(context, words)) {
                        throw IllegalArgumentException("That phrase isn't a valid recovery phrase.")
                    }
                }
            }
            val rk = deriveRecoveryKey(words, extraWord)
            currentMetadata?.recoveryWrapper = wrapKey(inMemoryKey!!, rk)
            currentMetadata?.recoveryKind = kind
            currentMetadata?.recoveryExtraSet = RecoveryPhraseRules.hasExtra(extraWord)
            saveVault(context)
        }
    }

    fun resetPasswordWithRecovery(
        context: Context,
        phrase: List<String>,
        newPassword: String,
        extraWord: String? = null
    ): Boolean {
        if (PassphrasePolicy.problem(newPassword) != null) return false
        synchronized(this) {
            val stored = readStored(context) ?: return false
            val metadata = stored.metadata
            if (metadata.recoveryWrapper == null) return false

            // The enrollment kind decides what a phrase must pass here.
            // Typed phrases were enrolled from the phrase material itself
            // (any 24 words), so there is no wordlist/checksum gate — the
            // unwrap below is the test, and a wrong phrase fails it.
            // List phrases (and every vault enrolled before kinds existed)
            // keep the original wordlist + checksum validation.
            val words = RecoveryPhraseRules.normalize(phrase)
            if (metadata.recoveryKind == RecoveryPhraseRules.KIND_TYPED) {
                if (RecoveryPhraseRules.typedPhraseProblem(words) != null) return false
            } else {
                if (!validateRecoveryPhrase(context, words)) return false
            }

            // If a 25th word was set at enrollment it must come along:
            // without it (or with a wrong one) the derived key is simply
            // wrong, and the unwrap below fails exactly like a wrong
            // phrase — nothing reveals which part was off.
            val rk = deriveRecoveryKey(words, extraWord)
            try {
                val mk = try { unwrapKey(metadata.recoveryWrapper!!, rk) } finally { rk.fill(0) }
                val decrypted = VaultFormat.openPayload(stored.container, mk)
                val parsedPayload = parsePayload(String(decrypted, Charsets.UTF_8))
                val (entriesList, passkeyList, totpList, cardList) = parsedPayload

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
                inMemoryCards.addAll(cardList)
                inMemorySecurityKeys.addAll(parsedPayload.securityKeys)
                inMemoryBackupPassphrase = parsedPayload.backupPassphrase
                currentMetadata = metadata
                unlocked = true
                saveVault(context)
                deleteRetiredFiles(context)
                return true
            } catch (e: Exception) {
                return false
            }
        }
    }

    fun exportBackup(context: Context, passphrase: String): ByteArray {
        PassphrasePolicy.require(passphrase)
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) throw IllegalStateException("Vault is locked")
            // v59: the backup also carries Sage's API keys, inside the same
            // passphrase-encrypted envelope as the vault payload itself.
            val wrapper = JSONObject()
            wrapper.put("vaultPayload", payloadToJson())
            val keysObj = JSONObject()
            for (name in listOf(SageKeyStore.CLAUDE_KEY, SageKeyStore.GROQ_KEY)) {
                val v = SageKeyStore.get(context, name)
                if (v.isNotBlank()) keysObj.put(name, v)
            }
            wrapper.put("sageKeys", keysObj)
            return sealBackupBytes(wrapper.toString(), passphrase)
        }
    }

    /** Seal an export wrapper JSON under [passphrase]: the "SVLT" v1 framing every backup file uses. */
    private fun sealBackupBytes(wrapperJson: String, passphrase: String): ByteArray {
        val salt = ByteArray(16)
        secureRandom.nextBytes(salt)
        val kek = deriveKey(passphrase, salt)
        try {
            val (iv, ct) = encrypt(wrapperJson.toByteArray(Charsets.UTF_8), kek)
            val buffer = ByteBuffer.allocate(4 + 1 + 16 + 12 + ct.size)
            buffer.put("SVLT".toByteArray(Charsets.UTF_8))
            buffer.put(1.toByte())
            buffer.put(salt)
            buffer.put(iv)
            buffer.put(ct)
            return buffer.array()
        } finally {
            kek.fill(0)
        }
    }

    /**
     * The automatic-backup blob for ONE store, built from a payload
     * snapshot taken when that store changed: byte-for-byte the sealed
     * export a manual export produces. Sage keys ride along only for
     * the real store — a decoy backup holds the decoy store and
     * nothing else, so it never references the real vault.
     */
    fun sealAutoBackupBlob(context: Context, payloadJson: String, passphrase: String, isDecoy: Boolean): ByteArray {
        PassphrasePolicy.require(passphrase)
        val wrapper = JSONObject()
        wrapper.put("vaultPayload", payloadJson)
        if (!isDecoy) {
            val keysObj = JSONObject()
            for (name in listOf(SageKeyStore.CLAUDE_KEY, SageKeyStore.GROQ_KEY)) {
                val v = SageKeyStore.get(context, name)
                if (v.isNotBlank()) keysObj.put(name, v)
            }
            wrapper.put("sageKeys", keysObj)
        }
        return sealBackupBytes(wrapper.toString(), passphrase)
    }

    /** The active store's automatic-backup passphrase; null when unset or locked. */
    fun backupPassphrase(): String? {
        synchronized(this) {
            return if (unlocked) inMemoryBackupPassphrase else null
        }
    }

    /**
     * Set (or, with null, remove) the active store's automatic-backup
     * passphrase. It lives inside the encrypted payload, so it can only
     * change while this store is unlocked.
     */
    fun setBackupPassphrase(context: Context, passphrase: String?) {
        if (passphrase != null) PassphrasePolicy.require(passphrase)
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) throw IllegalStateException("Vault is locked")
            inMemoryBackupPassphrase = passphrase
            saveVaultAfterChange(context)
        }
    }

    /** Ask the automatic-backup engine to write the active store's backup now (setup just finished). */
    fun requestAutoBackupNow(context: Context) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            val pp = inMemoryBackupPassphrase ?: return
            VaultAutoBackup.requestWriteNow(context.applicationContext, activeIsDecoy, payloadToJson(), pp)
        }
    }

    /**
     * Open an exported backup without touching the vault. Null when the
     * passphrase is wrong or the file is not a Sovereign backup. The
     * result lives only in memory, for the confirm step; nothing is
     * written until [applyBackup].
     */
    fun readBackup(backupData: ByteArray, passphrase: String): VaultBackupContents? {
        if (backupData.size < 4 + 1 + 16 + 12) return null
        val header = backupData.copyOfRange(0, 4)
        if (!header.contentEquals("SVLT".toByteArray(Charsets.UTF_8))) return null
        val version = backupData[4]
        if (version != 1.toByte()) return null

        val salt = backupData.copyOfRange(5, 21)
        val iv = backupData.copyOfRange(21, 33)
        val ct = backupData.copyOfRange(33, backupData.size)

        val kek = deriveKey(passphrase, salt)
        return try {
            val decrypted = decrypt(ct, kek, iv)
            // v59 backups wrap the vault payload together with the Sage
            // keys; older backups are the bare payload. Read both.
            val plainText = String(decrypted, Charsets.UTF_8)
            var payloadText = plainText
            val sageKeys = mutableMapOf<String, String>()
            try {
                val w = JSONObject(plainText)
                if (w.has("vaultPayload")) {
                    payloadText = w.getString("vaultPayload")
                    val keysObj = w.optJSONObject("sageKeys")
                    if (keysObj != null) {
                        val keyNames = keysObj.keys()
                        while (keyNames.hasNext()) {
                            val n = keyNames.next()
                            val v = keysObj.optString(n)
                            if (v.isNotBlank()) sageKeys[n] = v
                        }
                    }
                }
            } catch (e: Exception) { /* legacy bare payload */ }
            val parsed = parsePayload(payloadText)
            VaultBackupContents(parsed.entries, parsed.passkeys, parsed.totps, parsed.cards, parsed.securityKeys, sageKeys)
        } catch (e: Exception) {
            null
        } finally {
            kek.fill(0)
        }
    }

    /**
     * Replace the unlocked vault's contents with [contents]. The vault
     * keeps its own master key, so its password, fingerprint unlock and
     * recovery phrase all stay exactly as they were; the backup's
     * passphrase is never adopted as the vault password. False when the
     * vault is locked.
     */
    fun applyBackup(context: Context, contents: VaultBackupContents): Boolean {
        synchronized(this) {
            // A restore always targets the real vault; the decoy side
            // never sees it (the settings screen hides Restore there too).
            if (activeIsDecoy) return false
            if (!unlocked || inMemoryKey == null || currentMetadata == null) return false
            inMemoryEntries.clear()
            inMemoryEntries.addAll(contents.entries)
            inMemoryPasskeys.clear()
            inMemoryPasskeys.addAll(contents.passkeys)
            inMemoryTotps.clear()
            inMemoryTotps.addAll(contents.totps)
            inMemoryCards.clear()
            inMemoryCards.addAll(contents.cards)
            inMemorySecurityKeys.clear()
            inMemorySecurityKeys.addAll(contents.securityKeys)
            saveVaultAfterChange(context)
            for ((n, v) in contents.sageKeys) SageKeyStore.put(context, n, v)
            return true
        }
    }

    fun lock() {
        synchronized(this) {
            inMemoryKey?.fill(0)
            inMemoryKey = null
            inMemoryBackupPassphrase = null
            currentMetadata = null
            inMemoryEntries.clear()
            inMemoryPasskeys.clear()
            inMemoryTotps.clear()
            inMemoryCards.clear()
            inMemorySecurityKeys.clear()
            unlocked = false
            activeIsDecoy = false
        }
    }

    fun deleteVault(context: Context) {
        synchronized(this) {
            lock()
            val file = File(context.filesDir, VAULT_FILE_NAME)
            if (file.exists()) file.delete()
            VaultFiles.tempFor(file).delete()
            deleteRetiredFiles(context)
            VaultAutoBackup.onStoreDeleted(context.applicationContext, false)
        }
    }

    fun addEntry(context: Context, entry: VaultEntry) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemoryEntries.add(entry)
            saveVaultAfterChange(context)
        }
    }

    /**
     * Add many entries at once (CSV import). Saves the encrypted vault a single
     * time instead of once per row, and skips exact duplicates (same name +
     * username + url, case-insensitive) so re-importing the same file is safe.
     * Returns how many were actually added.
     */
    fun addEntries(context: Context, newEntries: List<VaultEntry>): Int {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return 0
            var added = 0
            for (e in newEntries) {
                val dup = inMemoryEntries.any {
                    it.name.equals(e.name, ignoreCase = true) &&
                        it.username.equals(e.username, ignoreCase = true) &&
                        it.url.equals(e.url, ignoreCase = true)
                }
                if (!dup) {
                    inMemoryEntries.add(e)
                    added++
                }
            }
            if (added > 0) saveVaultAfterChange(context)
            return added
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
            saveVaultAfterChange(context)
        }
    }

    fun deleteEntry(context: Context, id: String) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemoryEntries.removeAll { it.id == id }
            saveVaultAfterChange(context)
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
            saveVaultAfterChange(context)
        }
    }

    fun deletePasskey(context: Context, id: String) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemoryPasskeys.removeAll { it.id == id }
            saveVaultAfterChange(context)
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
            saveVaultAfterChange(context)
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
            saveVaultAfterChange(context)
        }
    }

    fun deleteTotp(context: Context, id: String) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemoryTotps.removeAll { it.id == id }
            saveVaultAfterChange(context)
        }
    }

    fun securityKeys(): List<VaultSecurityKey> {
        synchronized(this) {
            return inMemorySecurityKeys.toList()
        }
    }

    fun addSecurityKey(context: Context, key: VaultSecurityKey) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemorySecurityKeys.add(key)
            saveVaultAfterChange(context)
        }
    }

    fun updateSecurityKey(context: Context, key: VaultSecurityKey) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            val index = inMemorySecurityKeys.indexOfFirst { it.id == key.id }
            if (index != -1) {
                inMemorySecurityKeys[index] = key
            } else {
                inMemorySecurityKeys.add(key)
            }
            saveVaultAfterChange(context)
        }
    }

    fun deleteSecurityKey(context: Context, id: String) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemorySecurityKeys.removeAll { it.id == id }
            saveVaultAfterChange(context)
        }
    }

    fun cards(): List<VaultCard> {
        synchronized(this) {
            return inMemoryCards.toList()
        }
    }

    fun addCard(context: Context, card: VaultCard) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemoryCards.add(card)
            saveVaultAfterChange(context)
        }
    }

    fun updateCard(context: Context, card: VaultCard) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            val index = inMemoryCards.indexOfFirst { it.id == card.id }
            if (index != -1) {
                inMemoryCards[index] = card
            } else {
                inMemoryCards.add(card)
            }
            saveVaultAfterChange(context)
        }
    }

    fun deleteCard(context: Context, id: String) {
        synchronized(this) {
            if (!unlocked || inMemoryKey == null) return
            inMemoryCards.removeAll { it.id == id }
            saveVaultAfterChange(context)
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
                saveVaultAfterChange(context)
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
        val cardArr = JSONArray()
        for (card in inMemoryCards) {
            val obj = JSONObject().apply {
                put("id", card.id)
                put("label", card.label)
                put("cardholderName", card.cardholderName)
                put("number", card.number)
                put("expiry", card.expiry)
                put("cvv", card.cvv)
                put("note", card.note)
                put("updatedAt", card.updatedAt)
            }
            cardArr.put(obj)
        }
        root.put("cards", cardArr)
        val skArr = JSONArray()
        for (sk in inMemorySecurityKeys) {
            val obj = JSONObject().apply {
                put("id", sk.id)
                put("label", sk.label)
                put("serial", sk.serial)
                put("accounts", sk.accounts)
                put("recoveryCodes", sk.recoveryCodes)
                put("note", sk.note)
                put("updatedAt", sk.updatedAt)
            }
            skArr.put(obj)
        }
        root.put("securitykeys", skArr)
        inMemoryBackupPassphrase?.let { root.put("backupPassphrase", it) }
        return root.toString()
    }

    private data class ParsedPayload(
        val entries: List<VaultEntry>,
        val passkeys: List<VaultPasskey>,
        val totps: List<VaultTotp>,
        val cards: List<VaultCard>,
        val securityKeys: List<VaultSecurityKey> = emptyList(),
        val backupPassphrase: String? = null
    )

    private fun parsePayload(jsonStr: String): ParsedPayload {
        val trimmed = jsonStr.trim()
        if (trimmed.startsWith("[")) {
            // Legacy payload: bare entries array, no passkeys.
            return ParsedPayload(jsonToEntries(trimmed), emptyList(), emptyList(), emptyList())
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
        // Cards arrived after v3 shipped: a payload without the array
        // (every vault saved before the Cards section) opens with an
        // empty card list, and gains the array on its next save.
        val cardList = mutableListOf<VaultCard>()
        val cardArr = root.optJSONArray("cards")
        if (cardArr != null) {
            for (i in 0 until cardArr.length()) {
                val obj = cardArr.getJSONObject(i)
                cardList.add(
                    VaultCard(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        label = obj.optString("label", ""),
                        cardholderName = obj.optString("cardholderName", ""),
                        number = obj.optString("number", ""),
                        expiry = obj.optString("expiry", ""),
                        cvv = obj.optString("cvv", ""),
                        note = obj.optString("note", ""),
                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
        }
        // Security keys arrived after Cards: a payload without the array opens
        // with an empty list and gains it on the next save (same back-compat as
        // the Cards section above).
        val securityKeyList = mutableListOf<VaultSecurityKey>()
        val skArr = root.optJSONArray("securitykeys")
        if (skArr != null) {
            for (i in 0 until skArr.length()) {
                val obj = skArr.getJSONObject(i)
                securityKeyList.add(
                    VaultSecurityKey(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        label = obj.optString("label", ""),
                        serial = obj.optString("serial", ""),
                        accounts = obj.optString("accounts", ""),
                        recoveryCodes = obj.optString("recoveryCodes", ""),
                        note = obj.optString("note", ""),
                        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
        }
        return ParsedPayload(entriesList, passkeyList, totpList, cardList, securityKeyList, root.optString("backupPassphrase").ifBlank { null })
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