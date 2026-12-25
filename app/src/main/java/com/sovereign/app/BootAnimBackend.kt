package com.sovereign.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Boot animation changer (root).
 *
 * The phone's boot animation lives on a read-only partition (on a Pixel
 * /product/media/bootanimation.zip), so nothing is written there. Instead,
 * Sovereign keeps the chosen animation in /data/adb/sovereign/bootanim and its
 * own early-boot script (/data/adb/post-fs-data.d, run by Magisk, KernelSU and
 * APatch before the animation starts) lays it over the system's file with a bind
 * mount at every boot. "Back to stock" removes the script and the file; the
 * system's own animation was never touched.
 *
 * Pure parts (desc.txt parsing, checks, the shell text) are in [BootAnimCore]
 * so they can be unit tested.
 */
object BootAnimCore {
    const val DIR = "/data/adb/sovereign/bootanim"
    const val FILE = "$DIR/bootanimation.zip"
    const val PFD_PATH = "/data/adb/post-fs-data.d/sovereign_bootanim.sh"
    const val SCRIPT_TAG = "Sovereign Boot Animation v1"
    const val GUARD_TRIPPED = "/data/adb/sovereign/bootguard/tripped"

    /**
     * Where the animation is looked for, real files only. LineageOS-based ROMs
     * (Aurora, crDroid, ...) play a custom one from /data/misc/bootanim first,
     * so ours is laid over that too when it exists (the user's file stays as it
     * is underneath and comes back with Back to stock). Then AOSP's places.
     */
    val TARGETS = listOf(
        "/data/misc/bootanim/bootanimation.zip",
        "/product/media/bootanimation.zip",
        "/product/media/bootanimation-dark.zip",
        "/oem/media/bootanimation.zip",
        "/system/media/bootanimation.zip",
        "/system/media/bootanimation-dark.zip",
        "/system_ext/media/bootanimation.zip",
    )

    /** Biggest zip accepted (they are usually 2-80 MB). */
    const val MAX_BYTES = 300L * 1024 * 1024

    /** Biggest single entry kept in memory while repacking. */
    const val MAX_ENTRY = 64L * 1024 * 1024

    data class Part(val type: Char, val count: Int, val pause: Int, val folder: String)
    data class Desc(val width: Int, val height: Int, val fps: Int, val parts: List<Part>)

