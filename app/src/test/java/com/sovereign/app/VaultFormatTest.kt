package com.sovereign.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException

class VaultFormatTest {

    private val random = SecureRandom()
    private val key = ByteArray(32).also { random.nextBytes(it) }
    private val meta = """{"salt":"c2FsdA==","passwordWrapper":"abc","lastPasswordUnlockAt":1764979200000}""".toByteArray()
    private val payload = """{"entries":[{"name":"bank","password":"hunter2"}]}""".toByteArray()

    @Test
    fun v3RoundTrips() {
        val file = VaultFormat.encode(meta, payload, key, random)
        assertEquals(VaultFormat.V3, file[0])
        val c = VaultFormat.parse(file)
        assertArrayEquals(meta, c.metadata)
        assertArrayEquals(payload, VaultFormat.openPayload(c, key))
    }

    @Test
    fun everyMetadataByteIsAuthenticated() {
        val file = VaultFormat.encode(meta, payload, key, random)
        for (i in 5 until 5 + meta.size) {
            val tampered = file.copyOf()
            tampered[i] = (tampered[i].toInt() xor 0x01).toByte()
            val c = VaultFormat.parse(tampered)
            assertThrows("byte $i", AEADBadTagException::class.java) { VaultFormat.openPayload(c, key) }
        }
    }

    @Test
    fun replacingTheMetadataIsCaught() {
        // The attack the check-in relies on stopping: rewrite
        // lastPasswordUnlockAt (same length, so the file still parses).
        val file = VaultFormat.encode(meta, payload, key, random)
        val forged = String(meta).replace("1764979200000", "9999999999999").toByteArray()
        assertEquals(meta.size, forged.size)
        val tampered = file.copyOf()
        System.arraycopy(forged, 0, tampered, 5, forged.size)
        assertThrows(AEADBadTagException::class.java) {
            VaultFormat.openPayload(VaultFormat.parse(tampered), key)
        }
    }

    @Test
    fun cannotDowngradeAV3FileToV2() {
        // Flipping the version byte would make a v2 reader skip the AAD;
        // the v3 ciphertext must still refuse to open without it.
        val file = VaultFormat.encode(meta, payload, key, random)
        file[0] = VaultFormat.V2
        val c = VaultFormat.parse(file)
        assertEquals(VaultFormat.V2, c.version)
        assertThrows(AEADBadTagException::class.java) { VaultFormat.openPayload(c, key) }
    }

    @Test
    fun v2FilesStillOpen() {
        // The v2 writer: payload sealed with no AAD.
        val (iv, ct) = VaultFormat.seal(payload, key, null, random)
        val file = ByteBuffer.allocate(1 + 4 + meta.size + iv.size + ct.size)
            .put(VaultFormat.V2).putInt(meta.size).put(meta).put(iv).put(ct).array()
        val c = VaultFormat.parse(file)
        assertEquals(VaultFormat.V2, c.version)
        assertArrayEquals(meta, c.metadata)
        assertArrayEquals(payload, VaultFormat.openPayload(c, key))
    }

    @Test
    fun wrongKeyFails() {
        val file = VaultFormat.encode(meta, payload, key, random)
        val other = ByteArray(32).also { random.nextBytes(it) }
        assertThrows(AEADBadTagException::class.java) { VaultFormat.openPayload(VaultFormat.parse(file), other) }
    }

    @Test
    fun malformedFilesAreRejectedNotCrashed() {
        val good = VaultFormat.encode(meta, payload, key, random)
        val bad = listOf(
            ByteArray(0),
            byteArrayOf(VaultFormat.V1, 0, 0, 0),
            byteArrayOf(VaultFormat.V3),
            byteArrayOf(VaultFormat.V3, 0, 0),
            byteArrayOf(VaultFormat.V3, 0x7f, 0, 0, 0) + ByteArray(40),       // huge length
            byteArrayOf(VaultFormat.V3, 0xff.toByte(), 0, 0, 0) + ByteArray(40), // negative length
            good.copyOfRange(0, 5 + meta.size + 12 + 15)                      // no room for the tag
        )
        for (b in bad) {
            assertThrows(IllegalArgumentException::class.java) { VaultFormat.parse(b) }
        }
    }

    @Test
    fun freshIvEverySave() {
        val a = VaultFormat.parse(VaultFormat.encode(meta, payload, key, random))
        val b = VaultFormat.parse(VaultFormat.encode(meta, payload, key, random))
        assert(!a.iv.contentEquals(b.iv))
    }
}
