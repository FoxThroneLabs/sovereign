package com.sovereign.app

import androidx.compose.ui.res.stringResource
import android.util.Base64
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

/**
 * ModuleCodeViewer — the read-only code inspector for Sovereign-NATIVE
 * modules. The founder's ruling (Dec 8): users must be able to read the
 * exact code of Sovereign's own modules so they can see for themselves
 * that nothing in them is malicious. Magisk-compat modules get NO code
 * view anywhere — this file is only ever reached with a Sovereign
 * engine module (store catalog row, or an installed module whose id is
 * in sovereignEngineModuleIds). The foreign tree (/data/adb/modules),
 * the storage picker and the X-Ray picker have no path here.
 *
 * Two sources:
 *  - Package: a store zip on disk (downloaded by RomDownloader to
 *    /sdcard/Download/Sovereign). Read with ZipFile — never unpacked,
 *    never installed by viewing. The package SHA-256 shown is the
 *    computed hash of the exact file being read. When the catalog
 *    publishes a signature for the module, the viewer also shows the
 *    ModuleSigning verdict for those exact bytes against the pinned
 *    module key; when it publishes none, the hash stands alone,
 *    stated plainly with NO verification claim.
 *  - Installed: the engine tree at ModuleEngine.MODULES_DIR/<id>, read
 *    live through RootShell (find / sha256sum / stat / base64-cat —
 *    the same shell door the module lists use), so the user reads the
 *    exact installed bytes, not a re-download.
 *
 * STRICTLY read-only: nothing in this file writes, moves, deletes or
 * executes module content. The only shell commands issued are find,
 * sha256sum, stat, cat-via-base64 and (inside RootShell) the same
 * read primitives the module screens already use.
 */

// ---------------------------------------------------------------------------
// Pure rules (unit-tested in ModuleCodeViewerTest)
// ---------------------------------------------------------------------------

object ModuleCodeRules {

    /** How many leading bytes decide text vs binary when a name can't. */
    const val SNIFF_BYTES = 512

    /** Text entries larger than this are listed but not rendered. */
    const val MAX_TEXT_BYTES = 1_000_000L

    private val TEXT_EXTENSIONS = setOf(
        "sh", "bash", "zsh", "prop", "properties", "txt", "text", "md",
        "markdown", "rst", "json", "json5", "xml", "yml", "yaml", "toml",
        "ini", "cfg", "conf", "config", "rule", "rules", "rc", "mk", "am",
        "bp", "gradle", "kts", "kt", "java", "c", "h", "cc", "cpp", "cxx",
        "hpp", "py", "rb", "pl", "pm", "js", "ts", "jsx", "tsx", "html",
        "htm", "css", "csv", "tsv", "te", "fc", "cil", "if", "spt",
        "service", "socket", "timer", "target", "mount", "automount",
        "path", "slice", "scope", "desktop", "env", "list"
    )

    private val TEXT_BASENAMES = setOf(
        "license", "licence", "readme", "notice", "authors", "changelog",
        "changes", "copying", "makefile", "dockerfile", "update-binary",
        "updater-script"
    )

    private val BINARY_EXTENSIONS = setOf(
        "zip", "jar", "apk", "apex", "so", "o", "a", "ko", "bin", "dat",
        "dex", "odex", "oat", "vdex", "art", "png", "jpg", "jpeg", "gif",
        "webp", "bmp", "ico", "icns", "mp3", "mp4", "m4a", "wav", "ogg",
        "webm", "mkv", "ttf", "otf", "woff", "woff2", "gz", "tgz", "xz",
        "bz2", "lz4", "zst", "7z", "tar", "db", "sqlite", "sqlite3",
        "class", "pyc", "img", "iso", "pb", "proto.bin"
    )

    fun extensionOf(path: String): String {
        val name = path.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return ""
        return name.substring(dot + 1).lowercase()
    }

    /**
     * Name-only verdict: true (text) / false (binary) when the name
     * settles it, null when the bytes have to be sniffed.
     */
    fun nameVerdict(path: String): Boolean? {
        val base = path.substringAfterLast('/').lowercase()
        if (base in TEXT_BASENAMES) return true
        val ext = extensionOf(path)
        if (ext in TEXT_EXTENSIONS) return true
        if (ext in BINARY_EXTENSIONS) return false
        return null
    }

