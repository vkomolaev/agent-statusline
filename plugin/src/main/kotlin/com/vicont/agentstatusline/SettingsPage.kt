package com.vicont.agentstatusline

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.bindIntText
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.rows
import kotlin.reflect.KMutableProperty0

internal class SettingsPage : BoundConfigurable("Agent Status Line") {
    private val values = Settings.get().state

    private lateinit var content: DialogPanel
    private val refreshers = mutableListOf<() -> Unit>()

    override fun apply() {
        content.validateAll().firstOrNull()?.let { throw ConfigurationException(it.message) }
        super.apply()
        reset()
        refreshers.forEach { it() }
    }

    override fun createPanel(): DialogPanel = panel {
        row("Context budget, tokens:") {
            intTextField(1_000..100_000_000).bindIntText(values::budget)
                .comment("The bar turns yellow at 80% of the budget and red at 100%.")
        }
        agent(Agent.CLAUDE, "~/.claude", values::claudeFolders)
        agent(Agent.ANTIGRAVITY, "~/.gemini/antigravity-cli", values::antigravityFolders)
        agent(Agent.CODEX, "~/.codex", values::codexFolders)
    }.also { content = it }

    private fun Panel.agent(agent: Agent, default: String, folders: KMutableProperty0<MutableList<String>>) = group(agent.title) {
        row("Extra settings folders:") {
            textArea().rows(2).align(AlignX.FILL)
                .comment("One per line. $default is always included.")
                .bindText({ folders.get().joinToString("\n") }, { text -> folders.set(text.lines().map(String::trim).filter(String::isNotEmpty).toMutableList()) })
                .validationOnApply { area ->
                    area.text.lines().map(String::trim).find { it.isNotEmpty() && !it.startsWith("/") && it != "~" && !it.startsWith("~/") }
                        ?.let { error("Not an absolute path: $it") }
                }
        }
        if (agent !in CONNECTABLE) return@group
        val state = JBLabel()
        fun refresh() {
            ApplicationManager.getApplication().executeOnPooledThread {
                val files = Connection.get().settingsFiles(agent)
                val text = if (files.isEmpty()) "No settings folder found" else "Connected: ${files.count(Connection.get()::isConnected)} of ${files.size}"
                ApplicationManager.getApplication().invokeLater({ state.text = text }, ModalityState.any())
            }
        }
        fun saved(action: () -> Unit) = try {
            apply()
            action()
        } catch (e: ConfigurationException) {
            state.text = e.localizedMessage
        }
        refresh()
        refreshers += ::refresh
        row {
            button("Connect") { saved { Connection.get().connect(null, listOf(agent), ::refresh) } }
            button("Disconnect") { saved { Connection.get().disconnect(null, listOf(agent), ::refresh) } }
            cell(state)
        }
    }
}
