package com.sovereign.app

import android.graphics.Bitmap
import android.system.Os
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Opens the test module's page (assets/webui-test) in the real WebView and reads its own
 * checks back. Needs no root: commands run as the app, on a copy of the module in its
 * files folder, so "commands run as root" is the one check expected to fail here.
 */
@RunWith(AndroidJUnit4::class)
class WebUiActivityTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val modules = File(app.filesDir, "webui-test-modules")

    private fun copy(from: String, to: File) {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val inside = assets.list(from).orEmpty()
        if (inside.isEmpty()) { to.parentFile!!.mkdirs(); assets.open(from).use { i -> to.outputStream().use { i.copyTo(it) } } }
        else inside.forEach { copy("$from/$it", File(to, it)) }
    }

    @After fun tidy() { WebUi.testLane = null; modules.deleteRecursively() }

    private fun webView(v: View): WebView? = v as? WebView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { webView(g.getChildAt(it)) } }

    private fun ActivityScenario<WebUiActivity>.js(script: String): String {
        val done = CountDownLatch(1)
        var r = ""
        onActivity { a -> webView(a.window.decorView)!!.evaluateJavascript(script) { r = it; done.countDown() } }
        assertTrue("no answer from the page", done.await(10, TimeUnit.SECONDS))
        return r
    }

    @Test
    fun testPagePassesItsOwnChecks() {
        val dir = File(modules, "sovereign_webui_test")
        copy("webui-test", dir)
        Os.symlink("../module.prop", "$dir/webroot/escape.txt")
        WebUi.testLane = ProcessLane { ProcessBuilder("sh", "-c", WebUiCore.rootCommand(it).replace(WebUiCore.MAGISK_MODULES, modules.path)).start() }

        ActivityScenario.launch<WebUiActivity>(WebUiActivity.intent(app, "sovereign_webui_test", "Test", false)).use { s ->
            var got = "null"
            val end = System.currentTimeMillis() + 90_000
            while (got == "null" && System.currentTimeMillis() < end) { Thread.sleep(500); got = s.js("window.results ? JSON.stringify(results) : null") }
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { b ->
                File(app.getExternalFilesDir(null), "webui.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            assertTrue("the page never finished", got != "null")
            val r = JSONObject(JSONTokener(got).nextValue() as String)
            val bad = r.keys().asSequence().filter { r.getString(it) != "ok" }.associateWith { r.getString(it) }
            assertEquals("$bad", setOf("commands run as root"), bad.keys)

            // A form posted to another site must not replace the page (it would get the ksu object).
            s.js("(function(){var f=document.createElement('form');f.method='POST';f.action='https://example.com/';document.body.append(f);f.submit()})()")
            Thread.sleep(3000)
            // Our own refusal (403), shown by WebView as its error page; the site was never asked.
            val shown = s.js("document.body ? document.body.innerText : ''")
            assertTrue(shown, shown.contains("ERR_HTTP_RESPONSE_CODE_FAILURE"))
        }
    }
}
