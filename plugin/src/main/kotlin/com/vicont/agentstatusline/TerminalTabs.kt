package com.vicont.agentstatusline

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.NioFiles
import com.intellij.platform.eel.provider.LocalEelDescriptor
import com.intellij.terminal.frontend.toolwindow.TerminalTabsManagerListener
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTab
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.terminal.frontend.view.TerminalView
import com.intellij.util.concurrency.AppExecutorUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.plugins.terminal.session.TerminalStartupOptions
import org.jetbrains.plugins.terminal.startup.MutableShellExecOptions
import org.jetbrains.plugins.terminal.startup.ShellExecOptionsCustomizer
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalCommandExecutionListener
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalCommandFinishedEvent
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalCommandStartedEvent
import java.awt.BorderLayout
import java.io.IOException
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import javax.swing.JPanel

internal const val STATUS_FILE_ENV = "AGENT_STATUS_FILE"

/** Emptied once per IDE start, in case the previous one crashed. */
private val DATA_FOLDER: Path by lazy {
    PathManager.getTempDir().resolve("agent-status").also { folder ->
        try { NioFiles.deleteRecursively(folder) } catch (e: IOException) { LOG.warn("Cannot empty $folder", e) }
    }
}

private val LOG = logger<TerminalTabs>()

internal class StatusFileCustomizer : ShellExecOptionsCustomizer {
    override fun customizeExecOptions(project: Project, shellExecOptions: MutableShellExecOptions) {
        if (shellExecOptions.eelDescriptor != LocalEelDescriptor) return
        shellExecOptions.setEnvironmentVariable(STATUS_FILE_ENV, DATA_FOLDER.resolve("${UUID.randomUUID()}.json").toString())
    }
}

internal class TerminalTabs(private val project: Project) : TerminalTabsManagerListener {
    // tabAdded is not sent for tabs created by a split.
    override fun terminalViewCreated(view: TerminalView) {
        view.coroutineScope.launch(Dispatchers.EDT) {
            repeat(50) {
                val tab = TerminalToolWindowTabsManager.getInstance(project).tabs.find { it.view === view }
                if (tab != null) return@launch TabPanel(project, tab).follow()
                delay(100)
            }
        }
    }
}

/** Shows the agent of one terminal tab. State changes only on EDT. */
private class TabPanel(private val project: Project, private val tab: TerminalToolWindowTab) {
    private val bar = StatusBar { Connection.get().connect(project, listOfNotNull(run?.agent)) }
    private var run: AgentRun? = null
    private var file: StatusFile? = null
    private var commandRunning = false
    private var hasShellEvents = false

    suspend fun follow() {
        val panel = tab.content.component as? SimpleToolWindowPanel ?: return
        val terminal = tab.view.component
        if (terminal.parent !== panel) return
        panel.setContent(JPanel(BorderLayout()).apply {
            add(terminal, BorderLayout.CENTER)
            add(bar, BorderLayout.SOUTH)
        })
        val lifetime = Disposer.newDisposable(tab.content, "Agent status panel")
        Disposer.register(lifetime) {
            stop()
            clearFile(Instant.MAX)
        }

        val options = tab.view.startupOptionsDeferred.await()
        file = options.envVariables[STATUS_FILE_ENV]?.let { StatusFile(Path.of(it)) }
        tab.view.coroutineScope.launch(Dispatchers.EDT) { listenToShell(lifetime) }
        var lastError: String? = null
        while (true) {
            try {
                update(options)
                lastError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The next round may succeed. A lasting error is logged once.
                if (e.toString() != lastError) LOG.warn("Cannot update the agent status", e)
                lastError = e.toString()
            }
            delay(1000)
        }
    }

    private suspend fun listenToShell(lifetime: Disposable) {
        val shell = tab.view.shellIntegrationDeferred.await()
        hasShellEvents = true
        shell.addCommandExecutionListener(lifetime, object : TerminalCommandExecutionListener {
            override fun commandStarted(event: TerminalCommandStartedEvent) {
                commandRunning = true
                val agent = agentOfCommand(event.commandBlock.executedCommand ?: return, shell.commandAliases) ?: return
                start(AgentRun(agent, Instant.now(), event.commandBlock.workingDirectory?.let(Path::of), false, file))
            }

            override fun commandFinished(event: TerminalCommandFinishedEvent) {
                commandRunning = false
                stop()
            }
        })
    }

    private suspend fun update(options: TerminalStartupOptions) {
        val current = run
        // Covers what the command text cannot tell: session aliases, wrappers, agents started by the IDE.
        val search = if (current == null) commandRunning || !hasShellEvents else current.foundByProcess
        if (!search && current == null) return
        val processes = withContext(Dispatchers.IO) { processes(options.pid) }
        if (run !== current) return
        if (search) {
            val found = processes.firstNotNullOfOrNull { process -> agentOf(process)?.let { it to process } }
            if (found == null) stop()
            else if (current == null) {
                val since = found.second.info().startInstant().orElseGet(Instant::now)
                start(AgentRun(found.first, since, tab.view.workingDirectoryFlow.value ?: Path.of(options.workingDirectory), true, file))
            }
        }
        val shown = run ?: return
        if (!tab.content.component.isShowing) return
        val budget = Settings.get().state.budget
        val view = withContext(Dispatchers.IO) { shown.read(processes.map { it.pid() }.toSet(), budget) }
        if (run === shown) bar.view = view
    }

    private fun start(next: AgentRun) {
        stop()
        run = next
        AgentRun.active += next
        bar.view = panelView(next.agent, null, Settings.get().state.budget, next.since)
    }

    private fun stop() {
        AgentRun.active -= run ?: return
        run = null
        bar.view = null
        clearFile(Instant.now())
    }

    private fun clearFile(before: Instant) {
        val file = file ?: return
        AppExecutorUtil.getAppExecutorService().execute {
            try { file.clear(before) } catch (e: Exception) { LOG.warn("Cannot delete the agent status", e) }
        }
    }

    /** The tab's own process and everything below it, parents first. */
    private fun processes(pid: Long?): List<ProcessHandle> {
        val root = pid?.let { ProcessHandle.of(it).orElse(null) } ?: return emptyList()
        return listOf(root) + root.descendants().toList()
    }
}
