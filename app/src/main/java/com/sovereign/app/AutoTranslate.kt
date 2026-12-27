package com.sovereign.app

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Auto-translation for languages Sovereign does not ship.
 *
 * The app follows the phone's language by itself (or the one picked in Settings).
 * New text is written in English only and translated ON THE PHONE by Google ML Kit
 * (after a one-time language-model download of roughly 30 MB), cached in filesDir and
 * swapped in through [AutoTrResources], so stringResource() and tr() pick it up with no
 * change at the call sites. Eight languages also have hand-made translations from before;
 * for those only the strings without one (names starting with [PHONE_PREFIX]) are done.
 *
 * The same engine translates server-delivered English (release notes, module and
 * app-store descriptions) at display time through [autoTranslated].
 *
 * Nothing leaves the phone except the model download from Google.
 */
object AutoTranslate {
    /** Bump when the token rules change, so cached translations are redone. */
    private const val RULES_VERSION = 3

    /** Languages with hand-made resources; these never use the string pass. */
    val BUILT_IN = setOf("en", "es", "pt", "de", "fr", "ru", "tr", "id", "in")

    enum class Phase { DOWNLOADING, TRANSLATING, DONE, FAILED }
    data class Progress(val lang: String, val phase: Phase, val done: Int = 0, val total: Int = 0, val error: String? = null)

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress
    fun clearProgress() { _progress.value = null }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    /** Active string-pass language (ML Kit code), or null when resources are used as-is. */
    @Volatile private var activeLang: String? = null
    @Volatile private var shownLang: String? = null
    /** Read by every lookup, so text on screen changes by itself when translations arrive. */
    private val revision = mutableIntStateOf(0)
    private const val PHONE_PREFIX = "auto_"
    private val strings = ConcurrentHashMap<String, String>()   // entry name -> translation
    private val hashes = ConcurrentHashMap<String, Int>()       // entry name -> hash of the English it came from
    private val names = ConcurrentHashMap<Int, String>()        // resource id -> entry name

    private val dynamic = ConcurrentHashMap<String, String>()   // "<lang>|<english>" -> translation
    @Volatile private var dynamicLoaded: String? = null
    private val translateLock = Mutex()
    private val translators = ConcurrentHashMap<String, Translator>()
    private val modelReady = ConcurrentHashMap<String, Boolean>()

    // ---------- language lists ----------

    /** True when ML Kit's native engine ships for this phone's ABI (arm64; x86_64 in debug builds). */
    @Volatile private var hasEngine: Boolean? = null
    fun available(ctx: Context): Boolean = hasEngine ?: (try {
        java.io.File(ctx.applicationInfo.nativeLibraryDir, "libtranslate_jni.so").exists()
    } catch (e: Throwable) { false }).also { hasEngine = it }

    /** ML Kit code for a locale tag, or null if ML Kit can't translate it. */
    fun mlkitCode(tag: String): String? {
        if (tag.isBlank()) return null
        val lang = Locale.forLanguageTag(tag).language.let { if (it == "in") "id" else if (it == "iw") "he" else it }
        return TranslateLanguage.fromLanguageTag(lang)
    }

    /** Extra languages offered in the picker: tag -> name in that language, sorted by name. */
    fun extraLanguages(): List<Pair<String, String>> =
        TranslateLanguage.getAllLanguages()
            .filter { it !in BUILT_IN }
            .map { code ->
                val loc = Locale.forLanguageTag(code)
                code to loc.getDisplayName(loc).replaceFirstChar { it.titlecase(loc) }
            }
            .sortedBy { it.second.lowercase() }

    fun isAutoTag(tag: String): Boolean {
        val code = mlkitCode(tag) ?: return false
        return code !in BUILT_IN
    }

    // ---------- resources wrapping ----------

    /**
     * Called from MainActivity.attachBaseContext with the locale-wrapped context.
     * Returns a context whose Resources serve the translations made on this phone;
     * in English, or without the engine, returns [base] unchanged.
     */
    fun wrap(base: Context): Context {
        val lang = wantedLang(base)
        shownLang = lang
        if (lang == null || !available(base)) { activeLang = null; return base }
        if (activeLang != lang) {
            strings.clear(); hashes.clear()
            loadStrings(base, lang)
            activeLang = lang
        }
        resumeIfIncomplete(base.applicationContext ?: base, lang)
        return AutoTrContext(base)
    }

