package com.sovereign.app

import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Saving a file from a module's page. A page makes the file itself (a blob: or data: link)
 * or links to one in its webroot. It is put in the cache first, then Android's own "save as"
 * screen asks where it goes, so a page can't write anywhere the person didn't pick.
 *
 * Make it before the activity starts (it registers for a result).
 */
class WebUiSave(
    private val activity: ComponentActivity,
    private val background: (() -> Unit) -> Unit,
    /** A webroot file's bytes, by the path in its address; null when it can't be read. */
    private val webroot: (String?) -> ByteArray?,
) {
    private class Item(val file: File, val name: String)

    private val coming = ConcurrentHashMap<String, Item>()   // still arriving from the page
    private val waiting = ArrayDeque<Item>()                 // the first one is being asked about; main thread only
    private val folder get() = File(activity.cacheDir, "webui-save").apply { mkdirs() }

    private val ask = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val item = waiting.removeFirstOrNull() ?: return@registerForActivityResult
        val to = r.data?.data
        if (r.resultCode == android.app.Activity.RESULT_OK && to != null) background { write(item, to) } else item.file.delete()
        askNext()
    }

    fun attach(view: WebView) {
        folder.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 3_600_000 }?.forEach { it.delete() }
        view.addJavascriptInterface(Receiver(), RECEIVER)
        view.setDownloadListener { url, _, disposition, type, _ -> start(view, url, disposition, type) }
    }

    fun close() {
        (coming.values + waiting).forEach { it.file.delete() }
        coming.clear()
        waiting.clear()
    }

    private fun start(view: WebView, url: String, disposition: String?, type: String?) {
        val uri = Uri.parse(url)
        val q = JSONObject.quote(url)
        when {
            uri.scheme == "blob" || uri.scheme == "data" -> view.evaluateJavascript("$SCRIPT;__sovereignSave.send($q)", null)
            uri.scheme == "https" && uri.host == WebUiCore.HOST -> view.evaluateJavascript("$SCRIPT;__sovereignSave.name($q)") { answer ->
                val asked = try { JSONTokener(answer).nextValue() as? String } catch (_: Exception) { null }
                val name = nameFor(asked.orEmpty().ifEmpty { uri.lastPathSegment.orEmpty() }, type)
                background {
                    val data = webroot(uri.path)
                    if (data == null) failed(name) else try {
                        val f = File.createTempFile("save", null, folder)
                        f.writeBytes(data)
                        ready(Item(f, name))
                    } catch (e: Exception) { failed(name, e) }
                }
            }
            // Somewhere on the internet: the browser downloads it, as for any outside link.
            uri.scheme == "https" || uri.scheme == "http" -> try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (_: Exception) { }
        }
    }

    private fun ready(item: Item) = activity.runOnUiThread {
        if (activity.isDestroyed) { item.file.delete(); return@runOnUiThread }
        waiting.addLast(item)
        if (waiting.size == 1) askNext()
    }

    private fun askNext() {
        while (true) {
            val item = waiting.firstOrNull() ?: return
            try {
                ask.launch(
                    Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(typeOf(item.name)).putExtra(Intent.EXTRA_TITLE, item.name),
                )
                return
            } catch (e: Exception) {   // no file picker on this phone
                waiting.removeFirst().file.delete()
                failed(item.name, e)
            }
        }
    }

    private fun write(item: Item, to: Uri) {
        try {
            val out = activity.contentResolver.openOutputStream(to, "wt") ?: throw java.io.IOException("can't open $to")
            out.use { o -> item.file.inputStream().use { it.copyTo(o) } }
            say(R.string.webui_saved, item.name)
        } catch (e: Exception) { failed(item.name, e) } finally { item.file.delete() }
    }

    private fun failed(name: String, e: Exception? = null) {
        Log.w("WebUi", "couldn't save $name", e)
        say(R.string.webui_save_failed, name)
    }

    private fun say(text: Int, name: String) = activity.runOnUiThread {
        Toast.makeText(activity, activity.getString(text, name), Toast.LENGTH_LONG).show()
    }

    /** What [SCRIPT] hands a page-made file to, piece by piece. Runs on WebView's own thread. */
    @Suppress("unused")
    private inner class Receiver {
        @JavascriptInterface
        fun begin(name: String, type: String): String = try {
            val f = File.createTempFile("save", null, folder)
            coming[f.name] = Item(f, nameFor(name, type))
            f.name
        } catch (e: Exception) { failed(nameFor(name, type), e); "" }

        @JavascriptInterface
        fun add(key: String, base64: String): Boolean {
            val item = coming[key] ?: return false
            return try { item.file.appendBytes(Base64.decode(base64, Base64.DEFAULT)); true } catch (e: Exception) {
                coming.remove(key)
                item.file.delete()
                failed(item.name, e)
                false
            }
        }

        @JavascriptInterface
        fun end(key: String) { coming.remove(key)?.let { ready(it) } }

        @JavascriptInterface
        fun fail(key: String, name: String) { coming.remove(key)?.file?.delete(); failed(nameFor(name, null)) }
    }

    companion object {
        private const val RECEIVER = "__sovereignSaveTo"

        private fun typeOf(name: String): String =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

        private fun nameFor(asked: String, type: String?): String =
            cleanName(asked, type?.substringBefore(';')?.trim()?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) })

        /** A plain file name: no folders, nothing odd, not hidden, not too long; [ext] when it has no ending. */
        fun cleanName(asked: String, ext: String?): String {
            val bad = "\\/:*?\"<>|"
            val s = asked.map { if (it in bad || it.isISOControl()) '_' else it }.joinToString("").trim().trimStart('.').trim().ifEmpty { "download" }
            val end = s.substringAfterLast('.', "").takeIf { it.length in 1..10 && '.' in s } ?: ext
            val base = if (end != null && s.endsWith(".$end")) s.dropLast(end.length + 1) else s
            return base.take(100) + if (end.isNullOrEmpty()) "" else ".$end"
        }

        /**
         * Runs in the page. WebView tells us a download's address but not the name the link gave
         * it, and pages usually revoke the address straight after the click, so both are kept here.
         */
        val SCRIPT = """
            (function(){ if (window.__sovereignSave) return;
              const blobs = new Map(), names = new Map(), make = URL.createObjectURL, drop = URL.revokeObjectURL;
              URL.createObjectURL = function(o){ const u = make.call(URL, o); if (o instanceof Blob) blobs.set(u, o); return u; };
              URL.revokeObjectURL = function(u){ setTimeout(() => blobs.delete(u), 30000); drop.call(URL, u); };
              const note = a => { if (a && a.hasAttribute('download')) names.set(a.href, a.download); };
              const P = HTMLAnchorElement.prototype, click = P.click, send = P.dispatchEvent;
              P.click = function(){ note(this); return click.call(this); };
              P.dispatchEvent = function(e){ if (e && e.type === 'click') note(this); return send.call(this, e); };
              window.addEventListener('click', e => note(e.target && e.target.closest && e.target.closest('a[download]')), true);
              const to = window.$RECEIVER, name = u => { const n = names.get(u) || ''; names.delete(u); return n; };
              const text = b => new Promise((ok, no) => { const r = new FileReader(); r.onload = () => ok(r.result.slice(r.result.indexOf(',') + 1)); r.onerror = () => no(r.error); r.readAsDataURL(b); });
              window.__sovereignSave = { name, send: async u => {
                const n = name(u); let key = '';
                try {
                  const b = blobs.get(u) || await (await fetch(u)).blob();
                  key = to.begin(n, b.type); if (!key) return;
                  for (let i = 0; i < b.size; i += 786432) if (!to.add(key, await text(b.slice(i, i + 786432)))) return;
                  to.end(key);
                } catch (e) { console.error(e); to.fail(key, n); }
              } };
            })()
        """.trimIndent()
    }
}