    /**
     * desc.txt: first line "WIDTH HEIGHT FPS [...]", then one line per part:
     * "p|c|i|f COUNT PAUSE FOLDER [...]". Other lines (dynamic_colors, comments)
     * are ignored. Null when there is no usable header or no part.
     */
    fun parseDesc(text: String): Desc? {
        var header: List<Int>? = null
        val parts = mutableListOf<Part>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val t = line.split(Regex("\\s+"))
            if (header == null) {
                val nums = t.take(3).mapNotNull { it.toIntOrNull() }
                if (nums.size < 3) return null
                header = nums
                continue
            }
            if (t.size < 4 || t[0].length != 1 || !t[0][0].isLetter()) continue
            val count = t[1].toIntOrNull() ?: continue
            val pause = t[2].toIntOrNull() ?: continue
            val folder = t[3].trim('/')
            if (folder.isEmpty() || folder.contains("..")) continue
            parts += Part(t[0][0], count, pause, folder)
        }
        val h = header ?: return null
        if (h[0] <= 0 || h[1] <= 0 || h[2] <= 0 || parts.isEmpty()) return null
        return Desc(h[0], h[1], h[2], parts)
    }

    private val JUNK = Regex("(^|/)(__MACOSX/|\\.DS_Store$|Thumbs\\.db$)")
    fun isJunk(name: String) = JUNK.containsMatchIn(name)

    fun isImage(name: String): Boolean {
        val n = name.lowercase()
        return n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp")
    }

    /**
     * The folder desc.txt sits in ("" at the top, "anim/" when someone zipped a
     * folder). Null when the zip has no desc.txt at all.
     */
    fun findPrefix(names: List<String>): String? =
        names.filter { !isJunk(it) && (it == "desc.txt" || it.endsWith("/desc.txt")) }
            .minByOrNull { it.count { c -> c == '/' } }
            ?.removeSuffix("desc.txt")

    /** A boot animation packed inside another zip (flashable zips carry one). */
    fun findNested(names: List<String>): String? =
        names.filter { !isJunk(it) && (it == "bootanimation.zip" || it.endsWith("/bootanimation.zip")) }
            .minByOrNull { it.count { c -> c == '/' } }

    /** Frames per part folder; a part with none is a broken animation. */
    fun framesPerPart(desc: Desc, names: List<String>, prefix: String): Map<String, Int> =
        desc.parts.map { it.folder }.distinct().associateWith { folder ->
            val p = "$prefix$folder/"
            names.count { it.startsWith(p) && !it.endsWith("/") && isImage(it) && !isJunk(it) }
        }

    /** First frame of the first part, for the preview picture. */
    fun firstFrame(desc: Desc, names: List<String>, prefix: String): String? {
        val p = "$prefix${desc.parts.first().folder}/"
        return names.filter { it.startsWith(p) && isImage(it) && !isJunk(it) }.minOrNull()
    }

    private fun q(s: String) = SovBind.q(s)

    /** Unmount every bind of ours, then bind the file over each real target. */
    private val BIND_BODY = SovBind.body(FILE, TARGETS)

    /**
     * On recent Android the animation starts a moment before root's boot scripts
     * run, and it opens its file once at start. So when it is already playing,
     * restart it: it reopens the file and plays ours for the rest of the boot.
     * Never once boot has finished (exit=1).
     */
    private val RESTART_IF_PLAYING = """
        |if [ "${'$'}(getprop init.svc.bootanim)" = running ] && [ "${'$'}(getprop service.bootanim.exit)" != 1 ]; then
        |    stop bootanim
        |    start bootanim
        |fi
        |""".trimMargin() + "\n"

    /** The boot script (post-fs-data.d). */
    val PFD_SCRIPT = """
        |#!/system/bin/sh
        |# $SCRIPT_TAG - installed by the Sovereign app.
        |# Shows the boot animation you picked in Sovereign by laying it over the
        |# system's own file for this boot. Nothing on the system partitions is
        |# changed. Delete this file and $DIR to go back to the stock animation.
        |# Skipped while Sovereign's Bootloop Guard has turned modules off.
        |[ -f $GUARD_TRIPPED ] && exit 0
        |""".trimMargin() + "\n" + BIND_BODY + RESTART_IF_PLAYING + "exit 0\n"

    private fun b64(s: String): String = SovBind.b64(s)

    /** Run [body] in the system's mount namespace (where the animation runs). */
    fun inSystemNs(body: String): String = SovBind.inSystemNs(DIR, body)

    /** Copy [src] in, write the boot script, and apply it now. Ends with "@@OK". */
    fun installCommand(src: String): String {
        val script = b64(PFD_SCRIPT)
        return "set -e; mkdir -p $DIR; chmod 0755 $DIR; " +
            "cp ${q(src)} $DIR/new.zip; mv -f $DIR/new.zip $FILE; " +
            "chown 0:0 $FILE; chmod 0644 $FILE; chcon u:object_r:system_file:s0 $FILE; " +
            "mkdir -p /data/adb/post-fs-data.d; echo $script | base64 -d > $PFD_PATH; chmod 0755 $PFD_PATH; " +
            "set +e; " + inSystemNs(BIND_BODY) + "; sync; echo @@OK"
    }

    /** Remove ours everywhere; the system's animation shows again. Ends with "@@OK". */
    fun removeCommand(): String =
        "rm -f $PFD_PATH $FILE; " + inSystemNs(BIND_BODY) + "; rm -rf $DIR; sync; echo @@OK"

    /** Which real animation files this phone has (one per line). */
    fun targetsCommand(): String =
        "for t in ${TARGETS.joinToString(" ")}; do [ -f \"\$t\" ] && [ ! -L \"\$t\" ] && echo \"\$t\"; done; true"

    /** "on" when ours is installed, "live" when it is laid over right now. */
    fun statusCommand(): String =
        "[ -f $FILE ] && grep -q '$SCRIPT_TAG' $PFD_PATH 2>/dev/null && echo on; " +
            "for t in ${TARGETS.joinToString(" ")}; do grep -qF \" \$t \" /proc/1/mountinfo 2>/dev/null && echo live; done; true"

    /** Play the current animation on screen for [seconds], then stop it. */
    fun playCommand(seconds: Int): String {
        val s = seconds.coerceIn(3, 30)
        return "setprop service.bootanim.exit 0; setprop service.bootanim.progress 0; start bootanim; " +
            "sleep $s; setprop service.bootanim.exit 1; sleep 2; stop bootanim; echo @@OK"
    }
}

