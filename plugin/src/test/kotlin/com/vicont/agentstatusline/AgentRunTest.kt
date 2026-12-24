package com.vicont.agentstatusline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.time.Instant

class AgentRunTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val file by lazy { StatusFile(temp.root.toPath().resolve("tab.json")) }
    private val record = Files.readString(fixture("claude.json"))

    private fun run(since: Instant = Instant.now().minusSeconds(60)) = AgentRun(Agent.CLAUDE, since, null, false, file)

    @Test
    fun `a second run does not see the first one`() {
        Files.writeString(file.of(Agent.CLAUDE), record)
        assertEquals("160.0k/150.0k 106% OVER", run().read(emptySet(), 150_000).context!!.text)
        assertNull(run(since = Instant.now().plusSeconds(1)).readFile())
    }

    @Test
    fun `clear removes only older records`() {
        Files.writeString(file.of(Agent.CLAUDE), record)
        file.clear(Instant.now().minusSeconds(60))
        assertTrue(Files.exists(file.of(Agent.CLAUDE)))
        file.clear(Instant.MAX)
        assertFalse(Files.exists(file.of(Agent.CLAUDE)))
    }

    @Test
    fun `a new session drops old values and a broken record keeps them`() {
        val run = run()
        Files.writeString(file.of(Agent.CLAUDE), record)
        val before = run.read(emptySet(), 150_000)
        Files.writeString(file.of(Agent.CLAUDE), record.take(50))
        assertEquals(before, run.read(emptySet(), 150_000))
        Files.writeString(file.of(Agent.CLAUDE), """{"session_id":"next","model":{"display_name":"Opus"}}""")
        val after = run.read(emptySet(), 150_000)
        assertNull(after.context)
        assertTrue(after.limits.isEmpty())
    }
}
