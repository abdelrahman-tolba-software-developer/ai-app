package com.bonsai.chat.agent

import com.bonsai.chat.agent.platform.CalendarEvent
import com.bonsai.chat.agent.platform.CalendarEventRef
import com.bonsai.chat.agent.platform.PlatformPermission
import com.bonsai.chat.agent.testing.FakeLlmEngine
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import com.bonsai.chat.agent.tools.CalendarListTool
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.chat.ToolStepStatus
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One Agent Turn over the calendar read tool, asserted as behaviour over the
 * fake engine and the fake platform integrations — deliberately at the turn
 * level, not through the chat view model.
 *
 * The properties the ticket cares about:
 *  - a range that saw events settles COMPLETED and lists them, with a done chip
 *    rather than a failed one;
 *  - a genuinely empty range settles COMPLETED too, and says "nothing is on
 *    your calendar" — never a permission sentence;
 *  - a denied permission settles FAILED with its own honest sentence, reads
 *    nothing, and never dresses up as an empty schedule;
 *  - the sentence follows the language the user wrote in;
 *  - with the assistant off, nothing is probed, read or dispatched, and the
 *    catalogue still carries the tool as data when it is on.
 */
class CalendarListTurnTest {

    private val standup = CalendarEvent(CalendarEventRef("e1"), "Standup", FROM + 200, FROM + 500)

    private class Harness(
        val engine: FakeLlmEngine,
        val integrations: FakePlatformIntegrations,
        val turn: AgentTurn,
    )

    private suspend fun harness(
        agentEnabled: Boolean = true,
        events: List<CalendarEvent> = listOf(standup),
        granted: Boolean = true,
        requestGranted: Boolean = false,
    ): Harness {
        val engine = FakeLlmEngine()
        engine.loadModel(MODEL_PATH, ModelConfig())
        val gate = AgentGate { AppSettings(agentEnabled = agentEnabled) }
        val integrations = FakePlatformIntegrations(
            events = events,
            grantedPermissions = if (granted) setOf(PlatformPermission.CALENDAR) else emptySet(),
            permissionRequestGranted = requestGranted,
        )
        val turn = AgentTurn(
            engine = engine,
            registry = ToolRegistry(listOf(CalendarListTool())),
            gate = gate,
            integrations = integrations,
            clock = FakeMonotonicClock(),
        )
        return Harness(engine, integrations, turn)
    }

    private fun history(text: String): List<EngineMessage> = listOf(EngineMessage(ChatRole.USER, text))

    private fun scriptRange() = """{"from_epoch_ms":$FROM,"to_epoch_ms":$TO}"""

    // ---- a range that saw events -------------------------------------------

