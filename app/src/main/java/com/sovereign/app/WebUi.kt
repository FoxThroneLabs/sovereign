package com.sovereign.app

import android.util.Log
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Module web pages (WebUI): a module that ships webroot/index.html gets a button on the
 * Modules tab, and its page opens inside the app (WebUiActivity).
 *
 * The page talks to the phone through a JavaScript object called `ksu`, the interface
 * KernelSU published and the `kernelsu` npm package wraps, so pages written for KernelSU
 * (and for the Magisk WebUI apps that copy it) work here unchanged. Clean-room: written
 * from the public interface, no KernelSU code.
 *
 * This file is everything that doesn't draw: the rules (WebUiCore, no Android in it, unit
 * tested) and how commands reach root (WebUiLane).
 */
object WebUiCore {

    /** KernelSU's page address. Pages refer to it by name, so it has to be this one. Nothing is fetched from it. */
    const val HOST = "mui.kernelsu.org"
    const val START = "https://$HOST/index.html"

    const val MAGISK_MODULES = "/data/adb/modules"

    /** Exit codes of [readCommand]. */
    const val NOT_FOUND = 44
    const val TOO_BIG = 45
    const val MAX_FILE_BYTES = 64L * 1024 * 1024

    /**
     * Sent with every HTML page. Android hands the `ksu` object to every frame in the
     * view, so a page from the internet inside an iframe would get root too: only the
     * module's own files may be framed.
     */
    const val PAGE_POLICY = "frame-src 'self' blob: data:; object-src 'none'"

