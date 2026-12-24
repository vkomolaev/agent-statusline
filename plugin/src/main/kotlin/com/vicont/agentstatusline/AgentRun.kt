package com.vicont.agentstatusline

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.readText

/** The per-tab file: the status line script adds the agent name to [base]. */
class StatusFile(private val base: Path) {
    fun of(agent: Agent): Path = base.resolveSibling("${base.name}.${agent.command}")

    /** Removes records older than [before]. */
    fun clear(before: Instant) {
        if (!base.parent.exists()) return
        Files.list(base.parent).use { files ->
            files.filter { it.name.startsWith(base.name) && CodexLogs.modified(it) < before }.forEach(Files::deleteIfExists)
        }
    }
}

/** One run of an agent in a tab. [read] is called from one coroutine and touches files. */
class AgentRun(val agent: Agent, val since: Instant, private val folder: Path?, val foundByProcess: Boolean, private val file: StatusFile?) {
    private var status: AgentStatus? = null
    private val binding = CodexBinding()
    private val logs = mutableMapOf<Path, CodexLog>()

    @Volatile
    private var boundToProcess = false

    fun read(tabProcesses: Set<Long>, budget: Int, now: Instant = Instant.now()): PanelView {
        if (agent == Agent.CODEX) {
            val view = readCodex(tabProcesses)
            return panelView(agent, view.status, budget, now, ambiguous = view.ambiguous)
        }
        readFile()?.let { status = status?.updatedBy(it) ?: it }
        return panelView(agent, status, budget, now, connected = status != null || Connection.get().run { settingsFiles(agent).any(::isConnected) })
    }

    internal fun readFile(): AgentStatus? {
        val source = file?.of(agent) ?: return null
        val writtenAt = CodexLogs.modified(source)
        // Left by the previous run.
        if (writtenAt < since) return null
        val text = try { source.readText() } catch (_: IOException) { return null }
        return if (agent == Agent.CLAUDE) parseClaude(text) else parseAntigravity(text, writtenAt)
    }

    private fun readCodex(tabProcesses: Set<Long>): CodexView {
        val open = CodexLogs.openByProcess()
        val own = open.filterKeys { it in tabProcesses }.values.flatten().filterNot(CodexLogs::isSubagent)
        boundToProcess = own.isNotEmpty()
        if (boundToProcess) {
            val current = own.maxBy(CodexLogs::modified)
            return if (CodexLogs.modified(current) < since) CodexView(null) else binding.choose(log(current), emptyList(), false)
        }
        if (folder == null) return CodexView(null)
        val foreign = open.filterKeys { it !in tabProcesses }.values.flatten().toSet()
        val candidates = CodexLogs.written(Settings.get().folders(agent), folder, since, foreign).map(::log)
        val others = active.any { it !== this && it.agent == agent && !it.boundToProcess && it.folder?.let(CodexLogs::real) == CodexLogs.real(folder) }
        return binding.choose(null, candidates, others)
    }

    private fun log(file: Path) = logs.getOrPut(file) { CodexLog(file) }.poll()

    companion object {
        /** Runs in all tabs of all projects. */
        val active: MutableSet<AgentRun> = ConcurrentHashMap.newKeySet()
    }
}
