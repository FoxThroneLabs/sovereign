package com.sovereign.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * ROM Mover (root): the root setup in one file, to put back after another ROM was
 * flashed. The file is a zip: "modules/<id>.tar" for each module and, last,
 * "setup.json" with everything else and the checksum of each module.
 *
 * Apps are kept by package name, never by uid: Android hands out new uids. Not in the
 * file: apps and their data, the Vault, keys, and temporary grants.
 */
object MoverCore {
    const val KIND = "sovereign-rom-setup"
    const val VERSION = 1
    const val MANIFEST = "setup.json"
    const val STAGE = "/data/adb/sovereign/mover"
    private const val MODULES = MagiskModuleEngine.MODULES_DIR
    private const val UPDATES = "/data/adb/modules_update"

    /** [rom] is empty on a ROM Sovereign doesn't know by name, the maker's own included; then [build] tells them apart. */
    data class Phone(val device: String, val model: String, val rom: String, val sdk: Int, val build: String = "")

    data class Grant(val pkg: String, val allow: Boolean, val cert: String)

    /** [files] counts what is in the tar. [romFiles]: it swaps apps, libraries or other parts made for one ROM. */
    data class Module(
        val id: String, val name: String, val version: String, val on: Boolean,
        val zygisk: Boolean, val romFiles: Boolean, val files: Int, val sha256: String = "",
    ) {
        val entry get() = "modules/$id.tar"
    }

    data class Script(val name: String, val on: Boolean, val text: String)

    data class Setup(
        val phone: Phone, val madeMs: Long = 0,
        val grants: List<Grant> = emptyList(), val adbRoot: Boolean = false,
        val hidden: Set<String> = emptySet(), val hideOn: Boolean = false,
        val zygisk: Boolean = false, val modules: List<Module> = emptyList(),
        val scripts: List<Script> = emptyList(), val scriptsOff: Boolean = false,
        /** Ready-made boot scripts that were on, with their choices. */
        val ready: Map<String, String> = emptyMap(),
        val firewall: Map<String, FirewallCore.Rule> = emptyMap(),
        val parts: Set<PartsCore.Id> = emptySet(),
        val appSettings: Map<String, AppSettingsCore.Rule> = emptyMap(),
        /** Names of the apps above, for those that aren't installed when the file is opened. */
        val labels: Map<String, String> = emptyMap(),
    ) {
        val empty get() = count.values.sum() == 0
        val count: Map<Kind, Int>
            get() = linkedMapOf(
                Kind.GRANT to grants.size + (if (adbRoot) 1 else 0), Kind.HIDE to hidden.size,
                Kind.MODULE to modules.size + (if (zygisk) 1 else 0), Kind.SCRIPT to scripts.size + ready.size, Kind.FIREWALL to firewall.size,
                Kind.PARTS to parts.distinctBy { it.pkg }.size, Kind.APPSET to appSettings.size,
            )
    }

    enum class Kind { GRANT, HIDE, FIREWALL, PARTS, APPSET, SCRIPT, MODULE }

    // ---- the file ----

    fun toJson(s: Setup): String = JSONObject().apply {
        put("kind", KIND); put("version", VERSION); put("made", s.madeMs)
        put("phone", JSONObject().put("device", s.phone.device).put("model", s.phone.model).put("rom", s.phone.rom).put("sdk", s.phone.sdk).put("build", s.phone.build))
        put("grants", JSONArray(s.grants.map { JSONObject().put("app", it.pkg).put("allow", it.allow).put("cert", it.cert) }))
        put("adbRoot", s.adbRoot); put("hidden", JSONArray(s.hidden.sorted())); put("hideOn", s.hideOn); put("zygisk", s.zygisk)
        put("modules", JSONArray(s.modules.map {
            JSONObject().put("id", it.id).put("name", it.name).put("version", it.version).put("on", it.on)
                .put("zygisk", it.zygisk).put("romFiles", it.romFiles).put("files", it.files).put("sha256", it.sha256)
        }))
        put("scripts", JSONArray(s.scripts.map { JSONObject().put("name", it.name).put("on", it.on).put("text", it.text) }))
        put("scriptsOff", s.scriptsOff)
        put("ready", JSONObject(s.ready))
        put("firewall", FirewallCore.serialize(s.firewall.values))
        put("parts", JSONArray(s.parts.map { it.toString() }.sorted()))
        put("appSettings", JSONArray(AppSettingsCore.serialize(s.appSettings).sorted()))
        put("labels", JSONObject(s.labels))
    }.toString(1)

