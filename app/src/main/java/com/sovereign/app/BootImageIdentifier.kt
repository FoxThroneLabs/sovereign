package com.sovereign.app

// ─────────────────────────────────────────────────────────────────────────────
// BootImageIdentifier — read-only "what IS this image?" analyzer for the Patch
// Boot screen. A safety net: before anyone flashes a boot/init_boot image it
// tells them the image TYPE, the Android version + security patch it came from,
// and — when the ramdisk carries a build.prop — the DEVICE and ROM it belongs
// to. Its most important job is catching a device MISMATCH ("this image is for
// a different phone than the one in your hand"), which is the #1 way people
// brick a device.
//
// Pure JVM, never writes a byte: it reuses BootImagePatcher's own header,
// ramdisk-codec and CPIO readers (same package → internal access). It never
// throws to the caller — a bad or unreadable image comes back as ok=false or
// with honest notes, so the UI can always show *something* truthful.
//
// Honest limit, stated in the UI too: a Pixel-style init_boot ramdisk is
// sparse — the rich fingerprint lives in the vendor/system partitions, not in
// init_boot — so for those images the device/ROM may be unknown even though the
// Android version is readable. We show a confidence level and NEVER guess a ROM.
// ─────────────────────────────────────────────────────────────────────────────

object BootImageIdentifier {

    enum class Confidence { HIGH, MEDIUM, LOW }

    data class Identity(
        val ok: Boolean,
        val imageType: String,         // "init_boot", "boot", or "unknown"
        val headerVersion: Int,
        val ramdiskFormat: String,     // "GZIP" / "LZ4_LEGACY" / "NONE" / "?"
        val androidVersion: String,    // e.g. "14" or "" when unknown/zero
        val securityPatch: String,     // e.g. "2024-03" or "" when unknown/zero
        val manufacturer: String,
        val model: String,
        val device: String,            // ro.product.device / ro.build.product
        val fingerprint: String,
        val romName: String,           // "LineageOS", "Google (stock)", "Unknown", …
        val romVersion: String,
        val confidence: Confidence,
        val props: Map<String, String>,
        val notes: List<String>,       // honest caveats shown to the user
        val error: String = "",
        val kernelVersion: String = "" // "6.1.162-android14-..." from a boot.img kernel, or ""
    )

    /** Analyze a whole boot/init_boot image. Never throws. */
    fun identify(bytes: ByteArray): Identity {
        val notes = mutableListOf<String>()

        val header = try {
            BootImagePatcher.BootHeader.parse(bytes)
        } catch (e: Exception) {
            return Identity(
                ok = false, imageType = "unknown", headerVersion = -1, ramdiskFormat = "?",
                androidVersion = "", securityPatch = "", manufacturer = "", model = "",
                device = "", fingerprint = "", romName = "Unknown", romVersion = "",
                confidence = Confidence.LOW, props = emptyMap(), notes = emptyList(),
                error = e.message ?: tr(R.string.auto_not_a_valid_android_boot_image)
            )
        }

        val imageType = when {
            header.headerVersion >= 3 && header.kernelSize == 0 -> "init_boot"
            else -> "boot"
        }

        val (android, patch) = decodeOsVersion(bytes, header.headerVersion)

        // Pull every build.prop-like file out of the ramdisk and merge the props.
        val props = LinkedHashMap<String, String>()
        var ramFmt = "?"
        try {
            val comp = header.section(bytes, BootImagePatcher.Section.RAMDISK)
            if (comp.isEmpty()) {
                notes += tr(R.string.bii_this_image_has_no_ramdisk_to)
            } else {
                val fmt = BootImagePatcher.RamdiskCodec.detect(comp)
                ramFmt = fmt.name
                val raw = BootImagePatcher.RamdiskCodec.decompress(comp, fmt)
                val cpio = BootImagePatcher.CpioArchive.parse(raw)
                for (e in cpio.entries) {
                    val base = e.name.substringAfterLast('/')
                    if (base == "prop.default" || base == "default.prop" || e.name.endsWith("build.prop")) {
                        parseProps(String(e.data, Charsets.US_ASCII), props)
                    }
                }
                if (props.isEmpty()) {
                    notes += tr(R.string.biim_no_build_prop_inside_this_ramdisk)
                }
            }
        } catch (e: BootImagePatcher.PatcherException) {
            notes += tr(R.string.bii_couldn_t_read_the_ramdisk_showing_2, e.message)
        } catch (e: Exception) {
            notes += tr(R.string.bii_couldn_t_read_the_ramdisk_showing)
        }

        // Pixel init_boot images carry their own ramdisk build.prop with the
        // ro.product.bootimage.* keys (device=panther and so on); read those too, or a
        // Pixel image looks device-less and the mismatch check can't fire.
        val manufacturer = props.firstOf(
            "ro.product.manufacturer", "ro.product.system.manufacturer",
            "ro.product.vendor.manufacturer", "ro.product.odm.manufacturer",
            "ro.product.bootimage.manufacturer"
        )
        val model = props.firstOf(
            "ro.product.model", "ro.product.system.model", "ro.product.vendor.model",
            "ro.product.bootimage.model"
        )
        val fingerprint = props.firstOf(
            "ro.build.fingerprint", "ro.system.build.fingerprint",
            "ro.vendor.build.fingerprint", "ro.bootimage.build.fingerprint",
            "ro.product.build.fingerprint"
        )
        val device = props.firstOf(
            "ro.product.device", "ro.build.product", "ro.product.system.device",
            "ro.product.vendor.device", "ro.product.odm.device",
            "ro.product.bootimage.device"
        ).ifBlank { deviceFromFingerprint(fingerprint) }

        val kernelVersion = if (imageType == "boot") kernelVersionOf(bytes, header) else ""

        val (romName, romVersion) = detectRom(props, fingerprint)

        val confidence = when {
            device.isNotBlank() && (romName != "Unknown" || fingerprint.isNotBlank()) -> Confidence.HIGH
            device.isNotBlank() || fingerprint.isNotBlank() -> Confidence.MEDIUM
            else -> Confidence.LOW
        }

        return Identity(
            ok = true,
            imageType = imageType,
            headerVersion = header.headerVersion,
            ramdiskFormat = ramFmt,
            androidVersion = android,
            securityPatch = patch,
            manufacturer = manufacturer,
            model = model,
            device = device,
            fingerprint = fingerprint,
            romName = romName,
            romVersion = romVersion,
            confidence = confidence,
            props = props,
            notes = notes,
            kernelVersion = kernelVersion
        )
    }

