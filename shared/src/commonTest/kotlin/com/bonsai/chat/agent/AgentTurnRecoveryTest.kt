package com.bonsai.chat.agent

import com.bonsai.chat.agent.memory.MemoryText
import com.bonsai.chat.agent.platform.TargetApp
import com.bonsai.chat.agent.protocol.AgentTurnParams
import com.bonsai.chat.agent.protocol.ToolCallFrame
import com.bonsai.chat.agent.testing.FakeLlmEngine
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.MapsSearchTool
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.chat.ToolStep
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The recovery ladder of one Agent Turn, asserted as behaviour over the fake
 * engine and the fake platform integrations.
 *
 * The properties the ticket fixes, each asserted directly:
 *  - span extraction rescues a valid call wrapped in prose, with **no** repair
 *    turn spent;
 *  - exactly one repair turn per Agent Turn — a second is unreachable, so three
 *    malformed payloads still cost only two inference calls;
 *  - nothing is ever dispatched from output the ladder could not parse;
 *  - a still-missing argument parks for clarification in plain words rather than
 *    guessing a value;
 *  - every refusal is honest and written in the language the user wrote in.
 */
class AgentTurnRecoveryTest {

    // ---- span extraction rescues without spending a repair -----------------

    @Test
    fun aValidCallWrappedInProseIsRescuedBySpanExtractionWithoutARepairTurn() = runTest {
        val h = harness()
        h.engine.scriptText(
            "${ToolCallFrame.OPENER}\nSure, opening that: " +
                """{"name":"maps.search","args":{"query":"coffee"}} — enjoy!""" +
                "\n${ToolCallFrame.CLOSER}",
        )

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find coffee")))

        assertEquals(listOf("coffee"), h.integrations.mapsQueries, "the rescued call is dispatched once")
        assertEquals(1, h.engine.turns.size, "span extraction is a parse rung, not a repair turn")
        assertNull(handled.awaiting)
    }

    // ---- exactly one repair turn, and it can rescue -----------------------

