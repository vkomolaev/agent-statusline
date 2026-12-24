package com.vicont.agentstatusline

import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.text.HtmlBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.isDirectory

val CONNECTABLE = listOf(Agent.CLAUDE, Agent.ANTIGRAVITY)

/** Connects agents to the panel and reports failures. */
@Service
class Connection(private val scope: CoroutineScope) {
    private val setup = StatusLineSetup(HOME.resolve(".agent-status-line"))

    fun settingsFiles(agent: Agent): List<Path> =
        Settings.get().folders(agent).filter { it.isDirectory() }.map { it.resolve("settings.json") }

    fun isConnected(file: Path): Boolean = setup.isConnected(file)

    fun connect(project: Project?, agents: List<Agent>, done: () -> Unit = {}) =
        change(project, agents, done) { agent, file -> setup.connect(agent, file) }

    fun disconnect(project: Project?, agents: List<Agent>, done: () -> Unit = {}) =
        change(project, agents, done) { _, file -> setup.disconnect(file) }

    private fun change(project: Project?, agents: List<Agent>, done: () -> Unit, action: (Agent, Path) -> Unit) {
        scope.launch(Dispatchers.IO) {
            for (agent in agents) for (file in settingsFiles(agent)) {
                try {
                    action(agent, file)
                } catch (e: SetupException) {
                    notification(e.message.orEmpty(), NotificationType.ERROR).notify(project)
                }
            }
            done()
        }
    }

    companion object {
        fun get(): Connection = service()

        fun notification(text: String, type: NotificationType) =
            Notification("Agent Status Line", "Agent Status Line", HtmlBuilder().append(text).toString(), type)
    }
}

/** Several projects may open at once. */
private val offered = AtomicBoolean()

/** Offers the connection once; nothing changes without a click. */
internal class ConnectionOffer : ProjectActivity {
    override suspend fun execute(project: Project) {
        val settings = Settings.get()
        if (settings.state.connectionOffered) return
        val connection = Connection.get()
        val pending = withContext(Dispatchers.IO) {
            CONNECTABLE.associateWith { agent -> connection.settingsFiles(agent).filterNot(connection::isConnected) }.filterValues { it.isNotEmpty() }
        }
        if (pending.isEmpty() || !offered.compareAndSet(false, true)) return
        settings.state.connectionOffered = true
        val agents = pending.keys.joinToString(" and ") { it.title }
        val files = pending.values.flatten().joinToString(", ")
        Connection.notification("Show context and limits of $agents under the terminal? This changes the status line in: $files. Your current status line keeps working.", NotificationType.INFORMATION)
            .addAction(NotificationAction.createSimpleExpiring("Enable") { connection.connect(project, pending.keys.toList()) })
            .notify(project)
    }
}
