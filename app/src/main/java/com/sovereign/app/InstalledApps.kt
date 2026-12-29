package com.sovereign.app

import android.content.Context
import android.content.pm.ApplicationInfo

/**
 * The list of installed apps, for code away from the main thread.
 *
 * Android sends this list in pieces and can break off halfway ("Failure retrieving
 * array; only received 390 of 923"), above all on a phone with many apps while
 * several cards ask at once. So: one list at a time, and a few tries.
 */
internal object InstalledApps {
    /** Null when Android kept breaking off. Never an empty list: Sovereign itself is always on it. */
    fun apps(context: Context, flags: Int = 0): List<ApplicationInfo>? = read { context.packageManager.getInstalledApplications(flags) }

    @Synchronized
    fun <T> read(tries: Int = 4, pause: (Int) -> Unit = { Thread.sleep(200L * it) }, list: () -> List<T>): List<T>? {
        for (n in 1..tries) {
            val got = try { list() } catch (_: RuntimeException) { emptyList() }
            if (got.isNotEmpty()) return got
            if (n < tries) pause(n)
        }
        return null
    }
}
