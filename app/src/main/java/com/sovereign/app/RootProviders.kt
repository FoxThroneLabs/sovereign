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
    val detail: String,
    /** True when the root is Sovereign's OWN bundled Magisk engine (provider is
     *  still MAGISK, so engine-specific code paths are unchanged). */
    val ownEngine: Boolean = false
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

    /** Run a root command via `su -c` and return its trimmed stdout (stderr
     *  merged), or null on nonzero exit, timeout, or any failure. Used only
     *  to fingerprint the provider — never to perform an operation. */
    private fun rootOut(su: String, cmd: String): String? {
        return try {
            val p = ProcessBuilder(listOf(su, "-c", cmd))
                .redirectErrorStream(true)
                .start()
            p.outputStream.close()
            val out = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(4, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                return null
            }
            if (p.exitValue() == 0) out.trim() else null
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Identify a proven foreign provider by probing the environment as root,
     * for when no manager app package names it — a hidden/renamed manager app,
     * or (the Sovereign case) a device rooted by Sovereign's own bundled Magisk
     * engine, which ships no separate manager app with a known package name.
     *
     * We already hold a working `su`; its sibling binaries live in the same
     * provider tmpfs dir, so we try "<dir>/<bin>" first and a bare name on PATH
     * second. Returns UNKNOWN_SU only when nothing identifies it.
     */
    /** True when the working su belongs to Sovereign's own engine fork. */
    private fun isOwnEngine(su: String): Boolean {
        val dir = su.substringBeforeLast('/', "")
        val bins = if (dir.isNotEmpty()) listOf("$dir/magisk", "magisk") else listOf("magisk")
        return bins.any { bin ->
            rootOut(su, "$bin -v")?.contains("sovereign", ignoreCase = true) == true
        }
    }

    private fun identifyProvider(su: String): RootProvider {
        val dir = su.substringBeforeLast('/', "")
        fun sibling(name: String): String = if (dir.isNotEmpty()) "$dir/$name" else name

        // Magisk: `magisk -v` prints e.g. "27.0:MAGISK:R"; `-V` the version code.
        for (bin in listOf(sibling("magisk"), "magisk")) {
            rootOut(su, "$bin -v")?.let { if (it.contains("MAGISK", ignoreCase = true)) return RootProvider.MAGISK }
            rootOut(su, "$bin -V")?.let { out ->
                if (out.lines().any { l -> l.trim().isNotEmpty() && l.trim().all(Char::isDigit) }) {
                    return RootProvider.MAGISK
                }
            }
        }

        // KernelSU: the `ksud` CLI responds to -V; data dir /data/adb/ksu.
        for (bin in listOf(sibling("ksud"), "ksud")) {
            rootOut(su, "$bin -V")?.let { return RootProvider.KERNELSU }
        }
        rootOut(su, "test -d /data/adb/ksu && echo yes")?.let { if (it.contains("yes")) return RootProvider.KERNELSU }

        // APatch: the `apd` CLI; data dir /data/adb/ap.
        for (bin in listOf(sibling("apd"), "apd")) {
            rootOut(su, "$bin -V")?.let { return RootProvider.APATCH }
        }
        rootOut(su, "test -d /data/adb/ap && echo yes")?.let { if (it.contains("yes")) return RootProvider.APATCH }

        return RootProvider.UNKNOWN_SU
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

    private fun displayName(provider: RootProvider): String = when (provider) {
        RootProvider.MAGISK -> tr(R.string.lbl_magisk)
        RootProvider.KERNELSU -> "KernelSU"
        RootProvider.APATCH -> "APatch"
        RootProvider.UNKNOWN_SU -> tr(R.string.rp_unknown_provider)
        RootProvider.SOVEREIGN -> tr(R.string.app_name)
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

        // 1b) Sovereign's own kernel-patch method: KernelPatch in the kernel, which
        //     answers this install (its trusted manager / SuperKey). Checked BEFORE the
        //     su scan: that kernel also serves Sovereign a working su, which step 2
        //     would otherwise report as someone else's root ("Ruled by Others").
        KernelRoot.register(context)
        if (KernelRoot.isActive(context)) {
            return@withContext RootDetection(
                RootProvider.APATCH, RootTier.PROVEN, "SOVEREINED",
                tr(R.string.rp2_it_s_rooted_u00b7) + tr(R.string.rp_sovereign_kernel_patch), ownEngine = true
            )
        }

        // 2) A PATH su answers uid=0: some foreign provider is proven.
        //    Attribute it by its manager app when one is installed.
        val manager = installedManager(context)
        // Try every su candidate (resolved from our own mount namespace, not
        // just PATH) so detection works across ROMs, not only where su is on
        // PATH. See ForeignRoot.suCandidates(). Keep the su that proved uid=0
        // so we can fingerprint the provider with it below.
        val workingSu = ForeignRoot.suCandidates().firstOrNull { runForId(listOf(it, "-c", "id")) }
        if (workingSu != null) {
            // Prefer a manager app's identity; otherwise probe as root so a
            // hidden/renamed manager — or Sovereign's own bundled Magisk engine
            // with no separate app — is still named instead of "unknown".
            val provider = manager ?: identifyProvider(workingSu)
            // Sovereign's own Magisk fork reports "sovereign-<ver>:..." from
            // `magisk -v`. Then Sovereign IS the ruler — the daemon is just not
            // the lane in use — so say so instead of "Ruled by Others".
            if (provider == RootProvider.MAGISK && manager == null && isOwnEngine(workingSu)) {
                return@withContext RootDetection(
                    provider, RootTier.PROVEN, "SOVEREINED",
                    tr(R.string.rp2_it_s_rooted_u00b7_sovereign_magisk), ownEngine = true
                )
            }
            return@withContext RootDetection(
                provider, RootTier.PROVEN, "Ruled by Others",
                tr(R.string.rp2_it_s_rooted_u00b7) + displayName(provider)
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
            RootProvider.NONE, RootTier.NONE, "Ruled by Others", tr(R.string.sv_not_rooted)
        )
    }
}
