package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Test

class WebUiSaveTest {
    @Test
    fun namesArePlainFileNames() {
        fun name(asked: String, ext: String? = null) = WebUiSave.cleanName(asked, ext)
        assertEquals("log.txt", name("log.txt", "txt"))
        assertEquals("backup.tar.gz", name("backup.tar.gz", "bin"))
        assertEquals("_.._etc_passwd", name("../../etc/passwd").removePrefix("."))
        assertEquals("a_b_c.json", name("a/b\\c", "json"))
        assertEquals("download", name(""))
        assertEquals("download.txt", name(" .. ", "txt"))
        assertEquals("hidden", name(".hidden"))
        assertEquals("é🦊.txt", name("é🦊.txt"))
        assertEquals("a".repeat(100) + ".txt", name("a".repeat(300) + ".txt"))
    }
}
