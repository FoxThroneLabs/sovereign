package com.sovereign.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Files tool, backend half (2026-12-25). Sovereign's own file browser:
 * every folder through whichever access the phone has, plus a text viewer
 * and a zip/tar viewer and extractor.
 *
 * Access, best first:
 *  - ROOT     the daemon or a foreign su, through RootShell (whole filesystem)
 *  - SHIZUKU  a running Shizuku server (Sovereign's own or the Shizuku app),
 *             shell identity: reaches Android/data and Android/obb
 *  - FOXLINK  the paired adb lane, same shell identity as Shizuku
 *  - APP      no shell at all; plain java.io under All files access
 *
 * Every shell command is built from FilesCore.q()-quoted absolute paths, so
 * a file name can never break out of its argument. Pure logic (parsing,
 * quoting, the write guard) lives in FilesCore so it is unit-tested.
 */
object FilesCore {

    enum class Kind { DIR, FILE, LINK_DIR, LINK_FILE, OTHER }

    data class Entry(
        val name: String,
        val kind: Kind,
        val size: Long,
        val mtimeSec: Long,
        val mode: Int,
    ) {
        val isDir get() = kind == Kind.DIR || kind == Kind.LINK_DIR
        val isLink get() = kind == Kind.LINK_DIR || kind == Kind.LINK_FILE
    }

    enum class ArchiveKind { ZIP, TAR, TAR_GZ, TAR_BZ2, TAR_XZ }

    data class ArchiveItem(val name: String, val size: Long?)

    /** Where a change lands. USER = your storage; SYSTEM = allowed after a warning. */
    enum class Zone { USER, SYSTEM, BLOCKED }

    /** Single-quote for sh: 'it'\''s' — nothing inside is expanded. */
    fun q(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    fun join(dir: String, name: String): String = if (dir == "/") "/$name" else "${dir.trimEnd('/')}/$name"

    fun parent(path: String): String {
        val p = path.trimEnd('/')
        val i = p.lastIndexOf('/')
        return if (i <= 0) "/" else p.substring(0, i)
    }

    fun baseName(path: String): String = path.trimEnd('/').substringAfterLast('/').ifEmpty { "/" }

    fun validName(name: String): Boolean =
        name.isNotBlank() && !name.contains('/') && name != "." && name != ".." && !name.contains('\u0000')

    // ---- listing ---------------------------------------------------------

    private const val LINK_MARK = "@@L"
    private const val NOCD = "@@NOCD"

    /**
     * One shell round trip for a whole folder: lstat every entry (hidden
     * ones included), then name the links that point at folders. `[` is a
     * shell builtin, so the loop forks nothing.
     */
    fun listCommand(dir: String): String {
        val globs = "* .[!.]* ..?*"
        return "cd ${q(dir)} 2>/dev/null || { echo $NOCD; exit 0; }; " +
            "stat -c '%f|%s|%Y|%n' $globs 2>/dev/null; echo $LINK_MARK; " +
            "for f in $globs; do [ -L \"\$f\" ] && [ -d \"\$f\" ] && echo \"\$f\"; done; exit 0"
    }

    /** null = the folder couldn't be opened. */
    fun parseListing(out: String): List<Entry>? {
        if (out.lineSequence().any { it.trim() == NOCD }) return null
        val head = out.substringBefore("\n$LINK_MARK", out.substringBefore(LINK_MARK))
        val tail = if (out.contains(LINK_MARK)) out.substringAfter(LINK_MARK) else ""
        val linkDirs = tail.lines().map { it }.filter { it.isNotEmpty() }.toSet()
        val result = ArrayList<Entry>()
        for (line in head.lines()) {
            val parts = line.split('|', limit = 4)
            if (parts.size < 4) continue
            val mode = parts[0].trim().toIntOrNull(16) ?: continue
            val name = parts[3]
            if (name.isEmpty() || name == "." || name == "..") continue
            val kind = when (mode and 0xF000) {
                0x4000 -> Kind.DIR
                0x8000 -> Kind.FILE
                0xA000 -> if (name in linkDirs) Kind.LINK_DIR else Kind.LINK_FILE
                else -> Kind.OTHER
            }
            result.add(Entry(name, kind, parts[1].trim().toLongOrNull() ?: 0L, parts[2].trim().toLongOrNull() ?: 0L, mode and 0xFFF))
        }
        return result
    }

    enum class Sort { NAME, SIZE, DATE }

    fun sorted(list: List<Entry>, sort: Sort): List<Entry> {
        val byName = compareBy<Entry> { it.name.lowercase() }
        val cmp = when (sort) {
            Sort.NAME -> byName
            Sort.SIZE -> compareByDescending<Entry> { if (it.isDir) -1L else it.size }.then(byName)
            Sort.DATE -> compareByDescending<Entry> { it.mtimeSec }.then(byName)
        }
        return list.filter { it.isDir }.sortedWith(cmp) + list.filter { !it.isDir }.sortedWith(cmp)
    }

    fun permString(mode: Int, kind: Kind): String {
        val t = when (kind) { Kind.DIR -> 'd'; Kind.LINK_DIR, Kind.LINK_FILE -> 'l'; Kind.FILE -> '-'; Kind.OTHER -> '?' }
        val sb = StringBuilder().append(t)
        for (shift in intArrayOf(6, 3, 0)) {
            val b = (mode shr shift) and 7
            sb.append(if (b and 4 != 0) 'r' else '-').append(if (b and 2 != 0) 'w' else '-').append(if (b and 1 != 0) 'x' else '-')
        }
        return sb.toString()
    }

    // ---- write guard -----------------------------------------------------

    private val KERNEL_FS = listOf("/proc", "/sys", "/dev", "/apex", "/acct", "/config", "/debug_ramdisk", "/linkerconfig", "/bionic", "/metadata")
    private val STORAGE_ROOTS = listOf("/sdcard", "/storage/emulated/0", "/storage/self/primary", "/data/media/0", "/mnt/sdcard")
    private val SD_CARD = Regex("^/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")

    private fun under(path: String, root: String) = path == root || path.startsWith("$root/")

    /** The storage root this path sits in, or null when it is outside your storage. */
    fun storageRoot(path: String): String? {
        STORAGE_ROOTS.firstOrNull { under(path, it) }?.let { return it }
        return SD_CARD.find(path)?.value
    }

    private fun normalize(path: String): String? {
        if (!path.startsWith("/")) return null
        val segs = ArrayList<String>()
        for (s in path.split('/')) {
            when (s) {
                "", "." -> {}
                ".." -> return null
                else -> segs.add(s)
            }
        }
        return "/" + segs.joinToString("/")
    }

    /**
     * May the tool change [path]? itself=true means the path itself is
     * deleted / renamed / moved away; false means something is created
     * inside the folder [path] (new folder, paste, extract).
     */
    fun zoneFor(path: String, itself: Boolean): Zone {
        val p = normalize(path) ?: return Zone.BLOCKED
        if (KERNEL_FS.any { under(p, it) }) return Zone.BLOCKED
        val root = storageRoot(p)
        if (root != null) {
            if (itself && p == root) return Zone.BLOCKED
            return Zone.USER
        }
        if (p == "/") return if (itself) Zone.BLOCKED else Zone.SYSTEM
        val depth = p.count { it == '/' }
        if (itself && depth <= 2) return Zone.BLOCKED   // /data, /data/adb, /system/app ...
        return Zone.SYSTEM
    }

    // ---- archives --------------------------------------------------------

    fun archiveKind(name: String): ArchiveKind? {
        val n = name.lowercase()
        return when {
            n.endsWith(".tar.gz") || n.endsWith(".tgz") -> ArchiveKind.TAR_GZ
            n.endsWith(".tar.xz") || n.endsWith(".txz") -> ArchiveKind.TAR_XZ
            n.endsWith(".tar.bz2") || n.endsWith(".tbz2") || n.endsWith(".tbz") -> ArchiveKind.TAR_BZ2
            n.endsWith(".tar") -> ArchiveKind.TAR
            listOf(".zip", ".apk", ".jar", ".apex", ".apks", ".xapk", ".aab").any { n.endsWith(it) } -> ArchiveKind.ZIP
            else -> null
        }
    }

    /** Folder name an archive extracts into: "rom.zip" -> "rom", "a.tar.gz" -> "a". */
    fun extractFolderName(name: String): String {
        val n = name.lowercase()
        val cut = listOf(".tar.gz", ".tar.xz", ".tar.bz2", ".tgz", ".txz", ".tbz2", ".tbz", ".tar", ".zip", ".apk", ".jar", ".apex", ".apks", ".xapk", ".aab")
            .firstOrNull { n.endsWith(it) }
        val base = if (cut != null) name.dropLast(cut.length) else name
        return base.ifBlank { "extracted" }
    }

    private fun tarFlag(k: ArchiveKind) = when (k) {
        ArchiveKind.TAR_GZ -> "z"; ArchiveKind.TAR_BZ2 -> "j"; ArchiveKind.TAR_XZ -> "J"; else -> ""
    }

    fun archiveListCommand(path: String, k: ArchiveKind): String =
        if (k == ArchiveKind.ZIP) "unzip -l ${q(path)}" else "tar -t${tarFlag(k)}f ${q(path)}"

    private val ZIP_LINE = Regex("^\\s*(\\d+)\\s+\\d{2,4}[-/]\\d{2}[-/]\\d{2,4}\\s+\\d{2}:\\d{2}\\s+(.+)$")

    /** Parses `unzip -l` (Android ziptool and Info-ZIP print the same columns). */
    fun parseZipList(out: String): List<ArchiveItem> =
        out.lines().mapNotNull { line ->
            ZIP_LINE.find(line)?.let { m -> ArchiveItem(m.groupValues[2], m.groupValues[1].toLongOrNull()) }
        }

    fun parseTarList(out: String): List<ArchiveItem> =
        out.lines().map { it.trimEnd() }.filter { it.isNotEmpty() && !it.startsWith("tar:") }.map { ArchiveItem(it, null) }

    /** An entry that would land outside the extract folder (zip-slip). */
    fun unsafeEntry(name: String): Boolean {
        val n = name.replace('\\', '/')
        if (n.startsWith("/")) return true
        return n.split('/').any { it == ".." }
    }

    /**
     * Extract into a fresh folder next to the archive. The folder name is
     * made unique in the shell ("rom", "rom (2)", ...), and the line
     * "@@OK <folder>" reports where it went.
     */
    fun extractCommand(archive: String, k: ArchiveKind): String {
        val dir = parent(archive)
        val base = extractFolderName(baseName(archive))
        val run = if (k == ArchiveKind.ZIP) "unzip -o -q ${q(archive)} -d \"\$d\""
        else "tar -x${tarFlag(k)}f ${q(archive)} -C \"\$d\""
        return "cd ${q(dir)} || exit 1; b=${q(base)}; d=\"\$b\"; i=2; " +
            "while [ -e \"\$d\" ] || [ -L \"\$d\" ]; do d=\"\$b (\$i)\"; i=\$((i+1)); done; " +
            "mkdir \"\$d\" && $run && echo \"@@OK \$d\""
    }

    // ---- text ------------------------------------------------------------

    const val TEXT_LIMIT = 512 * 1024
    const val TEXT_MARK = "@@TXT"
    const val BIN_MARK = "@@BIN"

    /** NUL bytes in the first 8 KB = binary. tr strips them; a length change gives it away. */
    fun textCommand(path: String): String {
        val f = q(path)
        return "n=\$(head -c 8192 $f | wc -c); m=\$(head -c 8192 $f | tr -d '\\000' | wc -c); " +
            "[ \"\$n\" = \"\$m\" ] || { echo $BIN_MARK; exit 0; }; echo $TEXT_MARK; head -c $TEXT_LIMIT $f"
    }

    fun looksBinary(bytes: ByteArray): Boolean = bytes.take(8192).any { it == 0.toByte() }
}

/** Result of a change: ok, or a reason fit to show. */
data class FilesResult(val ok: Boolean, val message: String = "")

object FilesBackend {

    enum class Lane { ROOT, SHIZUKU, FOXLINK, APP, NONE }

    @Volatile var lane: Lane = Lane.NONE
        private set

    fun hasAllFilesAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) {
            try { Environment.isExternalStorageManager() } catch (e: Exception) { false }
        } else {
            context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }

    private fun shizukuUsable(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    suspend fun detect(context: Context): Lane = withContext(Dispatchers.IO) {
        val l = when {
            RootShell.isRooted() -> Lane.ROOT
            shizukuUsable() -> Lane.SHIZUKU
            FoxlinkLane.isConnected() -> Lane.FOXLINK
            hasAllFilesAccess(context) -> Lane.APP
            else -> Lane.NONE
        }
        lane = l
        l
    }

    val hasShell get() = lane == Lane.ROOT || lane == Lane.SHIZUKU || lane == Lane.FOXLINK

    /** Runs through Shizuku's newProcess (shell identity). Same "Error: ..." contract as RootShell. */
    private fun shizukuExec(cmd: String): String = try {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", "{ $cmd\n} 2>&1"), null, null) as Process
        p.outputStream.close()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(120, TimeUnit.SECONDS)) {
            p.destroy()
            "Error: timeout"
        } else {
            val rc = p.exitValue()
            if (rc != 0) "Error: exit $rc: ${out.trim()}" else out.trim()
        }
    } catch (e: Throwable) {
        "Error: " + (e.cause?.message ?: e.message ?: e.javaClass.simpleName)
    }

    suspend fun sh(cmd: String): String = withContext(Dispatchers.IO) {
        when (lane) {
            Lane.SHIZUKU -> shizukuExec(cmd)
            Lane.ROOT, Lane.FOXLINK -> RootShell.execute(cmd)
            else -> "Error: no shell"
        }
    }

    private fun err(out: String) = out.removePrefix("Error: ").ifBlank { tr(R.string.ms_unknown_error) }

    /** Backend-side backstop for the UI guard: never touch a BLOCKED path. */
    private fun blocked(path: String, itself: Boolean): FilesResult? =
        if (FilesCore.zoneFor(path, itself) == FilesCore.Zone.BLOCKED) FilesResult(false, tr(R.string.files_blocked, path)) else null

    // ---- listing ---------------------------------------------------------

    /** null entries + message = couldn't open. */
    suspend fun list(dir: String): Pair<List<FilesCore.Entry>?, String?> = withContext(Dispatchers.IO) {
        if (hasShell) {
            val out = sh(FilesCore.listCommand(dir))
            if (out.startsWith("Error")) return@withContext null to err(out)
            val parsed = FilesCore.parseListing(out) ?: return@withContext null to "permission denied"
            parsed to null
        } else {
            val f = File(dir)
            val kids = f.listFiles() ?: return@withContext null to "permission denied"
            kids.map { k ->
                val link = try { java.nio.file.Files.isSymbolicLink(k.toPath()) } catch (e: Throwable) { false }
                val kind = when {
                    link && k.isDirectory -> FilesCore.Kind.LINK_DIR
                    link -> FilesCore.Kind.LINK_FILE
                    k.isDirectory -> FilesCore.Kind.DIR
                    k.isFile -> FilesCore.Kind.FILE
                    else -> FilesCore.Kind.OTHER
                }
                val mode = (if (k.canRead()) 0x124 else 0) or (if (k.canWrite()) 0x80 else 0)
                FilesCore.Entry(k.name, kind, if (k.isFile) k.length() else 0L, k.lastModified() / 1000, mode)
            } to null
        }
    }

    // ---- changes ---------------------------------------------------------

    suspend fun exists(path: String): Boolean = withContext(Dispatchers.IO) {
        if (hasShell) sh("if [ -e ${FilesCore.q(path)} ] || [ -L ${FilesCore.q(path)} ]; then echo YES; fi").contains("YES")
        else File(path).exists()
    }

    suspend fun mkdir(dir: String, name: String): FilesResult = withContext(Dispatchers.IO) {
        blocked(dir, itself = false)?.let { return@withContext it }
        val target = FilesCore.join(dir, name)
        if (exists(target)) return@withContext FilesResult(false, tr(R.string.files_exists, name))
        if (hasShell) {
            val out = sh("mkdir ${FilesCore.q(target)} && echo @@OK")
            if (out.contains("@@OK")) FilesResult(true) else FilesResult(false, err(out))
        } else {
            if (File(target).mkdir()) FilesResult(true) else FilesResult(false, "permission denied")
        }
    }

    suspend fun rename(path: String, newName: String): FilesResult =
        moveTo(path, FilesCore.join(FilesCore.parent(path), newName))

    private suspend fun moveTo(src: String, dest: String): FilesResult = withContext(Dispatchers.IO) {
        blocked(src, itself = true)?.let { return@withContext it }
        blocked(FilesCore.parent(dest), itself = false)?.let { return@withContext it }
        if (exists(dest)) return@withContext FilesResult(false, tr(R.string.files_exists, FilesCore.baseName(dest)))
        if (hasShell) {
            val out = sh("mv ${FilesCore.q(src)} ${FilesCore.q(dest)} && echo @@OK")
            if (out.contains("@@OK")) FilesResult(true) else FilesResult(false, err(out))
        } else {
            val s = File(src)
            val ok = try {
                s.renameTo(File(dest)) || (s.copyRecursively(File(dest), overwrite = false) && s.deleteRecursively())
            } catch (e: Exception) { false }
            if (ok) FilesResult(true) else FilesResult(false, "permission denied")
        }
    }

    /** Copy or move [src] into the folder [destDir]. A copy into its own folder gets " (copy)". */
    suspend fun paste(src: String, destDir: String, move: Boolean): FilesResult = withContext(Dispatchers.IO) {
        blocked(destDir, itself = false)?.let { return@withContext it }
        val name = FilesCore.baseName(src)
        if (destDir == src || destDir.startsWith("$src/")) return@withContext FilesResult(false, tr(R.string.files_into_itself))
        var dest = FilesCore.join(destDir, name)
        if (move) return@withContext if (dest == src) FilesResult(true) else moveTo(src, dest)
        if (FilesCore.parent(src) == destDir) {
            var i = 1
            val dot = name.lastIndexOf('.').takeIf { it > 0 }
            while (exists(dest)) {
                val tag = if (i == 1) " (copy)" else " (copy $i)"
                dest = FilesCore.join(destDir, if (dot != null) name.substring(0, dot) + tag + name.substring(dot) else name + tag)
                i++
            }
        } else if (exists(dest)) {
            return@withContext FilesResult(false, tr(R.string.files_exists, name))
        }
        if (hasShell) {
            val out = sh("cp -a ${FilesCore.q(src)} ${FilesCore.q(dest)} && echo @@OK")
            if (out.contains("@@OK")) FilesResult(true) else FilesResult(false, err(out))
        } else {
            val ok = try { File(src).copyRecursively(File(dest), overwrite = false) } catch (e: Exception) { false }
            if (ok) FilesResult(true) else FilesResult(false, "permission denied")
        }
    }

    suspend fun delete(path: String): FilesResult = withContext(Dispatchers.IO) {
        blocked(path, itself = true)?.let { return@withContext it }
        if (hasShell) {
            val out = sh("rm -rf ${FilesCore.q(path)} && echo @@OK")
            if (out.contains("@@OK")) FilesResult(true) else FilesResult(false, err(out))
        } else {
            if (File(path).deleteRecursively()) FilesResult(true) else FilesResult(false, "permission denied")
        }
    }

    // ---- details ---------------------------------------------------------

    data class Details(val size: Long?, val perms: String, val owner: String, val modifiedSec: Long?, val context: String)

    suspend fun details(path: String): Details = withContext(Dispatchers.IO) {
        if (hasShell) {
            val p = FilesCore.q(path)
            val out = sh("stat -c '%s|%A|%U:%G|%Y' $p; ls -Zd $p 2>/dev/null")
            val lines = out.lines()
            val st = lines.firstOrNull()?.split('|') ?: emptyList()
            val ctx = lines.drop(1).firstOrNull()?.trim()?.substringBefore(' ')?.takeIf { it.contains(':') } ?: "—"
            if (out.startsWith("Error") || st.size < 4) Details(null, "—", "—", null, "—")
            else Details(st[0].toLongOrNull(), st[1], st[2], st[3].trim().toLongOrNull(), ctx)
        } else {
            val f = File(path)
            Details(f.length(), (if (f.canRead()) "r" else "-") + (if (f.canWrite()) "w" else "-"), "—", f.lastModified() / 1000, "—")
        }
    }

    suspend fun folderSize(path: String): Long? = withContext(Dispatchers.IO) {
        if (hasShell) {
            val out = sh("du -sk ${FilesCore.q(path)} 2>/dev/null | cut -f1")
            out.lines().lastOrNull()?.trim()?.toLongOrNull()?.times(1024)
        } else {
            try { File(path).walkTopDown().filter { it.isFile }.sumOf { it.length() } } catch (e: Exception) { null }
        }
    }

    // ---- text ------------------------------------------------------------

    sealed class Text {
        data class Ok(val text: String, val truncated: Boolean) : Text()
        object Binary : Text()
        data class Failed(val why: String) : Text()
    }

    suspend fun readText(path: String, size: Long): Text = withContext(Dispatchers.IO) {
        val truncated = size > FilesCore.TEXT_LIMIT
        if (hasShell) {
            val out = sh(FilesCore.textCommand(path))
            when {
                out.startsWith("Error") -> Text.Failed(err(out))
                out.startsWith(FilesCore.BIN_MARK) -> Text.Binary
                out.startsWith(FilesCore.TEXT_MARK) -> Text.Ok(out.removePrefix(FilesCore.TEXT_MARK).removePrefix("\n"), truncated)
                else -> Text.Failed(out.take(200))
            }
        } else {
            try {
                val bytes = File(path).inputStream().use { s ->
                    val buf = ByteArray(minOf(size, FilesCore.TEXT_LIMIT.toLong()).toInt().coerceAtLeast(0))
                    var n = 0
                    while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                    buf.copyOf(n)
                }
                if (FilesCore.looksBinary(bytes)) Text.Binary else Text.Ok(String(bytes, Charsets.UTF_8), truncated)
            } catch (e: Exception) {
                Text.Failed(e.message ?: tr(R.string.auto_read_failed))
            }
        }
    }

    // ---- archives --------------------------------------------------------

    suspend fun archiveList(path: String, k: FilesCore.ArchiveKind): Pair<List<FilesCore.ArchiveItem>?, String?> = withContext(Dispatchers.IO) {
        if (hasShell) {
            val out = sh(FilesCore.archiveListCommand(path, k))
            if (out.startsWith("Error")) return@withContext null to err(out)
            (if (k == FilesCore.ArchiveKind.ZIP) FilesCore.parseZipList(out) else FilesCore.parseTarList(out)) to null
        } else if (k == FilesCore.ArchiveKind.ZIP) {
            try {
                ZipFile(path).use { z -> z.entries().toList().map { FilesCore.ArchiveItem(it.name, it.size.takeIf { s -> s >= 0 }) } } to null
            } catch (e: Exception) {
                null to (e.message ?: "unreadable")
            }
        } else {
            null to tr(R.string.files_tar_needs_shell)
        }
    }

    /** Extract next to the archive. ok.message = the folder it went into. */
    suspend fun extract(path: String, k: FilesCore.ArchiveKind, items: List<FilesCore.ArchiveItem>): FilesResult = withContext(Dispatchers.IO) {
        if (items.any { FilesCore.unsafeEntry(it.name) }) return@withContext FilesResult(false, tr(R.string.files_archive_unsafe))
        blocked(FilesCore.parent(path), itself = false)?.let { return@withContext it }
        if (hasShell) {
            val out = sh(FilesCore.extractCommand(path, k))
            val line = out.lines().firstOrNull { it.startsWith("@@OK ") }
            if (line != null) FilesResult(true, FilesCore.join(FilesCore.parent(path), line.removePrefix("@@OK ")))
            else FilesResult(false, err(out))
        } else if (k == FilesCore.ArchiveKind.ZIP) {
            try {
                val parentDir = File(path).parentFile ?: return@withContext FilesResult(false, tr(R.string.auto_no_folder))
                val base = FilesCore.extractFolderName(File(path).name)
                var dest = File(parentDir, base)
                var i = 2
                while (dest.exists()) { dest = File(parentDir, "$base ($i)"); i++ }
                if (!dest.mkdir()) return@withContext FilesResult(false, "permission denied")
                val root = dest.canonicalPath + File.separator
                ZipInputStream(File(path).inputStream().buffered()).use { zin ->
                    while (true) {
                        val e = zin.nextEntry ?: break
                        val out = File(dest, e.name)
                        if (!out.canonicalPath.startsWith(root)) return@withContext FilesResult(false, tr(R.string.files_archive_unsafe))
                        if (e.isDirectory) out.mkdirs() else {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { zin.copyTo(it) }
                        }
                    }
                }
                FilesResult(true, dest.path)
            } catch (e: Exception) {
                FilesResult(false, e.message ?: tr(R.string.auto_extract_failed))
            }
        } else {
            FilesResult(false, tr(R.string.files_tar_needs_shell))
        }
    }
}