    sealed class Read {
        data class Ok(val setup: Setup) : Read()
        /** Made by a later Sovereign that keeps something this one doesn't know. */
        data object Newer : Read()
        data object Bad : Read()
    }

    private val SHA = Regex("^[0-9a-f]{64}$")

    /** Every name in it ends up in a root command, so anything that isn't a plain name is left out. */
    fun parse(text: String): Read = try {
        val o = JSONObject(text)
        fun <T> list(key: String, f: (JSONObject) -> T?): List<T> =
            o.optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(f) } }.orEmpty()
        fun words(key: String): List<String> = o.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        fun map(key: String): Map<String, String> =
            o.optJSONObject(key)?.let { m -> m.keys().asSequence().associateWith { m.optString(it) } }.orEmpty()
        val p = o.optJSONObject("phone")
        when {
            o.optString("kind") != KIND || p == null -> Read.Bad
            o.optInt("version") > VERSION -> Read.Newer
            else -> Read.Ok(Setup(
                Phone(p.optString("device"), p.optString("model"), p.optString("rom"), p.optInt("sdk"), p.optString("build")), o.optLong("made"),
                grants = list("grants") { g ->
                    Grant(g.optString("app"), g.optBoolean("allow"), g.optString("cert")).takeIf { FirewallCore.validPackage(it.pkg) }
                }.distinctBy { it.pkg },
                adbRoot = o.optBoolean("adbRoot"),
                hidden = words("hidden").filter(FirewallCore::validPackage).toSet(), hideOn = o.optBoolean("hideOn"),
                zygisk = o.optBoolean("zygisk"),
                modules = list("modules") { m ->
                    Module(
                        m.optString("id"), m.optString("name"), m.optString("version"), m.optBoolean("on"),
                        m.optBoolean("zygisk"), m.optBoolean("romFiles"), m.optInt("files"), m.optString("sha256"),
                    ).takeIf { ModuleEngine.validModuleId(it.id) && it.files > 0 && SHA.matches(it.sha256) }
                }.distinctBy { it.id },
                scripts = list("scripts") { s ->
                    Script(s.optString("name"), s.optBoolean("on"), s.optString("text")).takeIf {
                        ScriptsCore.validName(it.name) && it.name !in DefaultsCore.ALL && it.text.toByteArray().size <= ScriptsCore.MAX_BYTES && '\u0000' !in it.text
                    }
                }.distinctBy { it.name },
                scriptsOff = o.optBoolean("scriptsOff"),
                ready = map("ready").filterKeys { it in DefaultsCore.ALL },
                firewall = FirewallCore.parse(o.optString("firewall")),
                parts = words("parts").map { PartsCore.Id(it.substringBefore('/'), it.substringAfter('/', "")) }.filter(PartsCore::valid).toSet(),
                appSettings = AppSettingsCore.parse(words("appSettings")),
                labels = map("labels"),
            ))
        }
    } catch (_: Exception) { Read.Bad }

    // ---- what can go back ----

    /** The phone as it is now. */
    data class Here(
        val phone: Phone,
        /** Installed apps; the signer for those in the file's grants. */
        val apps: Map<String, String>,
        val grants: Map<String, Boolean> = emptyMap(), val adbRoot: Boolean = false, val hidden: Set<String> = emptySet(),
        val zygisk: Boolean = false, val modules: Set<String> = emptySet(),
        val scripts: Map<String, Script> = emptyMap(), val ready: Set<String> = emptySet(),
        val firewall: Map<String, FirewallCore.Rule> = emptyMap(),
        /** Of the file's parts: those the installed apps have, and those that are off already. */
        val partsThere: Set<PartsCore.Id> = emptySet(), val partsOff: Set<PartsCore.Id> = emptySet(),
        val appSettings: Map<String, AppSettingsCore.Rule> = emptyMap(),
        /** This root's grants can be set by Sovereign; it has a hide list; it runs modules and boot scripts. */
        val canGrant: Boolean = true, val canHide: Boolean = true, val canBoot: Boolean = true,
    )

    /** [stops]: it can't go back now. The others are only not ticked, with the reason next to them. */
    enum class Why(val stops: Boolean) {
        ALREADY(true), NOT_INSTALLED(true), GONE(true), NO_GRANTS(true), NO_HIDE(true), NO_BOOT(true),
        OTHER_SIGNER(false), OTHER_PHONE(false), OTHER_ANDROID(false), ROM_FILES(false), FREEZES(false), REPLACES(false),
    }

    data class Item(val kind: Kind, val key: String, val title: String, val why: Why? = null) {
        val can get() = why?.stops != true
        val tick get() = why == null
    }

    const val ADB = "adb"
    const val ZYGISK = "zygisk"

    fun plan(s: Setup, h: Here): List<Item> {
        val otherPhone = s.phone.device != h.phone.device
        val otherRom = otherPhone || s.phone.sdk != h.phone.sdk || s.phone.rom != h.phone.rom ||
            s.phone.rom.isEmpty() && s.phone.build != h.phone.build
        val out = ArrayList<Item>()
        fun app(kind: Kind, pkg: String, why: Why?) {
            out += Item(kind, pkg, s.labels[pkg]?.takeIf { it.isNotBlank() } ?: pkg, if (pkg in h.apps) why else Why.NOT_INSTALLED)
        }
        for (g in s.grants) app(Kind.GRANT, g.pkg, when {
            !h.canGrant -> Why.NO_GRANTS
            h.grants[g.pkg] == g.allow -> Why.ALREADY
            // Another app under the same name must not get root by itself.
            g.allow && g.cert != h.apps[g.pkg] -> Why.OTHER_SIGNER
            else -> null
        })
        if (s.adbRoot) out += Item(Kind.GRANT, ADB, "", if (!h.canGrant) Why.NO_GRANTS else if (h.adbRoot) Why.ALREADY else null)
        for (p in s.hidden) app(Kind.HIDE, p, if (!h.canHide) Why.NO_HIDE else if (p in h.hidden) Why.ALREADY else null)
        for ((p, r) in s.firewall) app(Kind.FIREWALL, p, if (!h.canBoot) Why.NO_BOOT else if (h.firewall[p] == r) Why.ALREADY else null)
        for ((p, ids) in s.parts.groupBy { it.pkg }) {
            val there = ids.filter { it in h.partsThere }
            app(Kind.PARTS, p, if (there.isEmpty()) Why.GONE else if (h.partsOff.containsAll(there)) Why.ALREADY else null)
        }
        for ((p, r) in s.appSettings) app(Kind.APPSET, p, if (h.appSettings[p] == r) Why.ALREADY else null)
        for (x in s.scripts) {
            val now = h.scripts[x.name]
            out += Item(Kind.SCRIPT, x.name, x.name, when {
                !h.canBoot -> Why.NO_BOOT
                now == null -> null
                now.on == x.on && ScriptsCore.cleanText(now.text) == ScriptsCore.cleanText(x.text) -> Why.ALREADY
                else -> Why.REPLACES
            })
        }
        for (id in s.ready.keys) out += Item(Kind.SCRIPT, id, "", when {
            !h.canBoot -> Why.NO_BOOT
            id in h.ready -> Why.ALREADY
            // It switches apps off, and another ROM may need one of them to start.
            id == DefaultsCore.APPS && otherRom -> Why.FREEZES
            else -> null
        })
        if (s.zygisk) out += Item(Kind.MODULE, ZYGISK, "", if (!h.canHide) Why.NO_BOOT else if (h.zygisk) Why.ALREADY else null)
        for (m in s.modules) out += Item(Kind.MODULE, m.id, m.name.ifBlank { m.id }, when {
            !h.canBoot -> Why.NO_BOOT
            m.id in h.modules -> Why.ALREADY
            otherPhone -> Why.OTHER_PHONE
            // Installers pick files for the Android version they run on.
            s.phone.sdk != h.phone.sdk -> Why.OTHER_ANDROID
            m.romFiles && otherRom -> Why.ROM_FILES
            else -> null
        })
        return out.sortedWith(compareBy<Item> { it.kind }.thenBy { it.why != null }.thenBy { it.title.lowercase() })
    }

    // ---- modules ----

    /** Kinds of files a ROM builds for itself; another ROM's copy can keep a phone from starting. */
    private const val ROM_FILES =
        "\\( -name '*.apk' -o -name '*.jar' -o -name '*.so' -o -name '*.odex' -o -name '*.vdex' -o -name '*.oat' -o -name '*.art' " +
            "-o -path '*/etc/selinux/*' -o -path '*/etc/vintf/*' -o -path '*/etc/init/*' -o -path '*/firmware/*' \\)"

    /**
     * "@@M|<id>|<on>|<zygisk>|<romFiles>|<files>|<folder>|<module.prop in base64>", then "@@T|<what tar can do>".
     * An update waiting for the next start is the newer copy, so that one is taken.
     */
    fun listCommand(): String =
        "for d in $MODULES/*/; do d=\${d%/}; i=\${d##*/}; [ -f \"\$d/remove\" ] && continue; s=$UPDATES; [ -f \"\$s/\$i/module.prop\" ] || s=$MODULES; " +
            "[ -f \"\$s/\$i/module.prop\" ] || continue; m=\"\$s/\$i\"; o=1; [ -f \"\$d/disable\" ] && o=0; z=0; [ -d \"\$m/zygisk\" ] && z=1; r=0; " +
            "[ -n \"\$(cd \"\$m\" && find system vendor product system_ext odm apex -type f $ROM_FILES 2>/dev/null | head -n 1)\" ] && r=1; " +
            "echo \"@@M|\$i|\$o|\$z|\$r|\$(cd \"\$m\" && find . | wc -l)|\$s|\$(head -c 4096 \"\$m/module.prop\" | base64 | tr -d '\\n')\"; done; " +
            "echo \"@@T|\$(tar --help 2>&1 | grep -oE -e '--(selinux|restrict)' | sort -u | tr '\\n' ' ')\""

    data class Found(val module: Module, val folder: String)

    /** Null when the list didn't come through to its last line. */
    fun parseModules(out: String): Pair<List<Found>, Set<String>>? {
        val lines = out.lines().map { it.trim() }
        val tar = lines.firstOrNull { it.startsWith("@@T|") }?.substringAfter('|')?.split(' ')?.filter { it in setOf("--selinux", "--restrict") } ?: return null
        val found = lines.filter { it.startsWith("@@M|") }.mapNotNull { l ->
            val p = l.split('|')
            val files = p.getOrNull(5)?.trim()?.toIntOrNull() ?: return@mapNotNull null
            if (p.size != 8 || !ModuleEngine.validModuleId(p[1]) || p[6] !in setOf(MODULES, UPDATES)) return@mapNotNull null
            val prop = runCatching { ModuleEngine.parseModuleProp(String(java.util.Base64.getDecoder().decode(p[7]))) }.getOrDefault(emptyMap())
            Found(Module(p[1], prop["name"].orEmpty().ifBlank { p[1] }, prop["version"].orEmpty(), p[2] == "1", p[3] == "1", p[4] == "1", files), p[6])
        }
        return found to tar.toSet()
    }

    /** The module as a tar on standard output, with its security labels where tar can keep them. */
    fun packCommand(f: Found, tar: Set<String>): String =
        "cd ${f.folder} && exec tar ${if ("--selinux" in tar) "--selinux " else ""}-c ${SovBind.q(f.module.id)} 2>/dev/null"

    /** Unpacks standard input next to the modules, not among them: only a whole module goes in. */
    fun unpackCommand(tar: Set<String>): String =
        "rm -rf $STAGE && mkdir -p $STAGE && chmod 0700 $STAGE && exec tar ${tar.sorted().joinToString("") { "$it " }}-x -C $STAGE >/dev/null 2>&1"

    /**
     * [relabel]: the labels didn't come along or this ROM doesn't know them; the usual one for
     * modules then. A module that is already there is never touched.
     */
    fun placeCommand(m: Module, relabel: Boolean): String {
        require(ModuleEngine.validModuleId(m.id))
        val s = "$STAGE/${m.id}"
        val d = "$MODULES/${m.id}"
        return "[ ! -L $s ] && [ -f $s/module.prop ] && [ \"$(cd $s && find . | wc -l)\" -eq ${m.files} ] && [ \"$(ls -A $STAGE | wc -l)\" -eq 1 ] && " +
            "rm -f $s/disable $s/remove $s/update && " + (if (m.on) "" else "touch $s/disable && ") +
            (if (relabel) "chcon -hR u:object_r:system_file:s0 $s && " else "") +
            "chmod 0755 $s && { [ -d $MODULES ] || { mkdir -p $MODULES && chmod 0755 $MODULES && { chcon u:object_r:system_file:s0 $MODULES 2>/dev/null; true; }; }; } && " +
            "[ ! -e $d ] && mv $s $d && sync && echo @@OK; rm -rf $STAGE"
    }

    const val CLEAN = "rm -rf $STAGE"

    /** Reads the whole file: the setup, with only the modules that are really in it and undamaged. */
    fun read(zip: InputStream, moved: (Int) -> Unit = {}): Read {
        val seen = HashMap<String, String>()
        var text: String? = null
        ZipInputStream(zip.buffered(1 shl 18)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.name == MANIFEST) text = String(z.readAtMost(MAX_MANIFEST) ?: return Read.Bad)
                else if (e.name.endsWith(".tar")) seen[e.name] = RescueCore.pump(z, null, moved)
            }
        }
        val r = parse(text ?: return Read.Bad)
        if (r is Read.Ok && r.setup.modules.any { seen[it.entry] != it.sha256 }) return Read.Bad
        return r
    }

    private const val MAX_MANIFEST = 16 * 1024 * 1024

    private fun InputStream.readAtMost(max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = read(buf)
            if (n < 0) return out.toByteArray()
            out.write(buf, 0, n)
            if (out.size() > max) return null
        }
    }
}

