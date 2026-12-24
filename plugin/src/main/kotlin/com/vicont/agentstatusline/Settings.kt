package com.vicont.agentstatusline

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import java.nio.file.Path

const val DEFAULT_BUDGET = 150_000

@Service
@State(name = "AgentStatusLine", storages = [Storage("agent-status-line.xml")])
class Settings : SimplePersistentStateComponent<Settings.Values>(Values()) {
    class Values : BaseState() {
        var budget by property(DEFAULT_BUDGET)
        var connectionOffered by property(false)
        var claudeFolders by list<String>()
        var codexFolders by list<String>()
        var antigravityFolders by list<String>()
    }

    /** The default settings folder of [agent] and the ones added by the user. */
    fun folders(agent: Agent): List<Path> = when (agent) {
        Agent.CLAUDE -> listOf("~/.claude") + state.claudeFolders
        Agent.CODEX -> listOf("~/.codex") + state.codexFolders
        Agent.ANTIGRAVITY -> listOf("~/.gemini/antigravity-cli") + state.antigravityFolders
    }.map(::expand).distinct()

    companion object {
        fun get(): Settings = service()
    }
}

internal val HOME: Path get() = Path.of(System.getProperty("user.home"))

private fun expand(folder: String): Path = if (folder == "~" || folder.startsWith("~/")) HOME.resolve(folder.drop(2)) else Path.of(folder)
