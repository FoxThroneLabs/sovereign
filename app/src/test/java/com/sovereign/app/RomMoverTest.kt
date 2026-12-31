package com.sovereign.app

import com.sovereign.app.MoverCore.Kind
import com.sovereign.app.MoverCore.Why
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RomMoverTest {
    private val old = MoverCore.Phone("panther", "Google Pixel 7", "AuroraOSP", 37)
    private val sha = "ab".repeat(32)
    private val part = PartsCore.Id("com.shop", "com.ads.Tracker\$Inner")
    private val font = MoverCore.Module("font", "Font", "v1", on = true, zygisk = false, romFiles = false, files = 4, sha256 = sha)
    private val ui = MoverCore.Module("ui", "New look", "", on = false, zygisk = true, romFiles = true, files = 9, sha256 = sha)
    private val setup = MoverCore.Setup(
        old, 1_798_000_000_000,
        grants = listOf(MoverCore.Grant("com.files", true, "aa"), MoverCore.Grant("com.game", false, "bb")), adbRoot = true,
        hidden = setOf("com.bank"), hideOn = true, zygisk = true, modules = listOf(font, ui),
        scripts = listOf(MoverCore.Script("mine", true, "echo \"é\"\n"), MoverCore.Script("off", false, "true\n")), scriptsOff = true,
        ready = mapOf(DefaultsCore.APPS to "com.bloat\n", DefaultsCore.LOGS to ""),
        firewall = mapOf("com.game" to FirewallCore.Rule("com.game", wifi = false, data = true)),
        parts = setOf(part), appSettings = mapOf("com.shop" to AppSettingsCore.Rule(rate = 60)),
        labels = mapOf("com.files" to "Files", "com.bank" to "Bank"),
    )
    private val apps = listOf("com.files" to "aa", "com.game" to "bb", "com.bank" to "", "com.shop" to "").toMap()
    private fun here(phone: MoverCore.Phone = old) = MoverCore.Here(phone, apps, partsThere = setOf(part))
    private fun List<MoverCore.Item>.why(kind: Kind, key: String) = first { it.kind == kind && it.key == key }.why

    @Test
    fun aSetupComesBackAsItWas() {
        assertEquals(MoverCore.Read.Ok(setup), MoverCore.parse(MoverCore.toJson(setup)))
        val nothing = MoverCore.Setup(old)
        assertEquals(MoverCore.Read.Ok(nothing), MoverCore.parse(MoverCore.toJson(nothing)))
        assertTrue(nothing.empty)
        assertFalse(setup.empty)
    }

    @Test
    fun otherFilesAreRefused() {
        assertEquals(MoverCore.Read.Bad, MoverCore.parse(""))
        assertEquals(MoverCore.Read.Bad, MoverCore.parse("{}"))
        assertEquals(MoverCore.Read.Bad, MoverCore.parse("""{"kind":"sovereign-settings-backup","version":1}"""))
        assertEquals(MoverCore.Read.Newer, MoverCore.parse(MoverCore.toJson(setup).replace("\"version\": 1,", "\"version\": 2,")))
    }

    @Test
    fun namesThatCouldReachTheShellAreDropped() {
        val evil = "a.b;reboot"
        val s = MoverCore.Setup(
            old, grants = listOf(MoverCore.Grant(evil, true, "")), hidden = setOf(evil, "a'b"),
            modules = listOf(font.copy(id = "../../etc"), font.copy(id = "x y"), font.copy(id = "ok", sha256 = "no"), font.copy(files = 0)),
            scripts = listOf(MoverCore.Script("../x", true, ""), MoverCore.Script(DefaultsCore.LOGS, true, "reboot"), MoverCore.Script("big", true, "x".repeat(70_000))),
            ready = mapOf("x;y" to ""), parts = setOf(PartsCore.Id("a.b", "c;d")),
        )
        val r = MoverCore.parse(MoverCore.toJson(s)) as MoverCore.Read.Ok
        assertTrue(r.setup.empty)
    }

    @Test
    fun onTheSameRomEverythingIsTicked() {
        val p = MoverCore.plan(setup, here())
        assertEquals(14, p.size)
        assertTrue(p.toString(), p.all { it.tick })
        assertEquals("Files", p.first { it.key == "com.files" }.title)
    }

    @Test
    fun whatMayNotFitAnotherRomIsNotTicked() {
        val p = MoverCore.plan(setup, here(old.copy(rom = "crDroid")))
        assertNull(p.why(Kind.MODULE, "font"))
        assertEquals(Why.ROM_FILES, p.why(Kind.MODULE, "ui"))
        assertEquals(Why.FREEZES, p.why(Kind.SCRIPT, DefaultsCore.APPS))
        assertNull(p.why(Kind.SCRIPT, DefaultsCore.LOGS))
        assertTrue(p.first { it.key == "ui" }.can)
        for (m in listOf("font", "ui")) {
            assertEquals(Why.OTHER_ANDROID, MoverCore.plan(setup, here(old.copy(sdk = 36))).why(Kind.MODULE, m))
            assertEquals(Why.OTHER_PHONE, MoverCore.plan(setup, here(old.copy(device = "oriole"))).why(Kind.MODULE, m))
        }
    }

    @Test
    fun anUnnamedRomIsToldApartByItsBuild() {
        val stock = old.copy(rom = "", build = "CP3A.1")
        val s = setup.copy(phone = stock)
        assertNull(MoverCore.plan(s, here(stock)).why(Kind.MODULE, "ui"))
        assertEquals(Why.ROM_FILES, MoverCore.plan(s, here(stock.copy(build = "other"))).why(Kind.MODULE, "ui"))
        // A named ROM may bring an update without becoming another ROM.
        assertNull(MoverCore.plan(setup, here(old.copy(build = "newer"))).why(Kind.MODULE, "ui"))
    }

    @Test
    fun anAppFromAnotherSignerDoesNotGetRootByItself() {
        val p = MoverCore.plan(setup, here().copy(apps = apps + ("com.files" to "cc") + ("com.game" to "cc")))
        assertEquals(Why.OTHER_SIGNER, p.why(Kind.GRANT, "com.files"))
        // Refusing root is safe whoever made the app.
        assertNull(p.why(Kind.GRANT, "com.game"))
    }

    @Test
    fun whatCannotGoBackSaysWhy() {
        val none = MoverCore.plan(setup, here().copy(apps = emptyMap()))
        assertEquals(Why.NOT_INSTALLED, none.why(Kind.GRANT, "com.files"))
        assertFalse(none.first { it.key == "com.files" }.can)
        val gone = MoverCore.plan(setup, here().copy(partsThere = emptySet()))
        assertEquals(Why.GONE, gone.why(Kind.PARTS, "com.shop"))
        val other = MoverCore.plan(setup, here().copy(canGrant = false, canHide = false, canBoot = false))
        assertEquals(Why.NO_GRANTS, other.why(Kind.GRANT, MoverCore.ADB))
        assertEquals(Why.NO_HIDE, other.why(Kind.HIDE, "com.bank"))
        assertEquals(setOf(Why.NO_BOOT), other.filter { it.kind == Kind.MODULE || it.kind == Kind.SCRIPT || it.kind == Kind.FIREWALL }.map { it.why }.toSet())
    }

    @Test
    fun afterARestoreAllOfItIsThere() {
        val h = here().copy(
            grants = mapOf("com.files" to true, "com.game" to false), adbRoot = true, hidden = setup.hidden, zygisk = true,
            modules = setOf("font", "ui"), scripts = setup.scripts.associateBy { it.name }, ready = setup.ready.keys,
            firewall = setup.firewall, partsOff = setOf(part), appSettings = setup.appSettings,
        )
        assertEquals(setOf(Why.ALREADY), MoverCore.plan(setup, h).map { it.why }.toSet())
        val changed = h.copy(scripts = mapOf("mine" to MoverCore.Script("mine", true, "other\n")))
        assertEquals(Why.REPLACES, MoverCore.plan(setup, changed).why(Kind.SCRIPT, "mine"))
    }

    @Test
    fun aDamagedFileIsRefused() {
        val tar = "module".toByteArray()
        val real = RescueCore.pump(ByteArrayInputStream(tar), null)
        fun zip(json: String, body: ByteArray?) = ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { z ->
                if (body != null) { z.putNextEntry(ZipEntry("modules/font.tar")); z.write(body); z.closeEntry() }
                z.putNextEntry(ZipEntry(MoverCore.MANIFEST)); z.write(json.toByteArray()); z.closeEntry()
            }
        }.toByteArray()
        fun read(b: ByteArray) = MoverCore.read(ByteArrayInputStream(b))
        val s = setup.copy(modules = listOf(font.copy(sha256 = real)))
        val json = MoverCore.toJson(s)
        assertEquals(MoverCore.Read.Ok(s), read(zip(json, tar)))
        assertEquals(MoverCore.Read.Bad, read(zip(json, "modulf".toByteArray())))
        assertEquals(MoverCore.Read.Bad, read(zip(json, null)))
        assertEquals(MoverCore.Read.Bad, read("no zip".toByteArray()))
        // A module that failed to save is in the zip but not in the list.
        assertEquals(MoverCore.Read.Ok(s.copy(modules = emptyList())), read(zip(MoverCore.toJson(s.copy(modules = emptyList())), tar)))
    }

    /** The real commands, with /data/adb moved to a folder of the test. */
    @Test
    fun aModuleGoesThroughTheCommands() {
        val root = Files.createTempDirectory("mover").toFile()
        try {
            fun sh(cmd: String, input: ByteArray = ByteArray(0)): Pair<Int, ByteArray> {
                val p = ProcessBuilder("sh", "-c", cmd.replace("/data/adb", root.path)).start()
                p.outputStream.use { it.write(input) }
                val out = p.inputStream.readBytes()
                return p.waitFor() to out
            }
            fun file(path: String, text: String = "x") = File(root, path).apply { parentFile!!.mkdirs(); writeText(text) }
            file("modules/look/module.prop", "id=look\nname=Look | feel\nversion=2\n")
            file("modules/look/system/product/overlay/a b.apk")
            file("modules/look/disable", "")
            file("modules/font/module.prop", "id=font\nname=Old\n")
            file("modules/font/update", "")
            file("modules_update/font/module.prop", "id=font\nname=Font\n")
            file("modules_update/font/zygisk/arm64-v8a.so")
            file("modules/leaving/module.prop", "id=leaving\n"); file("modules/leaving/remove", "")
            file("modules/broken/readme")

            fun list() = MoverCore.parseModules(String(sh(MoverCore.listCommand()).second).replace(root.path, "/data/adb"))!!
            val found = list().first.associateBy { it.module.id }
            assertEquals(setOf("look", "font"), found.keys)
            val look = found.getValue("look").module
            assertEquals("Look | feel", look.name)
            assertTrue(look.romFiles && !look.on && !look.zygisk)
            val font = found.getValue("font").module
            assertEquals("Font", font.name)
            // Its own library isn't a part of the ROM.
            assertTrue(font.zygisk && font.on && !font.romFiles)

            val tars = found.values.associate { it.module.id to sh(MoverCore.packCommand(it, emptySet())).second }
            File(root, "modules").deleteRecursively(); File(root, "modules_update").deleteRecursively()
            for (m in listOf(look, font)) {
                assertEquals(0, sh(MoverCore.unpackCommand(emptySet()), tars.getValue(m.id)).first)
                assertEquals("@@OK", String(sh(MoverCore.placeCommand(m, relabel = false)).second).trim())
            }
            assertEquals("x", File(root, "modules/look/system/product/overlay/a b.apk").readText())
            assertTrue(File(root, "modules/look/disable").exists())
            assertFalse(File(root, "modules/font/disable").exists() || File(root, "modules/font/update").exists())
            assertFalse(File(root, "sovereign/mover").exists())

            // One that is there stays as it is, and one that isn't whole doesn't go in.
            file("modules/look/mark")
            sh(MoverCore.unpackCommand(emptySet()), tars.getValue("look"))
            assertEquals("", String(sh(MoverCore.placeCommand(look, relabel = false)).second).trim())
            assertTrue(File(root, "modules/look/mark").exists())
            File(root, "modules/font").deleteRecursively()
            sh(MoverCore.unpackCommand(emptySet()), tars.getValue("font"))
            assertEquals("", String(sh(MoverCore.placeCommand(font.copy(files = font.files + 1), relabel = false)).second).trim())
            assertFalse(File(root, "modules/font").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun aListThatStopsHalfWayIsNoList() = assertNull(MoverCore.parseModules("@@M|a|1|0|0|3|/data/adb/modules|\n"))
}
