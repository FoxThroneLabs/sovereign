package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilesCoreTest {

    @Test
    fun quote_neutralisesShellCharacters() {
        assertEquals("'plain'", FilesCore.q("plain"))
        assertEquals("'it'\\''s'", FilesCore.q("it's"))
        assertEquals("'\$(rm -rf /); `x` \"y\"'", FilesCore.q("\$(rm -rf /); `x` \"y\""))
    }

    @Test
    fun parseListing_kindsSizesAndLinks() {
        val out = """
            41f9|3452|1796731497|Download
            81b0|1024|1796731400|notes with spaces.txt
            a1ff|21|1796731000|sdcard
            a1ff|9|1796731000|dead-link
            81a4|7|1796731000|a|b.txt
            @@L
            sdcard
        """.trimIndent()
        val list = FilesCore.parseListing(out)!!
        assertEquals(5, list.size)
        val byName = list.associateBy { it.name }
        assertEquals(FilesCore.Kind.DIR, byName["Download"]!!.kind)
        assertEquals(FilesCore.Kind.FILE, byName["notes with spaces.txt"]!!.kind)
        assertEquals(1024L, byName["notes with spaces.txt"]!!.size)
        assertEquals(FilesCore.Kind.LINK_DIR, byName["sdcard"]!!.kind)
        assertEquals(FilesCore.Kind.LINK_FILE, byName["dead-link"]!!.kind)
        assertTrue(byName.containsKey("a|b.txt"))
        assertEquals("drwxrwx--x", FilesCore.permString(byName["Download"]!!.mode, FilesCore.Kind.DIR))
    }

    @Test
    fun parseListing_emptyAndUnopenable() {
        assertEquals(0, FilesCore.parseListing("@@L")!!.size)
        assertNull(FilesCore.parseListing("@@NOCD"))
    }

    @Test
    fun sorted_foldersFirst() {
        val e = listOf(
            FilesCore.Entry("b.txt", FilesCore.Kind.FILE, 5, 10, 0),
            FilesCore.Entry("Zed", FilesCore.Kind.DIR, 0, 1, 0),
            FilesCore.Entry("a.bin", FilesCore.Kind.FILE, 50, 5, 0),
        )
        assertEquals(listOf("Zed", "a.bin", "b.txt"), FilesCore.sorted(e, FilesCore.Sort.NAME).map { it.name })
        assertEquals(listOf("Zed", "a.bin", "b.txt"), FilesCore.sorted(e, FilesCore.Sort.SIZE).map { it.name })
        assertEquals(listOf("Zed", "b.txt", "a.bin"), FilesCore.sorted(e, FilesCore.Sort.DATE).map { it.name })
    }

    @Test
    fun zone_userStorageIsFreeButItsRootIsKept() {
        assertEquals(FilesCore.Zone.USER, FilesCore.zoneFor("/sdcard/Download/x.zip", itself = true))
        assertEquals(FilesCore.Zone.USER, FilesCore.zoneFor("/storage/emulated/0/DCIM", itself = true))
        assertEquals(FilesCore.Zone.USER, FilesCore.zoneFor("/storage/1A2B-3C4D/Music", itself = true))
        assertEquals(FilesCore.Zone.USER, FilesCore.zoneFor("/sdcard", itself = false))
        assertEquals(FilesCore.Zone.BLOCKED, FilesCore.zoneFor("/sdcard", itself = true))
        assertEquals(FilesCore.Zone.BLOCKED, FilesCore.zoneFor("/storage/emulated/0/", itself = true))
    }

    @Test
    fun zone_systemAreasWarnAndKernelPathsAreBlocked() {
        assertEquals(FilesCore.Zone.SYSTEM, FilesCore.zoneFor("/data/adb/modules/foo", itself = true))
        assertEquals(FilesCore.Zone.SYSTEM, FilesCore.zoneFor("/data/adb", itself = false))
        assertEquals(FilesCore.Zone.BLOCKED, FilesCore.zoneFor("/data/adb", itself = true))
        assertEquals(FilesCore.Zone.BLOCKED, FilesCore.zoneFor("/data", itself = true))
        assertEquals(FilesCore.Zone.BLOCKED, FilesCore.zoneFor("/", itself = true))
        assertEquals(FilesCore.Zone.BLOCKED, FilesCore.zoneFor("/dev/block/by-name", itself = false))
        assertEquals(FilesCore.Zone.BLOCKED, FilesCore.zoneFor("/proc/1", itself = true))
        assertEquals(FilesCore.Zone.BLOCKED, FilesCore.zoneFor("/sys/class", itself = false))
        assertEquals(FilesCore.Zone.BLOCKED, FilesCore.zoneFor("/sdcard/../dev/block", itself = false))
        assertEquals(FilesCore.Zone.BLOCKED, FilesCore.zoneFor("relative/path", itself = false))
        assertEquals(FilesCore.Zone.USER, FilesCore.zoneFor("/sdcard/devices", itself = true))
    }

    @Test
    fun archives_kindAndFolderName() {
        assertEquals(FilesCore.ArchiveKind.ZIP, FilesCore.archiveKind("rom.ZIP"))
        assertEquals(FilesCore.ArchiveKind.ZIP, FilesCore.archiveKind("app.apk"))
        assertEquals(FilesCore.ArchiveKind.TAR_GZ, FilesCore.archiveKind("a.tar.gz"))
        assertEquals(FilesCore.ArchiveKind.TAR_XZ, FilesCore.archiveKind("a.txz"))
        assertNull(FilesCore.archiveKind("boot.img"))
        assertEquals("auroraOS-1.1", FilesCore.extractFolderName("auroraOS-1.1.zip"))
        assertEquals("backup", FilesCore.extractFolderName("backup.tar.gz"))
    }

    @Test
    fun parseZipList_androidAndInfoZipFormats() {
        val ziptool = """
            Archive:  /sdcard/m.zip
              Length      Date    Time    Name
            ---------  ---------- -----   ----
                   12  2026-12-01 10:00   module.prop
                    0  2026-12-01 10:00   system/
                 4096  2026-12-01 10:00   system/bin/my tool
            ---------                     -------
                 4108                     3 files
        """.trimIndent()
        val a = FilesCore.parseZipList(ziptool)
        assertEquals(listOf("module.prop", "system/", "system/bin/my tool"), a.map { it.name })
        assertEquals(4096L, a[2].size)
        val infozip = "      120  12-01-2026 10:00   META-INF/MANIFEST.MF"
        assertEquals("META-INF/MANIFEST.MF", FilesCore.parseZipList(infozip).single().name)
    }

    @Test
    fun unsafeEntry_catchesZipSlip() {
        assertTrue(FilesCore.unsafeEntry("../../etc/passwd"))
        assertTrue(FilesCore.unsafeEntry("/system/bin/sh"))
        assertTrue(FilesCore.unsafeEntry("a/../../b"))
        assertTrue(FilesCore.unsafeEntry("a\\..\\b"))
        assertFalse(FilesCore.unsafeEntry("a/b..c/d"))
        assertFalse(FilesCore.unsafeEntry("system/"))
    }

    @Test
    fun paths_joinParentName() {
        assertEquals("/a", FilesCore.join("/", "a"))
        assertEquals("/sdcard/a", FilesCore.join("/sdcard/", "a"))
        assertEquals("/", FilesCore.parent("/sdcard"))
        assertEquals("/sdcard", FilesCore.parent("/sdcard/Download/"))
        assertEquals("Download", FilesCore.baseName("/sdcard/Download/"))
        assertFalse(FilesCore.validName("a/b"))
        assertFalse(FilesCore.validName(".."))
        assertTrue(FilesCore.validName("new folder"))
    }
}
