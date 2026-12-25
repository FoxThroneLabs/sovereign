package com.sovereign.app

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/**
 * SovereignMagiskProvider — the ContentProvider the bundled Magisk engine calls.
 *
 * The forked v31.1 engine was built with JAVA_PACKAGE_NAME = "com.sovereign.app"
 * (see assets/magisk/sovereign-fork.patch), so magiskd delivers its su callbacks
 * to content://com.sovereign.app.provider via `content call --method notify|log`.
 * Upstream this is "${applicationId}.provider" with exactly these two methods
 * (Magisk core Provider.kt). Sovereign shipped WITHOUT this provider, so every
 * one of those callbacks hit nothing — which is why the app never learned that
 * another app had asked for root.
 *
 * Important: the v31.1 engine has no live su prompt. Its su daemon reads the
 * policy from magisk.db and instantly denies anything that isn't a stored
 * `Allow` (native su/daemon.rs); it never opens a screen or waits for a verdict.
 * What it DOES do, before deciding, is call this provider's `notify` for any uid
 * whose policy row has logging or notification on (su/connect.rs notify_app).
 * SuAccess.enableWatch turns that flag on for installed apps, so a first-time
 * request from an un-granted app lands here even as the engine denies it; we then
 * raise the "App X wants root — Grant?" notification. Tapping Grant writes the
 * Allow policy so the app succeeds on its next launch.
 *
 * exported=false mirrors upstream: magiskd runs `content call` as root, which
 * reaches a non-exported provider, while ordinary apps cannot.
 */
class SovereignMagiskProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        // Runs at process start, before any other component: give tr() a context
        // for receivers and background work (MainActivity later refines it).
        context?.let { L10n.init(it) }
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return Bundle.EMPTY
        val data = extras ?: return Bundle.EMPTY
        when (method) {
            "notify", "log" -> SuAccess.onEngineCallback(ctx, data)
            // Sovereign's engine (not stock Magisk) asks here for an app with no
            // decision yet and waits for the answer: we block this binder thread
            // until the user taps Allow / 1 hour / Deny, or the wait runs out.
            "request" -> return Bundle().apply {
                putInt("policy", SuAccess.onEngineRequest(ctx, data))
            }
        }
        return Bundle.EMPTY
    }

    // Unused surface — magiskd only ever uses call().
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
