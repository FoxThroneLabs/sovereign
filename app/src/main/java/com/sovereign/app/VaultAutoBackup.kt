package com.sovereign.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Automatic encrypted backup for ONE vault store at a time.
 *
 * Each store (real / decoy) backs up only itself: its own payload,
 * sealed under its own backup passphrase by [SovereignVault]'s export
 * machinery, written to its own chosen folder under the shared
 * [VaultBackupNames] pattern, keeping its own newest
 * [VaultBackupNames.KEEP]. A session in one store never reads, writes
 * or triggers the other store's backup — this engine keys everything
 * by which store changed, and a run touches only that store's
 * settings, folder and files.
 *
 * The trigger is a change: [SovereignVault] hands over a snapshot of
 * the store's payload (taken while the store is unlocked, the only
 * time its contents exist) plus its backup passphrase. Writes are
 * debounced on a single background thread, so a burst of edits makes
 * one file. The snapshot is dropped as soon as its write finishes or
 * fails; a failure is recorded in plain words for the settings block,
 * never retried in a loop.
 */
object VaultAutoBackup {
    private const val DEBOUNCE_MS = 4_000L

    /** What one backup write needs, captured while the store was unlocked. */
    private class Snapshot(val payloadJson: String, val passphrase: String)

    private val executor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "vault-auto-backup").apply { isDaemon = true }
    }
    private val snapshots = ConcurrentHashMap<Boolean, Snapshot>()
    private val tasks = ConcurrentHashMap<Boolean, ScheduledFuture<*>>()

    /** A store's payload changed. Schedules its backup, debounced. */
    fun onStoreChanged(context: Context, isDecoy: Boolean, payloadJson: String, passphrase: String) {
        if (!VaultSecurity.autoBackupEnabled(context, isDecoy)) return
        snapshots[isDecoy] = Snapshot(payloadJson, passphrase)
        schedule(context, isDecoy, DEBOUNCE_MS)
    }

    /** Write a store's backup as soon as the engine thread is free (setup just finished). */
    fun requestWriteNow(context: Context, isDecoy: Boolean, payloadJson: String, passphrase: String) {
        if (!VaultSecurity.autoBackupEnabled(context, isDecoy)) return
        snapshots[isDecoy] = Snapshot(payloadJson, passphrase)
        schedule(context, isDecoy, 0L)
    }

    /** Automatic backup was turned off for a store: forget its pending write. Its settings stay. */
    fun onStoreDisabled(isDecoy: Boolean) {
        snapshots.remove(isDecoy)
        tasks.remove(isDecoy)?.cancel(false)
    }

    /** A store was deleted: forget its pending write and its backup settings. */
    fun onStoreDeleted(context: Context, isDecoy: Boolean) {
        onStoreDisabled(isDecoy)
        VaultSecurity.clearAutoBackup(context, isDecoy)
    }

    private fun schedule(context: Context, isDecoy: Boolean, delayMs: Long) {
        tasks.remove(isDecoy)?.cancel(false)
        val appContext = context.applicationContext
        tasks[isDecoy] = executor.schedule({
            runBackup(appContext, isDecoy)
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun runBackup(context: Context, isDecoy: Boolean) {
        val snapshot = snapshots.remove(isDecoy) ?: return
        if (!VaultSecurity.autoBackupEnabled(context, isDecoy)) return
        val treeUriString = VaultSecurity.autoBackupTreeUri(context, isDecoy) ?: return
        // No folder chosen: automatic backup stays off (the settings
        // block says so) — this is not a failure, so nothing is recorded.
        try {
            val blob = SovereignVault.sealAutoBackupBlob(
                context, snapshot.payloadJson, snapshot.passphrase, isDecoy
            )
            val resolver = context.contentResolver
            val treeUri = Uri.parse(treeUriString)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(
                treeUri, DocumentsContract.getTreeDocumentId(treeUri)
            )
            val base = VaultSecurity.autoBackupBaseName(context, isDecoy)
            val name = VaultBackupNames.fileName(base, System.currentTimeMillis())
            val docUri = DocumentsContract.createDocument(
                resolver, parentDocUri, "application/octet-stream", name
            ) ?: throw IllegalStateException("the folder refused a new file")
            val written = resolver.openOutputStream(docUri)?.use { out ->
                out.write(blob)
                true
            } ?: false
            if (!written) throw IllegalStateException("could not write to the folder")
            rotate(context, treeUri, base)
            VaultSecurity.setAutoBackupLastAt(context, isDecoy, System.currentTimeMillis())
            VaultSecurity.setAutoBackupLastError(context, isDecoy, null)
        } catch (e: Exception) {
            VaultSecurity.setAutoBackupLastError(context, isDecoy, plainFailure(e))
        }
    }

    /** Delete this store's older backups in its folder, keeping the newest few under its current base name. */
    private fun rotate(context: Context, treeUri: Uri, base: String) {
        val resolver = context.contentResolver
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri, DocumentsContract.getTreeDocumentId(treeUri)
        )
        val names = mutableListOf<String>()
        val ids = mutableMapOf<String, String>()
        resolver.query(
            childrenUri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { cursor ->
            val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val displayName = cursor.getString(nameCol) ?: continue
                names.add(displayName)
                ids[displayName] = cursor.getString(idCol)
            }
        }
        for (doomed in VaultBackupNames.expiredBackups(names, base)) {
            val docId = ids[doomed] ?: continue
            try {
                DocumentsContract.deleteDocument(
                    resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                )
            } catch (e: Exception) {
                // Rotation is housekeeping; a file that refuses to go
                // is tried again on the next backup.
            }
        }
    }

    private fun plainFailure(e: Exception): String = when (e) {
        is SecurityException ->
            "The backup folder's permission was lost. Choose the folder again in Vault Settings."
        else ->
            "The last backup could not be written. Check the folder is still there, then make a change to try again."
    }
}