    fun q(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    fun moduleDir(id: String, engine: Boolean): String =
        (if (engine) ModuleEngine.MODULES_DIR else MAGISK_MODULES) + "/" + id

    /** One line per module with a page that can be opened: not switched off, not waiting to be removed. */
    val FIND_COMMAND = "for m in $MAGISK_MODULES/* ${ModuleEngine.MODULES_DIR}/*; do " +
        "[ -f \"\$m/webroot/index.html\" ] && [ ! -f \"\$m/disable\" ] && [ ! -f \"\$m/remove\" ] && echo \"\$m\"; done; true"

    /** Module id -> true when it belongs to Sovereign's own engine (which wins if both trees have it). */
    fun parseFound(out: String): Map<String, Boolean> {
        val found = LinkedHashMap<String, Boolean>()
        for (line in out.lines().map { it.trim() }) {
            val id = line.substringAfterLast('/')
            if (!ModuleEngine.validModuleId(id)) continue
            when (line.substringBeforeLast('/', "")) {
                ModuleEngine.MODULES_DIR -> found[id] = true
                MAGISK_MODULES -> if (id !in found) found[id] = false
            }
        }
        return found
    }

    /** The file inside webroot for a (decoded) URL path, or null when the path tries to leave it. */
    fun fileFor(urlPath: String?): String? {
        val p = (urlPath ?: "").trimStart('/')
        if (p.any { it == '\u0000' || it == '\n' || it == '\r' }) return null
        if (p.split('/').any { it == ".." }) return null
        return if (p.isEmpty() || p.endsWith("/")) p + "index.html" else p
    }

    /**
     * Prints one file of [webroot]. Links are followed first and the real file has to be
     * inside the real webroot, so a link can't hand out the rest of the phone.
     */
    fun readCommand(webroot: String, file: String): String =
        "r=\$(readlink -f ${q(webroot)}) && f=\$(readlink -f ${q("$webroot/$file")}) || exit $NOT_FOUND; " +
            "case \"\$f\" in \"\$r\"/*) ;; *) exit $NOT_FOUND;; esac; [ -f \"\$f\" ] || exit $NOT_FOUND; " +
            "[ \"\$(stat -c %s \"\$f\")\" -le $MAX_FILE_BYTES ] || exit $TOO_BIG; exec cat \"\$f\""

    private val TYPES = mapOf(
        "html" to "text/html", "htm" to "text/html", "css" to "text/css",
        "js" to "text/javascript", "mjs" to "text/javascript", "json" to "application/json",
        "map" to "application/json", "webmanifest" to "application/manifest+json",
        "txt" to "text/plain", "log" to "text/plain", "prop" to "text/plain", "conf" to "text/plain",
        "md" to "text/plain", "sh" to "text/plain", "xml" to "text/xml", "svg" to "image/svg+xml",
        "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "gif" to "image/gif",
        "webp" to "image/webp", "avif" to "image/avif", "ico" to "image/x-icon", "bmp" to "image/bmp",
        "woff" to "font/woff", "woff2" to "font/woff2", "ttf" to "font/ttf", "otf" to "font/otf",
        "wasm" to "application/wasm", "mp3" to "audio/mpeg", "ogg" to "audio/ogg", "wav" to "audio/wav",
        "mp4" to "video/mp4", "webm" to "video/webm",
    )

    fun typeOf(file: String): String =
        TYPES[file.substringAfterLast('/').substringAfterLast('.', "").lowercase()] ?: "application/octet-stream"

    fun isText(type: String): Boolean =
        type.startsWith("text/") || type == "application/json" || type == "image/svg+xml" || type == "application/manifest+json"

    /** In double quotes: spaces are kept and $PATH still means something, as pages written for KernelSU expect. */
    private fun dq(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("`", "\\`") + "\""

    private val ENV_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

    /** [command] with the page's options ({"cwd": "...", "env": {...}}) put in front. Bad options are ignored. */
    fun withOptions(command: String, options: String?): String {
        val o = try { JSONObject(options?.ifBlank { "{}" } ?: "{}") } catch (_: Exception) { return command }
        val sb = StringBuilder()
        val cwd = o.optString("cwd", "")
        if (cwd.isNotEmpty()) sb.append("cd ${dq(cwd)} || exit 1\n")
        o.optJSONObject("env")?.let { env ->
            for (k in env.keys()) if (ENV_NAME.matches(k)) sb.append("export $k=${dq(env.get(k).toString())}\n")
        }
        return sb.append(command).toString()
    }

    /** spawn(command, args): joined with spaces and not quoted, as KernelSU does it. */
    fun spawnCommand(command: String, args: String?): String {
        val a = try { JSONArray(args?.ifBlank { "[]" } ?: "[]") } catch (_: Exception) { return command }
        return (listOf(command) + (0 until a.length()).map { a.get(it).toString() }).joinToString(" ")
    }

    /**
     * What is really handed to su. Magisk gives each app its own view of the mounts, so a
     * page that mounts something would only change it for Sovereign; run in init's view,
     * where the modules themselves are mounted. (Android's nsenter needs the "--", or it takes
     * sh's -c for its own.) The root engine's own tools go last on PATH.
     */
    fun rootCommand(command: String): String =
        "export PATH=\"\$PATH:/debug_ramdisk:/sbin:/data/adb/magisk:/data/adb/ksu/bin:/data/adb/ap/bin\"; " +
            "if nsenter -t 1 -m true 2>/dev/null; then exec nsenter -t 1 -m -- sh -c ${q(command)}; else exec sh -c ${q(command)}; fi"

    /** A JavaScript call that can't break out of its arguments, and can't take the page down if it throws. */
    fun jsCall(function: String, vararg args: Any): String =
        "(function(){try{$function(${args.joinToString(",") { if (it is Number) it.toString() else JSONObject.quote(it.toString()) }})}" +
            "catch(e){console.error(e)}})()"

    data class Insets(val top: Int, val right: Int, val bottom: Int, val left: Int)

    private fun insetVars(i: Insets) = listOf("top" to i.top, "right" to i.right, "bottom" to i.bottom, "left" to i.left)
        .flatMap { (side, px) -> listOf("--safe-area-inset-$side" to "${px}px", "--window-inset-$side" to "${px}px") }

    /** /internal/insets.css: how much room the status and navigation bars need. */
    fun insetsCss(i: Insets): String = css(insetVars(i))

    /** The same numbers for a page that is already open (the phone was turned). */
    fun insetsJs(i: Insets): String = insetVars(i).joinToString("", "(function(){var s=document.documentElement.style;", "})()") { (k, v) ->
        "s.setProperty('$k','$v');"
    }

    private fun css(vars: List<Pair<String, String>>) =
        vars.joinToString("\n", ":root {\n", "\n}\n") { (k, v) -> "  $k: $v;" }

    /** /internal/colors.css: Sovereign's current look under KernelSU's (Material) colour names. */
    fun colorsCss(accent: String, onAccent: String, second: String, page: String, card: String, text: String, muted: String): String = css(
        listOf(
            "primary" to accent, "onPrimary" to onAccent, "primaryContainer" to card, "onPrimaryContainer" to accent,
            "inversePrimary" to accent, "secondary" to second, "onSecondary" to onAccent, "secondaryContainer" to card,
            "onSecondaryContainer" to text, "tertiary" to second, "onTertiary" to onAccent, "tertiaryContainer" to card,
            "onTertiaryContainer" to text, "background" to page, "onBackground" to text, "surface" to page,
            "tonalSurface" to card, "onSurface" to text, "surfaceVariant" to card, "onSurfaceVariant" to muted,
            "surfaceTint" to accent, "inverseSurface" to text, "inverseOnSurface" to page, "error" to "#F87171",
            "onError" to "#FFFFFF", "errorContainer" to "#3B1518", "onErrorContainer" to "#FCA5A5", "outline" to muted,
            "outlineVariant" to card, "scrim" to "#000000", "surfaceBright" to card, "surfaceDim" to page,
            "surfaceContainer" to card, "surfaceContainerHigh" to card, "surfaceContainerHighest" to card,
            "surfaceContainerLow" to card, "surfaceContainerLowest" to page, "filledTonalButtonContentColor" to text,
            "filledTonalButtonContainerColor" to card, "filledTonalButtonDisabledContentColor" to muted,
            "filledTonalButtonDisabledContainerColor" to card, "filledCardContentColor" to text,
            "filledCardContainerColor" to card, "filledCardDisabledContentColor" to muted, "filledCardDisabledContainerColor" to card,
        ).map { (k, v) -> "--$k" to v },
    )

    /** moduleInfo(): module.prop, plus what KernelSU adds to it. */
    fun moduleInfo(id: String, dir: String, prop: String): String =
        JSONObject(ModuleEngine.parseModuleProp(prop) as Map<*, *>)
            .put("id", id).put("moduleDir", dir).put("enabled", "true").put("web", "true").toString()
}

/** Runs a page's commands and reads its files. Every function blocks; never call from the main thread. */
interface WebUiLane {
    class Bytes(val code: Int, val data: ByteArray)

    /** The command's raw output, or null without root. */
    fun read(command: String): Bytes?

    /** Runs [command], handing over each line as it comes. The exit code, or null without root. */
    fun run(command: String, out: (String) -> Unit, err: (String) -> Unit): Int?

    /** Stops whatever is still running. */
    fun close()
}

/** A lane over anything that can start a process. */
open class ProcessLane(private val start: (String) -> Process?) : WebUiLane {
    private val live: MutableSet<Process> = ConcurrentHashMap.newKeySet()
    @Volatile private var closed = false

    private fun <T> with(command: String, block: (Process) -> T): T? {
        if (closed) return null
        val p = start(command) ?: return null
        live.add(p)
        if (closed) p.destroy()
        return try {
            try { p.outputStream.close() } catch (_: Exception) { }   // a held-open stdin hangs some su
            block(p)
        } finally {
            live.remove(p)
            p.destroy()
        }
    }

    override fun read(command: String): WebUiLane.Bytes? = with(command) { p ->
        val drain = thread { try { p.errorStream.readBytes() } catch (_: Exception) { } }
        val data = try { p.inputStream.readBytes() } catch (_: Exception) { ByteArray(0) }
        val code = p.waitFor()
        drain.join(1000)
        WebUiLane.Bytes(code, data)
    }

    override fun run(command: String, out: (String) -> Unit, err: (String) -> Unit): Int? = with(command) { p ->
        val seen = AtomicLong()
        fun pump(from: InputStream, to: (String) -> Unit) = thread {
            // The stream is closed under us when the process ends with a child still holding it.
            try { from.bufferedReader().forEachLine { seen.incrementAndGet(); to(it) } } catch (_: Exception) { }
        }
        val pumps = listOf(pump(p.inputStream, out), pump(p.errorStream, err))
        val code = p.waitFor()
        // Take in what is left, but don't wait for a background job ("service.sh &") that keeps the pipe open.
        var last = -1L
        while (pumps.any { it.isAlive } && seen.get() != last) {
            last = seen.get()
            pumps.forEach { it.join(300) }
        }
        code
    }

    override fun close() {
        closed = true
        live.forEach { it.destroy() }
    }
}

/** Sovereign's own daemon when it answers, else Magisk/KernelSU/APatch's su or the kernel patch. Same order as RootShell. */
class RootLane : WebUiLane {
    private val su = ProcessLane { runBlocking { ForeignRoot.start(WebUiCore.rootCommand(it)) } }
    private val daemon by lazy { SovereignSu.isRoot() }

    override fun read(command: String): WebUiLane.Bytes? {
        if (!daemon) return su.read(command)
        val r = SovereignSu.execShell(command)
        return if (r.daemonError != null) null else WebUiLane.Bytes(r.exitCode ?: 1, r.stdout)
    }

    override fun run(command: String, out: (String) -> Unit, err: (String) -> Unit): Int? {
        if (!daemon) return su.run(command, out, err)
        // The daemon answers when the command is done (two minutes at most), so nothing arrives early here.
        val r = SovereignSu.execShell(command)
        if (r.daemonError != null) { err(r.daemonError); return null }
        r.stdoutText.removeSuffix("\n").let { if (it.isNotEmpty()) it.split("\n").forEach(out) }
        r.stderrText.removeSuffix("\n").let { if (it.isNotEmpty()) it.split("\n").forEach(err) }
        if (r.timedOut) err("timeout")
        return r.exitCode ?: if (r.timedOut) 124 else 128 + (r.signal ?: 0)
    }

    override fun close() = su.close()
}

object WebUi {
    /** Tests on a phone without root put their own lane here. */
    @Volatile internal var testLane: WebUiLane? = null

    fun lane(): WebUiLane = testLane ?: RootLane()

    /** The modules whose page can be opened now; see [WebUiCore.parseFound]. */
    suspend fun find(): Map<String, Boolean> {
        if (!RootShell.isRooted()) return emptyMap()
        val out = RootShell.execute(WebUiCore.FIND_COMMAND)
        if (out.startsWith("Error")) {
            Log.w("WebUi", "could not look for module pages: ${out.take(120)}")
            return emptyMap()
        }
        return WebUiCore.parseFound(out)
    }
}