    @Test
    fun oneRepairTurnRescuesAMalformedPayloadAndDispatchesOnce() = runTest {
        val h = harness()
        h.engine.scriptMalformedToolCall()
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"tea"}""")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find tea")))

        assertEquals(listOf("tea"), h.integrations.mapsQueries, "dispatched once, after the repair")
        assertEquals(2, h.engine.turns.size, "the initial call plus exactly one repair")
        assertNull(handled.awaiting)
    }

    @Test
    fun theRepairPromptCarriesTheMalformedPayloadVerbatimAndTheSpecificReason() = runTest {
        val h = harness()
        h.engine.scriptMalformedToolCall()
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"tea"}""")

        h.turn.run(history("find tea"))

        val repairTurn = h.engine.turns[1]
        val repairMessage = repairTurn.history.last()
        assertEquals(ChatRole.USER, repairMessage.role, "the repair instruction is a user-role message")
        assertTrue(
            repairMessage.content.contains(FakeLlmEngine.MALFORMED_PAYLOAD),
            "the malformed payload is carried verbatim: ${repairMessage.content}",
        )
        assertTrue(repairMessage.content.contains("not valid JSON"), repairMessage.content)
        assertTrue(repairMessage.content.contains("corrected"), "it asks for the corrected object only")
        // The system prompt and the conversation are still there, so the repair
        // is one more Agent Turn, not a fresh context.
        assertEquals(ChatRole.SYSTEM, repairTurn.history.first().role)
        assertTrue(repairTurn.systemPrompt.orEmpty().contains("maps.search(query:string)"))
    }

    @Test
    fun theRepairTurnIsGreedyAndNeverPrefillsTheFrameOpener() = runTest {
        val h = harness()
        h.engine.scriptMalformedToolCall()
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"tea"}""")

        h.turn.run(history("find tea"))

        val repairTurn = h.engine.turns[1]
        assertEquals(AgentTurnParams.params(), repairTurn.params, "same greedy parameters as the first call")
        assertFalse(
            repairTurn.params.assistantPrefix.contains(ToolCallFrame.OPENER),
            "ADR 0001 holds on the repair too: the model opens the frame, the app never prefills it",
        )
    }

    // ---- a second repair turn is unreachable ------------------------------

    @Test
    fun aSecondRepairTurnCanNeverHappen() = runTest {
        val h = harness()
        // Three malformed payloads scripted; only two inference calls may occur.
        h.engine.scriptMalformedToolCall()
        h.engine.scriptMalformedToolCall()
        h.engine.scriptMalformedToolCall()

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find coffee")))

        assertEquals(2, h.engine.turns.size, "one initial call plus exactly one repair — never a second repair")
        assertTrue(handled.steps.isEmpty(), "a refused turn shows no step, because nothing ran")
        assertEquals(
            stepSentence("", StepOutcome.FAILED, FailureKind.MALFORMED_TOOL_CALL),
            handled.answer,
        )
        assertTrue(h.integrations.mapsQueries.isEmpty())
        assertTrue(h.integrations.appProbes.isEmpty())
    }

    @Test
    fun nothingIsEverDispatchedFromOutputTheLadderCouldNotParse() = runTest {
        val h = harness()
        h.engine.scriptMalformedToolCall()
        h.engine.scriptMalformedToolCall()

        h.turn.run(history("find coffee"))

        assertTrue(h.integrations.mapsQueries.isEmpty(), "no hand-off from unparsed output")
        assertTrue(h.integrations.appProbes.isEmpty(), "no capability probe from unparsed output")
    }

    // ---- unknown tool: one repair listing the valid names -----------------

    @Test
    fun anUnknownToolGetsOneRepairListingTheValidNamesThenIsRefused() = runTest {
        val h = harness()
        h.engine.scriptToolCall("whatsapp.open_chat", """{"to":"123"}""")
        h.engine.scriptToolCall("whatsapp.open_chat", """{"to":"123"}""")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("message Ahmed")))

        assertEquals(2, h.engine.turns.size, "one repair, never two")
        val repairMessage = h.engine.turns[1].history.last().content
        assertTrue(repairMessage.contains(MapsSearchTool.NAME), "the repair lists the valid names")
        assertTrue(repairMessage.contains("whatsapp.open_chat"), "and names the tool that does not exist")
        assertTrue(h.integrations.appProbes.isEmpty(), "an unknown tool is never substituted by a known one")
        assertTrue(handled.steps.isEmpty())
        assertEquals(
            stepSentence("whatsapp.open_chat", StepOutcome.FAILED, FailureKind.MALFORMED_TOOL_CALL),
            handled.answer,
        )
    }

    @Test
    fun anUnknownToolRepairThatNamesARealToolIsDispatched() = runTest {
        val h = harness()
        h.engine.scriptToolCall("whatsapp.open_chat", """{"to":"123"}""")
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"cafe"}""")

        h.turn.run(history("find a cafe"))

        assertEquals(listOf("cafe"), h.integrations.mapsQueries)
        assertEquals(2, h.engine.turns.size)
    }

    // ---- a still-missing argument parks for clarification -----------------

    @Test
    fun aStillMissingArgumentAfterOneRepairParksForClarificationAndGuessesNothing() = runTest {
        val h = harness()
        h.engine.scriptToolCall(MapsSearchTool.NAME, "{}")
        h.engine.scriptToolCall(MapsSearchTool.NAME, "{}")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find coffee")))

        assertEquals(2, h.engine.turns.size, "one repair naming the key, never two")
        assertEquals(AwaitingReason.CLARIFICATION, handled.awaiting, "the turn parks for the user")
        assertTrue(handled.steps.isEmpty(), "nothing was dispatched, so no step is shown")
        assertTrue(h.integrations.mapsQueries.isEmpty(), "no value is invented and nothing is handed off")
        assertTrue(h.integrations.appProbes.isEmpty())
        // The repair named the specific key and its expected type.
        val repairMessage = h.engine.turns[1].history.last().content
        assertTrue(repairMessage.contains("query"), repairMessage)
        assertTrue(repairMessage.contains("string"), repairMessage)
        // The question is asked in plain words, and says it will not guess.
        assertTrue(handled.answer.contains("need one detail"), handled.answer)
        assertTrue(handled.answer.contains("won't guess"), handled.answer)
    }

    @Test
    fun anArgumentRepairThatSuppliesTheValueIsDispatched() = runTest {
        val h = harness()
        h.engine.scriptToolCall(MapsSearchTool.NAME, "{}")
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"bakery"}""")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find a bakery")))

        assertEquals(listOf("bakery"), h.integrations.mapsQueries)
        assertEquals(2, h.engine.turns.size)
        assertNull(handled.awaiting)
    }

    @Test
    fun aMistypedArgumentAlsoParksForClarificationRatherThanCoercing() = runTest {
        val h = harness()
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":42}""")
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":42}""")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find coffee")))

        assertEquals(AwaitingReason.CLARIFICATION, handled.awaiting)
        assertTrue(h.integrations.mapsQueries.isEmpty(), "a number is never coerced into a search string")
        assertEquals(2, h.engine.turns.size)
    }

    // ---- refusals are written in the language the user wrote in -----------

    @Test
    fun aMalformedRefusalForAnArabicRequestIsWrittenInArabic() = runTest {
        val h = harness()
        h.engine.scriptMalformedToolCall()

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("ابحث عن مقهى قريب")))

        assertEquals(
            stepSentence("", StepOutcome.FAILED, FailureKind.MALFORMED_TOOL_CALL, ResponseLanguage.ARABIC),
            handled.answer,
        )
        assertTrue(MemoryText.looksArabic(handled.answer), handled.answer)
        assertFalse(
            handled.answer.contains(
                stepSentence("", StepOutcome.FAILED, FailureKind.MALFORMED_TOOL_CALL),
            ),
            "the Arabic refusal is not the English sentence",
        )
        assertTrue(h.integrations.mapsQueries.isEmpty())
    }

    @Test
    fun aClarificationForAnArabicRequestIsWrittenInArabic() = runTest {
        val h = harness()
        h.engine.scriptToolCall(MapsSearchTool.NAME, "{}")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("ابحث عن مقهى")))

        assertEquals(AwaitingReason.CLARIFICATION, handled.awaiting)
        assertTrue(MemoryText.looksArabic(handled.answer), handled.answer)
        assertEquals(
            clarificationSentence("What to search for, as the user said it.", ResponseLanguage.ARABIC),
            handled.answer,
        )
        assertTrue(h.integrations.mapsQueries.isEmpty())
    }

    @Test
    fun anEnglishRequestStillGetsTheEnglishRefusal() = runTest {
        val h = harness()
        h.engine.scriptMalformedToolCall()

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find coffee")))

        assertEquals(
            stepSentence("", StepOutcome.FAILED, FailureKind.MALFORMED_TOOL_CALL, ResponseLanguage.ENGLISH),
            handled.answer,
        )
        assertFalse(MemoryText.looksArabic(handled.answer))
    }

    // ---- a repair that produces no usable output is a failed repair -------

    @Test
    fun aRepairTurnThatErrorsIsAFailedRepairNotAGuess() = runTest {
        val h = harness()
        h.engine.scriptMalformedToolCall()
        h.engine.script(com.bonsai.chat.engine.GenEvent.Error("native generation failed"))

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find coffee")))

        assertTrue(handled.steps.isEmpty())
        assertTrue(h.integrations.mapsQueries.isEmpty(), "a repair that errored dispatches nothing")
        assertEquals(
            stepSentence("", StepOutcome.FAILED, FailureKind.MALFORMED_TOOL_CALL),
            handled.answer,
        )
    }

    // ---- harness ----------------------------------------------------------

    private class Harness(
        val engine: FakeLlmEngine,
        val integrations: FakePlatformIntegrations,
        val turn: AgentTurn,
    )

    private suspend fun harness(
        tools: List<Tool> = listOf(MapsSearchTool()),
        integrations: FakePlatformIntegrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.MAPS),
            mapsSearchAccepted = true,
        ),
    ): Harness {
        val engine = FakeLlmEngine()
        engine.loadModel(MODEL_PATH, ModelConfig())
        val gate = AgentGate { AppSettings(agentEnabled = true) }
        val turn = AgentTurn(
            engine = engine,
            registry = ToolRegistry(tools),
            gate = gate,
            integrations = integrations,
            clock = FakeMonotonicClock(),
        )
        return Harness(engine, integrations, turn)
    }

    private fun history(text: String): List<EngineMessage> = listOf(EngineMessage(ChatRole.USER, text))

    private companion object {
        const val MODEL_PATH = "/models/fake.gguf"
    }
}