    /** The language to show: picked in Sovereign, else set for the app in Android, else the phone's. */
    private fun wantedLang(ctx: Context): String? {
        val tag = LocaleHelper.getSavedTag(ctx).ifEmpty {
            val perApp = if (android.os.Build.VERSION.SDK_INT >= 33) try {
                ctx.getSystemService(android.app.LocaleManager::class.java)?.applicationLocales?.get(0)
            } catch (e: Exception) { null } else null
            (perApp ?: Resources.getSystem().configuration.locales.get(0))?.toLanguageTag() ?: return null
        }
        return mlkitCode(tag)?.takeIf { it != TranslateLanguage.ENGLISH }
    }

    internal fun lookup(base: Resources, id: Int): String? {
        if (activeLang == null || (id ushr 24) != 0x7f) return null
        val name = names[id] ?: try {
            base.getResourceEntryName(id).also { names[id] = it }
        } catch (e: Exception) { return null }
        revision.intValue
        return strings[name]
    }

    private class AutoTrResources(private val base: Resources) :
        @Suppress("DEPRECATION") Resources(base.assets, base.displayMetrics, base.configuration) {
        override fun getString(id: Int): String = lookup(base, id) ?: base.getString(id)
        override fun getText(id: Int): CharSequence = lookup(base, id) ?: base.getText(id)
        override fun getText(id: Int, def: CharSequence?): CharSequence? =
            lookup(base, id) ?: base.getText(id, def)
    }

    private class AutoTrContext(base: Context) : ContextWrapper(base) {
        private val res by lazy { AutoTrResources(base.resources) }
        override fun getResources(): Resources = res
    }

    // ---------- cache files ----------

    private fun cacheDir(ctx: Context) = File(ctx.filesDir, "autotr").apply { mkdirs() }
    private fun cacheFile(ctx: Context, lang: String) = File(cacheDir(ctx), "strings_$lang.json")
    private fun dynamicFile(ctx: Context, lang: String) = File(cacheDir(ctx), "dynamic${RULES_VERSION}_$lang.json")

    private fun loadStrings(ctx: Context, lang: String) {
        try {
            val f = cacheFile(ctx, lang)
            if (!f.exists()) return
            val o = JSONObject(f.readText())
            for (k in o.keys()) {
                val e = o.getJSONArray(k)
                hashes[k] = e.getInt(0); strings[k] = e.getString(1)
            }
        } catch (e: Exception) { /* corrupt cache: start over */ }
    }

    private fun saveStrings(ctx: Context, lang: String) {
        try {
            val o = JSONObject()
            for ((k, v) in strings) o.put(k, org.json.JSONArray().put(hashes[k] ?: 0).put(v))
            val f = cacheFile(ctx, lang)
            val tmp = File(f.path + ".tmp"); tmp.writeText(o.toString()); tmp.renameTo(f)
        } catch (e: Exception) { }
    }

    /** Remove a downloaded language: cache files and the ML Kit model. */
    fun forget(ctx: Context, lang: String) {
        cacheFile(ctx, lang).delete(); dynamicFile(ctx, lang).delete()
        try { RemoteModelManager.getInstance().deleteDownloadedModel(TranslateRemoteModel.Builder(lang).build()) } catch (e: Exception) { }
    }

    // ---------- the string pass ----------

    /** Start (or restart) the full download + translate pass for [tag]. Progress goes to [progress]. */
    fun start(ctx: Context, tag: String) {
        val lang = mlkitCode(tag) ?: return
        val app = ctx.applicationContext ?: ctx
        job?.cancel()
        job = scope.launch { runPass(app, lang, allowCellular = true) }
    }

    @Volatile private var resumedFor: String? = null
    private fun resumeIfIncomplete(ctx: Context, lang: String) {
        if (job?.isActive == true || resumedFor == lang) return
        resumedFor = lang
        job = scope.launch {
            kotlinx.coroutines.delay(4000)          // let the UI settle first
            runPass(ctx, lang, allowCellular = false, quiet = true)
        }
    }

