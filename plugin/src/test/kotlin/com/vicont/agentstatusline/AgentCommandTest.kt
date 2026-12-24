package com.vicont.agentstatusline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentCommandTest {
    @Test
    fun `finds the agent a command starts`() {
        assertEquals(Agent.CLAUDE, agentOfCommand("claude --resume"))
        assertEquals(Agent.CODEX, agentOfCommand("FOO=1 BAR=\"a b\" /usr/local/bin/codex --x"))
        assertEquals(Agent.CLAUDE, agentOfCommand("'/opt/my tools/claude'"))
        assertEquals(Agent.ANTIGRAVITY, agentOfCommand("agy; ls"))
        val aliases = mapOf("cc" to "work --model x", "work" to "CLAUDE_CONFIG_DIR=~/.w claude", "claude" to "claude --chrome")
        assertEquals(Agent.CLAUDE, agentOfCommand("cc", aliases))
    }

    @Test
    fun `ignores other commands`() {
        for (command in listOf("git log codex", "echo claude", "codex-helper", "vim codex.md", "", "FOO=1")) assertNull(command, agentOfCommand(command))
    }

    @Test
    fun `finds the agent behind a process`() {
        assertEquals(Agent.CLAUDE, agentOfProcess("/home/u/.local/share/claude/versions/2.1.358", emptyList()))
        assertEquals(Agent.CODEX, agentOfProcess("/usr/bin/node", listOf("/usr/bin/codex", "--x")))
        assertEquals(Agent.CLAUDE, agentOfProcess("/usr/bin/node", listOf("--no-warnings", "/opt/bin/claude")))
        assertEquals(Agent.CLAUDE, agentOfProcess("/bin/bash", listOf("/opt/bin/claude")))
        assertNull(agentOfProcess("/bin/zsh", listOf("--login", "-i")))
        assertNull(agentOfProcess("/usr/bin/vim", listOf("codex")))
        assertNull(agentOfProcess("/x/bin/codex", listOf("app-server", "--listen")))
        assertNull(agentOfProcess("/h/packages/app-server-daemon/releases/1/bin/codex", emptyList()))
    }
}