object RomMover {
    sealed class State {
        data object Idle : State()
        data object Saving : State()
        data class Saved(val setup: MoverCore.Setup, val leftOut: List<String>) : State()
        data object Opening : State()
        data class Opened(val uri: Uri, val setup: MoverCore.Setup, val here: MoverCore.Here, val items: List<MoverCore.Item>) : State()
        data object Restoring : State()
        data class Restored(val done: Map<MoverCore.Kind, Int>, val failed: List<MoverCore.Item>, val restart: Boolean, val needsService: Boolean) : State()
        data class Failed(val why: Int) : State()
    }

    /** Kept here, so leaving the tab doesn't stop it half way. */
    var state by mutableStateOf<State>(State.Idle)
        private set
    val busy get() = state is State.Saving || state is State.Opening || state is State.Restoring

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun close() { if (!busy) state = State.Idle }

    fun fileName(): String =
        "sovereign-setup-${Build.DEVICE.replace(Regex("[^A-Za-z0-9_-]"), "")}-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.zip"

    private suspend fun root(command: String): String = ForeignRoot.execute(command)?.output.orEmpty()

    private fun cert(c: Context, pkg: String): String = try {
        val s = c.packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners.orEmpty()
        s.map { RescueCore.hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.sorted().joinToString(",")
    } catch (_: Throwable) { "" }   // Android 8 has no signingInfo at all

    private suspend fun phone() =
        MoverCore.Phone(Build.DEVICE, "${Build.MANUFACTURER} ${Build.MODEL}", RomDetect.detectRunning()?.name.orEmpty(), Build.VERSION.SDK_INT, Build.DISPLAY)

    private class Grants(val apps: Map<String, Boolean>, val adb: Boolean)

    /** Apps of the main user that may (or may never) use root. Temporary grants and parts of the system don't count. */
    private suspend fun grants(c: Context, backend: GrantSource.Backend): Grants {
        val timed = GrantSource.grantExpiries(backend).keys
        val all = if (backend == GrantSource.Backend.DAEMON) GrantSource.listGrants(c, backend).associate { it.uid to MagiskGrants.ALLOW }
        else GrantSource.allPolicies(backend)
        val apps = LinkedHashMap<String, Boolean>()
        for ((uid, policy) in all) {
            if (uid in timed || uid !in 10_000..19_999 || policy != MagiskGrants.ALLOW && policy != MagiskGrants.DENY) continue
            for (p in runCatching { c.packageManager.getPackagesForUid(uid) }.getOrNull().orEmpty()) if (p != c.packageName) apps[p] = policy == MagiskGrants.ALLOW
        }
        return Grants(apps, all[MagiskGrants.SHELL_UID] == MagiskGrants.ALLOW && MagiskGrants.SHELL_UID !in timed)
    }

    private suspend fun ownScripts(l: ScriptsCore.Listing) =
        l.scripts.map { MoverCore.Script(it.name, it.on, BootScripts.read(it.name, "sh")) }

    // ---- save ----

    fun save(context: Context, uri: Uri) {
        if (busy) return
        state = State.Saving
        val app = context.applicationContext
        scope.launch {
            val r = try { make(app, uri) } catch (_: Exception) { State.Failed(R.string.auto_mover_not_saved) }
            // Never leave half a file that looks like a whole one.
            if (r !is State.Saved) runCatching { DocumentsContract.deleteDocument(app.contentResolver, uri) }
            state = r
        }
    }

    private suspend fun make(c: Context, uri: Uri): State {
        if (!ForeignRoot.isRooted()) return State.Failed(R.string.auto_root_tool_needs_root)
        val backend = GrantSource.backend()
        val g = grants(c, backend)
        val scripts = BootScripts.state()
        val (found, tar) = MoverCore.parseModules(root(MoverCore.listCommand())) ?: return State.Failed(R.string.auto_mover_not_saved)
        val magisk = backend == GrantSource.Backend.MAGISK
        val leftOut = ArrayList<String>()
        val modules = ArrayList<MoverCore.Module>()

        val out = c.contentResolver.openOutputStream(uri, "wt") ?: return State.Failed(R.string.auto_mover_not_saved)
        val setup: MoverCore.Setup
        ZipOutputStream(out.buffered(1 shl 18)).use { zip ->
            zip.setLevel(1)
            for (f in found) {
                val p = ForeignRoot.start(MoverCore.packCommand(f, tar)) ?: return State.Failed(R.string.auto_mover_not_saved)
                p.outputStream.close()
                zip.putNextEntry(ZipEntry(f.module.entry))
                val sha = p.inputStream.use { RescueCore.pump(it, zip) }
                zip.closeEntry()
                // Not in the list below means not in the setup, even though a piece of it is in the file.
                if (p.waitFor() == 0) modules += f.module.copy(sha256 = sha) else leftOut += f.module.name
            }
            val base = MoverCore.Setup(
                phone(), System.currentTimeMillis(),
                grants = g.apps.map { (p, allow) -> MoverCore.Grant(p, allow, cert(c, p)) }, adbRoot = g.adb,
                hidden = if (magisk) MagiskDenyList.packages().filter(FirewallCore::validPackage).toSet() else emptySet(),
                hideOn = magisk && MagiskDenyList.isEnforced(),
                zygisk = ZygiskControl.detect().state == ZygiskControl.State.ON_BUILTIN,
                modules = modules,
                scripts = ownScripts(scripts.listing), scriptsOff = !scripts.listing.master,
                ready = scripts.listing.defaults.filter { it.on }.associate { it.name to scripts.extra.conf[it.name].orEmpty() },
                firewall = AppFirewall.state().status.rules,
                parts = AppParts.record().keys,
                appSettings = AppSettings.config(c).rules,
            )
            val pm = c.packageManager
            val apps = base.grants.map { it.pkg } + base.hidden + base.firewall.keys + base.parts.map { it.pkg } + base.appSettings.keys
            setup = base.copy(labels = apps.distinct().associateWith { p ->
                runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, PackageManager.MATCH_DISABLED_COMPONENTS)).toString() }.getOrDefault("")
            }.filterValues { it.isNotBlank() })
            zip.putNextEntry(ZipEntry(MoverCore.MANIFEST))
            zip.write(MoverCore.toJson(setup).toByteArray())
            zip.closeEntry()
        }
        if (setup.empty) return State.Failed(R.string.auto_mover_nothing)
        // Read the saved file back: only one that checks out counts.
        val back = c.contentResolver.openInputStream(uri)?.let { MoverCore.read(it) }
        return if (back == MoverCore.Read.Ok(setup)) State.Saved(setup, leftOut) else State.Failed(R.string.auto_mover_not_saved)
    }

    // ---- open ----

    fun open(context: Context, uri: Uri) {
        if (busy) return
        state = State.Opening
        val app = context.applicationContext
        scope.launch {
            state = try {
                if (!ForeignRoot.isRooted()) State.Failed(R.string.auto_root_tool_needs_root)
                else when (val r = app.contentResolver.openInputStream(uri)?.let { MoverCore.read(it) }) {
                    is MoverCore.Read.Ok -> here(app, r.setup).let { State.Opened(uri, r.setup, it, MoverCore.plan(r.setup, it)) }
                    MoverCore.Read.Newer -> State.Failed(R.string.auto_mover_newer)
                    else -> State.Failed(R.string.auto_mover_bad_file)
                }
            } catch (_: Exception) { State.Failed(R.string.auto_mover_bad_file) }
        }
    }

    private suspend fun here(c: Context, s: MoverCore.Setup): MoverCore.Here {
        val backend = GrantSource.backend()
        val magisk = backend == GrantSource.Backend.MAGISK
        val g = grants(c, backend)
        val l = BootScripts.state().listing
        val pm = c.packageManager
        val asked = s.grants.map { it.pkg }.toSet()
        val set = s.parts.associateWith { runCatching { pm.getComponentEnabledSetting(ComponentName(it.pkg, it.cls)) }.getOrNull() }
        return MoverCore.Here(
            phone(), InstalledApps.apps(c, PackageManager.MATCH_DISABLED_COMPONENTS).orEmpty().associate { it.packageName to (if (it.packageName in asked) cert(c, it.packageName) else "") },
            grants = g.apps, adbRoot = g.adb, hidden = if (magisk) MagiskDenyList.packages() else emptySet(),
            zygisk = ZygiskControl.detect().on,
            modules = MoverCore.parseModules(root(MoverCore.listCommand()))?.first.orEmpty().map { it.module.id }.toSet(),
            scripts = ownScripts(l).associateBy { it.name }, ready = l.defaults.filter { it.on }.map { it.name }.toSet(),
            firewall = AppFirewall.state().status.rules,
            partsThere = set.filterValues { it != null }.keys,
            partsOff = set.filterValues { it != null && it >= PackageManager.COMPONENT_ENABLED_STATE_DISABLED }.keys,
            appSettings = AppSettings.config(c).rules,
            canGrant = magisk || backend == GrantSource.Backend.KERNEL, canHide = magisk,
            canBoot = root(SovBind.RUNNER_COMMAND).trim().lines().lastOrNull()?.trim() == "yes",
        )
    }

    // ---- restore ----

    fun restore(context: Context, from: State.Opened, chosen: Collection<MoverCore.Item>) {
        if (busy) return
        state = State.Restoring
        val app = context.applicationContext
        scope.launch {
            val done = ArrayList<MoverCore.Item>()
            val items = chosen.filter { it.can }
            // Whatever goes wrong, say what did go back.
            try { putBack(app, from, items, done) } catch (_: Exception) { }
            runCatching { root(MoverCore.CLEAN) }
            state = State.Restored(
                done.groupingBy { it.kind }.eachCount().toSortedMap(), items - done.toSet(),
                restart = done.any { it.kind == MoverCore.Kind.MODULE },
                needsService = done.any { it.kind == MoverCore.Kind.APPSET } && !AppLock.isServiceRunning(app),
            )
        }
    }

    private suspend fun putBack(c: Context, from: State.Opened, items: List<MoverCore.Item>, done: MutableList<MoverCore.Item>) {
        val s = from.setup
        val of = items.groupBy { it.kind }
        fun of(k: MoverCore.Kind) = of[k].orEmpty()
        suspend fun each(k: MoverCore.Kind, f: suspend (MoverCore.Item) -> Boolean) {
            for (i in of(k)) if (runCatching { f(i) }.getOrDefault(false)) done += i
        }
        val backend = GrantSource.backend()

        each(MoverCore.Kind.GRANT) { i ->
            if (i.key == MoverCore.ADB) GrantSource.setPolicy(MagiskGrants.SHELL_UID, MagiskGrants.ALLOW, backend)
            else {
                val uid = c.packageManager.getApplicationInfo(i.key, PackageManager.MATCH_DISABLED_COMPONENTS).uid
                val allow = s.grants.first { it.pkg == i.key }.allow
                uid >= 10_000 && GrantSource.setPolicy(uid, if (allow) MagiskGrants.ALLOW else MagiskGrants.DENY, backend)
            }
        }
        each(MoverCore.Kind.HIDE) { MagiskDenyList.add(c, it.key) }
        if (s.hideOn && done.any { it.kind == MoverCore.Kind.HIDE } && !MagiskDenyList.isEnforced()) MagiskDenyList.setEnforced(true)

        val blocks = of(MoverCore.Kind.FIREWALL)
        if (blocks.isNotEmpty() && AppFirewall.save((AppFirewall.state().status.rules + blocks.associate { it.key to s.firewall.getValue(it.key) }).values)) done += blocks

        each(MoverCore.Kind.PARTS) { i -> AppParts.set(c, s.parts.filter { it.pkg == i.key && it in from.here.partsThere }, block = true) }

        each(MoverCore.Kind.APPSET) { i ->
            withContext(Dispatchers.Main) { AppSettings.setRule(c, i.key, s.appSettings.getValue(i.key)) }
            true
        }

        // The master switch was off: nothing may start by itself, unless scripts are in use here already.
        if (s.scriptsOff && of(MoverCore.Kind.SCRIPT).isNotEmpty() && from.here.scripts.isEmpty() && from.here.ready.isEmpty()) BootScripts.run(ScriptsCore.masterCommand(false))
        each(MoverCore.Kind.SCRIPT) { i ->
            val own = s.scripts.firstOrNull { it.name == i.key }
            if (own != null) BootScripts.run(ScriptsCore.saveCommand(own.name, own.text)) && BootScripts.run(ScriptsCore.enableCommand(own.name, own.on))
            else BootScripts.run(DefaultsCore.onCommand(i.key, BootDefaults.script(c, i.key), s.ready.getValue(i.key).ifEmpty { null }))
        }

        val modules = of(MoverCore.Kind.MODULE)
        modules.firstOrNull { it.key == MoverCore.ZYGISK }?.let { if (ZygiskControl.enableBuiltin()) done += it }
        val wanted = modules.filter { it.key != MoverCore.ZYGISK }.associateBy { i -> s.modules.first { it.id == i.key }.entry }
        if (wanted.isEmpty()) return
        val tar = MoverCore.parseModules(root(MoverCore.listCommand()))?.second ?: return
        ZipInputStream((c.contentResolver.openInputStream(from.uri) ?: return).buffered(1 shl 18)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val item = wanted[e.name] ?: continue
                val m = s.modules.first { it.id == item.key }
                val p = ForeignRoot.start(MoverCore.unpackCommand(tar)) ?: return
                val sha = try { p.outputStream.use { RescueCore.pump(z, it) } } catch (_: java.io.IOException) { "" }
                val clean = p.waitFor() == 0 && "--selinux" in tar
                if (sha == m.sha256 && root(MoverCore.placeCommand(m, relabel = !clean)).trim().endsWith("@@OK")) done += item
            }
        }
    }
}