object BootAnimBackend {
    enum class Lane { READY, NO_ROOT, NO_BOOT_SCRIPTS }

    class Prepared(
        val file: File,
        val name: String,
        val desc: BootAnimCore.Desc,
        val frames: Int,
        val repacked: Boolean,
        val preview: Bitmap?,
    )

    sealed class Prep {
        class Ok(val p: Prepared) : Prep()
        class Bad(val reason: Int, val arg: String = "") : Prep()
    }

    data class State(val lane: Lane, val installed: Boolean, val live: Boolean, val targets: List<String>)

    private fun work(context: Context) = File(context.cacheDir, "bootanim").apply { mkdirs() }

    /** What the phone allows right now. */
    suspend fun state(context: Context): State = withContext(Dispatchers.IO) {
        if (!ForeignRoot.isRooted()) return@withContext State(Lane.NO_ROOT, false, false, emptyList())
        val engine = EngineBootGuard.engine(context)
        val lane = when (engine) {
            EngineBootGuard.Engine.MAGISK, EngineBootGuard.Engine.KERNELSU, EngineBootGuard.Engine.APATCH -> Lane.READY
            else -> Lane.NO_BOOT_SCRIPTS
        }
        val st = ForeignRoot.execute(BootAnimCore.statusCommand())?.output.orEmpty()
        val tg = ForeignRoot.execute(BootAnimCore.targetsCommand())?.output.orEmpty()
            .lines().map { it.trim() }.filter { it in BootAnimCore.TARGETS }
        State(lane, st.lines().any { it.trim() == "on" }, st.lines().any { it.trim() == "live" }, tg)
    }

