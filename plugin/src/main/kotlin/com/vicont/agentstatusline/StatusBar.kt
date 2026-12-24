package com.vicont.agentstatusline

import com.intellij.openapi.progress.util.ProgressBarUtil
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.WrapLayout
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.JPanel
import javax.swing.JProgressBar

private val COLORS = mapOf(
    Level.OK to JBColor(0x3B7D3C, 0x6AAB73),
    Level.WARNING to JBColor(0x8F6B00, 0xE0BB65),
    Level.OVER to JBColor(0xC4292B, 0xF75464),
)
private val MODEL = JBColor(0xB4541A, 0xE8874A)
private val MUTED = JBUI.CurrentTheme.ContextHelp.FOREGROUND
private val BAR_STATUS = mapOf(
    Level.OK to ProgressBarUtil.PASSED_VALUE,
    Level.WARNING to ProgressBarUtil.WARNING_VALUE,
    Level.OVER to ProgressBarUtil.FAILED_VALUE,
)

/** The strip under a terminal. Hidden until [view] is set. */
internal class StatusBar(connect: () -> Unit) : JPanel(WrapLayout(FlowLayout.LEFT, JBUI.scale(10), JBUI.scale(3))) {
    private val title = SimpleColoredComponent()
    private val bar = JProgressBar(0, 100).apply { preferredSize = Dimension(JBUI.scale(90), preferredSize.height) }
    private val context = SimpleColoredComponent()
    private val window = JBLabel().apply { foreground = MUTED }
    private val limits = List(2) { SimpleColoredComponent() }
    private val message = JBLabel()
    private val link = ActionLink("Connect") { connect() }

    var view: PanelView? = null
        set(value) {
            if (field == value) return
            field = value
            isVisible = value != null
            if (value != null) render(value)
        }

    init {
        isVisible = false
        border = JBUI.Borders.customLineTop(JBColor.border())
        (listOf(title, bar, context, window) + limits + listOf(message, link)).forEach(::add)
    }

    private fun render(view: PanelView) {
        title.clear()
        title.append(view.agent)
        view.model?.let { title.append(" · "); title.append(it, SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, MODEL)) }
        view.effort?.let { title.append(" · $it") }
        bar.isVisible = view.context != null
        view.context?.let {
            bar.value = it.percent.coerceAtMost(100)
            bar.putClientProperty(ProgressBarUtil.STATUS_KEY, BAR_STATUS[it.level])
        }
        context.show(view.context)
        window.text = view.window
        window.isVisible = view.window != null
        limits.forEachIndexed { i, label -> label.show(view.limits.getOrNull(i)) }
        message.text = view.message
        message.isVisible = view.message != null
        link.isVisible = view.offerConnect
        revalidate()
        repaint()
    }

    private fun SimpleColoredComponent.show(meter: Meter?) {
        isVisible = meter != null
        clear()
        meter?.parts?.forEach { append(it.text, SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, if (it.muted) MUTED else COLORS[meter.level])) }
    }
}
