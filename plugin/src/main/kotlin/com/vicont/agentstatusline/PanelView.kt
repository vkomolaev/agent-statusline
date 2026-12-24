package com.vicont.agentstatusline

import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.math.roundToInt

enum class Level(val icon: String) { OK("🟢"), WARNING("🟡"), OVER("🔴") }

/** [muted] parts explain the value and stay gray at any level. */
data class Part(val text: String, val muted: Boolean = false)

data class Meter(val parts: List<Part>, val level: Level, val percent: Int) {
    val text: String get() = parts.joinToString("") { it.text }
}

data class PanelView(
    val agent: String,
    val model: String?,
    val effort: String?,
    val context: Meter? = null,
    val window: String? = null,
    val limits: List<Meter> = emptyList(),
    val message: String? = null,
    val offerConnect: Boolean = false,
)

fun panelView(agent: Agent, status: AgentStatus?, budget: Int, now: Instant, connected: Boolean = true, ambiguous: Boolean = false): PanelView {
    val context = status?.contextTokens?.takeIf { it > 0 && !ambiguous }?.let { contextMeter(it, budget) }
    val limits = listOfNotNull(limitMeter("5h", status?.limits?.fiveHour, now), limitMeter("7d", status?.limits?.sevenDay, now))
    val offer = status == null && !connected
    return PanelView(
        agent.title, status?.model, status?.effort, context,
        window = status?.windowSize?.takeIf { context != null && it > 0 }?.let { "of ${tokens(it)} window" },
        limits,
        message = when {
            offer -> "Not connected"
            ambiguous -> "Context hidden: cannot tell which Codex session runs in this tab"
            context == null && limits.isEmpty() -> "Waiting for the first reply"
            else -> null
        },
        offerConnect = offer,
    )
}

private fun contextMeter(used: Long, budget: Int): Meter {
    val level = when {
        used >= budget -> Level.OVER
        used * 100 >= budget * 80L -> Level.WARNING
        else -> Level.OK
    }
    val percent = (used * 100 / budget).toInt()
    val over = if (level == Level.OVER) " OVER" else ""
    return Meter(listOf(Part(tokens(used)), Part("/${tokens(budget.toLong())}", muted = true), Part(" $percent%$over")), level, percent)
}

private fun limitMeter(label: String, limit: Limit?, now: Instant): Meter? {
    if (limit == null || limit.resetsAt?.isAfter(now) == false) return null
    val level = when {
        limit.usedPercent > 85 -> Level.OVER
        limit.usedPercent >= 60 -> Level.WARNING
        else -> Level.OK
    }
    val percent = limit.usedPercent.roundToInt()
    val reset = limit.resetsAt?.let { " (resets in ${duration(Duration.between(now, it))})" }.orEmpty()
    return Meter(listOf(Part("${level.icon} $label $percent%"), Part(reset, muted = true)), level, percent)
}

private fun tokens(count: Long): String = when {
    count >= 1_000_000 -> String.format(Locale.ROOT, "%.1fM", count / 100_000 / 10.0)
    count >= 1_000 -> String.format(Locale.ROOT, "%.1fk", count / 100 / 10.0)
    else -> "$count"
}

private fun duration(left: Duration): String = when {
    left.toDays() > 0 -> "${left.toDays()}d ${left.toHoursPart()}h"
    left.toHours() > 0 -> "${left.toHours()}h ${left.toMinutesPart()}m"
    left.toMinutes() > 0 -> "${left.toMinutes()}m"
    else -> "<1m"
}
