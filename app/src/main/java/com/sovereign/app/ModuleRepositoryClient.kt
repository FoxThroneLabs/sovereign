package com.sovereign.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Sovereign's curated module store client.
 * Same pattern as RomRepositoryClient: Sovereign hosts its OWN catalog
 * (repo.json in the sovereign-modules repo), the app pulls it directly.
 */
data class RemoteModule(
    val id: String,
    val name: String,
    val description: String,
    val author: String,
    val version: String,
    val zipUrl: String,
    val iconUrl: String?,
    /** Catalog version_code — the release identity revocation entries key on. */
    val versionCode: Long = 0,
    /** Published signature material (additive catalog field); null when unsigned. */
    val signature: ModuleSigning.Info? = null
)

object ModuleRepositoryClient {
    private const val MODULES_API_URL =
        "https://raw.githubusercontent.com/FoxThroneLabs/sovereign-modules/main/repo.json"

    suspend fun fetchAvailableModules(): List<RemoteModule> = withContext(Dispatchers.IO) {
        try {
            val url = URL(MODULES_API_URL)
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "SovereignApp")
            connection.connectTimeout = 10000
            connection.readTimeout = 10000

            if (connection.responseCode != 200) return@withContext emptyList()

            val response = connection.inputStream.bufferedReader().readText()
            connection.disconnect()

            // Accepts either a bare JSON array, or an object with a "modules" array
            val array: JSONArray = if (response.trimStart().startsWith("[")) {
                JSONArray(response)
            } else {
                JSONObject(response).optJSONArray("modules") ?: JSONArray()
            }

            val modules = mutableListOf<RemoteModule>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                modules.add(
                    RemoteModule(
                        id = item.optString("id", "module_$i"),
                        name = item.optString("name", "Unknown"),
                        description = item.optString("description", ""),
                        author = item.optString("author", "Unknown"),
                        version = item.optString("version", ""),
                        zipUrl = item.optString("zip_url", ""),
                        iconUrl = if (item.isNull("icon_url")) null else item.optString("icon_url"),
                        versionCode = item.optLong("version_code", 0),
                        signature = item.optJSONObject("signature")?.let { sig ->
                            ModuleSigning.fromFields(
                                sig.optString("algorithm"),
                                sig.optString("value"),
                                sig.optString("signer")
                            )
                        }
                    )
                )
            }
            modules
        } catch (e: Exception) {
            emptyList()
        }
    }
}