    private suspend fun runPass(ctx: Context, lang: String, allowCellular: Boolean, quiet: Boolean = false) {
        try {
            val en = localized(ctx, Locale.ENGLISH).resources
            val de = localized(ctx, Locale.GERMAN).resources
            val fr = localized(ctx, Locale.FRENCH).resources
            val work = ArrayList<Triple<String, String, Int>>()   // name, english, hash
            for (id in stringIds(ctx, en)) {
                val name = try { en.getResourceEntryName(id) } catch (e: Exception) { continue }
                val text = try { en.getString(id) } catch (e: Exception) { continue }
                if (!text.any { it.isLetter() }) continue
                val phoneOnly = name.startsWith(PHONE_PREFIX)
                if (lang in BUILT_IN && !phoneOnly) continue
                // Not meant for translation if no shipped language changed it (names, commands, codes).
                val same = !phoneOnly && try { de.getString(id) == text && fr.getString(id) == text } catch (e: Exception) { true }
                if (same) continue
                val h = text.hashCode() * 31 + RULES_VERSION
                if (hashes[name] == h && strings.containsKey(name)) continue
                work += Triple(name, text, h)
            }
            if (work.isEmpty()) { if (!quiet) _progress.value = Progress(lang, Phase.DONE); return }
            if (!quiet) _progress.value = Progress(lang, Phase.DOWNLOADING)
            val tr = translator(lang)
            val cond = DownloadConditions.Builder().apply { if (!allowCellular) requireWifi() }.build()
            tr.downloadModelIfNeeded(cond).await()
            modelReady[lang] = true
            val total = work.size
            if (!quiet) _progress.value = Progress(lang, Phase.TRANSLATING, 0, total)
            work.forEachIndexed { i, (name, text, h) ->
                val out = translateKeepingTokens(tr, text) ?: bySentence(tr, text)
                if (out != null) { strings[name] = out; hashes[name] = h }
                if (!quiet && i % 25 == 0) _progress.value = Progress(lang, Phase.TRANSLATING, i, total)
                if (i % 200 == 199) { saveStrings(ctx, lang); revision.intValue++ }
            }
            saveStrings(ctx, lang)
            revision.intValue++
            if (!quiet) _progress.value = Progress(lang, Phase.DONE, total, total)
        } catch (e: kotlinx.coroutines.CancellationException) {
            saveStrings(ctx, lang); throw e
        } catch (e: Throwable) {
            if (strings.isNotEmpty()) saveStrings(ctx, lang)
            if (!quiet) _progress.value = Progress(lang, Phase.FAILED, error = e.message ?: e.javaClass.simpleName)
        }
    }

    private fun localized(ctx: Context, loc: Locale): Context {
        val c = Configuration(ctx.resources.configuration)
        c.setLocales(LocaleList(loc))
        return ctx.createConfigurationContext(c)
    }

    /** Every string resource id of the app (ids are dense within the string type). */
    private fun stringIds(ctx: Context, res: Resources): List<Int> {
        val anchor = res.getIdentifier("app_name", "string", ctx.packageName)
        if (anchor == 0) return emptyList()
        val typeBase = anchor and 0xffff0000.toInt()
        val out = ArrayList<Int>(4000)
        var misses = 0
        var idx = 0
        while (misses < 64 && idx < 0x10000) {
            val id = typeBase or idx
            try { res.getResourceEntryName(id); out += id; misses = 0 } catch (e: Exception) { misses++ }
            idx++
        }
        return out
    }

    // ---------- translating one text ----------

    private val KEEP = Regex(
        // placeholders | URLs | @handles | file names and paths (module.prop, /data/adb) | snake_case
        """%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[sdfxXc%]|https?://\S+|@\w+|/[\w./-]+|\b[\w-]+(?:\.[\w-]+)+\b|\b\w+_\w+\b|""" +
        // product names and terms that machine translation mangles ("root" -> "radice", "rooting" -> "tifo")
        """\b(?:Sovereign(?:'s|\w+)?|Spirit Link|Foxlink|Foxgate|Sage|Throne|Magisk|KernelSU|APatch|Shizuku|Zygisk|F-Droid|IzzyOnDroid|GitHub|Discord|Groq|Claude|Vault|Google|Android|Wi-Fi|ADB|SELinux|USB|APK|OTA|su|root|rooted|rooting|unroot|bootloader|fastboot|recovery)\b"""
    )
    private val TOKEN = Regex("""\[\s*(\d+)\s*]""")

