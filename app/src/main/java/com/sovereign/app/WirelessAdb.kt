package com.sovereign.app

import android.content.Context
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.cert.KadbCert
import com.flyfishxu.kadb.cert.OkioFilePrivateKeyStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath

/**
 * Wireless ADB identity + pairing, backed by Kadb.
 *
 * Kadb implements the real Android 11+ pairing protocol (SPAKE2 + TLS),
 * so a successful pair here means adbd actually registered this identity —
 * verifiable in Settings -> Wireless debugging -> Paired devices.
 *
 * Identity model (Kadb 2.x, private-key-first): only the RSA private key
 * is persisted, as a PEM file in app-private storage. The certificate is
 * re-derived from the key on every launch, so the identity adbd trusts
 * stays stable across process death — persistence is what makes pairing
 * stick. configure() resets KadbCert's state, so it runs exactly once
 * per process, before any pair/connect.
 */
object WirelessAdb {

    private const val KEY_FILE = "sovereign_kadb_key.pem"

    private val identityMutex = Mutex()

    @Volatile
    private var identityReady = false

    /**
     * Points KadbCert at the persisted private-key file and materializes
     * the identity (generating + storing a key on first run). Safe to call
     * before every pair/connect; later calls are no-ops.
     */
    suspend fun ensureIdentity(context: Context) {
        if (identityReady) return
        identityMutex.withLock {
            if (identityReady) return
            val keyFile = File(context.applicationContext.filesDir, KEY_FILE)
            withContext(Dispatchers.IO) {
                KadbCert.configure(OkioFilePrivateKeyStore(keyFile.absolutePath.toPath()))
                KadbCert.ensureReady()
            }
            identityReady = true
        }
    }

    /**
     * Pairs with the device at [host]:[port] using the 6-digit [code] from
     * the system pairing dialog. Kadb throws on any failure (wrong code,
     * expired dialog, unreachable port) — success is returned ONLY when
     * adbd completed the pairing handshake and stored this identity.
     */
    suspend fun pairWithCode(
        context: Context,
        host: String,
        port: Int,
        code: String
    ): Result<Unit> {
        return try {
            ensureIdentity(context)
            Kadb.pair(host, port, code, name = "sovereignfoxlink")
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
Forgets the wireless identity completely: deletes the persisted
private key (plus any legacy key files from the dadb / Kadb 1.x
attempts) and clears the ready flag, so the next ensureIdentity()
configures KadbCert fresh and generates a brand-new identity.
The phone-side entry in Wireless debugging -> Paired devices is
NOT touched — Android only lets the user forget it there; a fresh
identity simply pairs as a new device.
     */
    suspend fun forgetIdentity(context: Context) {
        identityMutex.withLock {
            withContext(Dispatchers.IO) {
                val filesDir = context.applicationContext.filesDir
                listOf(
                    KEY_FILE,
                    "sovereign_kadb_cert",
                    "sovereign_kadb_key",
                    "sovereign_adbkey",
                    "sovereign_adbkey.pub"
                ).forEach { name -> File(filesDir, name).delete() }
            }
            identityReady = false
        }
    }
}
