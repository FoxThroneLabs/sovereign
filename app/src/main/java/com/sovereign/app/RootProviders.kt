package com.sovereign.app

import android.content.Context
import android.content.pm.PackageManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Which root provider, if any, rules this device — and how sure we are. */
enum class RootProvider { SOVEREIGN, MAGISK, KERNELSU, APATCH, UNKNOWN_SU, NONE }

enum class RootTier { PROVEN, DETECTED, NONE }

data class RootDetection(
    val provider: RootProvider,
    val tier: RootTier,
    /** The big status words: "SOVEREINED" or "Ruled by Others". */
    val label: String,
    /** Small text rendered beside the label; "" shows nothing. */
    val detail: String
)

object RootProviders {

    private val MANAGERS: List<Pair<String, RootProvider>> = listOf(
        "com.topjohnwu.magisk" to RootProvider.MAGISK,
        "io.github.vvb2060.magisk" to RootProvider.MAGISK,
        "me.weishu.kernelsu" to RootProvider.KERNELSU,
        "me.bmax.apatch" to RootProvider.APATCH
    )

    private fun runForId(command: List<String>): Boolean {
        return try {
            val p = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            // Close stdin immediately: our own shim preloads stdin to EOF
            // before connecting; a held-open stdin would hang it forever.
            p.outputStream.close()
            val out = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(4, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                return false
            }
            p.exitValue() == 0 && out.contains("uid=0")
        } catch (e: Exception) {
            false
        }
    }

    /**
     * True when the Sovereign daemon answers on its abstract socket.
     * The connect itself is the proof: the name is bound only while
     * sovereignd runs, and Stage A policy grants this app connectto.
     *
     * v4 note (2026-10-26): this knock is the ONLY honest Sovereign
     * probe available to the app. The daemon binary itself is
     * deliberately invisible to app domains — sovereignd_exec carries
     * no app getattr grant, so File("/vendor/bin/sovereignd")
     * .exists() returns false even on a fully Sovereign-rooted phone
     * (proven on-device via run-as: Permission denied, while the
     * token file read succeeds). v3 gated this knock on that file
     * check and could therefore never say SOVEREINED.
     */
    private fun daemonAnswers(): Boolean {
        return try {
            LocalSocket().use { socket ->
                socket.connect(
                    LocalSocketAddress(
                        "sovereignd",
                        LocalSocketAddress.Namespace.ABSTRACT
                    )
                )
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun installedManager(context: Context): RootProvider? {
        val pm = context.packageManager
        for ((pkg, provider) in MANAGERS) {
            try {
                pm.getPackageInfo(pkg, 0)
                return provider
            } catch (e: PackageManager.NameNotFoundException) {
                // not installed; keep looking
            }
        }
        return null
    }

    /**
     * Short, lowercase provider name for the small label shown beside the
     * Home status (the root-provider check). Lets the owner see at a glance
     * when the device is ruled by a DIFFERENT provider than Sovereign.
     */
    fun shortName(provider: RootProvider): String = when (provider) {
        RootProvider.SOVEREIGN -> "sovereign"
        RootProvider.MAGISK -> "magisk"
        RootProvider.KERNELSU -> "kernelsu"
        RootProvider.APATCH -> "apatch"
        RootProvider.UNKNOWN_SU -> "unknown root"
        RootProvider.NONE -> "no root"
    }

    private fun displayName(provider: RootProvider): String = when (provider) {
        RootProvider.MAGISK -> "Magisk"
        RootProvider.KERNELSU -> "KernelSU"
        RootProvider.APATCH -> "APatch"
        RootProvider.UNKNOWN_SU -> "Unknown provider"
        RootProvider.SOVEREIGN -> "Sovereign"
        RootProvider.NONE -> ""
    }

    suspend fun detect(context: Context): RootDetection = withContext(Dispatchers.IO) {
        // 1) Sovereign proof: the daemon answers on its socket right
        //    now. No file check — see the v4 note on daemonAnswers().
        if (daemonAnswers()) {
            return@withContext RootDetection(
                RootProvider.SOVEREIGN, RootTier.PROVEN, "SOVEREINED", ""
            )
        }

        // 2) A PATH su answers uid=0: some foreign provider is proven.
        //    Attribute it by its manager app when one is installed.
        val manager = installedManager(context)
        if (runForId(listOf("su", "-c", "id"))) {
            val provider = manager ?: RootProvider.UNKNOWN_SU
            return@withContext RootDetection(
                provider, RootTier.PROVEN, "Ruled by Others",
                "it's rooted \u00B7 " + displayName(provider)
            )
        }

        // 3) No su answered, but a manager app is installed: detected,
        //    not proven (root may be hidden or denied to us).
        if (manager != null) {
            return@withContext RootDetection(
                manager, RootTier.DETECTED, "Ruled by Others",
                displayName(manager) + " detected"
            )
        }

        // 4) Nothing found.
        RootDetection(
            RootProvider.NONE, RootTier.NONE, "Ruled by Others", "not rooted"
        )
    }
}
