package com.sovereign.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SageClaudeTest {
    @Test
    fun theRequestFitsAModelThatAlwaysThinks() {
        val r = SageAI.claudeRequest(listOf(SageAI.Turn("user", "hi"), SageAI.Turn("sage", "hello")), "battery?", "You are Sage")
        assertEquals("claude-opus-5-6", r.getString("model"))
        assertTrue(r.getInt("max_tokens") >= 8000)
        assertEquals("low", r.getJSONObject("output_config").getString("effort"))
        // Each of these is answered with an error by this model.
        for (key in listOf("thinking", "temperature", "top_p", "top_k")) assertFalse(key, r.has(key))
        val m = r.getJSONArray("messages")
        assertEquals(listOf("user", "assistant", "user"), (0 until m.length()).map { m.getJSONObject(it).getString("role") })
        assertEquals("battery?", m.getJSONObject(2).getString("content"))
    }

    @Test
    fun theThinkingInFrontIsSkipped() {
        val a = JSONObject("""{"stop_reason":"end_turn","content":[{"type":"thinking","thinking":"","signature":"x"},{"type":"text","text":"80%, "},{"type":"text","text":"all good."}]}""")
        assertEquals("80%, all good.", SageAI.claudeText(a))
    }

    @Test
    fun anAnswerFromTheFallbackModelIsRead() {
        val a = JSONObject("""{"stop_reason":"end_turn","content":[{"type":"fallback","from":{"model":"a"},"to":{"model":"b"}},{"type":"text","text":"Sure."}]}""")
        assertEquals("Sure.", SageAI.claudeText(a))
    }

    @Test
    fun noWordsMeansNoAnswer() {
        assertNull(SageAI.claudeText(JSONObject("""{"stop_reason":"refusal","content":[{"type":"text","text":"half"}]}""")))
        assertNull(SageAI.claudeText(JSONObject("""{"stop_reason":"max_tokens","content":[{"type":"thinking","thinking":""}]}""")))
        assertNull(SageAI.claudeText(JSONObject("{}")))
    }

    @Test
    fun theCreditCounterUsesThisModelsPrices() {
        // $4 for a million tokens in, $20 for a million out.
        assertEquals(4_000_000L, SageAI.claudeCostMicro(1_000_000, 0))
        assertEquals(20_000_000L, SageAI.claudeCostMicro(0, 1_000_000))
    }
}
