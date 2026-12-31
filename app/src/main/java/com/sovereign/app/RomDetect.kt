package com.sovereign.app

/**
 * Names the custom ROM a phone (or a boot image's build.prop) belongs to.
 *
 * Most custom ROMs are built on LineageOS and keep its `ro.lineage.*` props,
 * so checking for LineageOS first mislabels AuroraOSP, crDroid, /e/OS and
 * others as plain LineageOS. Each ROM's own props are checked first; the
 * LineageOS base is the last named match, and is also reported as the base
 * of whatever ROM matched.
 */
object RomDetect {

    data class Rom(
        val name: String,
        /** Human version string, or "" when the ROM exposes none. */
        val version: String,
        /** "LineageOS" when the ROM is built on it (and is not LineageOS itself). */
        val basedOn: String?,
        val maintainer: String?,
    )

    private class Sig(
        val name: String,
        /** Any of these present (non-blank) means this ROM. */
        val markers: List<String>,
        /** Where the ROM's own version lives, best first. */
        val versionKeys: List<String> = emptyList(),
        val maintainerKeys: List<String> = emptyList(),
    )

    // Order matters: ROMs built on LineageOS come before LineageOS itself.
    private val SIGNATURES = listOf(
        Sig("AuroraOSP",
            listOf("ro.aurora.version", "ro.aurora.build.version", "ro.aurora.maintainer", "ro.aurora.chipset"),
            listOf("ro.aurora.version", "ro.aurora.build.version"),
            listOf("ro.aurora.maintainer")),
        Sig("/e/OS",
            listOf("ro.lineage.releasetype.eos", "ro.eelo.version", "ro.eos.version"),
            listOf("ro.eelo.version", "ro.eos.version")),
        Sig("crDroid",
            listOf("ro.crdroid.version", "ro.crdroid.build.version", "ro.crdroid.display.version"),
            listOf("ro.crdroid.display.version", "ro.crdroid.version", "ro.crdroid.build.version"),
            listOf("ro.crdroid.maintainer")),
        Sig("Evolution X",
            listOf("ro.evolution.version", "ro.evolutionx.version"),
            listOf("ro.evolution.version", "ro.evolutionx.version"),
            listOf("ro.evolution.maintainer")),
        Sig("RisingOS",
            listOf("ro.rising.version", "ro.rising.build.version", "ro.rising.display.version"),
            listOf("ro.rising.version", "ro.rising.display.version", "ro.rising.build.version"),
            listOf("ro.rising.maintainer")),
        Sig("Pixel Experience",
            listOf("ro.pixelexperience.version", "org.pixelexperience.version", "ro.pe.version"),
            listOf("ro.pixelexperience.version", "org.pixelexperience.version", "ro.pe.version")),
        Sig("Paranoid Android",
            listOf("ro.aospa.version", "ro.pa.version"), listOf("ro.aospa.version", "ro.pa.version")),
        Sig("DerpFest", listOf("ro.derp.version"), listOf("ro.derp.version")),
        Sig("OmniROM", listOf("ro.omni.version"), listOf("ro.omni.version")),
        Sig("Dirty Unicorns", listOf("ro.du.version"), listOf("ro.du.version")),
        Sig("PotatoOS", listOf("ro.potato.version"), listOf("ro.potato.version")),
        Sig("ArrowOS",
            listOf("ro.arrow.version", "ro.arrow.build.version"),
            listOf("ro.arrow.version", "ro.arrow.build.version")),
        Sig("LineageOS",
            listOf("ro.lineage.version", "ro.lineage.build.version", "ro.cm.version"),
            listOf("ro.lineage.build.version", "ro.lineage.version", "ro.lineage.display.version", "ro.cm.version")),
    )

    private val LINEAGE_KEYS = listOf("ro.lineage.version", "ro.lineage.build.version", "ro.cm.version")
    // Short form first ("1.1", "22.1"): the long display strings wrap badly on screen.
    private val LINEAGE_VERSION_KEYS = listOf("ro.lineage.build.version", "ro.lineage.version", "ro.lineage.display.version")

    /** The custom ROM these props describe, or null when none is recognised. */
    fun detect(props: Map<String, String>): Rom? {
        fun first(keys: List<String>) = keys.firstNotNullOfOrNull { k -> props[k]?.trim()?.takeIf { it.isNotEmpty() } }
        val onLineage = first(LINEAGE_KEYS) != null

        for (sig in SIGNATURES) {
            if (first(sig.markers) == null) continue
            val isLineage = sig.name == "LineageOS"
            val version = first(sig.versionKeys)
                ?: (if (onLineage) first(LINEAGE_VERSION_KEYS) else null)
                ?: first(listOf("ro.build.display.id"))
                ?: ""
            return Rom(
                name = sig.name,
                version = version,
                basedOn = if (onLineage && !isLineage) "LineageOS" else null,
                maintainer = first(sig.maintainerKeys),
            )
        }
        // A custom ROM with no named signature.
        first(listOf("ro.modversion"))?.let { return Rom("Custom ROM", it, null, null) }
        return null
    }

    private val PROP_LINE = Regex("""^\[([^\]]+)]: \[(.*)]$""")

    internal fun parseGetprop(text: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (l in text.lineSequence()) PROP_LINE.find(l.trim())?.let { m -> out[m.groupValues[1]] = m.groupValues[2] }
        return out
    }

    /**
     * All system props of the running phone. Read as root first: since
     * Android 14 apps can't read props labelled default_prop or a ROM's own
     * labels (AuroraOSP's ro.aurora.* and ro.lineage.* among them), and the
     * read fails silently, so an app-only read sees a custom ROM as stock.
     * Falls back to the app's own read when there is no root.
     */
    suspend fun runningProps(): Map<String, String> {
        val viaRoot = try { parseGetprop(RootShell.execute("getprop")) } catch (_: Exception) { emptyMap() }
        val own = appProps()
        return if (viaRoot.size > own.size) viaRoot else own
    }

    /** The props this app may read itself (no root). */
    private fun appProps(): Map<String, String> = try {
        val p = ProcessBuilder("getprop").redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor()
        parseGetprop(text)
    } catch (_: Exception) {
        emptyMap()
    }

    suspend fun detectRunning(): Rom? = detect(runningProps())
}