    /** brand/name/device:release/... gives device, or "" when the fingerprint isn't that shape. */
    internal fun deviceFromFingerprint(fp: String): String {
        val head = fp.substringBefore(':', "")
        val parts = head.split('/')
        return if (parts.size == 3) parts[2].trim() else ""
    }

    /** The version from the kernel's "Linux version X" banner, unpacking it if compressed. */
    private fun kernelVersionOf(bytes: ByteArray, header: BootImagePatcher.BootHeader): String = try {
        val k = header.section(bytes, BootImagePatcher.Section.KERNEL)
        val fmt = BootImagePatcher.RamdiskCodec.detect(k)
        val raw = if (fmt.name == "NONE") k else BootImagePatcher.RamdiskCodec.decompress(k, fmt)
        kernelVersionIn(String(raw, Charsets.ISO_8859_1))
    } catch (e: Throwable) {
        ""
    }

    internal fun kernelVersionIn(text: String): String =
        Regex("Linux version (\\S+)").find(text)?.groupValues?.get(1) ?: ""

    /**
     * True when the image can be tied to a phone: it names its device, or (a Pixel-style
     * boot.img, which names none) its kernel is exactly the one this phone is running,
     * build number included. Anything else is refused by the patch screen: an image we
     * can't place could be for any phone, and a wrong flash can brick.
     */
    fun identifiesPhone(id: Identity, runningKernel: String): Boolean {
        if (!id.ok) return false
        if (id.device.isNotBlank()) return true
        val run = kernelVersionIn(runningKernel)
        return id.kernelVersion.isNotBlank() && run.isNotBlank() && id.kernelVersion == run
    }

