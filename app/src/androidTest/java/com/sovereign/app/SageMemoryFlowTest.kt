package com.sovereign.app

import android.content.Context
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Sage's memory with a stand-in "local AI" on the phone itself. Saved facts and settings are put back afterwards. */
@RunWith(AndroidJUnit4::class)
class SageMemoryFlowTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app = ins.targetContext
    private val prefs = app.getSharedPreferences("sovereign_prefs", Context.MODE_PRIVATE)
    private val before = listOf("sage_provider", "local_llm_url").associateWith { prefs.getString(it, null) }
    private val facts = SageMemory.all(app)
    private val learned = SageMemory.learns(app)
    private val server = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
    private val asked = CopyOnWriteArrayList<String>()
    private fun isKeeper(body: String) = body.contains("You keep Sage's memory")

    @Before fun start() {
        thread(isDaemon = true) {
            while (true) {
                val s = try { server.accept() } catch (_: Exception) { break }
                thread(isDaemon = true) {
                    s.use {
                        val i = it.getInputStream().buffered()
                        val head = StringBuilder()
                        while (!head.endsWith("\r\n\r\n")) { val b = i.read(); if (b < 0) return@thread; head.append(b.toChar()) }
                        val size = Regex("content-length: *(\\d+)", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)?.toInt() ?: 0
                        val body = ByteArray(size).also { b -> var n = 0; while (n < size) n += i.read(b, n, size - n).coerceAtLeast(1) }.toString(Charsets.UTF_8)
                        asked.add(body)
                        if (isKeeper(body)) Thread.sleep(3000)
                        val text = if (isKeeper(body)) "[{\"op\":\"save\",\"text\":\"Likes kittens\"}]" else "Hello fox"
                        val out = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("role", "assistant").put("content", text)))).toString().toByteArray()
                        it.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush()
                        }
                    }
                }
            }
        }
        prefs.edit().putString("sage_provider", "Local").putString("local_llm_url", "http://127.0.0.1:${server.localPort}/v1/chat/completions").commit()
        SageMemory.clear(app)
        SageMemory.setLearns(app, true)
    }

    @After fun tidy() {
        server.close()
        prefs.edit().apply { before.forEach { (k, v) -> putString(k, v) } }.commit()
        SageMemory.clear(app)
        facts.reversed().forEach { SageMemory.remember(app, it.text) }
        SageMemory.setLearns(app, learned)
    }

    private fun ask(text: String) = runBlocking { SageAI.askSage(app, text) }
    private fun saved() = SageMemory.all(app).map { it.text }
    private fun waitUntil(what: String, ok: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10_000
        while (!ok()) { assertTrue(what, SystemClock.uptimeMillis() < end); SystemClock.sleep(100) }
    }

    @Test
    fun learnsAfterTheAnswerAndOnlyWhenOn() {
        val t = SystemClock.uptimeMillis()
        assertEquals("Hello fox", ask("I like kittens"))
        assertTrue("the answer waited for learning", SystemClock.uptimeMillis() - t < 2500)
        waitUntil("never learned") { saved() == listOf("Likes kittens") }

        // Cleared while the keeper is thinking: its late answer must not bring anything back.
        ask("hello"); waitUntil("keeper not asked") { asked.count(::isKeeper) == 2 }
        SageMemory.clear(app)
        SystemClock.sleep(4000)
        assertEquals(emptyList<String>(), saved())

        SageMemory.setLearns(app, false)
        ask("I like kittens")
        SystemClock.sleep(1500)
        assertEquals(2, asked.count(::isKeeper))
    }

    @Test
    fun forgetsOnlyWhatWasMeant() {
        SageMemory.setLearns(app, false)
        listOf("Likes kittens", "Dog is called Biscuit", "Cat is called Miso").forEach { SageMemory.remember(app, it) }
        assertEquals("Hello fox", ask("forget it"))
        assertEquals(3, saved().size)
        assertEquals(app.getString(R.string.auto_sage_forget_which, 2), ask("forget is called"))
        assertEquals(3, saved().size)
        assertEquals(app.getString(R.string.auto_sage_forgotten, "Dog is called Biscuit"), ask("forget Biscuit"))
        assertEquals(listOf("Cat is called Miso", "Likes kittens"), saved())
    }

    private fun find(text: String): AccessibilityNodeInfo? {
        fun walk(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? = when {
            n == null -> null
            n.text?.toString()?.contains(text) == true -> n
            else -> (0 until n.childCount).firstNotNullOfOrNull { walk(n.getChild(it)) }
        }
        return walk(ins.uiAutomation.rootInActiveWindow)
    }

    private fun tap(text: String) {
        waitUntil("\"$text\" never showed") { find(text) != null }
        var n = find(text)
        while (n != null && !n.isClickable) n = n.parent
        assertTrue("\"$text\" can't be tapped", n != null && n.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    @Test
    fun memoryScreenSaysWhereFactsGoAndHasTheSwitch() {
        SageMemory.remember(app, "Likes kittens")
        ActivityScenario.launch(ComponentActivity::class.java).use { s ->
            s.onActivity { it.setContent { SageChatScreen(CoroutineScope(Dispatchers.Main)) { } } }
            tap("🧠")
            waitUntil("no notice") { find(app.getString(R.string.auto_sage_memory_privacy)) != null }
            waitUntil("no fact") { find("Likes kittens") != null }
            SystemClock.sleep(700)
            ins.uiAutomation.takeScreenshot()?.let { b -> java.io.File(app.getExternalFilesDir(null), "sage-memory.png").outputStream().use { o -> b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o) } }
            tap(app.getString(R.string.auto_sage_learn))
            waitUntil("the switch did nothing") { !SageMemory.learns(app) }
            assertFalse(SageMemory.learns(app))
        }
    }
}
