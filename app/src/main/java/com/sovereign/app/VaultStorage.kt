package com.sovereign.app

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The Vault's on-disk pieces that need no Android classes, kept apart
 * from SovereignVault so plain JVM unit tests can cover them.
 *
 * Nothing in this file may import android.*: app/src/test runs it on
 * the build machine's JVM.
 */

/** Every file the Vault keeps in the app's files dir. */
object VaultFiles {
    /** The vault itself. */
    const val VAULT = "sovereign_vault.bin"
    /** A save in progress (see atomicWrite); never a complete vault. */
    const val VAULT_TMP = "$VAULT.tmp"
    /** The decoy vault (Security & Privacy): a separate store with its
     *  own master key, opened by its own PIN. Same protection rules. */
    const val DECOY = "sovereign_vault_decoy.bin"
    /** A decoy save in progress (see atomicWrite). */
    const val DECOY_TMP = "$DECOY.tmp"
    /** Retired: a second copy written on every save and never read. */
    const val LEGACY_AUTO_BACKUP = "vault-auto-backup.svault"
    /** Retired: the decoy's second copy, from the same retired scheme. */
    const val LEGACY_DECOY_AUTO_BACKUP = "vault-decoy-auto-backup.svault"
    /** Retired: the pre-upgrade copy of a v1 vault. */
    const val LEGACY_PRE_MIGRATION = "vault-pre-migration.svault"

    /** All of them: each must be excluded from Android backup and
     *  device transfer (res/xml/backup_rules.xml and
     *  data_extraction_rules.xml; BackupRulesTest checks). */
    val ALL = listOf(VAULT, VAULT_TMP, DECOY, DECOY_TMP, LEGACY_AUTO_BACKUP, LEGACY_DECOY_AUTO_BACKUP, LEGACY_PRE_MIGRATION)

    /** The temp file atomicWrite uses for [target]. */
    fun tempFor(target: File): File = File(target.absoluteFile.parentFile, target.name + ".tmp")

    /**
     * Replace [target] with [bytes] so that a crash, power loss or full
     * disk at any moment leaves either the old file or the new one,
     * never a mix: write a temp file beside it, flush it to storage,
     * then rename it over the target (a same-directory rename is
     * atomic on Linux). On failure the temp file is removed and the
     * target is untouched.
     */
    fun atomicWrite(target: File, bytes: ByteArray) = atomicWrite(target) { it.write(bytes) }