    /**
     * Sniff: text holds no NUL byte and is valid UTF-8. A sniff
     * window can cut a multi-byte character at its very end, so a
     * final sequence that is merely TRUNCATED (its present bytes are
     * proper continuations) still counts as text — but an invalid
     * byte anywhere, including near the end, does not.
     */
    fun looksLikeText(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return true
        for (b in bytes) if (b == 0.toByte()) return false
        var i = 0
        while (i < bytes.size) {
            val lead = bytes[i].toInt() and 0xFF
            val len = when {
                lead < 0x80 -> 1
                lead in 0xC2..0xDF -> 2
                lead in 0xE0..0xEF -> 3
                lead in 0xF0..0xF4 -> 4
                else -> return false // stray continuation, overlong lead, or > U+10FFFF
            }
            if (i + len > bytes.size) {
                // Window cut the final character: text only if the
                // bytes that ARE present are valid continuations.
                for (j in i + 1 until bytes.size) {
                    if ((bytes[j].toInt() and 0xC0) != 0x80) return false
                }
                return true
            }
            for (j in i + 1 until i + len) {
                if ((bytes[j].toInt() and 0xC0) != 0x80) return false
            }
            if (len == 3) {
                val second = bytes[i + 1].toInt() and 0xFF
                if (lead == 0xE0 && second < 0xA0) return false // overlong
                if (lead == 0xED && second > 0x9F) return false // UTF-16 surrogate
            }
            if (len == 4) {
                val second = bytes[i + 1].toInt() and 0xFF
                if (lead == 0xF0 && second < 0x90) return false // overlong
                if (lead == 0xF4 && second > 0x8F) return false // beyond U+10FFFF
            }
            i += len
        }
        return true
    }

