package com.sovereign.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BootAnimCoreTest {

    @Test
    fun parseDesc_typical() {
        val d = BootAnimCore.parseDesc("1080 2400 30\np 1 0 part0\nc 0 0 part1 #000000\n")!!
        assertEquals(1080, d.width)
        assertEquals(2400, d.height)
        assertEquals(30, d.fps)
        assertEquals(listOf("part0", "part1"), d.parts.map { it.folder })
        assertEquals('c', d.parts[1].type)
    }

    @Test
    fun parseDesc_skipsExtrasAndBlankLines() {
        val d = BootAnimCore.parseDesc("\n# comment\n1440 3120 60 0\ndynamic_colors part1 #FFF #000 #111 #222\nf 0 0 part1/ 10\n")!!
        assertEquals(60, d.fps)
        assertEquals(listOf("part1"), d.parts.map { it.folder })
    }

    @Test
    fun parseDesc_rejectsBroken() {
        assertNull(BootAnimCore.parseDesc(""))
        assertNull(BootAnimCore.parseDesc("hello world"))
        assertNull(BootAnimCore.parseDesc("1080 2400 30\n"))          // no parts
        assertNull(BootAnimCore.parseDesc("0 2400 30\np 1 0 part0"))  // zero size
        assertNull(BootAnimCore.parseDesc("1080 2400 30\np 1 0 ../etc")) // escape attempt only
    }

    @Test
    fun prefixAndNested() {
        assertEquals("", BootAnimCore.findPrefix(listOf("desc.txt", "part0/00.png")))
        assertEquals("anim/", BootAnimCore.findPrefix(listOf("anim/desc.txt", "anim/part0/00.png")))
        assertEquals("", BootAnimCore.findPrefix(listOf("x/desc.txt", "desc.txt")))
        assertNull(BootAnimCore.findPrefix(listOf("__MACOSX/desc.txt", "part0/a.png")))
        assertEquals("bootanimation.zip",
            BootAnimCore.findNested(listOf("META-INF/com/google/android/update-binary", "bootanimation.zip")))
        assertEquals("system/media/bootanimation.zip",
            BootAnimCore.findNested(listOf("system/media/bootanimation.zip")))
        assertNull(BootAnimCore.findNested(listOf("foo.zip")))
    }

    @Test
    fun framesAndFirstFrame() {
        val d = BootAnimCore.parseDesc("1080 2400 30\np 1 0 part0\np 0 0 part1")!!
        val names = listOf("a/desc.txt", "a/part0/", "a/part0/002.png", "a/part0/001.png", "a/part0/.DS_Store",
            "a/part1/000.jpg", "a/audio.wav")
        val per = BootAnimCore.framesPerPart(d, names, "a/")
        assertEquals(2, per["part0"])
        assertEquals(1, per["part1"])
        assertEquals("a/part0/001.png", BootAnimCore.firstFrame(d, names, "a/"))
        val missing = BootAnimCore.framesPerPart(BootAnimCore.parseDesc("1 1 1\np 1 0 nope")!!, names, "a/")
        assertEquals(0, missing["nope"])
    }

    @Test
    fun junk() {
        assertTrue(BootAnimCore.isJunk("__MACOSX/part0/._1.png"))
        assertTrue(BootAnimCore.isJunk("part0/.DS_Store"))
        assertFalse(BootAnimCore.isJunk("part0/001.png"))
    }

    @Test
    fun scripts() {
        val s = BootAnimCore.PFD_SCRIPT
        assertTrue(s.startsWith("#!/system/bin/sh\n"))
        assertTrue(s.contains(BootAnimCore.SCRIPT_TAG))
        assertTrue(s.contains("[ -f ${BootAnimCore.GUARD_TRIPPED} ] && exit 0"))
        assertTrue(s.contains("mount -o bind \"\$F\" \"\$t\""))
        assertTrue(s.contains("[ ! -L \"\$t\" ]"))
        // LineageOS-based ROMs play /data/misc/bootanim first: covered, and checked first.
        assertEquals("/data/misc/bootanim/bootanimation.zip", BootAnimCore.TARGETS.first())
        assertTrue(s.contains("for t in /data/misc/bootanim/bootanimation.zip /product/media/bootanimation.zip"))
        // Restarts an animation that already started (it opens its file once), never after boot.
        assertTrue(s.contains("[ \"\$(getprop service.bootanim.exit)\" != 1 ]"))
        assertTrue(s.indexOf("stop bootanim") > s.indexOf("mount -o bind"))
        assertTrue(s.trimEnd().endsWith("exit 0"))
        // Paths with a quote are quoted safely.
        assertTrue(BootAnimCore.installCommand("/data/x'y.zip").contains("cp '/data/x'\\''y.zip' "))
        assertTrue(BootAnimCore.installCommand("/a").trimEnd().endsWith("echo @@OK"))
        assertTrue(BootAnimCore.removeCommand().contains("rm -rf ${BootAnimCore.DIR};"))
        assertTrue(BootAnimCore.playCommand(99).contains("sleep 30;"))
    }
}