    /** [atomicWrite] with the content streamed by [write]. */
    fun atomicWrite(target: File, write: (OutputStream) -> Unit) {
        val tmp = tempFor(target)
        try {
            FileOutputStream(tmp).use { out ->
                write(out)
                out.flush()
                out.fd.sync()
            }
            if (!tmp.renameTo(target)) throw IOException("could not replace ${target.name}")
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
        syncDirectory(target.absoluteFile.parentFile)
    }

    /** Make the rename itself durable. Best effort: some platforms cannot open a directory. */
    private fun syncDirectory(dir: File?) {
        if (dir == null) return
        try {
            FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (e: Exception) {
        }
    }
}

/**
 * The minimum for any secret that alone protects vault contents: the
 * master password (create, recovery reset) and an export's passphrase.
 * Both guard copies that can be attacked offline, where only length
 * helps. Unlocking an existing vault is never checked against this, so
 * a password set before the rule keeps working.
 */
object PassphrasePolicy {
    const val MIN_LENGTH = 12
    private const val MIN_DISTINCT = 5

    /** Why [passphrase] is too weak, in words the UI can show; null when it is fine. */
    fun problem(passphrase: String): String? {
        val codePoints = passphrase.codePoints().toArray()
        return when {
            passphrase.isBlank() -> "Password cannot be empty."
            codePoints.size < MIN_LENGTH -> "Use at least $MIN_LENGTH characters."
            codePoints.distinct().size < MIN_DISTINCT -> "Use more than a few different characters."
            else -> null
        }
    }

    fun require(passphrase: String) {
        problem(passphrase)?.let { throw IllegalArgumentException(it) }
    }
}

/**
 * The vault file format and its AES-256-GCM sealing.
 *
 *   v1  salt(16) | iv(12) | ct              payload under the password key (read for upgrade only)
 *   v2  0x02 | metaLen(4) | meta | iv | ct  payload under the master key; meta NOT authenticated
 *   v3  0x03 | metaLen(4) | meta | iv | ct  as v2, but the header (version, length, meta) is the
 *                                           GCM additional authenticated data
 *
 * meta is the VaultMetadata JSON: salt, the password / fingerprint /
 * recovery wrappers of the master key, and lastPasswordUnlockAt. In v3,
 * changing any byte of it makes the payload fail to open, so the
 * 30-day password check-in cannot be skipped by editing the file.
 * v2 is read so existing vaults open, and is saved back as v3. A v2
 * file cannot be forged from a v3 one: v3 ciphertext does not open
 * without its header.
 */
object VaultFormat {
    const val V1: Byte = 0x01
    const val V2: Byte = 0x02
    const val V3: Byte = 0x03
    const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val TAG_BYTES = TAG_BITS / 8

    /** A parsed v2/v3 file. [metadata] is unverified until [openPayload] succeeds. */
    class Container(
        val version: Byte,
        val metadata: ByteArray,
        val header: ByteArray,
        val iv: ByteArray,
        val ciphertext: ByteArray
    )

    /** AES-256-GCM with a fresh random IV. Returns (iv, ciphertext+tag). */
    fun seal(plaintext: ByteArray, key: ByteArray, aad: ByteArray?, random: SecureRandom): Pair<ByteArray, ByteArray> {
        val iv = ByteArray(IV_BYTES)
        random.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        if (aad != null) cipher.updateAAD(aad)
        return Pair(iv, cipher.doFinal(plaintext))
    }

    /** Inverse of [seal]; throws when the key, IV, AAD or ciphertext is wrong. */
    fun open(ciphertext: ByteArray, key: ByteArray, iv: ByteArray, aad: ByteArray?): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        if (aad != null) cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    private fun header(version: Byte, metadata: ByteArray): ByteArray =
        ByteBuffer.allocate(1 + 4 + metadata.size).put(version).putInt(metadata.size).put(metadata).array()

    /** A complete v3 file: [payload] sealed under [key], [metadata] authenticated with it. */
    fun encode(metadata: ByteArray, payload: ByteArray, key: ByteArray, random: SecureRandom): ByteArray {
        val header = header(V3, metadata)
        val (iv, ct) = seal(payload, key, header, random)
        return header + iv + ct
    }

    /** Split a v2 or v3 file. Throws IllegalArgumentException on anything else. */
    fun parse(bytes: ByteArray): Container {
        if (bytes.isEmpty()) throw IllegalArgumentException("Empty vault file")
        val buffer = ByteBuffer.wrap(bytes)
        val version = buffer.get()
        if (version != V2 && version != V3) throw IllegalArgumentException("Not a v2/v3 vault")
        if (buffer.remaining() < 4) throw IllegalArgumentException("Truncated vault header")
        val metaLen = buffer.getInt()
        if (metaLen < 0 || metaLen > buffer.remaining() - IV_BYTES - TAG_BYTES) {
            throw IllegalArgumentException("Corrupt vault metadata length")
        }
        val metadata = ByteArray(metaLen)
        buffer.get(metadata)
        val iv = ByteArray(IV_BYTES)
        buffer.get(iv)
        val ct = ByteArray(buffer.remaining())
        buffer.get(ct)
        return Container(version, metadata, header(version, metadata), iv, ct)
    }

    /** The payload of [c], authenticating the header too when it is v3. */
    fun openPayload(c: Container, key: ByteArray): ByteArray =
        open(c.ciphertext, key, c.iv, if (c.version == V3) c.header else null)
}