    /** Full classification: the name decides when it can; otherwise the sniff bytes do. */
    fun classify(path: String, sniffBytes: ByteArray?): Boolean {
        nameVerdict(path)?.let { return it }
        if (sniffBytes == null) return false
        return looksLikeText(sniffBytes)
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun isSha256Hex(s: String): Boolean =
        s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' }

    fun formatSize(bytes: Long): String = when {
        bytes < 0 -> "size unknown"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    /** One raw file fact as a reader measured it, before modeling. */
    data class RawEntry(
        val path: String,
        val sizeBytes: Long,
        val isText: Boolean,
        val sha256: String
    )

    /** The listing model: blanks dropped, sorted by path, display-ready. */
    fun buildListing(raw: List<RawEntry>): List<ModuleCodeEntry> =
        raw.filter { it.path.isNotBlank() }
            .map { ModuleCodeEntry(it.path, it.sizeBytes, it.isText, it.sha256) }
            .sortedBy { it.path.lowercase() }
}

data class ModuleCodeEntry(
    val path: String,
    val sizeBytes: Long,
    val isText: Boolean,
    val sha256: String
)

sealed interface ModuleCodeContent {
    data class Text(val text: String) : ModuleCodeContent
    object Binary : ModuleCodeContent
    object TooLarge : ModuleCodeContent
    object Failed : ModuleCodeContent
}

/** What the viewer is pointed at. Native modules only — see the file header. */
sealed interface ModuleCodeSource {
    data class Package(
        val zipFile: File,
        val downloadSha256: String?,
        val displayName: String,
        /** Catalog signature material for this module; null when unsigned. */
        val signature: ModuleSigning.Info? = null
    ) : ModuleCodeSource

    data class Installed(val moduleId: String) : ModuleCodeSource
}

class ModuleCodeListing(
    val title: String,
    val sourceLine: String,
    /** Zip sources only: the computed SHA-256 of the package file itself. */
    val packageSha256: String?,
    /**
     * Zip sources only: the signature verdict for the package bytes
     * against the pinned module key. Null for installed sources —
     * installed files are read live, they are not the signed zip.
     */
    val verification: ModuleSigning.State? = null,
    /** module.prop, parsed with the engine's own parser. */
    val declaration: Map<String, String>,
    val entries: List<ModuleCodeEntry>,
    val loadContent: suspend (ModuleCodeEntry) -> ModuleCodeContent
)

// ---------------------------------------------------------------------------
// Readers
// ---------------------------------------------------------------------------

object ModuleCodeReader {

    suspend fun read(source: ModuleCodeSource): ModuleCodeListing? = when (source) {
        is ModuleCodeSource.Package -> withContext(Dispatchers.IO) { readPackage(source) }
        is ModuleCodeSource.Installed -> readInstalled(source.moduleId)
    }

    private fun sha256OfFile(file: File): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    } catch (e: Exception) {
        null
    }

    private fun readPackage(source: ModuleCodeSource.Package): ModuleCodeListing? {
        val zipFile = source.zipFile
        if (!zipFile.isFile) return null
        val packageSha = sha256OfFile(zipFile) ?: source.downloadSha256
        // The signature verdict covers the exact package bytes.
        val verification = ModuleSigning.stateFor(
            source.signature,
            try { zipFile.readBytes() } catch (e: Exception) { null }
        )
        val contents = mutableMapOf<String, ByteArray>()
        val raws = mutableListOf<ModuleCodeRules.RawEntry>()
        var declaration: Map<String, String> = emptyMap()
        var declarationDepth = Int.MAX_VALUE
        try {
            ZipFile(zipFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val name = entry.name
                    val digest = MessageDigest.getInstance("SHA-256")
                    val baos = ByteArrayOutputStream()
                    var total = 0L
                    zip.getInputStream(entry).use { input ->
                        val buffer = ByteArray(64 * 1024)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            digest.update(buffer, 0, read)
                            total += read
                            if (total <= ModuleCodeRules.MAX_TEXT_BYTES) {
                                baos.write(buffer, 0, read)
                            }
                        }
                    }
                    val bytes = if (total <= ModuleCodeRules.MAX_TEXT_BYTES) {
                        baos.toByteArray()
                    } else {
                        null
                    }
                    val isText = bytes != null && ModuleCodeRules.classify(
                        name,
                        bytes.copyOf(minOf(ModuleCodeRules.SNIFF_BYTES, bytes.size))
                    )
                    if (isText && bytes != null) contents[name] = bytes
                    if (
                        (name == "module.prop" || name.endsWith("/module.prop")) &&
                        name.count { it == '/' } < declarationDepth && bytes != null
                    ) {
                        declarationDepth = name.count { it == '/' }
                        declaration = ModuleEngine.parseModuleProp(
                            String(bytes, Charsets.UTF_8)
                        )
                    }
                    raws.add(
                        ModuleCodeRules.RawEntry(
                            path = name,
                            sizeBytes = total,
                            isText = isText,
                            sha256 = digest.digest().joinToString("") { "%02x".format(it) }
                        )
                    )
                }
            }
        } catch (e: Exception) {
            return null
        }
        if (raws.isEmpty()) return null
        val listingEntries = ModuleCodeRules.buildListing(raws)
        return ModuleCodeListing(
            title = declaration["name"] ?: source.displayName,
            sourceLine = "Store package — downloaded only to read. Nothing was installed.",
            packageSha256 = packageSha,
            verification = verification,
            declaration = declaration,
            entries = listingEntries,
            loadContent = { entry ->
                if (!entry.isText) {
                    ModuleCodeContent.Binary
                } else {
                    contents[entry.path]?.let {
                        ModuleCodeContent.Text(String(it, Charsets.UTF_8))
                    } ?: ModuleCodeContent.Failed
                }
            }
        )
    }

    private suspend fun readInstalled(moduleId: String): ModuleCodeListing? {
        if (!ModuleEngine.validModuleId(moduleId)) return null
        val dir = "${ModuleEngine.MODULES_DIR}/$moduleId"

        val listOut = RootShell.execute("find $dir -type f")
        if (listOut.isBlank() || listOut.startsWith("Error")) return null
        val paths = listOut.lines().map { it.trim() }
            .filter { it.startsWith("$dir/") }
        if (paths.isEmpty()) return null

        val hashes = mutableMapOf<String, String>()
        val hashOut = RootShell.execute("find $dir -type f -exec sha256sum {} +")
        if (!hashOut.startsWith("Error")) {
            for (line in hashOut.lines()) {
                val t = line.trim()
                if (t.length < 66) continue
                val hash = t.substring(0, 64)
                val path = t.substring(64).trim().removePrefix("*")
                if (ModuleCodeRules.isSha256Hex(hash)) hashes[path] = hash
            }
        }

        val sizes = mutableMapOf<String, Long>()
        val statOut = RootShell.execute("find $dir -type f -exec stat -c '%s %n' {} +")
        if (!statOut.startsWith("Error")) {
            for (line in statOut.lines()) {
                val t = line.trim()
                val split = t.indexOf(' ')
                if (split <= 0) continue
                val size = t.substring(0, split).toLongOrNull() ?: continue
                sizes[t.substring(split + 1).trim()] = size
            }
        }

        val propText = RootShell.execute("cat $dir/module.prop")
        val declaration = if (propText.isNotBlank() && !propText.startsWith("Error")) {
            ModuleEngine.parseModuleProp(propText)
        } else {
            emptyMap()
        }

        val raws = paths.map { abs ->
            val rel = abs.removePrefix("$dir/")
            val size = sizes[abs] ?: -1L
            // The name decides when it can. When it can't, a small
            // enough file is a text CANDIDATE: its bytes are sniffed
            // for real when the user opens it, and the detail view
            // corrects the label if the sniff says binary.
            val isText = ModuleCodeRules.nameVerdict(rel)
                ?: (size >= 0 && size <= ModuleCodeRules.MAX_TEXT_BYTES)
            ModuleCodeRules.RawEntry(rel, size, isText, hashes[abs] ?: "")
        }
        val listingEntries = ModuleCodeRules.buildListing(raws)
        return ModuleCodeListing(
            title = declaration["name"] ?: moduleId,
            sourceLine = "Installed files — read live from the module engine tree.",
            packageSha256 = null,
            declaration = declaration,
            entries = listingEntries,
            loadContent = { entry ->
                when {
                    !entry.isText -> ModuleCodeContent.Binary
                    entry.sizeBytes > ModuleCodeRules.MAX_TEXT_BYTES ->
                        ModuleCodeContent.TooLarge
                    else -> {
                        val b64 = RootShell.execute("base64 \"$dir/${entry.path}\"")
                        if (b64.isBlank() || b64.startsWith("Error")) {
                            ModuleCodeContent.Failed
                        } else {
                            val bytes = try {
                                Base64.decode(
                                    b64.filter {
                                        it.isLetterOrDigit() || it == '+' || it == '/' || it == '='
                                    },
                                    Base64.DEFAULT
                                )
                            } catch (e: Exception) {
                                null
                            }
                            when {
                                bytes == null -> ModuleCodeContent.Failed
                                !ModuleCodeRules.looksLikeText(bytes) ->
                                    ModuleCodeContent.Binary
                                else -> ModuleCodeContent.Text(
                                    String(bytes, Charsets.UTF_8)
                                )
                            }
                        }
                    }
                }
            }
        )
    }
}

