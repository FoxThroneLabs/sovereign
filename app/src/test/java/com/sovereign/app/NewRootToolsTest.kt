package com.sovereign.app

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** USB typing, Crash Catcher and the wakelock blocker. */
class NewRootToolsTest {

    // ---- USB typing ----

    /** What a computer with [l] makes of the reports. */
    private fun decode(l: UsbKeysCore.Layout, reports: List<ByteArray>): String {
        val out = StringBuilder()
        var waiting = false
        for (r in reports) {
            val usage = r[2].toInt() and 0xff
            if (usage == 0) continue
            val row = when (r[0].toInt()) { 0 -> l.plain; UsbKeysCore.SHIFT -> l.shift; UsbKeysCore.ALT_GR -> l.altGr; else -> error("odd modifier") }
            when (usage) {
                0x2c -> if (waiting) waiting = false else out.append(' ')
                0x2b -> out.append('\t')
                0x28 -> out.append('\n')
                else -> { val c = row[UsbKeysCore.USAGES.indexOf(usage)]; out.append(c); waiting = c in l.dead }
            }
        }
        return out.toString()
    }

    @Test
    fun everyLayoutTypesBackTheSameText() {
        assertEquals(UsbKeysCore.USAGES.size, UsbKeysCore.USAGES.distinct().size)
        for (l in UsbKeysCore.LAYOUTS) {
            for (row in listOf(l.plain, l.shift, l.altGr)) assertTrue(l.id, row.length <= UsbKeysCore.USAGES.size)
            val all = (l.plain + l.shift + l.altGr).filter { it != ' ' }.toList().distinct().joinToString("")
            for (text in listOf(all, all.reversed(), "aa  bb\tcc\n", UsbKeysCore.testLine(l))) {
                assertEquals(l.id, text, decode(l, UsbKeysCore.reports(l, text)!!))
            }
        }
    }

    @Test
    fun everyNormalPasswordCharacterIsThereOrRefused() {
        val refused = mapOf("fr" to "`~", "es" to "~", "tr" to "^`~")
        for (l in UsbKeysCore.LAYOUTS) {
            val ascii = (33..126).map { it.toChar() }.joinToString("")
            assertEquals(l.id, refused[l.id].orEmpty().toSet(), UsbKeysCore.missing(l, ascii).toSet())
        }
        val fr = UsbKeysCore.layout("fr")
        // Half a password is worse than none.
        assertNull(UsbKeysCore.reports(fr, "abc~def"))
        assertNull(UsbKeysCore.reports(UsbKeysCore.layout("us"), "пароль"))
    }

    @Test
    fun knownKeysOfRealKeyboards() {
        fun k(id: String, c: Char) = UsbKeysCore.key(UsbKeysCore.layout(id), c)!!.let { it.usage to it.mod }
        assertEquals(0x04 to 0, k("us", 'a'))
        assertEquals(0x36 to 2, k("us", '<'))
        assertEquals(0x31 to 0, k("us", '\\'))
        assertEquals(0x1f to 2, k("us", '@'))
        assertEquals(0x34 to 2, k("gb", '@'))
        assertEquals(0x1d to 0, k("de", 'y'))
        assertEquals(0x14 to 0x40, k("de", '@'))
        assertEquals(0x2d to 0x40, k("de", '\\'))
        assertEquals(0x14 to 0, k("fr", 'a'))
        assertEquals(0x1e to 2, k("fr", '1'))
        assertEquals(0x33 to 0, k("fr", 'm'))
        assertEquals(0x1f to 0x40, k("es", '@'))
        assertEquals(0x87 to 0, k("br", '/'))
        assertEquals(0x34 to 0, k("tr", 'i'))
        assertTrue(UsbKeysCore.key(UsbKeysCore.layout("br"), '~')!!.dead)
        val a = UsbKeysCore.reports(UsbKeysCore.layout("us"), "A")!!
        assertArrayEquals(byteArrayOf(2, 0, 4, 0, 0, 0, 0, 0), a[0])
        assertArrayEquals(ByteArray(8), a[1])
    }

