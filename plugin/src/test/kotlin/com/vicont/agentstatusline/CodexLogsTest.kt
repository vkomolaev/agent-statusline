package com.vicont.agentstatusline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.attribute.FileTime
import java.time.Instant

class CodexLogsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val start = Instant.parse("2026-12-24T12:00:00Z")
    private val home by lazy { temp.newFolder("home").toPath() }
    private val cwd by lazy { temp.newFolder("project").toPath() }

    private fun tokens(tokens: Int, used: Int = 13, group: String = "codex", at: String = "2026-12-24T12:00:01Z") =
        """{"timestamp":"$at","type":"event_msg","payload":{"type":"token_count","info":{"last_token_usage":{"input_tokens":$tokens},"model_context_window":258400},"rate_limits":{"limit_id":"$group","primary":{"used_percent":$used,"window_minutes":300,"resets_at":4102444800},"secondary":null}}}""" + "\n"

    private fun log(id: String, day: String = "24", source: String = "\"cli\"", folder: Path = cwd): Path {
        val file = home.resolve("sessions/2026/12/$day/rollout-$id.jsonl")
        Files.createDirectories(file.parent)
        return write(file, """{"type":"session_meta","payload":{"cwd":"$folder","source":$source}}""" + "\n", start.minusSeconds(60))
    }

    private fun write(file: Path, text: String, at: Instant = start.plusSeconds(1)): Path {
        Files.writeString(file, text, CREATE, APPEND)
        return Files.setLastModifiedTime(file, FileTime.from(at))
    }

    private fun candidates(exclude: Set<Path> = emptySet()) =
        CodexLogs.written(listOf(home), cwd, start, exclude).map { CodexLog(it).poll() }

    @Test
    fun `fixture uses the last records that have values`() {
        val log = CodexLog(fixture("codex.jsonl")).poll()
        val reset = Instant.ofEpochSecond(4102444800)
        assertEquals(AgentStatus(null, "gpt-6-astra", "medium", 160_000, 258_400, Limits(Limit(13.0, reset), Limit(75.0, reset))), log.status)
        assertEquals("codex", log.limitId)
    }

    @Test
    fun `an unfinished line waits for its end`() {
        val file = write(log("a"), tokens(1000))
        val log = CodexLog(file).poll()
        val next = tokens(2000)
        write(file, next.take(80))
        assertEquals(1000L, log.poll().status.contextTokens)
        write(file, next.drop(80))
        assertEquals(2000L, log.poll().status.contextTokens)
    }

    @Test
    fun `values far from the end of a large log are found`() {
        val file = write(log("a"), """{"type":"turn_context","payload":{"model":"m"}}""" + "\n" + tokens(1000))
        write(file, "{\"type\":\"x\",\"payload\":\"${"y".repeat(1000)}\"}\n".repeat(3000))
        val status = CodexLog(file).poll().status
        assertEquals("m", status.model)
        assertEquals(1000L, status.contextTokens)
    }

    @Test
    fun `new and resumed sessions appear after the first new record`() {
        val resumed = log("old", day = "01")
        assertEquals(emptyList<CodexLog>(), candidates())
        write(resumed, tokens(5000))
        assertEquals(5000L, CodexBinding().choose(null, candidates(), false).status!!.contextTokens)
    }

    @Test
    fun `other folders, subagents and logs of other processes are not candidates`() {
        write(log("other", folder = temp.newFolder("elsewhere").toPath()), tokens(1))
        write(log("sub", source = """{"subagent":"review"}"""), tokens(2))
        val foreign = write(log("foreign"), tokens(3))
        assertEquals(emptyList<CodexLog>(), candidates(exclude = setOf(CodexLogs.real(foreign))))
    }

    @Test
    fun `a late second session removes the context until the run ends`() {
        val binding = CodexBinding()
        write(log("a"), tokens(1000, used = 10))
        assertFalse(binding.choose(null, candidates(), false).ambiguous)
        write(log("b"), tokens(2000, used = 20, at = "2026-12-24T12:00:05Z"))
        val both = binding.choose(null, candidates(), false)
        assertTrue(both.ambiguous)
        assertNull(both.status!!.contextTokens)
        assertEquals(20.0, both.status.limits!!.fiveHour!!.usedPercent, 0.0)
        assertTrue(binding.choose(null, candidates().take(1), false).ambiguous)
        assertEquals(1000L, binding.choose(candidates().single { it.status.contextTokens == 1000L }, emptyList(), true).status!!.contextTokens)
    }

    @Test
    fun `another tab in the folder hides the context at once`() {
        write(log("a"), tokens(1000))
        assertTrue(CodexBinding().choose(null, candidates(), true).ambiguous)
    }

    @Test
    fun `different limit groups hide the limits`() {
        write(log("a"), tokens(1000, group = "codex"))
        write(log("b"), tokens(2000, group = "other"))
        assertNull(CodexBinding().choose(null, candidates(), false).status!!.limits)
    }

    @Test
    fun `a hanging command is killed`() {
        assertEquals(listOf("a"), CodexLogs.output(5, "echo", "a"))
        val before = System.nanoTime()
        assertEquals(emptyList<String>(), CodexLogs.output(1, "sleep", "20"))
        assertTrue(System.nanoTime() - before < 10_000_000_000)
    }

    @Test
    fun `lsof output`() {
        val log = Path.of("/h/sessions/2026/12/24/rollout-1.jsonl")
        assertEquals(mapOf(7L to listOf(log)), CodexLogs.parseLsof(listOf("p5", "n/etc/hosts", "p7", "f3", "n$log", "nsocket")))
    }
}