    @Test
    fun aRangeWithEventsSettlesCompletedAndListsThem() = runTest {
        val h = harness(events = listOf(standup))
        h.engine.scriptToolCall(CalendarListTool.NAME, scriptRange())

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("what's on my calendar tomorrow")))

        assertTrue(handled.answer.contains("Standup"), handled.answer)
        assertNull(handled.awaiting, "a read waits for nobody")
        assertEquals(listOf(FROM to TO), h.integrations.rangeReads, "one range read, exactly once")
        assertEquals(1, h.engine.turns.size, "no summarising turn after the read")

        val chip = handled.steps.single()
        assertEquals("agent:calendar.list", chip.id)
        assertEquals("Calendar read", chip.label)
        assertEquals(ToolStepStatus.DONE, chip.status, "COMPLETED is a done chip, not a failed one")
        assertEquals("1 event read from your calendar; nothing was changed.", chip.detail)
    }

    // ---- a genuinely empty range -------------------------------------------

    @Test
    fun anEmptyRangeSettlesCompletedAndSaysNothingIsScheduled() = runTest {
        val h = harness(events = emptyList())
        h.engine.scriptToolCall(CalendarListTool.NAME, scriptRange())

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("what's on my calendar tomorrow")))

        assertEquals("Nothing is on your calendar in that range.", handled.answer)
        assertEquals(listOf(FROM to TO), h.integrations.rangeReads, "the read actually ran")
        val chip = handled.steps.single()
        assertEquals(ToolStepStatus.DONE, chip.status, "an honest empty answer is still a completed read")
        assertEquals("Read from your calendar; nothing was scheduled in that range.", chip.detail)
    }

    // ---- permission --------------------------------------------------------

    @Test
    fun aDeniedPermissionSaysThePermissionIsTheReasonAndReadsNothing() = runTest {
        val h = harness(granted = false, requestGranted = false)
        h.engine.scriptToolCall(CalendarListTool.NAME, scriptRange())

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("what's on my calendar tomorrow")))

        assertEquals(
            "I don't have permission to read your calendar, so I couldn't check what's on it. " +
                "You can change that in Settings.",
            handled.answer,
        )
        assertTrue(
            !handled.answer.contains("Nothing is on your calendar"),
            "a denial never reads as an empty schedule",
        )
        assertTrue(h.integrations.rangeReads.isEmpty(), "nothing is read without the permission")
        assertEquals(listOf(PlatformPermission.CALENDAR), h.integrations.permissionRequests, "asked once, at need")
        assertNull(handled.awaiting)
        val chip = handled.steps.single()
        assertEquals(ToolStepStatus.FAILED, chip.status)
        assertEquals("Calendar permission denied; nothing was read.", chip.detail)
    }

    @Test
    fun aPermissionGrantedOnRequestReadsInTheSameTurn() = runTest {
        // The iOS dialog suspends and answers inline, so the same turn reads.
        val h = harness(events = listOf(standup), granted = false, requestGranted = true)
        h.engine.scriptToolCall(CalendarListTool.NAME, scriptRange())

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("what's on my calendar tomorrow")))

        assertTrue(handled.answer.contains("Standup"), handled.answer)
        assertEquals(listOf(FROM to TO), h.integrations.rangeReads)
    }

    // ---- language ----------------------------------------------------------

    @Test
    fun aTurnWrittenInArabicIsAnsweredInArabic() = runTest {
        val h = harness(events = listOf(standup))
        h.engine.scriptToolCall(CalendarListTool.NAME, scriptRange())

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("ماذا يوجد في تقويمي غدًا")))

        assertTrue(handled.answer.contains("لديك"), handled.answer)
        assertTrue(handled.answer.contains("Standup"), "the title is carried, not translated")
        assertTrue(handled.steps.single().label.any { it in '\u0600'..'\u06FF' }, handled.steps.single().label)
    }

    // ---- the gate ----------------------------------------------------------

    @Test
    fun anOffStateTurnProbesNothingReadsNothingAndDispatchesNothing() = runTest {
        val h = harness(agentEnabled = false)
        // Scripted and never consumed: the point is that it is never reached.
        h.engine.scriptToolCall(CalendarListTool.NAME, scriptRange())

        assertEquals(AgentTurnResult.GateOff, h.turn.run(history("what's on my calendar tomorrow")))

        assertTrue(h.engine.turns.isEmpty(), "no inference call while the assistant is off")
        assertTrue(h.integrations.rangeReads.isEmpty())
        assertTrue(h.integrations.permissionProbes.isEmpty())
    }

    @Test
    fun theCatalogueCarriesTheCalendarToolAsData() = runTest {
        val h = harness()
        h.engine.scriptText("no tool needed")

        h.turn.run(history("hello"))

        val system = h.engine.turns.single().systemPrompt.orEmpty()
        assertTrue(system.contains("calendar.list(from_epoch_ms:number, to_epoch_ms:number)"), system)
    }

    private companion object {
        const val MODEL_PATH = "/models/fake.gguf"
        const val FROM = 1_700_000_000_000L
        const val TO = 1_700_090_000_000L
    }
}
