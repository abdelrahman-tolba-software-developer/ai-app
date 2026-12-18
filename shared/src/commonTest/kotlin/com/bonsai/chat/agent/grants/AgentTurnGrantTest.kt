package com.bonsai.chat.agent.grants

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.AgentTurn
import com.bonsai.chat.agent.AgentTurnResult
import com.bonsai.chat.agent.platform.TargetApp
import com.bonsai.chat.agent.testing.FakeLlmEngine
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import com.bonsai.chat.agent.testing.FakeTool
import com.bonsai.chat.agent.tools.ConfirmationPolicy
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.chat.ToolStepStatus
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The confirmation card and its Grants, end to end through a real [AgentTurn]
 * with the [StepAuthorizer] wired in (ADR 0005).
 *
 * `AgentTurnTest` builds its turn without an authorizer, so it stays exactly as
 * it was; this file is the one that proves the wiring behaves. The properties it
 * exists to protect:
 *  - an externally visible step publishes a card carrying the resolved values,
 *    and only runs after the user approves;
 *  - **Approve once** dispatches exactly once and the Grant is spent at settle;
 *  - **Deny** abandons the step with the SKIPPED/USER_DENIED sentence and
 *    dispatches nothing, recording no Grant;
 *  - a `NEVER` tool runs with no card and no Grant — a Grant is never created
 *    without an explicit user action;
 *  - **with the assistant off, no card appears and no Grant is created.**
 */
class AgentTurnGrantTest {

    @Test
    fun anOffAssistantShowsNoCardAndCreatesNoGrant() = runTest {
        val tool = dialTool(ConfirmationPolicy.ALWAYS)
        val h = harness(agentEnabled = false, tools = listOf(tool))
        // Scripted and never consumed: the point is that it is never reached.
        h.engine.scriptToolCall("phone.dial", """{"number":"+201001234567"}""")

        assertEquals(AgentTurnResult.GateOff, h.turn.run(history("dial +201001234567")))

        assertEquals(0, tool.callCount, "nothing was dispatched while the assistant is off")
        assertNull(h.controller.pending.value, "no card appears while the assistant is off")
        assertTrue(h.store.all().isEmpty(), "no Grant is created while the assistant is off")
    }

    @Test
    fun approveOnceDispatchesExactlyOnceAndSpendsTheGrantAtSettle() = runTest {
        val tool = dialTool(ConfirmationPolicy.ALWAYS)
        val h = harness(tools = listOf(tool))
        h.engine.scriptToolCall("phone.dial", """{"number":"+201001234567"}""")

        val turn = async { h.turn.run(history("dial +201001234567")) }
        val card = h.controller.pending.first { it != null }!!
        assertEquals("phone.dial", card.toolName)
        assertEquals(GrantLanguage.ENGLISH, card.language)
        assertEquals(listOf("Number"), card.fields.map { it.label })
        assertEquals(listOf("+201001234567"), card.fields.map { it.value }, "the card carries the resolved value")
        assertEquals(0, tool.callCount, "the step has not run before the user answers")
        h.controller.decide(ConfirmationDecision.APPROVE_ONCE)

        assertIs<AgentTurnResult.Handled>(turn.await())

        assertEquals(1, tool.callCount, "dispatched exactly once, after approval")
        val grant = h.store.all().single()
        assertEquals(GrantMode.ONCE, grant.mode)
        assertEquals(GrantSource.USER_TURN, grant.source)
        assertNotNull(grant.consumedAtMs, "the once Grant is spent when the step settles")
    }

    @Test
    fun denyAbandonsTheStepDispatchesNothingAndRecordsNoGrant() = runTest {
        val tool = dialTool(ConfirmationPolicy.ALWAYS)
        val h = harness(tools = listOf(tool))
        h.engine.scriptToolCall("phone.dial", """{"number":"+201001234567"}""")

        val turn = async { h.turn.run(history("dial +201001234567")) }
        h.controller.pending.first { it != null }
        h.controller.decide(ConfirmationDecision.DENY)

        val handled = assertIs<AgentTurnResult.Handled>(turn.await())

        assertEquals(0, tool.callCount, "a denied step never reaches the platform")
        assertEquals(GrantPhrases.deniedSentence(GrantLanguage.ENGLISH), handled.answer)
        assertEquals(ToolStepStatus.FAILED, handled.steps.single().status)
        assertTrue(h.store.all().isEmpty(), "Deny records no Grant")
        assertNull(h.controller.pending.value, "the card is cleared once decided")
    }

    @Test
    fun aNeverToolRunsWithNoCardAndNoGrantIsCreatedWithoutAUserAction() = runTest {
        val tool = dialTool(ConfirmationPolicy.NEVER)
        val h = harness(tools = listOf(tool))
        h.engine.scriptToolCall("phone.dial", """{"number":"+201001234567"}""")

        assertIs<AgentTurnResult.Handled>(h.turn.run(history("dial +201001234567")))

        assertEquals(1, tool.callCount)
        assertNull(h.controller.pending.value, "a NEVER tool never asks")
        assertTrue(h.store.all().isEmpty(), "no Grant is created without an explicit user action")
    }

    // ---- harness ----------------------------------------------------------

    private class Harness(
        val engine: FakeLlmEngine,
        val store: GrantStore,
        val controller: ConfirmationController,
        val turn: AgentTurn,
    )

    private suspend fun harness(
        agentEnabled: Boolean = true,
        tools: List<Tool>,
    ): Harness {
        val engine = FakeLlmEngine()
        engine.loadModel(MODEL_PATH, ModelConfig())
        val gate = AgentGate { AppSettings(agentEnabled = agentEnabled) }
        val store = GrantStore(FakeFileSystem(), ROOT) { NOW }
        val controller = ConfirmationController()
        val authorizer = StepAuthorizer(store, controller, gate) { NOW }
        val turn = AgentTurn(
            engine = engine,
            registry = ToolRegistry(tools),
            gate = gate,
            integrations = FakePlatformIntegrations(
                installedApps = setOf(TargetApp.MAPS),
                mapsSearchAccepted = true,
            ),
            clock = FakeMonotonicClock(),
            modelAllowsAgentPath = { true },
            authorizer = authorizer,
        )
        return Harness(engine, store, controller, turn)
    }

    private fun dialTool(confirmation: ConfirmationPolicy): FakeTool = FakeTool(
        name = "phone.dial",
        confirmation = confirmation,
        args = listOf(FakeTool.arg("number")),
    )

    private fun history(text: String): List<EngineMessage> = listOf(EngineMessage(ChatRole.USER, text))

    private companion object {
        const val MODEL_PATH = "/models/fake.gguf"
        const val ROOT = "/models"
        const val NOW = 1_700_000_000_000L
    }
}
