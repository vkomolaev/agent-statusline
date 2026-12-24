package com.vicont.agentstatusline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

internal fun fixture(name: String): Path = Path.of("..", "fixtures", name)

class AgentStatusTest {
    private val claude = Files.readString(fixture("claude.json"))
    private val antigravity = Files.readString(fixture("antigravity.json"))
    private val now = Instant.ofEpochSecond(1_000_000)

    @Test
    fun `claude fixture`() {
        val reset = Instant.ofEpochSecond(4102444800)
        assertEquals(
            AgentStatus("demo", "Opus 5.6", null, 160_000, 1_000_000, Limits(Limit(13.0, reset), Limit(75.0, reset))),
            parseClaude(claude),
        )
    }

    @Test
    fun `claude context ignores the percentage and limits may be absent`() {
        val status = parseClaude("""{"effort":{"level":"high"},"context_window":{"used_percentage":90,"total_input_tokens":27267,"total_output_tokens":540}}""")!!
        assertEquals(27_267L, status.contextTokens)
        assertEquals("high", status.effort)
        assertNull(status.limits)
    }

    @Test
    fun `antigravity limits follow the model`() {
        val gemini = parseAntigravity(antigravity, now)!!
        assertEquals("high", gemini.effort)
        assertEquals(13.0, gemini.limits!!.fiveHour!!.usedPercent, 1e-6)
        assertEquals(75.0, gemini.limits.sevenDay!!.usedPercent, 1e-6)
        val other = parseAntigravity(antigravity.replace("Gemini Neon", "Claude Opus"), now)!!
        assertEquals(50.0, other.limits!!.fiveHour!!.usedPercent, 1e-6)
        assertNull(other.limits.sevenDay)
    }

    @Test
    fun `antigravity effort is not repeated in the model name`() {
        assertEquals("Gemini Neon", parseAntigravity(antigravity.replace("Gemini Neon", "Gemini Neon (High)"), now)!!.model)
        assertEquals("Gemini Neon (High)", parseAntigravity("""{"model":{"display_name":"Gemini Neon (High)"}}""", now)!!.model)
    }

    @Test
    fun `antigravity relative reset counts from the record`() {
        assertEquals(now.plusSeconds(3120), parseAntigravity(antigravity, now)!!.limits!!.fiveHour!!.resetsAt)
        val both = antigravity.replace("\"reset_in_seconds\":3120", "\"reset_in_seconds\":3120,\"reset_time\":\"2026-12-24T20:00:00.5+00:00\"")
        assertEquals(Instant.parse("2026-12-24T20:00:00.5Z"), parseAntigravity(both, now)!!.limits!!.fiveHour!!.resetsAt)
    }

    @Test
    fun `antigravity context falls back to current usage`() {
        fun tokens(context: String) = parseAntigravity("""{"context_window":$context}""", now)!!.contextTokens
        assertEquals(60L, tokens("""{"total_input_tokens":0,"current_usage":{"input_tokens":10,"cache_read_input_tokens":20,"cache_creation_input_tokens":30,"output_tokens":99}}"""))
        assertEquals(0L, tokens("""{"total_input_tokens":0}"""))
        assertNull(tokens("""{"used_percentage":16}"""))
    }

    @Test
    fun `broken and incomplete records keep values of the same session only`() {
        assertNull(parseClaude(claude.dropLast(5)))
        assertNull(parseClaude("[]"))
        val old = parseClaude(claude)!!
        assertEquals(old, old.updatedBy(parseClaude("""{"session_id":"demo"}""")!!))
        assertEquals(old, old.updatedBy(parseClaude("{}")!!))
        assertEquals(old, old.updatedBy(parseClaude("""{"unknown":true}""")!!))
        assertEquals(old, old.updatedBy(parseAntigravity("{}", now)!!))
        assertEquals(0L, old.updatedBy(old.copy(contextTokens = 0)).contextTokens)
        assertEquals(AgentStatus("new"), old.updatedBy(parseClaude("""{"session_id":"new"}""")!!))
    }
}