// ---------------------------------------------------------------------------
// Viewer UI (full-screen, read-only)
// ---------------------------------------------------------------------------

@Composable
fun ModuleCodeViewerDialog(source: ModuleCodeSource, onDismiss: () -> Unit) {
    val theme = currentTheme()
    var listing by remember(source) { mutableStateOf<ModuleCodeListing?>(null) }
    var loadFailed by remember(source) { mutableStateOf(false) }
    var openEntry by remember(source) { mutableStateOf<ModuleCodeEntry?>(null) }
    var content by remember(source) { mutableStateOf<ModuleCodeContent?>(null) }

    LaunchedEffect(source) {
        val loaded = ModuleCodeReader.read(source)
        if (loaded == null) loadFailed = true else listing = loaded
    }
    LaunchedEffect(openEntry, listing) {
        val entry = openEntry
        val current = listing
        content = null
        if (entry != null && current != null) {
            content = withContext(Dispatchers.IO) { current.loadContent(entry) }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            color = theme.opaqueCardFill(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = listing?.title ?: "Module code",
                            color = theme.headingText,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.read_only_nothing_here_can_run_or_change_anythin),
                            color = theme.mutedText,
                            fontSize = 12.sp
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.close_2), color = theme.accent, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))

                val current = listing
                when {
                    loadFailed -> Text(
                        stringResource(R.string.couldn_t_read_this_module_s_files),
                        color = theme.bodyText,
                        fontSize = 14.sp
                    )
                    current == null -> Text(
                        stringResource(R.string.reading_module_files),
                        color = theme.mutedText,
                        fontSize = 14.sp
                    )
                    openEntry != null -> {
                        val entry = openEntry!!
                        TextButton(onClick = { openEntry = null }) {
                            Text(stringResource(R.string.all_files), color = theme.accent, fontSize = 13.sp)
                        }
                        Text(
                            text = entry.path,
                            color = theme.headingText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "${ModuleCodeRules.formatSize(entry.sizeBytes)}" +
                                if (entry.sha256.isNotBlank()) " · SHA-256 ${entry.sha256}" else "",
                            color = theme.mutedText,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        when (val c = content) {
                            null -> Text(
                                stringResource(R.string.loading),
                                color = theme.mutedText,
                                fontSize = 13.sp
                            )
                            is ModuleCodeContent.Text -> {
                                SelectionContainer {
                                    Text(
                                        text = c.text,
                                        color = theme.bodyText,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                    )
                                }
                            }
                            ModuleCodeContent.Binary -> Text(
                                stringResource(R.string.binary_file_shown_by_name_size_and_hash_instead),
                                color = theme.bodyText,
                                fontSize = 13.sp
                            )
                            ModuleCodeContent.TooLarge -> Text(
                                stringResource(R.string.this_file_is_over_the_1_mb_display_limit_its_has),
                                color = theme.bodyText,
                                fontSize = 13.sp
                            )
                            ModuleCodeContent.Failed -> Text(
                                stringResource(R.string.couldn_t_read_this_file),
                                color = theme.bodyText,
                                fontSize = 13.sp
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = current.sourceLine,
                            color = theme.mutedText,
                            fontSize = 12.sp
                        )
                        current.packageSha256?.let { sha ->
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.fmt_package_sha, sha),
                                color = theme.mutedText,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            if (current.verification == null) {
                                Text(
                                    text = stringResource(R.string.the_catalog_publishes_no_hash_for_this_module_so),
                                    color = theme.mutedText,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        current.verification?.let { state ->
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = ModuleSigning.labelFor(state),
                                color = when (state) {
                                    ModuleSigning.State.VERIFIED -> Color(0xFF4ADE80)
                                    ModuleSigning.State.MISMATCH -> Color(0xFFEF4444)
                                    else -> theme.bodyText
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = when (state) {
                                    ModuleSigning.State.VERIFIED ->
                                        "The signature checks out against Sovereign's pinned module key: this package is genuine and untampered. Signing proves where a module came from — it is not a guarantee that a module is safe, which is why this viewer exists."
                                    ModuleSigning.State.MISMATCH ->
                                        "This package does NOT check out against Sovereign's signing key. It is not the package Sovereign published — do not trust it as a genuine Sovereign module."
                                    ModuleSigning.State.UNSIGNED ->
                                        "The catalog publishes no signature for this module, so the hash above is only the computed hash of the exact file you are reading — not a verification."
                                    ModuleSigning.State.SIGNED_UNVERIFIED ->
                                        "The catalog publishes a signature for this module, but this copy of the package could not be read back for checking."
                                },
                                color = theme.mutedText,
                                fontSize = 11.sp
                            )
                        }
                        val decl = current.declaration
                        if (decl.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            val summary = listOf(
                                decl["id"]?.let { "id: $it" },
                                decl["version"]?.let { "version: $it" },
                                decl["author"]?.let { "author: $it" },
                                decl["description"]?.let { it }
                            ).filterNotNull()
                            summary.forEach { line ->
                                Text(
                                    text = line,
                                    color = theme.bodyText,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(
                                R.string.fmt_n_files_size,
                                current.entries.size,
                                ModuleCodeRules.formatSize(
                                    current.entries.sumOf { maxOf(it.sizeBytes, 0L) }
                                )
                            ),
                            color = theme.mutedText,
                            fontSize = 12.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(current.entries, key = { it.path }) { entry ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { openEntry = entry }
                                        .padding(vertical = 7.dp)
                                ) {
                                    Text(
                                        text = entry.path,
                                        color = theme.bodyText,
                                        fontSize = 13.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        text = (if (entry.isText) "TEXT" else "BINARY") +
                                            " · " + ModuleCodeRules.formatSize(entry.sizeBytes) +
                                            if (entry.sha256.isNotBlank()) {
                                                " · ${entry.sha256.take(16)}…"
                                            } else {
                                                ""
                                            },
                                        color = theme.mutedText,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