    /**
     * A softer check than the device one: the image is for this phone (or can't tell)
     * but from a DIFFERENT build: another Android version, security patch month, or
     * kernel than the phone runs now. The patch screen refuses these too, with no
     * override: patch the image of the build the phone is running.
     * Returns what differs ("2026-10 / 2026-11"), or null.
     */
    fun buildDifference(id: Identity, runningRelease: String, runningPatch: String, runningKernel: String): String? {
        val diffs = mutableListOf<String>()
        val imgMajor = id.androidVersion.substringBefore('.')
        val runMajor = runningRelease.trim().substringBefore('.')
        if (imgMajor.isNotBlank() && runMajor.isNotBlank() && imgMajor != runMajor)
            diffs += "Android $imgMajor / $runMajor"
        val runMonth = runningPatch.trim().take(7)
        if (id.securityPatch.isNotBlank() && runMonth.length == 7 && id.securityPatch != runMonth)
            diffs += "${id.securityPatch} / $runMonth"
        val runKernel = kernelVersionIn(runningKernel)
        if (id.kernelVersion.isNotBlank() && runKernel.isNotBlank() && id.kernelVersion != runKernel)
            diffs += "kernel ${id.kernelVersion} / $runKernel"
        return diffs.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    /**
     * Compare an analyzed image against the phone currently running this code.
     * Returns a warning string when the image clearly belongs to a DIFFERENT
     * device, or null when it matches or can't be told. [runningDevice] is
     * normally android.os.Build.DEVICE / Build.PRODUCT.
     */
    fun deviceMismatchWarning(id: Identity, runningDevice: String, runningProduct: String): String? {
        val imgDev = id.device.trim()
        if (imgDev.isBlank()) return null  // can't tell from this image — stay silent, don't cry wolf
        val run = runningDevice.trim()
        val prod = runningProduct.trim()
        val matches = imgDev.equals(run, ignoreCase = true) || imgDev.equals(prod, ignoreCase = true)
        if (matches) return null
        return tr(R.string.biim_this_image_is_built_for_device, imgDev, run)
    }

    // ---- ROM detection ---------------------------------------------------

    internal fun detectRom(props: Map<String, String>, fingerprint: String): Pair<String, String> {
        // Custom ROMs: RomDetect checks each ROM's own props before the
        // LineageOS base most of them share.
        RomDetect.detect(props)?.let { return it.name to it.version }

        // No custom markers: classify stock by fingerprint.
        val displayId = props.firstOf("ro.build.display.id", "ro.build.id", "ro.system.build.id")
        if (fingerprint.isNotBlank()) {
            val vendor = fingerprint.substringBefore('/').lowercase()
            val friendly = when (vendor) {
                "google" -> tr(R.string.bii_google_stock)
                "samsung" -> tr(R.string.bii_samsung_stock)
                "oneplus" -> tr(R.string.bii_oneplus_stock)
                "xiaomi", "redmi", "poco" -> tr(R.string.bii_xiaomi_stock)
                "motorola", "moto" -> tr(R.string.bii_motorola_stock)
                "", "unknown" -> "Stock / AOSP"
                else -> "${vendor.replaceFirstChar { it.uppercase() }} (stock)"
            }
            return friendly to displayId
        }
        return "Unknown" to displayId
    }

    // ---- helpers ---------------------------------------------------------

    /** Parse `key=value` lines (ignoring comments/blank) into [into]; first value wins. */
    internal fun parseProps(text: String, into: MutableMap<String, String>) {
        for (line in text.lineSequence()) {
            val s = line.trim()
            if (s.isEmpty() || s.startsWith("#")) continue
            val eq = s.indexOf('=')
            if (eq <= 0) continue
            val key = s.substring(0, eq).trim()
            val value = s.substring(eq + 1).trim()
            if (key.isNotEmpty() && !into.containsKey(key)) into[key] = value
        }
    }

    /** First non-blank value among the given keys, else "". */
    private fun Map<String, String>.firstOf(vararg keys: String): String {
        for (k in keys) this[k]?.let { if (it.isNotBlank()) return it }
        return ""
    }

    /**
     * Decode the header's os_version field into (androidVersion, securityPatch).
     * Field lives at offset 16 for v3/v4 headers and offset 44 for v0–v2.
     * Encoding: top 21 bits = version (3×7-bit a.b.c), low 11 bits = patch
     * ((year-2000)<<4 | month). Returns "" for either part when it reads as 0.
     */
    private fun decodeOsVersion(bytes: ByteArray, headerVersion: Int): Pair<String, String> {
        val off = if (headerVersion >= 3) 16 else 44
        if (off + 4 > bytes.size) return "" to ""
        val v = BootImagePatcher.readU32(bytes, off)
        if (v == 0) return "" to ""
        val major = (v ushr 25) and 0x7f
        val minor = (v ushr 18) and 0x7f
        val patch = (v ushr 11) and 0x7f
        val year = ((v ushr 4) and 0x7f) + 2000
        val month = v and 0xf
        val androidVersion = when {
            major == 0 -> ""
            minor == 0 && patch == 0 -> "$major"
            patch == 0 -> "$major.$minor"
            else -> "$major.$minor.$patch"
        }
        val securityPatch =
            if (month in 1..12 && year in 2008..2099) "%04d-%02d".format(year, month) else ""
        return androidVersion to securityPatch
    }
}
