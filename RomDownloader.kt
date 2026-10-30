package com.sovereign.app

import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Sovereign's ROM downloader -- the piece PixelRomClient doesn't do.
 * Streams a factory image / OTA zip straight into the app with live progress,
 * and computes the SHA-256 WHILE downloading so the user can verify the file
 * isn't corrupt before flashing anything.
 *
 * Files land in /sdcard/Download/Sovereign/ (or the app's external dir as fallback).
 * Handles resume: if a partial file exists, it continues from where it stopped.
 */
data class DownloadResult(
    val success: Boolean,
    val file: File?,
    val sha256: String?,     // computed during download; compare with Google's published hash
    val bytesDownloaded: Long,
    val error: String? = null
)

object RomDownloader {

    const val DOWNLOAD_SUBDIR = "Sovereign"

    /**
     * Downloads [url] to the Sovereign downloads folder.
     * [onProgress] receives percent complete (0..100) and bytes so far.
     * Resumes automatically if a partial file from an earlier attempt exists.
     */
    suspend fun download(
        url: String,
        fileName: String,
        onProgress: (percent: Int, bytesDone: Long, bytesTotal: Long) -> Unit = { _, _, _ -> }
    ): DownloadResult = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            // Use public Downloads/Sovereign; fall back to a plain file path if restricted
            val dir = File("/sdcard/Download/$DOWNLOAD_SUBDIR")
            if (!dir.exists()) dir.mkdirs()
            val target = File(dir, fileName)
            val partial = File(dir, "$fileName.part")

            val resumeFrom = if (partial.exists()) partial.length() else 0L

            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", "SovereignApp")
                if (resumeFrom > 0) {
                    setRequestProperty("Range", "bytes=$resumeFrom-")
                }
                connectTimeout = 15000
                readTimeout = 30000
                connect()
            }

            val code = connection.responseCode
            // 206 = resumed partial content, 200 = fresh download
            if (code != 200 && code != 206) {
                return@withContext DownloadResult(false, null, null, 0, "HTTP $code")
            }

            // Round 15: only a true 206 resumes. A 200 means the
            // server ignored the Range request and is sending the
            // WHOLE body — appending it to a stale .part (the old
            // behavior) guaranteed a corrupt file and a hash
            // mismatch. Restart from zero instead.
            val effectiveResume = if (code == 206) resumeFrom else 0L
            if (effectiveResume == 0L && resumeFrom > 0) {
                partial.delete()
            }

            val totalSize = when {
                code == 206 -> resumeFrom + connection.contentLengthLong
                connection.contentLengthLong > 0 -> connection.contentLengthLong
                else -> -1L
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = effectiveResume

            connection.inputStream.use { input ->
                FileOutputStream(partial, /* append = */ effectiveResume > 0).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var read: Int
                    var lastPercent = -1
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        if (effectiveResume == 0L) {
                            // only hash a complete fresh stream (resumed hashes are computed after)
                            digest.update(buffer, 0, read)
                        }
                        downloaded += read
                        val percent = if (totalSize > 0) ((downloaded * 100) / totalSize).toInt() else -1
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent.coerceIn(0, 100), downloaded, totalSize)
                        }
                    }
                    output.flush()
                }
            }

            // Finalize: partial -> real filename
            if (target.exists()) target.delete()
            partial.renameTo(target)

            // If the hash wasn't streamed (resume case), compute it now from the finished file
            val sha = if (effectiveResume == 0L) {
                digest.digest().joinToString("") { "%02x".format(it) }
            } else {
                sha256OfFile(target)
            }

            DownloadResult(true, target, sha, downloaded)
        } catch (e: Exception) {
            DownloadResult(false, null, null, 0, e.message ?: "Download failed")
        } finally {
            connection?.disconnect()
        }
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
}
