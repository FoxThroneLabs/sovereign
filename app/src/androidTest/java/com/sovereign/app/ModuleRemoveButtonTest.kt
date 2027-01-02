package com.sovereign.app

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/** Taps through the accessibility tree: the Compose test rule needs an Espresso that runs on the newest Android. */
@RunWith(AndroidJUnit4::class)
class ModuleRemoveButtonTest {
    private val ins = InstrumentationRegistry.getInstrumentation()

    private fun text(id: Int, vararg a: Any) = ins.targetContext.getString(id, *a)

    private fun find(text: String): AccessibilityNodeInfo? {
        fun walk(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? = when {
            n == null -> null
            n.text?.toString() == text -> n
            else -> (0 until n.childCount).firstNotNullOfOrNull { walk(n.getChild(it)) }
        }
        return walk(ins.uiAutomation.rootInActiveWindow)
    }

    private fun waitFor(text: String): AccessibilityNodeInfo {
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) { find(text)?.let { return it }; SystemClock.sleep(100) }
        throw AssertionError("\"$text\" never showed")
    }

    private fun tap(text: String) {
        var n: AccessibilityNodeInfo? = waitFor(text)
        while (n != null && !n.isClickable) n = n.parent
        check(n != null && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "\"$text\" can't be tapped" }
        ins.waitForIdleSync()
        SystemClock.sleep(500)
    }

    @Test
    fun asksFirstAndCanBeTakenBack() {
        var marked by mutableStateOf(false)
        val calls = CopyOnWriteArrayList<Pair<String, Boolean>>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    FlowRow(Modifier.safeDrawingPadding()) {
                        ModuleRemoveButton("fox", "Fox", marked, onChanged = { marked = calls.last().second }, set = { id, r -> calls.add(id to r); true })
                    }
                }
            }
            tap(text(R.string.remove_2))
            waitFor(text(R.string.mrm_title, "Fox"))
            tap(text(R.string.cancel))
            assertNull(find(text(R.string.mrm_title, "Fox")))
            assertEquals(0, calls.size)

            tap(text(R.string.remove_2))
            tap(text(R.string.remove))
            waitFor(text(R.string.mrm_pending))
            assertEquals(listOf("fox" to true), calls.toList())
            assertNull(find(text(R.string.remove_2)))

            tap(text(R.string.mrm_undo))
            waitFor(text(R.string.remove_2))
            assertEquals(listOf("fox" to true, "fox" to false), calls.toList())
            assertNull(find(text(R.string.mrm_pending)))
        }
    }
}
