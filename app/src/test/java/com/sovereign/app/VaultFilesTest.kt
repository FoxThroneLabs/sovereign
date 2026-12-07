package com.sovereign.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class VaultFilesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun createsThenReplaces() {
        val target = File(tmp.root, VaultFiles.VAULT)
        VaultFiles.atomicWrite(target, byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3), target.readBytes())
        VaultFiles.atomicWrite(target, byteArrayOf(9))
        assertArrayEquals(byteArrayOf(9), target.readBytes())
        assertFalse("temp file must not be left behind", VaultFiles.tempFor(target).exists())
    }

    @Test
    fun failedWriteLeavesTheOldFileWhole() {
        val target = File(tmp.root, VaultFiles.VAULT)
        val old = ByteArray(4096) { it.toByte() }
        VaultFiles.atomicWrite(target, old)
        assertThrows(IOException::class.java) {
            VaultFiles.atomicWrite(target) { out ->
                out.write(ByteArray(100) { 7 }) // half a new vault...
                throw IOException("disk full")  // ...then the write dies
            }
        }
        assertArrayEquals(old, target.readBytes())
        assertFalse(VaultFiles.tempFor(target).exists())
    }

    @Test
    fun staleTempFromACrashIsOverwritten() {
        val target = File(tmp.root, VaultFiles.VAULT)
        VaultFiles.tempFor(target).writeBytes(ByteArray(10_000) { 5 })
        VaultFiles.atomicWrite(target, byteArrayOf(4, 2))
        assertArrayEquals(byteArrayOf(4, 2), target.readBytes())
        assertFalse(VaultFiles.tempFor(target).exists())
    }

    @Test
    fun failedRenameLeavesTheOldFileWhole() {
        // A directory squatting on the target name makes the rename fail.
        val target = File(tmp.root, "blocked")
        assertTrue(target.mkdir())
        File(target, "child").writeText("keep")
        assertThrows(IOException::class.java) { VaultFiles.atomicWrite(target, byteArrayOf(1)) }
        assertEquals("keep", File(target, "child").readText())
        assertFalse(VaultFiles.tempFor(target).exists())
    }

    @Test
    fun tempNameIsTheOneExcludedFromBackup() {
        assertEquals(VaultFiles.VAULT_TMP, VaultFiles.tempFor(File(tmp.root, VaultFiles.VAULT)).name)
    }
}
