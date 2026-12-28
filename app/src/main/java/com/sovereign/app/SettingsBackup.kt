package com.sovereign.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Settings Backup: Sovereign's own setup as one portable JSON file.
 *
 * Scope is every SharedPreferences section the app keeps, with two hard
 * exclusions that never leave the phone in a backup and are never
 * restored from one:
 *  - the "sage_keys_secure" section (Sage's encrypted API keys - those
 *    travel inside the Vault's passphrase-encrypted backup instead), and
 *  - any key starting with "beta_" (the beta expiry lock's state — a
 *    backup must never become a way to rewind a tester's clock).
 *
 * The Vault is not prefs at all (it lives in its own encrypted files),
 * so it is untouched by this in both directions.
 *
 * Import merges: keys in the file overwrite the same keys on the phone,
 * keys the file does not mention are left alone. Nothing is cleared.
 */
object SettingsBackup {

    private val EXCLUDED_FILES = setOf("sage_keys_secure", AppSettings.BEFORE_PREFS)
    private const val KIND = "sovereign-settings-backup"

    private fun keyExcluded(key: String): Boolean = key.startsWith("beta_")

    private fun prefsNames(context: Context): List<String> {
        val dir = File(context.applicationInfo.dataDir, "shared_prefs")
        val files = dir.listFiles() ?: return emptyList()
        return files.map { it.name.removeSuffix(".xml") }
            .filter { it !in EXCLUDED_FILES }
            .sorted()
    }

    fun exportJson(context: Context): String {
        val root = JSONObject()
        root.put("app", "Sovereign")
        root.put("kind", KIND)
        root.put("version", 1)
        root.put("exportedMs", System.currentTimeMillis())
        val filesObj = JSONObject()
        for (name in prefsNames(context)) {
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val entries = JSONObject()
            for ((k, v) in prefs.all) {
                if (keyExcluded(k)) continue
                val e = JSONObject()
                when (v) {
                    is String -> { e.put("t", "s"); e.put("v", v) }
                    is Int -> { e.put("t", "i"); e.put("v", v) }
                    is Long -> { e.put("t", "l"); e.put("v", v) }
                    is Boolean -> { e.put("t", "b"); e.put("v", v) }
                    is Float -> { e.put("t", "f"); e.put("v", v.toDouble()) }
                    is Set<*> -> {
                        e.put("t", "ss")
                        val arr = JSONArray()
                        v.forEach { arr.put(it.toString()) }
                        e.put("v", arr)
                    }
                    else -> continue
                }
                entries.put(k, e)
            }
            filesObj.put(name, entries)
        }
        root.put("files", filesObj)
        return root.toString(2)
    }

    /** Returns a plain-language summary, or an "Error: ..." string. */
    fun importJson(context: Context, text: String): String {
        return try {
            val root = JSONObject(text)
            if (root.optString("kind") != KIND) {
                return ("Error: " + tr(R.string.auto_that_file_is_not_a_sovereign_settings_back))
            }
            val filesObj = root.getJSONObject("files")
            var restored = 0
            var sections = 0
            val names = filesObj.keys()
            while (names.hasNext()) {
                val name = names.next()
                if (name in EXCLUDED_FILES) continue
                val entries = filesObj.getJSONObject(name)
                val editor = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
                val keys = entries.keys()
                var touched = false
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (keyExcluded(k)) continue
                    val e = entries.getJSONObject(k)
                    when (e.optString("t")) {
                        "s" -> editor.putString(k, e.optString("v"))
                        "i" -> editor.putInt(k, e.optInt("v"))
                        "l" -> editor.putLong(k, e.optLong("v"))
                        "b" -> editor.putBoolean(k, e.optBoolean("v"))
                        "f" -> editor.putFloat(k, e.optDouble("v").toFloat())
                        "ss" -> {
                            val arr = e.getJSONArray("v")
                            val set = HashSet<String>()
                            for (i in 0 until arr.length()) set.add(arr.optString(i))
                            editor.putStringSet(k, set)
                        }
                        else -> continue
                    }
                    restored++
                    touched = true
                }
                if (touched) {
                    editor.apply()
                    sections++
                }
            }
            tr(R.string.sb_restored_settings_across_sections_restart_sovereign, restored, sections)
        } catch (e: Exception) {
            "Error: could not read that backup file (${e.message ?: "bad format"})."
        }
    }
}
