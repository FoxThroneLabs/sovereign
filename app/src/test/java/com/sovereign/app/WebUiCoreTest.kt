package com.sovereign.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WebUiCoreTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun sh(command: String): Pair<Int, String> {
        val p = ProcessBuilder("sh", "-c", command).start()
        val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
        return p.waitFor() to out
    }

    @Test
    fun find_onlyModulesThatCanBeOpened() {
        val adb = tmp.newFolder("adb")
        fun module(id: String, vararg files: String) = files.forEach { File(adb, "$id/$it").apply { parentFile!!.mkdirs(); writeText("x") } }
        module("page", "webroot/index.html")
        module("off", "webroot/index.html", "disable")
        module("going", "webroot/index.html", "remove")
        module("plain", "module.prop")
        module("empty", "webroot/readme.txt")
        val (code, out) = sh(WebUiCore.FIND_COMMAND.replace(WebUiCore.MAGISK_MODULES, adb.path))
        assertEquals(0, code)
        assertEquals("${adb.path}/page", out.trim())
    }

    @Test
    fun parseFound_ownEngineWinsAndOddLinesAreIgnored() {
        val out = "/data/adb/modules/a\n/data/adb/modules/b\n${ModuleEngine.MODULES_DIR}/b\n/data/adb/modules/*\n/sdcard/c\n/data/adb/modules/bad id\n"
        assertEquals(mapOf("a" to false, "b" to true), WebUiCore.parseFound(out))
        assertTrue(WebUiCore.parseFound("").isEmpty())
    }

    @Test
    fun fileFor_staysInWebroot() {
        assertEquals("index.html", WebUiCore.fileFor("/"))
        assertEquals("index.html", WebUiCore.fileFor(null))
        assertEquals("sub/index.html", WebUiCore.fileFor("/sub/"))
        assertEquals("a b/it's.js", WebUiCore.fileFor("/a b/it's.js"))
        assertEquals("..a/b..", WebUiCore.fileFor("/..a/b.."))
        for (bad in listOf("/../module.prop", "/a/../../x", "/..", "/a\u0000b", "/a\nb")) assertNull(bad, WebUiCore.fileFor(bad))
    }

    @Test
    fun readCommand_servesFilesAndRefusesLinksOut() {
        val root = tmp.newFolder("it's a module", "webroot")
        File(root, "x y.txt").writeText("hello")
        File(root.parentFile, "secret").writeText("no")
        File(tmp.root, "it's a module/webroot-other").mkdirs()
        sh("ln -s ../secret '${root.path.replace("'", "'\\''")}/out'; ln -s 'x y.txt' '${root.path.replace("'", "'\\''")}/in'")
        assertEquals(0 to "hello", sh(WebUiCore.readCommand(root.path, "x y.txt")))
        assertEquals(0 to "hello", sh(WebUiCore.readCommand(root.path, "in")))
        assertEquals(WebUiCore.NOT_FOUND to "", sh(WebUiCore.readCommand(root.path, "out")))
        assertEquals(WebUiCore.NOT_FOUND to "", sh(WebUiCore.readCommand(root.path, "missing")))
        assertEquals(WebUiCore.NOT_FOUND to "", sh(WebUiCore.readCommand(root.path, "a/b/c")))
    }

    @Test
    fun withOptions_quotesValuesAndDropsBadNames() {
        val c = WebUiCore.withOptions("pwd; echo \"\$A\"", """{"cwd":"/","env":{"A":"x'; echo hacked; '","B C":"1","D;id":"2"}}""")
        assertEquals(0 to "/\nx'; echo hacked; '\n", sh(c))
        // Quotes, backticks and backslashes stay as they are; \$NAME is filled in, as KernelSU does.
        val kept = WebUiCore.withOptions("printf '%s' \"\$A\"", """{"cwd":"/","env":{"A":"a \"b\" `c` \\ ${'$'}PWD"}}""")
        assertEquals(0 to "a \"b\" `c` \\ /", sh(kept))
        assertFalse(c.contains("B C"))
        assertFalse(c.contains("D;id"))
        for (none in listOf(null, "", "{}", "undefined", "[1]")) assertEquals("ls", WebUiCore.withOptions("ls", none))
        assertEquals(1, sh(WebUiCore.withOptions("echo wrong place", """{"cwd":"/no/such"}""")).first)
    }

    @Test
    fun spawnCommand_joinsArguments() {
        assertEquals("ls -l /data", WebUiCore.spawnCommand("ls", """["-l","/data"]"""))
        assertEquals("ls", WebUiCore.spawnCommand("ls", "[]"))
        assertEquals("ls", WebUiCore.spawnCommand("ls", null))
    }

    @Test
    fun rootCommand_keepsTheCommandWhole() {
        // Without "--" Android's nsenter stops at "Unknown option 'c'" and nothing runs as root.
        assertTrue(WebUiCore.rootCommand("x").contains("nsenter -t 1 -m -- sh -c"))
        assertEquals(3 to "it's \$5\n", sh(WebUiCore.rootCommand("echo 'it'\\''s \$5'; exit 3")))
    }

    @Test
    fun jsCall_cannotBreakOut() {
        val s = WebUiCore.jsCall("cb", 0, "a\"); alert(1); (\"\n</script>")
        assertTrue(s, s.contains("""cb(0,"a\"); alert(1); (\"\n<\/script>")"""))
    }

    @Test
    fun moduleInfo_fixedFieldsWin() {
        val o = JSONObject(WebUiCore.moduleInfo("real", "/data/adb/modules/real", "id=fake\nname=My module\nversionCode=7\n#x=y"))
        assertEquals("real", o.getString("id"))
        assertEquals("My module", o.getString("name"))
        assertEquals("/data/adb/modules/real", o.getString("moduleDir"))
        assertFalse(o.has("#x"))
    }

    @Test
    fun types() {
        assertEquals("text/javascript", WebUiCore.typeOf("assets/index-3.a1.JS"))
        assertEquals("text/html", WebUiCore.typeOf("index.html"))
        assertEquals("application/octet-stream", WebUiCore.typeOf("v1.2/LICENSE"))
    }

    @Test
    fun lane_backgroundJobDoesNotHoldTheAnswer() {
        val lane = ProcessLane { ProcessBuilder("sh", "-c", it).start() }
        val out = mutableListOf<String>()
        val t = System.nanoTime()
        assertEquals(0, lane.run("sleep 5 & echo started", { synchronized(out) { out.add(it) } }, { }))
        assertTrue((System.nanoTime() - t) / 1_000_000 < 3000)
        assertEquals(listOf("started"), out)
        lane.close()
        assertNull(lane.run("echo late", { }, { }))
    }
}
