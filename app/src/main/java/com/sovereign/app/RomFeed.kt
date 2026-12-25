package com.sovereign.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the running custom ROM's own update feed: the same address its
 * built-in updater (LineageOS Updater or a fork of it, like AuroraOSP's) is
 * configured with, so the builds listed are exactly the ROM's official zips.
 *
 * Feed address: the `lineage.updater.uri` prop if set, else the updater app's
 * `updater_server_url` string (read with the ROM's overlays applied). The
 * placeholders are filled the way LineageOS Updater fills them.
 */
object RomFeed {

    data class Build(
        val fileName: String,
        val url: String,
        val size: Long,
        val sha256: String?,
        val datetime: Long,
        val version: String,
        val osPatchLevel: String?,
        val isIncremental: Boolean,
        val sourceIncremental: String?,
        /** name -> (offset, size) of files stored in the zip, when the feed lists them. */
        val zipEntries: Map<String, Pair<Long, Long>>,
    )

    private const val UPDATER_PKG = "org.lineageos.updater"
    private const val TIMEOUT_MS = 20_000

    /**
     * Feed addresses of known ROMs, used when the updater app can't be read
     * (some ROMs hide it from other apps). Same placeholders as the updater.
     */
    private val KNOWN_FEEDS = mapOf(
        "AuroraOSP" to "https://raw.githubusercontent.com/auroraOSP/android_vendor_official_devices/refs/heads/main/OTA/device/{packagetype}/{device}.json",
    )

    /** The feed address for this phone, or null when the ROM has none we can read. */
    fun feedUrl(context: Context, props: Map<String, String>): String? {
        val template = props["lineage.updater.uri"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: updaterTemplate(context)
            ?: RomDetect.detect(props)?.name?.let { KNOWN_FEEDS[it] }
        android.util.Log.i("SovOta", "feed template: $template")
        if (template.isNullOrEmpty() || !template.startsWith("https://")) return null
        val device = props["ro.lineage.device"]?.takeIf { it.isNotBlank() }
            ?: props["ro.product.device"].orEmpty()
        val url = template
            .replace("{device}", device)
            .replace("{type}", props["ro.lineage.releasetype"].orEmpty().lowercase())
            .replace("{incr}", props["ro.build.version.incremental"].orEmpty())
            .replace("{packagetype}", props["ro.lineage.packagetype"].orEmpty())
        android.util.Log.i("SovOta", "feed url: $url")
        return url.takeIf { '{' !in it }
    }

    /** The updater app's configured feed address (with the ROM's overlays applied). */
    private fun updaterTemplate(context: Context): String? = try {
        val res = context.packageManager.getResourcesForApplication(UPDATER_PKG)
        val id = res.getIdentifier("updater_server_url", "string", UPDATER_PKG)
        if (id != 0) res.getString(id).trim() else null
    } catch (e: Exception) {
        android.util.Log.w("SovOta", "can't read $UPDATER_PKG resources: $e")
        null
    }

    /** Downloads and parses the feed. Throws on network or format errors. */
    fun fetch(feedUrl: String): List<Build> {
        val conn = (URL(feedUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
        }
        try {
            if (conn.responseCode != 200) throw java.io.IOException("HTTP ${conn.responseCode}")
            return parse(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Two shapes are understood: LineageOS Updater's `{"response":[build…]}`
     * and AuroraOSP's `[ {…, "files":[file…]} ]`. Newest build first.
     */
    internal fun parse(json: String): List<Build> {
        val items: JSONArray = when (val root = JSONTokener(json).nextValue()) {
            is JSONArray -> root
            is JSONObject -> root.optJSONArray("response") ?: JSONArray().put(root)
            else -> throw IllegalArgumentException("unexpected feed")
        }
        val out = ArrayList<Build>()
        for (i in 0 until items.length()) {
            val build = items.optJSONObject(i) ?: continue
            val files = build.optJSONArray("files")
            if (files != null) {
                for (j in 0 until files.length()) {
                    val f = files.optJSONObject(j) ?: continue
                    val type = f.optString("type", "package")
                    if (type.isNotEmpty() && type != "package") continue
                    toBuild(f, build)?.let(out::add)
                }
            } else {
                toBuild(build, build)?.let(out::add)
            }
        }
        return out.sortedByDescending { it.datetime }
    }

    private fun toBuild(f: JSONObject, parent: JSONObject): Build? {
        val url = f.optString("url").trim()
        if (!url.startsWith("https://")) return null
        val name = f.optString("filename").ifBlank { url.substringAfterLast('/') }
        return Build(
            fileName = name,
            url = url,
            size = f.optLong("size", 0L),
            sha256 = f.optString("sha256").trim().lowercase().takeIf { it.matches(Regex("[0-9a-f]{64}")) },
            datetime = f.optLong("datetime", parent.optLong("datetime", 0L)),
            version = parent.optString("version").ifBlank { f.optString("version") },
            osPatchLevel = f.optString("os_patch_level").takeIf { it.isNotBlank() },
            isIncremental = parent.optBoolean("is_incremental", false),
            sourceIncremental = parent.optString("source_incremental").takeIf { it.isNotBlank() },
            zipEntries = parsePropertyFiles(f.optString("ota_property_files")),
        )
    }

    /** `payload.bin:4824:3803560853,payload_properties.txt:…` -> name -> (offset, size). */
    internal fun parsePropertyFiles(s: String): Map<String, Pair<Long, Long>> {
        val out = HashMap<String, Pair<Long, Long>>()
        for (part in s.split(',')) {
            val bits = part.trim().split(':')
            if (bits.size != 3) continue
            val off = bits[1].toLongOrNull() ?: continue
            val len = bits[2].toLongOrNull() ?: continue
            if (off >= 0 && len >= 0) out[bits[0]] = off to len
        }
        return out
    }

    // ---- reading inside the zip over HTTP ----------------------------------

    /** Bytes [offset, offset+length) of [url], via an HTTP range request. */
    fun rangeGet(url: String, offset: Long, length: Int): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Range", "bytes=$offset-${offset + length - 1}")
        }
        try {
            if (conn.responseCode != 206) throw java.io.IOException("server ignored the range (HTTP ${conn.responseCode})")
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.size != length) throw java.io.IOException("short read")
            return bytes
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Where payload.bin and payload_properties.txt sit in the zip. Uses the
     * feed's ota_property_files when present, else reads the zip's central
     * directory with range requests. Both entries must be stored uncompressed.
     */
    fun locatePayload(build: Build): Map<String, Pair<Long, Long>> {
        val want = listOf("payload.bin", "payload_properties.txt")
        if (want.all { it in build.zipEntries }) return build.zipEntries
        return locateInZip(build.url, build.size, want)
    }

    internal fun locateInZip(url: String, total: Long, names: List<String>): Map<String, Pair<Long, Long>> {
        if (total < 22) throw java.io.IOException("file too small")
        val tailLen = minOf(total, 65_557L).toInt()
        val tailStart = total - tailLen
        val tail = rangeGet(url, tailStart, tailLen)
        var eocd = -1
        for (i in tail.size - 22 downTo 0) if (u32(tail, i) == 0x06054b50L) { eocd = i; break }
        if (eocd < 0) throw java.io.IOException("not a zip")
        var cdSize = u32(tail, eocd + 12)
        var cdOffset = u32(tail, eocd + 16)
        if (cdOffset == 0xFFFFFFFFL || cdSize == 0xFFFFFFFFL) {
            val loc = eocd - 20
            if (loc < 0 || u32(tail, loc) != 0x07064b50L) throw java.io.IOException("bad zip64 locator")
            val recOff = u64(tail, loc + 8)
            val rec = if (recOff >= tailStart) tail.copyOfRange((recOff - tailStart).toInt(), (recOff - tailStart).toInt() + 56)
                      else rangeGet(url, recOff, 56)
            if (u32(rec, 0) != 0x06064b50L) throw java.io.IOException("bad zip64 record")
            cdSize = u64(rec, 40)
            cdOffset = u64(rec, 48)
        }
        if (cdSize <= 0 || cdSize > 16L * 1024 * 1024) throw java.io.IOException("odd central directory")
        val cd = if (cdOffset >= tailStart && cdOffset + cdSize <= total) tail.copyOfRange((cdOffset - tailStart).toInt(), (cdOffset - tailStart + cdSize).toInt())
                 else rangeGet(url, cdOffset, cdSize.toInt())
        val out = HashMap<String, Pair<Long, Long>>()
        var p = 0
        while (p + 46 <= cd.size && u32(cd, p) == 0x02014b50L) {
            val method = u16(cd, p + 10)
            var compSize = u32(cd, p + 20)
            val nameLen = u16(cd, p + 28)
            val extraLen = u16(cd, p + 30)
            val commentLen = u16(cd, p + 32)
            var lho = u32(cd, p + 42)
            val name = String(cd, p + 46, nameLen, Charsets.UTF_8)
            // zip64 extra: uncompressed, compressed, offset, in that order, each only if its field is 0xFFFFFFFF
            var e = p + 46 + nameLen
            val eEnd = e + extraLen
            while (e + 4 <= eEnd) {
                val id = u16(cd, e); val sz = u16(cd, e + 2)
                if (id == 1) {
                    var q = e + 4
                    if (u32(cd, p + 24) == 0xFFFFFFFFL) q += 8
                    if (compSize == 0xFFFFFFFFL) { compSize = u64(cd, q); q += 8 }
                    if (lho == 0xFFFFFFFFL) { lho = u64(cd, q) }
                }
                e += 4 + sz
            }
            if (name in names) {
                if (method != 0) throw java.io.IOException("$name is compressed")
                val local = rangeGet(url, lho, 30)
                if (u32(local, 0) != 0x04034b50L) throw java.io.IOException("bad local header")
                out[name] = (lho + 30 + u16(local, 26) + u16(local, 28)) to compSize
            }
            p += 46 + nameLen + extraLen + commentLen
        }
        return out
    }

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun u32(b: ByteArray, o: Int): Long =
        (u16(b, o).toLong()) or (u16(b, o + 2).toLong() shl 16)
    private fun u64(b: ByteArray, o: Int): Long = u32(b, o) or (u32(b, o + 4) shl 32)
}
