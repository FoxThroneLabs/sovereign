package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Automatic-backup file names: one shared pattern and default base
 * for every store (a name never says which store wrote the file),
 * sanitized user-chosen base names, and rotation that keeps a store's
 * newest few under its current base name — and nothing else.
 */
class VaultBackupNamesTest {

    @Test
    fun sanitizeStripsPathSeparatorsAndInvalidCharacters() {
        assertEquals("mybackups", VaultBackupNames.sanitizeBase("my/backups"))
        assertEquals("mybackups", VaultBackupNames.sanitizeBase("my\\backups"))
        assertEquals("vault2026", VaultBackupNames.sanitizeBase("vault:2026*?"))
        assertEquals("safe name", VaultBackupNames.sanitizeBase("  safe name  "))
        assertEquals("hidden", VaultBackupNames.sanitizeBase("..hidden"))
    }

    @Test
    fun sanitizeRejectsNamesWithNothingUsable() {
        assertNull(VaultBackupNames.sanitizeBase(""))
        assertNull(VaultBackupNames.sanitizeBase("   "))
        assertNull(VaultBackupNames.sanitizeBase("///"))
        assertNull(VaultBackupNames.sanitizeBase("..."))
        assertNull(VaultBackupNames.sanitizeBase(":*?\"<>|"))
    }

    @Test
    fun fileNameUsesSharedPattern() {
        val name = VaultBackupNames.fileName(VaultBackupNames.DEFAULT_BASE, 1765171200000L)
        assertTrue(name.startsWith("sovereign-backup-"))
        assertTrue(name.endsWith(".svault"))
        assertTrue(VaultBackupNames.isBackupOf(name, VaultBackupNames.DEFAULT_BASE))
    }

    @Test
    fun namesSortInWriteOrder() {
        val earlier = VaultBackupNames.fileName("base", 1765171200000L)
        val later = VaultBackupNames.fileName("base", 1765171201000L)
        assertTrue(earlier < later)
    }

    @Test
    fun isBackupOfRejectsForeignAndMalformedNames() {
        assertFalse(VaultBackupNames.isBackupOf("other-20261208-020000-000.svault", "base"))
        assertFalse(VaultBackupNames.isBackupOf("base-random.svault", "base"))
        assertFalse(VaultBackupNames.isBackupOf("base-20261208-020000-000.txt", "base"))
        assertFalse(VaultBackupNames.isBackupOf("base-20261208-020000-000.svault", "other"))
        assertFalse(VaultBackupNames.isBackupOf("vault-backup.svault", VaultBackupNames.DEFAULT_BASE))
    }

    @Test
    fun rotationKeepsNewestThreeUnderCurrentBase() {
        val names = listOf(
            VaultBackupNames.fileName("base", 1000L),
            VaultBackupNames.fileName("base", 2000L),
            VaultBackupNames.fileName("base", 3000L),
            VaultBackupNames.fileName("base", 4000L),
            VaultBackupNames.fileName("base", 5000L)
        )
        val expired = VaultBackupNames.expiredBackups(names, "base")
        assertEquals(
            listOf(
                VaultBackupNames.fileName("base", 2000L),
                VaultBackupNames.fileName("base", 1000L)
            ),
            expired
        )
    }

    @Test
    fun rotationNeverTouchesOtherNames() {
        val names = listOf(
            VaultBackupNames.fileName("old-name", 1000L),
            VaultBackupNames.fileName("old-name", 2000L),
            VaultBackupNames.fileName("old-name", 3000L),
            VaultBackupNames.fileName("old-name", 4000L),
            "notes.txt",
            "vault-backup.svault"
        )
        // Everything here is under a previous name or not a backup at
        // all: renaming the base must not delete any of it.
        assertTrue(VaultBackupNames.expiredBackups(names, "new-name").isEmpty())
        // And under the old name, only its own oldest file expires.
        assertEquals(
            listOf(VaultBackupNames.fileName("old-name", 1000L)),
            VaultBackupNames.expiredBackups(names, "old-name")
        )
    }

    @Test
    fun changelogHas105Notes() {
        assertTrue(whatsNewNotes("1.0.5-beta").isNotEmpty())
        assertTrue(whatsNewNotes("1.0.5").any { it.contains("Automatic Vault backups") })
    }
}
