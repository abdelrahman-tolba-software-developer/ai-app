package com.bonsai.chat.agent

import com.bonsai.chat.agent.plan.PlanStateBlock
import com.bonsai.chat.agent.platform.TargetApp
import com.bonsai.chat.agent.protocol.AgentTurnParams
import com.bonsai.chat.agent.protocol.ToolCallFrame
import com.bonsai.chat.agent.testing.FakeLlmEngine
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import com.bonsai.chat.agent.testing.FakeTool
import com.bonsai.chat.agent.tools.CONSENT_WAIT_MS
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.MapsSearchTool
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.chat.ToolStep
import com.bonsai.chat.chat.ToolStepStatus
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.engine.GenEvent
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.models.BonsaiModelId
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * One Agent Turn, asserted as behaviour over the fake engine and the fake
 * platform integrations: what the model was shown, how many inference calls were
 * made, what was dispatched, and what sentence the user ends up with.
 *
 * The four properties the ticket cares about are asserted directly:
 *  - every round makes one strict parse and at most one dispatch, and a dispatch
 *    is never retried;
 *  - nothing is dispatched from a payload the strict parse refused;
 *  - a read hands its result back for one further round, but the loop stays
 *    bounded, so the ordinary one-call case still costs one call;
 *  - with the assistant off, no prompt is built and nothing is invoked.
 */
class AgentTurnTest {

    // ---- the happy path ---------------------------------------------------

