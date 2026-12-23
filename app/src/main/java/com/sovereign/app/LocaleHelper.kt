package com.sovereign.app

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * App language support. The user's pick is stored in SharedPreferences and
 * applied by wrapping the base context in MainActivity.attachBaseContext.
 * On Android 13+ the choice is also handed to the framework LocaleManager so
 * the system's per-app language setting stays in sync.
 *
 * "" (empty tag) means: follow the system language.
 */
object LocaleHelper {
    private const val PREFS = "sovereign_locale_prefs"
    private const val KEY_LANG = "app_language"

    /** tag -> display name (shown in the language picker, always in its own language). */
    val supported: List<Pair<String, String>> = listOf(
        "" to "System default",
        "en" to "English",
        "es" to "Español",
        "pt-BR" to "Português (Brasil)",
        "de" to "Deutsch",
        "fr" to "Français",
        "ru" to "Русский",
        "tr" to "Türkçe",
        "id" to "Bahasa Indonesia"
    )

    fun getSavedTag(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LANG, "") ?: ""

    fun wrap(base: Context): Context {
        val tag = getSavedTag(base)
        if (tag.isEmpty()) return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }

    fun apply(context: Context, tag: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LANG, tag).apply()
        if (Build.VERSION.SDK_INT >= 33) {
            val lm = context.getSystemService(LocaleManager::class.java)
            lm?.applicationLocales = if (tag.isEmpty()) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList(Locale.forLanguageTag(tag))
            }
        }
    }
}
