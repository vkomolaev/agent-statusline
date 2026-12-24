package com.vicont.agentstatusline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PanelViewTest {
    private val now = Instant.ofEpochSecond(1_000_000)
    private val full = AgentStatus("s", "Opus", "high", 126_400, 1_000_000,
        Limits(Limit(13.0, now.plusSeconds(3_720)), Limit(75.0, now.plusSeconds(180_000))))

    private fun view(status: AgentStatus?, budget: Int = 150_000, connected: Boolean = true, ambiguous: Boolean = false) =
        panelView(Agent.CLAUDE, status, budget, now, connected, ambiguous)

    @Test
    fun `full data`() {
        val view = view(full)
        assertEquals(listOf("Claude Code", "Opus", "high"), listOf(view.agent, view.model, view.effort))
        assertEquals("126.4k/150.0k 84%", view.context!!.text)
        assertEquals("of 1.0M window", view.window)
        assertEquals(listOf("🟢 5h 13% (resets in 1h 2m)", "🟡 7d 75% (resets in 2d 2h)"), view.limits.map { it.text })
        assertNull(view.message)
    }

    @Test
    fun `missing and expired limits are hidden`() {
        assertTrue(view(full.copy(limits = null)).limits.isEmpty())
        assertTrue(view(full.copy(limits = Limits(Limit(13.0, now), null))).limits.isEmpty())
        assertEquals("🟢 5h 13%", view(full.copy(limits = Limits(Limit(13.0, null), null))).limits.single().text)
        assertEquals("🟢 5h 13% (resets in <1m)", view(full.copy(limits = Limits(Limit(13.0, now.plusSeconds(30)), null))).limits.single().text)
    }

    @Test
    fun `context levels follow the budget`() {
        fun level(tokens: Long, budget: Int = 150_000) = view(full.copy(contextTokens = tokens), budget).context!!.level
        assertEquals(Level.OK, level(119_999))
        assertEquals(Level.WARNING, level(120_000))
        assertEquals(Level.WARNING, level(149_999))
        assertEquals(Level.OVER, level(150_000))
        assertEquals(Level.OVER, level(100_000, budget = 100_000))
        assertTrue(view(full.copy(contextTokens = 150_000)).context!!.text.endsWith("100% OVER"))
        assertFalse(view(full).context!!.text.contains("OVER"))
    }

    @Test
    fun `limit levels`() {
        fun level(used: Double) = view(full.copy(limits = Limits(Limit(used, null), null))).limits.single().level
        assertEquals(listOf(Level.OK, Level.WARNING, Level.WARNING, Level.OVER), listOf(59.9, 60.0, 85.0, 85.1).map(::level))
    }

    @Test
    fun `an almost used up limit has a red circle`() {
        assertEquals("🔴 5h 90%", view(full.copy(limits = Limits(Limit(90.0, null), null))).limits.single().text)
    }

    @Test
    fun `only the current value is colored`() {
        val view = view(full.copy(contextTokens = 160_000))
        fun muted(meter: Meter) = meter.parts.filter { it.muted }.map { it.text }
        assertEquals("160.0k/150.0k 106% OVER", view.context!!.text)
        assertEquals(listOf("/150.0k"), muted(view.context))
        assertEquals(listOf(" (resets in 1h 2m)"), muted(view.limits.first()))
    }

    @Test
    fun `states without data`() {
        assertEquals("Waiting for the first reply", view(null).message)
        assertTrue(view(null, connected = false).offerConnect)
        assertFalse(view(full, connected = false).offerConnect)
        assertNull(view(full.copy(contextTokens = 0)).context)
        val ambiguous = view(full, ambiguous = true)
        assertNull(ambiguous.context)
        assertEquals(2, ambiguous.limits.size)
        assertTrue(ambiguous.message!!.startsWith("Context hidden"))
    }
}