    @Test
    fun anOnStateToolCallDispatchesOnceAndSettlesWithAnHonestSentence() = runTest {
        val h = harness()
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"coffee shop near me"}""")

        val result = h.turn.run(history("find a coffee shop near me"))

        val handled = assertIs<AgentTurnResult.Handled>(result)
        assertEquals(listOf("coffee shop near me"), h.integrations.mapsQueries, "one hand-off, exactly once")
        assertEquals(1, h.engine.turns.size, "one inference call, and no summarising turn after it")
        assertEquals(
            stepSentence(MapsSearchTool.NAME, StepOutcome.UNVERIFIABLE, null),
            handled.answer,
            "the sentence comes from the phrase function, never from the model",
        )
        assertTrue(handled.answer.contains("opened"), handled.answer)
        assertTrue(handled.answer.contains("can't tell what happened next"), handled.answer)
        assertEquals(1, handled.steps.size)
        assertEquals("agent:maps.search", handled.steps.single().id)
        assertEquals(ToolStepStatus.DONE, handled.steps.single().status)
    }

    @Test
    fun theStepIsEmittedRunningThenTerminalThroughTheExistingChannel() = runTest {
        val h = harness()
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"coffee"}""")
        val steps = mutableListOf<ToolStep>()

        h.turn.run(history("find coffee"), onStep = { steps += it })

        assertEquals(2, steps.size, "one row while in flight and one when it settles")
        assertEquals("agent:maps.search", steps[0].id)
        assertEquals("Maps search", steps[0].label)
        assertEquals(ToolStepStatus.RUNNING, steps[0].status)
        assertEquals(steps[0].id, steps[1].id, "the terminal row replaces the running one")
        assertEquals(ToolStepStatus.DONE, steps[1].status)
        assertTrue(steps[1].detail.contains("read back"), steps[1].detail)
    }

    @Test
    fun theAgentTurnPromptCarriesTheCatalogueAndNeverPrefillsTheFrame() = runTest {
        val h = harness()
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"coffee"}""")

        h.turn.run(history("find coffee"), extraBlocks = listOf("MEMORY BLOCK"))

        val recorded = h.engine.turns.single()
        val system = recorded.systemPrompt.orEmpty()
        assertTrue(system.contains("maps.search(query:string)"), system)
        assertTrue(system.contains(ToolCallFrame.OPENER), "the frame is described in the prompt")
        assertTrue(system.contains("MEMORY BLOCK"), "the blocks the caller rendered are appended")
        assertFalse(
            recorded.params.assistantPrefix.contains(ToolCallFrame.OPENER),
            "ADR 0001: the model opens the frame, the app never prefills it",
        )
        assertEquals(AgentTurnParams.params(), recorded.params, "greedy, Thinking Mode off")
    }

    @Test
    fun thePlanStateBlockReachesItsOwnSeamWhateverOrderTheGateRenderedBlocksIn() = runTest {
        val h = harness()
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"coffee"}""")
        val planBlock = "${PlanStateBlock.HEADER}\n1. maps.search — settled — coffee found"
        val memoryBlock = "MEMORY BLOCK: prefers flat whites"

        // The plan block leads here, which is the order a positional split would
        // get wrong: it would hand the plan block the memory budget and the memory
        // block the plan-state budget, breaking ADR 0004's 500-then-250 shrink.
        // Routing is by sentinel instead, so the prompt order is fixed.
        h.turn.run(history("find coffee"), extraBlocks = listOf(planBlock, memoryBlock))

        val system = h.engine.turns.single().systemPrompt.orEmpty()
        assertTrue(system.contains(planBlock), "the rendered plan state is in the prompt: $system")
        assertTrue(system.contains(memoryBlock), "and so is the memory block: $system")
        assertTrue(
            system.indexOf(memoryBlock) < system.indexOf(planBlock),
            "the assembler appends memory before plan, so this is the only observable proof " +
                "the plan block was routed to the plan seam rather than the memory one: $system",
        )
    }

    @Test
    fun noAnswerForAMapsSearchClaimsTheSearchCompleted() = runTest {
        val h = harness()
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"coffee"}""")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find coffee")))

        COMPLETION_CLAIMS.forEach { claim ->
            assertFalse(
                handled.answer.contains(claim, ignoreCase = true),
                "the answer claims '$claim': ${handled.answer}",
            )
        }
    }

    @Test
    fun anAbsentMapsApplicationSettlesFailedAndNeverClaimsAHandOff() = runTest {
        val h = harness(integrations = FakePlatformIntegrations(installedApps = emptySet()))
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"coffee"}""")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find coffee")))

        assertEquals(
            stepSentence(MapsSearchTool.NAME, StepOutcome.FAILED, FailureKind.APP_NOT_INSTALLED),
            handled.answer,
        )
        assertTrue(h.integrations.mapsQueries.isEmpty(), "the hand-off is never attempted")
        assertEquals(ToolStepStatus.FAILED, handled.steps.single().status)
        COMPLETION_CLAIMS.forEach { claim ->
            assertFalse(handled.answer.contains(claim, ignoreCase = true), handled.answer)
        }
    }

    // ---- one strict parse, one dispatch -----------------------------------

    @Test
    fun anInventedToolNameIsRefusedAndNothingIsDispatched() = runTest {
        val h = harness()
        h.engine.scriptToolCall("whatsapp.open_chat", """{"to":"123"}""")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("message Ahmed")))

        assertTrue(handled.steps.isEmpty(), "a refused turn shows no step, because nothing ran")
        assertEquals(
            stepSentence("whatsapp.open_chat", StepOutcome.FAILED, FailureKind.MALFORMED_TOOL_CALL),
            handled.answer,
        )
        assertTrue(h.integrations.mapsQueries.isEmpty())
        assertTrue(h.integrations.appProbes.isEmpty(), "an unknown tool is never substituted by a known one")
    }

    @Test
    fun aPayloadThatDoesNotDecodeStrictlyIsRefusedRatherThanPartiallyHonoured() = runTest {
        val h = harness()
        h.engine.scriptMalformedToolCall()

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find coffee")))

        assertTrue(handled.steps.isEmpty())
        assertEquals(
            stepSentence("", StepOutcome.FAILED, FailureKind.MALFORMED_TOOL_CALL),
            handled.answer,
        )
        assertTrue(h.integrations.mapsQueries.isEmpty())
        assertTrue(h.integrations.appProbes.isEmpty())
    }

    @Test
    fun aToolCallMissingARequiredArgumentIsRefusedBeforeAnythingIsProbed() = runTest {
        val h = harness()
        h.engine.scriptToolCall(MapsSearchTool.NAME, "{}")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find coffee")))

        assertTrue(handled.steps.isEmpty())
        assertTrue(h.integrations.appProbes.isEmpty(), "validation precedes every capability probe")
        assertTrue(h.integrations.mapsQueries.isEmpty())
    }

    @Test
    fun anExternalToolTimeoutSettlesUnknownWithoutRetrying() = runTest {
        val tool = FakeTool(name = "fake.tool", timeoutMs = 5_000L).apply { neverSettle = true }
        val h = harness(tools = listOf(tool))
        h.engine.scriptToolCall("fake.tool")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("do the thing")))

        assertEquals(1, tool.callCount, "dispatched once and never retried")
        assertEquals(stepSentence("fake.tool", StepOutcome.UNKNOWN, FailureKind.TIMEOUT), handled.answer)
        assertEquals(ToolStepStatus.FAILED, handled.steps.single().status)
    }

    @Test
    fun aToolThatStallsPastItsTimeoutButInsideItsConsentWaitStillSettles() = runTest {
        val tool = FakeTool(
            name = "fake.tool",
            timeoutMs = 5_000L,
            consentWaitMs = CONSENT_WAIT_MS,
        ).apply { settleAfterMs = 60_000L }
        val h = harness(tools = listOf(tool))
        h.engine.scriptToolCall("fake.tool")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("do the thing")))

        assertEquals(1, tool.callCount, "one dispatch, and the wait was spent inside it")
        assertEquals(
            stepSentence("fake.tool", StepOutcome.UNVERIFIABLE, null),
            handled.answer,
            "the answer names what the tool said, not a timeout",
        )
        assertEquals(ToolStepStatus.DONE, handled.steps.single().status)
    }

    @Test
    fun theSameStallTimesOutWhenTheToolDeclaredNoConsentWait() = runTest {
        val tool = FakeTool(name = "fake.tool", timeoutMs = 5_000L).apply { settleAfterMs = 60_000L }
        val h = harness(tools = listOf(tool))
        h.engine.scriptToolCall("fake.tool")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("do the thing")))

        assertEquals(1, tool.callCount)
        assertEquals(
            stepSentence("fake.tool", StepOutcome.UNKNOWN, FailureKind.TIMEOUT),
            handled.answer,
            "the bound is the declaration, so a tool that never asks is not given the wait",
        )
    }

    @Test
    fun aToolThatThrowsSettlesFailedInsteadOfTakingTheTurnDown() = runTest {
        val tool = FakeTool(name = "fake.tool").apply { scriptedThrow = IllegalStateException("boom") }
        val h = harness(tools = listOf(tool))
        h.engine.scriptToolCall("fake.tool")

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("do the thing")))

        assertEquals(stepSentence("fake.tool", StepOutcome.FAILED, FailureKind.PLATFORM_ERROR), handled.answer)
        assertEquals(1, tool.callCount)
    }

    // ---- no tool was asked for --------------------------------------------

    @Test
    fun proseOutputAsksForNoToolAndTheTurnFallsThrough() = runTest {
        val h = harness()
        h.engine.scriptText("Coffee is a drink, and most streets have a café.")

        assertEquals(AgentTurnResult.NoToolCall, h.turn.run(history("what is coffee?")))

        assertEquals(1, h.engine.turns.size)
        assertTrue(h.integrations.mapsQueries.isEmpty())
    }

    @Test
    fun anEmptyRegistrySpendsNoTokens() = runTest {
        val h = harness(tools = emptyList())

        assertEquals(AgentTurnResult.NoToolCall, h.turn.run(history("find coffee")))

        assertTrue(h.engine.turns.isEmpty(), "with nothing to ask for there is no inference call")
    }

    @Test
    fun anEngineReleasedUnderneathTheTurnAsksForNoToolRatherThanPretending() = runTest {
        val h = harness()
        h.engine.unload()

        assertEquals(AgentTurnResult.NoToolCall, h.turn.run(history("find coffee")))

        assertTrue(h.engine.turns.isEmpty())
        assertTrue(h.integrations.mapsQueries.isEmpty())
    }

    @Test
    fun anEngineErrorMeansNoDecisionRatherThanAGuess() = runTest {
        val h = harness()
        h.engine.script(GenEvent.Error("native generation failed"))

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find coffee")))
        assertTrue(handled.answer.contains("could not generate an action"))
        assertEquals(
            generationFailureSentence(ResponseLanguage.ENGLISH),
            handled.answer,
            "the sentence comes from the phrase function, so it cannot drift per language",
        )

        assertTrue(h.integrations.mapsQueries.isEmpty())
        assertTrue(h.integrations.appProbes.isEmpty())
    }

    @Test
    fun anArabicTurnWhoseGenerationFailedIsAnsweredInArabic() = runTest {
        val h = harness()
        h.engine.script(GenEvent.Error("native generation failed"))

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("افتح الخرائط")))

        assertEquals(generationFailureSentence(ResponseLanguage.ARABIC), handled.answer)
        assertTrue(handled.answer.hasArabic(), handled.answer)
        assertFalse(
            handled.answer.contains("could not generate", ignoreCase = true),
            "an Arabic turn must not fall back to the English wording: ${handled.answer}",
        )
        assertTrue(h.integrations.mapsQueries.isEmpty(), "a failed generation dispatches nothing")
        assertTrue(h.integrations.appProbes.isEmpty())
    }

    // ---- the gate --------------------------------------------------------

    @Test
    fun anOffStateTurnBuildsNoPromptParsesNothingAndDispatchesNothing() = runTest {
        val h = harness(agentEnabled = false)
        // Scripted and never consumed: the point is that it is never reached.
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"coffee"}""")

        assertEquals(AgentTurnResult.GateOff, h.turn.run(history("find coffee")))

        assertTrue(h.engine.turns.isEmpty(), "no inference call while the assistant is off")
        assertTrue(h.integrations.mapsQueries.isEmpty())
        assertTrue(h.integrations.appProbes.isEmpty())
    }

    @Test
    fun aModelThatMayNotEnterTheAgentPathIsRefusedBeforeAnyInference() = runTest {
        val h = harness(modelAllowsAgentPath = { AgentModelGate.allows(BonsaiModelId.BONSAI_2B) })

        assertEquals(AgentTurnResult.ModelNotAllowed, h.turn.run(history("find coffee")))

        assertTrue(h.engine.turns.isEmpty())
        assertTrue(h.integrations.mapsQueries.isEmpty())
    }

    @Test
    fun onlyTheModelsTheProtocolAllowsMayEnterTheAgentPath() {
        assertFalse(AgentModelGate.allows(BonsaiModelId.BONSAI_2B), "ADR 0001: the 2B may not enter this path")
        assertTrue(AgentModelGate.allows(BonsaiModelId.BONSAI_4B))
        assertTrue(AgentModelGate.allows(BonsaiModelId.BONSAI_9B))
        assertTrue(AgentModelGate.allows(BonsaiModelId.BONSAI_25_27B))
    }

    // ---- harness ---------------------------------------------------------

    private class Harness(
        val engine: FakeLlmEngine,
        val integrations: FakePlatformIntegrations,
        val turn: AgentTurn,
    )

    private suspend fun harness(
        agentEnabled: Boolean = true,
        tools: List<Tool> = listOf(MapsSearchTool()),
        integrations: FakePlatformIntegrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.MAPS),
            mapsSearchAccepted = true,
        ),
        modelAllowsAgentPath: () -> Boolean = { true },
    ): Harness {
        val engine = FakeLlmEngine()
        engine.loadModel(MODEL_PATH, ModelConfig())
        val gate = AgentGate { AppSettings(agentEnabled = agentEnabled) }
        val turn = AgentTurn(
            engine = engine,
            registry = ToolRegistry(tools),
            gate = gate,
            integrations = integrations,
            clock = FakeMonotonicClock(),
            modelAllowsAgentPath = modelAllowsAgentPath,
        )
        return Harness(engine, integrations, turn)
    }

    private fun history(text: String): List<EngineMessage> = listOf(EngineMessage(ChatRole.USER, text))

    /** Same detection the phrase parity tests use: any character in the Arabic block. */
    private fun String.hasArabic(): Boolean = any { it in '\u0600'..'\u06FF' }

    private companion object {
        const val MODEL_PATH = "/models/fake.gguf"

        /** Words that would turn a hand-off into a claim about what happened inside Maps. */
        val COMPLETION_CLAIMS = listOf(
            "sent",
            "delivered",
            "done",
            "completed",
            "complete",
            "successfully",
            "confirmed",
            "finished",
            "it's there",
            "it worked",
        )
    }
}