    @Test
    fun layoutGuess() {
        assertEquals("us", UsbKeysCore.guess("en", "US"))
        assertEquals("gb", UsbKeysCore.guess("en", "GB"))
        assertEquals("br", UsbKeysCore.guess("pt", "BR"))
        assertEquals("us", UsbKeysCore.guess("pt", "PT"))
        assertEquals("de", UsbKeysCore.guess("de", "AT"))
        assertEquals("us", UsbKeysCore.guess("ru", "RU"))
        assertEquals("us", UsbKeysCore.layout(null).id)
    }

    @Test
    fun keyboardScriptSaysNoWithoutUsbSupport() {
        val dir = createTempDir()
        try {
            val p = ProcessBuilder("sh", "src/main/assets/usb/keyboard.sh").redirectErrorStream(true)
                .apply { environment()["SOV_GADGET"] = "$dir/none"; environment()["SOV_UDC"] = "$dir/none" }.start()
            p.outputStream.close()
            assertEquals("@@none", p.inputStream.bufferedReader().readText().trim())
            assertEquals(2, p.waitFor())
        } finally { dir.deleteRecursively() }
    }

    // ---- Crash Catcher ----

    private val crash = """
        SystemUptimeMs: 91503
        Process: com.example.app:remote
        PID: 12079
        Package: com.example.app v132930 (C.9.x (beta))
        Foreground: No

        java.lang.RuntimeException: Unable to start receiver com.example.R
        	at android.app.ActivityThread.handleReceiver(ActivityThread.java:5396)
        Caused by: java.lang.IllegalStateException: first
        	at com.example.A.b(Unknown Source:3)
        Caused by: java.lang.SecurityException: not yours: really
        	... 9 more
    """.trimIndent()

    private val freeze = "Process: com.slow\nPackage: com.slow v7 (7.0)\nSubject: Input dispatching timed out (Main)\n\nCPU usage"

    @Test
    fun crashRecordsAreRead() {
        val e = CrashCore.parse("data_app_crash@1798424885154.txt", crash)!!
        assertEquals("com.example.app", e.pkg)
        assertEquals("C.9.x (beta)", e.version)
        assertEquals(1798424885154L, e.time)
        assertEquals("java.lang.SecurityException: not yours: really", e.reason)
        assertEquals(CrashCore.Why.NOT_ALLOWED, CrashCore.why(e))
        val f = CrashCore.parse("system_app_anr@5.txt.gz", freeze)!!
        assertEquals("Input dispatching timed out (Main)", f.reason)
        assertEquals(CrashCore.Why.FROZE, CrashCore.why(f))
        assertEquals("system_server", CrashCore.parse("system_server_crash@5.txt", "Build: x\n\njava.lang.OutOfMemoryError: no")!!.pkg)
        assertNull(CrashCore.parse("SYSTEM_BOOT@5.txt", crash))
        assertFalse(CrashCore.validName("data_app_crash@5.txt;reboot"))
        assertFalse(CrashCore.validName("../data_app_crash@5.txt"))
    }

    @Test
    fun crashReasonsNameTheRealCause() {
        fun crashed(body: String) = CrashCore.parse("system_app_crash@5.txt", "Process: a.b\n\n$body")!!
        val refused = crashed("java.lang.RuntimeException: Unable to start receiver a.b.C\n\tat x\nCaused by: java.lang.SecurityException: needs a permission\n\tat y\nCaused by: android.os.RemoteException: Remote stack trace:\n\tat z")
        assertEquals("java.lang.SecurityException: needs a permission", refused.reason)
        assertEquals(CrashCore.Why.NOT_ALLOWED, CrashCore.why(refused))
        val direct = crashed("java.lang.SecurityException: no\n\tat y\nCaused by: android.os.RemoteException: Remote stack trace:")
        assertEquals("java.lang.SecurityException: no", direct.reason)
        assertEquals(CrashCore.Why.ANDROID, CrashCore.why(crashed("android.os.DeadSystemRuntimeException: android.os.DeadSystemException")))
        assertEquals(CrashCore.Why.NOT_ALLOWED, CrashCore.why(crashed("android.app.BackgroundServiceStartNotAllowedException: Not allowed to start service")))
        assertEquals(CrashCore.Why.OWN_MISTAKE, CrashCore.why(crashed("java.io.IOException: Unable to create parent directories of /data/data/a.b/files")))
        val slow = CrashCore.parse("data_app_anr@5.txt", "Process: a.b\nSubject: Process ProcessRecord{b61fec9 23692:a.b/u0a737} failed to complete startup\n")!!
        assertEquals("Process a.b failed to complete startup", slow.reason)
    }

