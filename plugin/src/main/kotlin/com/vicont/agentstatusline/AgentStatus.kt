package com.vicont.agentstatusline

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.Instant
import java.time.OffsetDateTime

enum class Agent(val title: String, val command: String) {
    CLAUDE("Claude Code", "claude"),
    CODEX("Codex", "codex"),
    ANTIGRAVITY("Antigravity CLI", "agy"),
}

data class Limit(val usedPercent: Double, val resetsAt: Instant?)

data class Limits(val fiveHour: Limit?, val sevenDay: Limit?)

/** `null` means "not reported"; zero [contextTokens] means "unknown until the next reply". */
data class AgentStatus(
    val sessionId: String? = null,
    val model: String? = null,
    val effort: String? = null,
    val contextTokens: Long? = null,
    val windowSize: Long? = null,
    val limits: Limits? = null,
) {
    /** Applies a newer record: gaps are filled from this one only within the same session. */
    fun updatedBy(next: AgentStatus): AgentStatus =
        if (next.sessionId != null && next.sessionId != sessionId) next
        else AgentStatus(
            sessionId,
            next.model ?: model,
            next.effort ?: effort.takeIf { next.model == null || next.model == model },
            next.contextTokens ?: contextTokens,
            next.windowSize ?: windowSize,
            next.limits ?: limits,
        )
}

internal fun parseObject(text: String): JsonObject? =
    runCatching { JsonParser.parseString(text) as? JsonObject }.getOrNull()

internal fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject

internal fun JsonObject.text(key: String): String? =
    primitive(key)?.takeIf { it.isString }?.asString?.takeIf { it.isNotBlank() }

internal fun JsonObject.number(key: String): Double? =
    primitive(key)?.takeIf { it.isNumber }?.asDouble?.takeIf { it.isFinite() }

private fun JsonObject.primitive(key: String) = get(key)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive

internal fun epochSecond(value: Double?): Instant? = value?.let { runCatching { Instant.ofEpochSecond(it.toLong()) }.getOrNull() }

fun parseClaude(text: String): AgentStatus? {
    val root = parseObject(text) ?: return null
    fun limit(json: JsonObject?) = json?.number("used_percentage")?.let { Limit(it, epochSecond(json.number("resets_at"))) }
    val context = root.obj("context_window")
    return AgentStatus(
        sessionId = root.text("session_id"),
        model = root.obj("model")?.text("display_name"),
        effort = root.obj("effort")?.text("level"),
        contextTokens = context?.number("total_input_tokens")?.toLong(),
        windowSize = context?.number("context_window_size")?.toLong(),
        limits = root.obj("rate_limits")?.let { Limits(limit(it.obj("five_hour")), limit(it.obj("seven_day"))) },
    )
}

private val GEMINI_MODEL = Regex("gemini|neon|carbon|helium|hydrogen|argon|orchestrator")
private val OTHER_MODEL = Regex("claude|opus|sonnet|haiku|anthropic|gpt|openai|\\bo[134]\\b")

/** [writtenAt] is when the record was saved: relative reset times count from it. */
fun parseAntigravity(text: String, writtenAt: Instant): AgentStatus? {
    val root = parseObject(text) ?: return null
    val model = root.obj("model")
    val context = root.obj("context_window")
    val effort = model?.text("effort")
    return AgentStatus(
        sessionId = root.text("session_id") ?: root.text("conversation_id"),
        // The display name may repeat the effort: "Gemini Neon (High)".
        model = (model?.text("display_name") ?: model?.text("id"))?.let { if (effort == null) it else it.removeSuffix(" (${effort.replaceFirstChar(Char::uppercase)})") },
        effort = effort,
        contextTokens = context?.let(::antigravityContext),
        windowSize = context?.number("context_window_size")?.toLong(),
        limits = root.obj("quota")?.let { antigravityLimits(it, "${model?.text("display_name")} ${model?.text("id")}".lowercase(), writtenAt) },
    )
}

private fun antigravityContext(context: JsonObject): Long? {
    val total = context.number("total_input_tokens")?.toLong()
    if (total != null && total > 0) return total
    val usage = context.obj("current_usage")
    return listOf("input_tokens", "cache_read_input_tokens", "cache_creation_input_tokens")
        .mapNotNull { usage?.number(it)?.toLong() }.takeIf { it.isNotEmpty() }?.sum() ?: total
}

private fun antigravityLimits(quota: JsonObject, model: String, writtenAt: Instant): Limits {
    val groups = quota.keySet().map { it.substringBefore('-') }.distinct()
    val group = when {
        GEMINI_MODEL.containsMatchIn(model) -> "gemini"
        OTHER_MODEL.containsMatchIn(model) -> "3p"
        else -> groups.singleOrNull()
    }
    fun limit(period: String): Limit? {
        val json = quota.obj("$group-$period") ?: return null
        if (json.get("disabled")?.toString() == "true") return null
        val left = json.number("remaining_fraction") ?: return null
        val reset = json.text("reset_time")?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
            ?: json.number("reset_in_seconds")?.let { writtenAt.plusSeconds(it.toLong()) }
        return Limit((1 - left) * 100, reset)
    }
    return Limits(limit("5h"), limit("weekly"))
}