    /** Translate [text] line by line, keeping placeholders and product names intact; null if a token was lost. */
    private suspend fun translateKeepingTokens(tr: Translator, text: String): String? {
        val lines = text.split('\n')
        val out = StringBuilder()
        for ((li, line) in lines.withIndex()) {
            if (li > 0) out.append('\n')
            if (!line.any { it.isLetter() }) { out.append(line); continue }
            val kept = ArrayList<String>()
            val masked = KEEP.replace(line) { m -> kept += m.value; "[${kept.size - 1}]" }
            if (!TOKEN.replace(masked, "").any { it.isLetter() }) { out.append(line); continue }
            val lead = line.takeWhile { it == ' ' }
            val trail = line.takeLastWhile { it == ' ' }
            val translated = try { tr.translate(masked.trim()).await() } catch (e: Throwable) { return null }
            val seen = HashSet<Int>()
            val restored = TOKEN.replace(translated) { m ->
                val i = m.groupValues[1].toInt()
                if (i < kept.size) { seen += i; kept[i] } else m.value
            }
            if (seen.size != kept.size) return null
            out.append(lead).append(restored.trim()).append(trail)
        }
        return out.toString()
    }

    /** When a name or placeholder got lost in a long text: sentence by sentence, keeping English only where it must. */
    private suspend fun bySentence(tr: Translator, text: String): String? {
        val parts = text.split(SENTENCES)
        if (parts.size < 2) return null
        var any = false
        val out = parts.map { p -> translateKeepingTokens(tr, p)?.also { any = true } ?: p }
        return if (any) out.joinToString(" ") else null
    }
    private val SENTENCES = Regex("""(?<=[.!?:])\s+(?=[A-Z(%])""")

    private fun translator(lang: String): Translator = translators.getOrPut(lang) {
        Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.ENGLISH)
                .setTargetLanguage(lang)
                .build()
        )
    }

    // ---------- server-delivered text ----------

    /** The app's current display language as an ML Kit code, or null for English. */
    fun displayLang(): String? = shownLang

    fun cachedDynamic(text: String): String? {
        val lang = displayLang() ?: return null
        return dynamic["$lang|$text"]
    }

    /**
     * Translate English text that came from a server. Uses the model if present;
     * for the shipped languages the model is fetched once, on Wi-Fi only.
     */
    suspend fun translateDynamic(ctx: Context, text: String): String? {
        if (!available(ctx)) return null
        val lang = displayLang() ?: return null
        if (text.isBlank() || !text.any { it.isLetter() }) return null
        dynamic["$lang|$text"]?.let { return it }
        return withContext(Dispatchers.Default) {
            translateLock.withLock {
                dynamic["$lang|$text"]?.let { return@withLock it }
                loadDynamic(ctx, lang)
                dynamic["$lang|$text"]?.let { return@withLock it }
                val tr = translator(lang)
                if (modelReady[lang] != true) {
                    try {
                        tr.downloadModelIfNeeded(DownloadConditions.Builder().requireWifi().build()).await()
                        modelReady[lang] = true
                    } catch (e: Throwable) { return@withLock null }
                }
                val out = translateKeepingTokens(tr, text) ?: bySentence(tr, text) ?: return@withLock null
                dynamic["$lang|$text"] = out
                saveDynamic(ctx, lang)
                out
            }
        }
    }

    private fun loadDynamic(ctx: Context, lang: String) {
        if (dynamicLoaded == lang) return
        dynamicLoaded = lang
        try {
            val f = dynamicFile(ctx, lang)
            if (!f.exists()) return
            val o = JSONObject(f.readText())
            for (k in o.keys()) dynamic["$lang|$k"] = o.getString(k)
        } catch (e: Exception) { }
    }

    private fun saveDynamic(ctx: Context, lang: String) {
        try {
            val o = JSONObject()
            val prefix = "$lang|"
            dynamic.entries.filter { it.key.startsWith(prefix) }.takeLast(2000)
                .forEach { o.put(it.key.removePrefix(prefix), it.value) }
            dynamicFile(ctx, lang).writeText(o.toString())
        } catch (e: Exception) { }
    }
}

/** Server-delivered English shown in the app's language (falls back to the original). */
@Composable
fun autoTranslated(text: String): String {
    val ctx = LocalContext.current
    val shown by produceState(initialValue = AutoTranslate.cachedDynamic(text) ?: text, text) {
        AutoTranslate.translateDynamic(ctx.applicationContext, text)?.let { value = it }
    }
    return shown
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
    addOnSuccessListener { c.resume(it) }
    addOnFailureListener { c.resumeWithException(it) }
    addOnCanceledListener { c.cancel() }
}