    @Test
    fun crashRecordsComeThroughTar() {
        val dir = createTempDir()
        try {
            File(dir, "data_app_crash@20.txt").writeText(crash)
            File(dir, "data_app_anr@30.txt.gz").writeBytes(ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write((freeze + "x".repeat(300_000)).toByteArray()) } }.toByteArray())
            // A plain one with a .gz name.
            File(dir, "data_app_anr@25.txt.gz").writeText(freeze)
            File(dir, "SYSTEM_BOOT@40.txt").writeText("no")
            File(dir, "data_app_crash@1.txt").writeText("")
            fun run() = ProcessBuilder("sh", "-c", CrashCore.LIST_COMMAND.replace(CrashCore.DIR, dir.path)).start().inputStream.use(CrashCore::readTar)
            assertEquals(listOf(30L, 25L, 20L), run().map { it.time })
            dir.listFiles()!!.forEach { it.delete() }
            assertEquals(emptyList<CrashCore.Entry>(), run())
        } finally { dir.deleteRecursively() }
    }

    // ---- Wakelock blocker ----

    @Test
    fun awakeTimesAreCountedOnce() {
        val t = WakeCore.parse("""
            9,10100,l,awl,60000,1000
            9,10100,l,wl,a,0,f,0,0,0,0,50000,p,1,0,0,0,0,bp,1,0,0,0,0,w,0,0,0,0
            9,10100,l,wl,b,0,f,0,0,0,0,40000,p,1,0,0,0,0,bp,1,0,0,0,0,w,0,0,0,0
            9,10200,l,awl,0,0
            9,10200,l,wl,x,0,f,0,0,0,0,1597,p,1,0,4287,7846,7846,bp,1,0,4287,7846,0,w,0,0,0,0
            9,10300,l,wl,y,0,f,0,0,0,0,0,p,0,0,0,0,0,bp,0,0,0,0,0,w,0,0,0,0
            Error: exit 1
        """.trimIndent())
        assertEquals(mapOf(10100 to 60000L, 10200 to 1597L), t)
    }

    @Test
    fun partsOfTheSystemShareOneLine() {
        fun a(pkg: String, uid: Int, can: Boolean = false) = WakeBlock.App(pkg, pkg, uid, 5, false, can, !can)
        val out = WakeBlock.oneLineEach(listOf(a("com.long.part", 1000), a("android", 1000), a("com.x", 10001, true), a("com.y", 10001, true), a("com.bb", 10002), a("com.b", 10002)))
        assertEquals(listOf("com.x", "com.y", "android", "com.b"), out.map { it.pkg })
    }

    @Test
    fun blockingUsesTheLimitThatWorks() {
        val on = WakeCore.command("com.a", 0, block = true, exempt = true, old = false)
        assertTrue(on.startsWith("cmd appops set --user 0 com.a RUN_ANY_IN_BACKGROUND ignore && "))
        assertTrue(on.contains("deviceidle whitelist -com.a"))
        assertFalse(on.contains("WAKE_LOCK"))
        assertTrue(on.contains("stop-app --user 0 com.a"))
        assertFalse(WakeCore.command("com.a", 0, block = false, exempt = false, old = false).contains("stop-app"))
        val off = WakeCore.command("com.a", 10, block = false, exempt = true, old = true)
        assertTrue(off.contains("--user 10 com.a RUN_IN_BACKGROUND default"))
        assertTrue(off.contains("deviceidle whitelist +com.a"))
        assertEquals(setOf("com.a.b"), WakeCore.parseBlocked("com.a.b\nNo operations.\n"))
        assertEquals(setOf("com.u"), WakeCore.parseExempt("system,com.s,1000\nuser,com.u,10100\n"))
        assertNotNull(on)
    }
}