    /** Copy the picked zip in, find the animation, check it and fix its packing. */
    suspend fun prepare(context: Context, uri: Uri, name: String): Prep = withContext(Dispatchers.IO) {
        val dir = work(context)
        dir.listFiles()?.forEach { it.delete() }
        val input = File(dir, "picked.zip")
        try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: return@withContext Prep.Bad(R.string.ba_err_read, name)
            stream.use { ins ->
                input.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    var total = 0L
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > BootAnimCore.MAX_BYTES) return@withContext Prep.Bad(R.string.ba_err_too_big)
                        out.write(buf, 0, n)
                    }
                }
            }
            check(input, dir, name, nested = false)
        } catch (e: Exception) {
            Prep.Bad(R.string.ba_err_read, e.message ?: e.javaClass.simpleName)
        }
    }

    private fun check(input: File, dir: File, name: String, nested: Boolean): Prep {
        val zip = try { ZipFile(input) } catch (e: Exception) { return Prep.Bad(R.string.ba_err_not_zip) }
        zip.use { z ->
            val entries = z.entries().toList()
            val names = entries.map { it.name }
            val prefix = BootAnimCore.findPrefix(names)
            if (prefix == null) {
                // A flashable zip or pack with the real bootanimation.zip inside.
                val inner = BootAnimCore.findNested(names)
                if (inner != null && !nested) {
                    val out = File(dir, "inner.zip")
                    val e = z.getEntry(inner)
                    if (e.size > BootAnimCore.MAX_BYTES) return Prep.Bad(R.string.ba_err_too_big)
                    z.getInputStream(e).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                    return check(out, dir, name, nested = true)
                }
                return Prep.Bad(R.string.ba_err_no_desc)
            }
            val descText = z.getInputStream(z.getEntry("${prefix}desc.txt")).use { it.readBytes().toString(Charsets.UTF_8) }
            val desc = BootAnimCore.parseDesc(descText) ?: return Prep.Bad(R.string.ba_err_bad_desc)
            val perPart = BootAnimCore.framesPerPart(desc, names, prefix)
            val empty = perPart.filterValues { it == 0 }.keys.firstOrNull()
            if (empty != null) return Prep.Bad(R.string.ba_err_missing_part, empty)

            val needsRepack = prefix.isNotEmpty() ||
                entries.any { !it.isDirectory && it.method != ZipEntry.STORED } ||
                names.any { BootAnimCore.isJunk(it) }
            val ready = File(dir, "ready.zip")
            if (needsRepack) {
                ZipOutputStream(ready.outputStream().buffered()).use { zo ->
                    for (e in entries) {
                        if (e.isDirectory || !e.name.startsWith(prefix) || BootAnimCore.isJunk(e.name)) continue
                        val rel = e.name.removePrefix(prefix)
                        if (rel.isEmpty() || rel.startsWith("/") || rel.split('/').any { it == ".." }) continue
                        if (e.size > BootAnimCore.MAX_ENTRY) return Prep.Bad(R.string.ba_err_too_big)
                        val bytes = z.getInputStream(e).use { it.readBytes() }
                        val crc = CRC32().apply { update(bytes) }
                        val ne = ZipEntry(rel).apply {
                            method = ZipEntry.STORED
                            size = bytes.size.toLong()
                            compressedSize = bytes.size.toLong()
                            this.crc = crc.value
                            time = e.time
                        }
                        zo.putNextEntry(ne)
                        zo.write(bytes)
                        zo.closeEntry()
                    }
                }
            } else {
                input.copyTo(ready, overwrite = true)
            }

            val previewName = BootAnimCore.firstFrame(desc, names, prefix)
            val preview = previewName?.let { pn ->
                runCatching {
                    val bytes = z.getInputStream(z.getEntry(pn)).use { it.readBytes() }
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                    var sample = 1
                    while (o.outWidth / sample > 480 || o.outHeight / sample > 960) sample *= 2
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                }.getOrNull()
            }
            return Prep.Ok(Prepared(ready, name, desc, perPart.values.sum(), needsRepack, preview))
        }
    }

    /** Install [p] for every boot and show it from now on. */
    suspend fun install(p: Prepared): FilesResult = withContext(Dispatchers.IO) {
        val r = ForeignRoot.execute(BootAnimCore.installCommand(p.file.absolutePath))
        val out = r?.output.orEmpty()
        if (out.trim().endsWith("@@OK")) FilesResult(true, "") else FilesResult(false, out.trim().take(300).ifEmpty { "no root" })
    }

    /** Back to the phone's own animation. */
    suspend fun remove(): FilesResult = withContext(Dispatchers.IO) {
        val out = ForeignRoot.execute(BootAnimCore.removeCommand())?.output.orEmpty()
        if (out.trim().endsWith("@@OK")) FilesResult(true, "") else FilesResult(false, out.trim().take(300).ifEmpty { "no root" })
    }

    /** Play whatever animation is in place now, on screen, for a few seconds. */
    suspend fun play(seconds: Int = 10): FilesResult = withContext(Dispatchers.IO) {
        val out = ForeignRoot.execute(BootAnimCore.playCommand(seconds))?.output.orEmpty()
        if (out.trim().endsWith("@@OK")) FilesResult(true, "") else FilesResult(false, out.trim().take(300).ifEmpty { "no root" })
    }

}
