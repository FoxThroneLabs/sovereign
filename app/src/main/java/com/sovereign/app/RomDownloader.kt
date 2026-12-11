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
     *
     * Round 23 (2026-10-31): two seam fixes, both proven by the
     * Neo Backup hash-mismatch failure the same night.
     * 1. A server that ignores the Range header answers 200 with
     *    the FULL body. The old code keyed the append flag on the
     *    pre-request state (a .part existed), so the full file was
     *    appended to the stale partial: prefix + whole file, a
     *    hash mismatch on every later check. Append now requires
     *    an actual 206; a 200 restarts the partial cleanly.
     * 2. renameTo's result went unchecked. On shared storage it
     *    can fail silently, leaving no target file at all - which
     *    the caller then reported as a hash mismatch. A failed
     *    rename now falls back to a stream copy.
     * 3. A stored partial longer than the file on the server
     *    (stale, or the asset shrank under the same name) draws a
     *    416 and could never resume. It is deleted and the
     *    download restarts fresh, once.
     */
    suspend fun download(
        url: String,
        fileName: String,
        onProgress: (percent: Int, bytesDone: Long, bytesTotal: Long) -> Unit = { _, _, _ -> }
    ): DownloadResult = downloadImpl(url, fileName, onProgress, restarted = false)

    // Round 33: the real body, with a `restarted` flag that bounds the 416
    // retry to a single attempt. Kept private and separate so the public
    // download() signature is unchanged — callers pass onProgress as a trailing
    // lambda, so the flag must not be a trailing parameter on the public API.
    private suspend fun downloadImpl(
        url: String,
        fileName: String,
        onProgress: (percent: Int, bytesDone: Long, bytesTotal: Long) -> Unit,
        restarted: Boolean
    ): DownloadResult = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            // Use public Downloads/Sovereign; fall back to a plain file path if restricted
            val dir = File("/sdcard/Download/$DOWNLOAD_SUBDIR")
            if (!dir.exists()) dir.mkdirs()
            val target = File(dir, fileName)
            // Round 35 (2026-12-10): scope the partial to THIS install's
            // uid. Every failure in this family — the 416 stack-overflow
            // crash, the "-new.zip" EACCES, the ".part.new" ENOENT — came
            // from reusing a FIXED temp name in a shared folder where a
            // file left by an OLDER install (different uid, undeletable
            // under scoped storage) squats the name and can be truncated,
            // half-deleted, or collided with. A uid-tagged partial is one
            // this install alone creates and owns, so none of that can
            // happen; the 416 retry can now actually delete its own
            // partial, and resume still works across this install's own
            // attempts. (The old `restarted`/.part.new dance is kept as a
            // belt-and-braces recursion bound, but no longer load-bearing.)
            val uidTag = android.os.Process.myUid()
            val partial = File(dir, "$fileName.part.$uidTag")

            val resumeFrom = if (partial.exists() && !restarted) partial.length() else 0L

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
            if (code == 416 && resumeFrom > 0 && !restarted) {
                // Round 23: the stored partial is longer than the
                // file the server has now - it can never resume.
                // Drop it and start over, ONCE. Round 33: the `restarted`
                // flag bounds this to a single retry, and that retry sends
                // no Range (resumeFrom == 0) to a fresh partial name, so it
                // cannot draw another 416 even when this stale .part cannot
                // be deleted (cross-uid scoped-storage ownership) - which is
                // what used to recurse without end and overflow the stack.
                connection.disconnect()
                partial.delete()
                return@withContext downloadImpl(url, fileName, onProgress, restarted = true)
            }
            // 206 = resumed partial content, 200 = fresh download
            if (code != 200 && code != 206) {
                return@withContext DownloadResult(false, null, null, 0, "HTTP $code")
            }

            // Round 23: append ONLY when the server actually honored
            // the Range request (206). A 200 means the full body is
            // coming, whatever we asked for.
            val appendToPartial = resumeFrom > 0 && code == 206
            val effectiveResume = if (appendToPartial) resumeFrom else 0L

            val totalSize = when {
                code == 206 -> resumeFrom + connection.contentLengthLong
                connection.contentLengthLong > 0 -> connection.contentLengthLong
                else -> -1L
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = effectiveResume

            connection.inputStream.use { input ->
                FileOutputStream(partial, /* append = */ appendToPartial).use { output ->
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

            // A cleanly closed stream can still be short (a proxy cut
            // the body, the server lied about its length). If a total
            // was named and we don't hold all of it, the download
            // FAILED - it is not a partial success.
            if (totalSize > 0 && downloaded != totalSize) {
                partial.delete()
                return@withContext DownloadResult(false, null, null, downloaded, "Incomplete download: $downloaded of $totalSize bytes")
            }

            // Finalize: partial -> real filename. Round 23: check the
            // rename - a silent failure here used to surface later as
            // a phantom hash mismatch on a file that never landed.
            //
            // Round 32 (2026-11-21): a target left behind by an OLDER
            // install of this app (different uid) cannot be deleted or
            // overwritten by the current install - scoped storage
            // ownership. delete() silently returns false, the rename
            // fails because the target still exists, and the fallback
            // copy dies with EACCES, failing a download whose bytes
            // all arrived (proven on-device: sovereign-core.zip, the
            // store install died at exactly this step). When the
            // target cannot be cleared, finalize under a fresh name
            // this install owns instead of failing; every caller
            // consumes the returned file, never the requested name.
            //
            // Round 34 (2026-12-10): the "-new" name can ITSELF be a
            // stale cross-uid file this install can neither delete nor
            // open (proven on-device: sovereign-battery-guardian-new.zip
            // died with "open failed: EACCES" at the fallback copy
            // below). One fixed fallback name just moves the squat one
            // step over. Walk to a name that is free or that we own, and
            // as a last resort use a timestamp this install is
            // guaranteed to be the first to create.
            fun candidate(suffix: String): File {
                val baseName = fileName.substringBeforeLast('.')
                val ext = fileName.substringAfterLast('.', "")
                return File(dir, if (ext.isEmpty()) "$baseName$suffix" else "$baseName$suffix.$ext")
            }
            // Usable == does not exist, or exists and we could clear it.
            // A cross-uid file we cannot delete fails both and is skipped.
            fun usable(f: File): Boolean = !f.exists() || (f.delete() && !f.exists())

            val finalTarget = when {
                usable(target) -> target
                usable(candidate("-new")) -> candidate("-new")
                else -> candidate("-new-${System.currentTimeMillis()}")
            }
            if (!partial.renameTo(finalTarget)) {
                partial.inputStream().use { input ->
                    finalTarget.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                partial.delete()
            }

            // If the hash wasn't streamed (resume case), compute it now from the finished file
            val sha = if (effectiveResume == 0L) {
                digest.digest().joinToString("") { "%02x".format(it) }
            } else {
                sha256OfFile(finalTarget)
            }

            DownloadResult(true, finalTarget, sha, downloaded)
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
