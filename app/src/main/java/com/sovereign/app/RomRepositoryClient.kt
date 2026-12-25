package com.sovereign.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Sovereign's curated ROM client -- THE Sovereign way:
 * Sovereign hosts its OWN ROM catalog (roms.json in the sovereign-roms repo),
 * the app pulls that list directly, and RomDownloader brings the ROM
 * straight into the app. No browser, no scraping anyone's website.
 */
data class RemoteRom(
    val id: String,
    val deviceName: String,    // "Pixel 7"
    val brand: String,         // "Google"
    val codename: String,      // "panther"
    val type: String,          // "factory" or "ota"
    val version: String,       // "Android 17"
    val build: String,         // "AP4A.251005.019"
    val downloadUrl: String,
    val sha256: String?,       // for in-app verification against RomDownloader's computed hash
    val sizeGb: Double
)

object RomRepositoryClient {
    private const val ROMS_API_URL =
        "https://raw.githubusercontent.com/FoxThroneLabs/sovereign-roms/main/roms.json"

    /** Every curated ROM in the catalog. */
    suspend fun fetchAllRoms(): List<RemoteRom> = withContext(Dispatchers.IO) {
        fetchFrom(ROMS_API_URL) ?: emptyList()
    }

    /** Null when the catalog could not be fetched at all (offline,
     * server error, malformed reply) - distinct from an empty catalog. */
    suspend fun fetchAllRomsOrNull(): List<RemoteRom>? = fetchFrom(ROMS_API_URL)

    /** OrNull variant of fetchRomsForDevice, for callers that must
     * tell "no connection" apart from "no entry for this device". */
    suspend fun fetchRomsForDeviceOrNull(codename: String): List<RemoteRom>? =
        fetchAllRomsOrNull()?.filter { it.codename.equals(codename, ignoreCase = true) }

    /** Curated ROMs for one device codename, e.g. the user's own phone. */
    suspend fun fetchRomsForDevice(codename: String): List<RemoteRom> =
        fetchAllRoms().filter { it.codename.equals(codename, ignoreCase = true) }

    private suspend fun fetchFrom(urlString: String): List<RemoteRom>? = withContext(Dispatchers.IO) {
        try {
            val url = URL(urlString)
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "SovereignApp")
            connection.connectTimeout = 10000
            connection.readTimeout = 10000

            if (connection.responseCode != 200) return@withContext null

            val response = connection.inputStream.bufferedReader().readText()
            connection.disconnect()

            val root = JSONObject(response)
            val devices = root.optJSONArray("devices") ?: JSONArray()

            val list = mutableListOf<RemoteRom>()
            for (d in 0 until devices.length()) {
                val device = devices.optJSONObject(d) ?: continue
                val brand = device.optString("brand", "Unknown")
                val deviceName = device.optString("name", "Unknown Device")
                val codename = device.optString("codename", "")
                val roms = device.optJSONArray("roms") ?: JSONArray()
                for (r in 0 until roms.length()) {
                    val item = roms.optJSONObject(r) ?: continue
                    list.add(
                        RemoteRom(
                            id = item.optString("id", "${codename}_$r"),
                            deviceName = deviceName,
                            brand = brand,
                            codename = codename,
                            type = item.optString("type", "factory"),
                            version = item.optString("version", ""),
                            build = item.optString("build", ""),
                            downloadUrl = item.optString("download_url", ""),
                            sha256 = if (item.isNull("sha256")) null else item.optString("sha256"),
                            sizeGb = item.optDouble("size_gb", 0.0)
                        )
                    )
                }
            }
            list
        } catch (e: Exception) {
            null
        }
    }
}
