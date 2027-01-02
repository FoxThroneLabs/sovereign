package com.sovereign.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Shows one module's web page (WebUi.kt says what that is).
 *
 * The page can run commands as root. That is no more than the module already has, but it
 * must stay with the module: files come only from its webroot, the view never navigates
 * anywhere else (links open in the browser), and nothing outside the app can start this.
 */
class WebUiActivity : ComponentActivity() {

    private lateinit var id: String
    private lateinit var dir: String
    private lateinit var lane: WebUiLane
    private lateinit var box: FrameLayout
    private var web: WebView? = null
    private val work: ExecutorService = Executors.newCachedThreadPool()

    /** The page draws behind the bars itself (it asked for insets.css or enableEdgeToEdge). */
    private var edgeToEdge = false
    @Volatile private var insets = WebUiCore.Insets(0, 0, 0, 0)
    private var picked: ValueCallback<Array<Uri>>? = null

    private val pickFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        picked?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(it.resultCode, it.data))
        picked = null
    }

    private val save = WebUiSave(this, { later(it) }) { path ->
        WebUiCore.fileFor(path)?.let { lane.read(WebUiCore.readCommand("$dir/webroot", it)) }?.takeIf { it.code == 0 }?.data
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(try { AutoTranslate.wrap(LocaleHelper.wrap(newBase)) } catch (e: Exception) { newBase })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val wanted = intent.getStringExtra(EXTRA_ID)
        if (wanted == null || !ModuleEngine.validModuleId(wanted)) { finish(); return }
        id = wanted
        dir = WebUiCore.moduleDir(id, intent.getBooleanExtra(EXTRA_ENGINE, false))
        title = intent.getStringExtra(EXTRA_NAME) ?: id
        lane = WebUi.lane()
        loadSavedLook(applicationContext)

        box = FrameLayout(this)
        box.setBackgroundColor(pageColor().toArgb())
        WindowCompat.getInsetsController(window, box).let {
            it.isAppearanceLightStatusBars = lightLook()
            it.isAppearanceLightNavigationBars = lightLook()
        }
        setContentView(box)
        ViewCompat.setOnApplyWindowInsetsListener(box) { _, w -> applyInsets(w); WindowInsetsCompat.CONSUMED }

        val view = try { WebView(this) } catch (e: Throwable) {
            // No WebView on the phone (some de-Googled ROMs), or it is being updated right now.
            Log.w(TAG, "no WebView", e)
            Toast.makeText(this, getString(R.string.webui_no_webview), Toast.LENGTH_LONG).show()
            finish()
            return
        }
        web = view
        setUp(view)
        box.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (view.canGoBack()) view.goBack() else finish() }
        })
        view.loadUrl(WebUiCore.START)
    }

    override fun onDestroy() {
        if (::lane.isInitialized) lane.close()
        work.shutdownNow()
        picked?.onReceiveValue(null)
        picked = null
        save.close()
        web?.let { box.removeView(it); it.destroy() }
        web = null
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setUp(view: WebView) {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        view.setBackgroundColor(pageColor().toArgb())
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_NO_CACHE   // the files are on the phone and a module may rewrite them
        }
        // A service worker's requests don't pass through Pages, so it would reach the real internet address.
        ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() {
            override fun shouldInterceptRequest(request: WebResourceRequest) = refuse(404)
        })
        view.webViewClient = Pages()
        view.webChromeClient = Chrome()
        view.addJavascriptInterface(Bridge(), "ksu")
        save.attach(view)
    }

    // ---- look ----

    private fun lightLook(): Boolean = currentTheme().bodyText.let { it.red + it.green + it.blue < 1.5f }

    private fun pageColor(): Color = currentTheme().let {
        it.backgroundFill ?: it.backgroundGradientColors.firstOrNull() ?: Color(0xFF0F0F14)
    }

    private fun colorsCss(): String {
        val t = currentTheme()
        fun hex(c: Color) = "#%06X".format(java.util.Locale.ROOT, c.compositeOver(pageColor()).toArgb() and 0xFFFFFF)
        return WebUiCore.colorsCss(
            hex(t.accent), hex(t.buttonText), hex(t.secondaryAccent), hex(pageColor()), hex(t.cardFill), hex(t.bodyText), hex(t.mutedText),
        )
    }

    private fun applyInsets(w: WindowInsetsCompat) {
        val bars = w.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val keyboard = w.getInsets(WindowInsetsCompat.Type.ime()).bottom
        val d = resources.displayMetrics.density
        fun css(px: Int) = (px / d).roundToInt()
        insets = WebUiCore.Insets(css(bars.top), css(bars.right), css(bars.bottom), css(bars.left))
        if (edgeToEdge) {
            box.setPadding(0, 0, 0, keyboard)
            web?.evaluateJavascript(WebUiCore.insetsJs(insets), null)
        } else {
            box.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard))
        }
    }

    private fun setEdgeToEdge(on: Boolean) = runOnUiThread {
        if (edgeToEdge != on) { edgeToEdge = on; ViewCompat.requestApplyInsets(box) }
    }

    // ---- files ----

    private fun answer(type: String, data: ByteArray, code: Int = 200): WebResourceResponse {
        val headers = HashMap<String, String>()
        headers["Cache-Control"] = "no-store"
        headers["X-Content-Type-Options"] = "nosniff"
        if (type == "text/html") headers["Content-Security-Policy"] = WebUiCore.PAGE_POLICY
        return WebResourceResponse(
            type, if (WebUiCore.isText(type)) "utf-8" else null, code, if (code == 200) "OK" else "Error", headers, ByteArrayInputStream(data),
        )
    }

    private fun refuse(code: Int) = answer("text/plain", ByteArray(0), code)

    private fun icon(pkg: String): WebResourceResponse = try {
        val d = packageManager.getApplicationIcon(pkg)
        val size = (48 * resources.displayMetrics.density).roundToInt()
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(b))
        answer("image/png", ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray())
    } catch (e: Exception) { refuse(404) }

    private fun file(url: Uri, mainPage: Boolean): WebResourceResponse {
        when (url.path) {
            "/internal/insets.css" -> { setEdgeToEdge(true); return answer("text/css", WebUiCore.insetsCss(insets).toByteArray()) }
            "/internal/colors.css" -> return answer("text/css", colorsCss().toByteArray())
        }
        val name = WebUiCore.fileFor(url.path) ?: return refuse(403)
        val got = lane.read(WebUiCore.readCommand("$dir/webroot", name))
        if (got != null && got.code == 0) return answer(WebUiCore.typeOf(name), got.data)
        Log.w(TAG, "$id: $name not served (${got?.code ?: "no root"})")
        if (!mainPage) return refuse(404)
        val t = currentTheme()
        fun rgb(c: Color) = "#%06X".format(java.util.Locale.ROOT, c.toArgb() and 0xFFFFFF)
        val text = android.text.Html.escapeHtml(getString(R.string.webui_cant_read))
        return answer(
            "text/html",
            ("<!doctype html><meta name=viewport content='width=device-width'><body style='background:${rgb(pageColor())};" +
                "color:${rgb(t.bodyText)};font:16px sans-serif;padding:24px'>$text").toByteArray(),
            404,
        )
    }

    private inner class Pages : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url
            return when {
                url.scheme == "ksu" && url.host == "icon" -> icon(url.path.orEmpty().trim('/'))
                url.scheme == "https" && url.host == WebUiCore.HOST -> file(url, request.isForMainFrame)
                // Never let the view itself become another site: it would have root. Catches what
                // shouldOverrideUrlLoading isn't asked about, such as a form being posted.
                request.isForMainFrame -> refuse(403)
                else -> null   // pictures, fonts, downloads the module makes: as in any browser
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            if (url.scheme == "https" && url.host == WebUiCore.HOST) return false
            if (request.isForMainFrame && (url.scheme == "https" || url.scheme == "http")) {
                try { startActivity(Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE)) } catch (_: Exception) { }
            }
            return true
        }

        // Twice, as the first can still reach the page before this one; it only takes effect once.
        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = view.evaluateJavascript(WebUiSave.SCRIPT, null)

        override fun onPageFinished(view: WebView, url: String?) {
            view.evaluateJavascript(WebUiSave.SCRIPT, null)
            if (edgeToEdge) view.evaluateJavascript(WebUiCore.insetsJs(insets), null)
        }

        // The page crashed or ran out of memory: close it, not the whole app.
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { finish(); return true }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            picked?.onReceiveValue(null)
            picked = callback
            return try {
                pickFile.launch(params.createIntent().apply {
                    if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                })
                true
            } catch (e: Exception) {
                picked = null
                false
            }
        }

        override fun onConsoleMessage(m: ConsoleMessage): Boolean {
            Log.d(TAG, "$id: ${m.message()} (${m.sourceId()}:${m.lineNumber()})")
            return true
        }
    }

    // ---- what the page can call ----

    private fun js(script: String) = runOnUiThread { web?.evaluateJavascript(script, null) }

    private fun later(block: () -> Unit) {
        try { work.execute(block) } catch (_: java.util.concurrent.RejectedExecutionException) { /* closing */ }
    }

    /** KernelSU's `ksu` object. Called on WebView's own thread, never the main one. */
    @Suppress("unused")
    private inner class Bridge {

        @JavascriptInterface
        fun exec(command: String): String {
            val out = StringBuffer()
            lane.run(command, { out.append(it).append('\n') }, { })
            return out.toString().removeSuffix("\n")
        }

        @JavascriptInterface
        fun exec(command: String, callback: String) = exec(command, null, callback)

        @JavascriptInterface
        fun exec(command: String, options: String?, callback: String) = later {
            val out = StringBuffer()
            val err = StringBuffer()
            val code = lane.run(
                WebUiCore.withOptions(command, options), { out.append(it).append('\n') }, { err.append(it).append('\n') },
            )
            if (code == null && err.isEmpty()) err.append("no root")
            js(WebUiCore.jsCall(callback, code ?: 1, out.toString().removeSuffix("\n"), err.toString().removeSuffix("\n")))
        }

        @JavascriptInterface
        fun spawn(command: String, args: String?, options: String?, callback: String) = later {
            val errors = StringBuffer()
            val code = lane.run(
                WebUiCore.withOptions(WebUiCore.spawnCommand(command, args), options),
                { js(WebUiCore.jsCall("$callback.stdout.emit", "data", it)) },
                { errors.append(it).append('\n'); js(WebUiCore.jsCall("$callback.stderr.emit", "data", it)) },
            )
            // The error first: the kernelsu library forgets the callback on "exit".
            if (code != 0) {
                val why = errors.toString().trim().ifEmpty { if (code == null) "no root" else "exit $code" }
                js("(function(){try{var e=new Error(${JSONObject.quote(why)});e.exitCode=${code ?: 1};" +
                    "$callback.emit('error',e)}catch(e){console.error(e)}})()")
            }
            js(WebUiCore.jsCall("$callback.emit", "exit", code ?: 1))
        }

        @JavascriptInterface
        fun toast(message: String) = runOnUiThread { Toast.makeText(this@WebUiActivity, message, Toast.LENGTH_SHORT).show() }

        @JavascriptInterface
        fun fullScreen(on: Boolean) = runOnUiThread {
            WindowCompat.getInsetsController(window, box).let {
                it.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (on) it.hide(WindowInsetsCompat.Type.systemBars()) else it.show(WindowInsetsCompat.Type.systemBars())
            }
            setEdgeToEdge(on)
        }

        @JavascriptInterface
        fun enableEdgeToEdge(on: Boolean) = setEdgeToEdge(on)

        @JavascriptInterface
        fun moduleInfo(): String {
            val prop = lane.read("cat ${WebUiCore.q("$dir/module.prop")}")?.data?.toString(Charsets.UTF_8).orEmpty()
            return WebUiCore.moduleInfo(id, dir, prop)
        }

        @JavascriptInterface
        fun listPackages(type: String): String = JSONArray(
            packageManager.getInstalledApplications(0).filter {
                val system = it.flags and ApplicationInfo.FLAG_SYSTEM != 0
                when (type.lowercase()) { "system" -> system; "user" -> !system; else -> true }
            }.map { it.packageName }.sorted(),
        ).toString()

        @JavascriptInterface
        fun getPackagesInfo(packages: String): String {
            val names = try { JSONArray(packages) } catch (_: Exception) { return "[]" }
            val all = JSONArray()
            for (i in 0 until names.length()) {
                val name = names.optString(i)
                val o = JSONObject().put("packageName", name)
                try {
                    val p = packageManager.getPackageInfo(name, 0)
                    val app = p.applicationInfo
                    o.put("versionName", p.versionName ?: "").put("versionCode", PackageInfoCompat.getLongVersionCode(p))
                        .put("appLabel", app?.loadLabel(packageManager)?.toString() ?: name)
                        .put("isSystem", app != null && app.flags and ApplicationInfo.FLAG_SYSTEM != 0)
                        .put("uid", app?.uid ?: JSONObject.NULL)
                } catch (e: Exception) {
                    o.put("error", "Package not found or inaccessible")
                }
                all.put(o)
            }
            return all.toString()
        }

        @JavascriptInterface
        fun exit() = runOnUiThread { finish() }
    }

    companion object {
        private const val TAG = "WebUi"
        private const val EXTRA_ID = "id"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_ENGINE = "engine"

        fun intent(context: Context, id: String, name: String, engine: Boolean): Intent =
            Intent(context, WebUiActivity::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_NAME, name).putExtra(EXTRA_ENGINE, engine)
    }
}
