package com.bonsai.chat.agent

import com.bonsai.chat.agent.platform.TargetApp
import com.bonsai.chat.agent.protocol.ToolCallFrame
import com.bonsai.chat.agent.testing.FakeLlmEngine
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.MapsSearchTool
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.chat.ChatRepository
import com.bonsai.chat.chat.ChatRoleDto
import com.bonsai.chat.chat.ChatViewModel
import com.bonsai.chat.chat.ToolStepStatus
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.models.BonsaiModelId
import com.bonsai.chat.search.NoopSearchProvider
import com.bonsai.chat.search.RagAugmentor
import com.bonsai.chat.settings.SettingsStore
import com.bonsai.chat.thinking.CotTags
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The first end-to-end tool call, driven through the real [ChatViewModel] with an
 * Agent Turn wired the way the composition root wires it.
 *
 * The two claims this file exists to prove:
 *  - with the assistant off, the turn the model was shown carries no tool
 *    catalogue and nothing is dispatched;
 *  - when a Maps search is handed off, the reply says it opened Maps and cannot
 *    tell what happened next, and never claims the search completed.
 */
class MapsSearchEndToEndTest {

    // ---- the assistant is off --------------------------------------------

    @Test
    fun anOffStateTurnCarriesNoToolCatalogueAndDispatchesNothing() = runTest {
        val h = harness()
        assertFalse(h.gate.isEnabled, "the switch is off until the user turns it on")

        h.engine.scriptText("${CotTags.THINK_CLOSE}\nI can only chat.")
        send(h, "find a coffee shop near me")

        assertEquals(1, h.engine.turns.size, "only the plain chat turn: no agent inference call while off")
        val recorded = h.engine.turns.single()
        assertFalse(
            recorded.systemPrompt.orEmpty().contains(MapsSearchTool.NAME),
            "no tool catalogue in an off-state prompt",
        )
        assertFalse(recorded.prompt.contains(ToolCallFrame.OPENER), "no tool-call frame instruction while off")
        assertTrue(h.integrations.mapsQueries.isEmpty(), "nothing is dispatched while off")
        assertTrue(h.integrations.appProbes.isEmpty(), "nothing is even probed while off")
        assertEquals("I can only chat.", h.vm.state.value.conversation?.messages?.last()?.content)
        // A fresh settings file has never engaged with the assistant, so it carries
        // no off-state line: the line exists only so a user who HAS engaged never
        // mistakes a plain answer for an agentic one (spec req. 76), and it is
        // transient besides — see OptInGateTest for the engaged-user behaviour.
        assertNull(h.vm.state.value.agentNotice, "a never-engaged user sees no off-state line")
    }

    // ---- the assistant is on ---------------------------------------------

    @Test
    fun anOnStateMapsTurnOpensTheSearchAndAnswersHonestly() = runTest {
        val h = harness()
        h.store.save(h.store.load().copy(agentEnabled = true))
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"coffee shop near me"}""")

        send(h, "find a coffee shop near me")

        assertEquals(listOf("coffee shop near me"), h.integrations.mapsQueries, "one hand-off, exactly once")
        assertEquals(1, h.engine.turns.size, "one inference call: no summarising model turn follows")
        assertTrue(
            h.engine.turns.single().systemPrompt.orEmpty().contains("maps.search(query:string)"),
            "the on-state prompt carries the catalogue",
        )

        val last = h.vm.state.value.conversation?.messages?.last()
        assertEquals(ChatRoleDto.ASSISTANT, last?.role)
        assertEquals(
            stepSentence(MapsSearchTool.NAME, StepOutcome.UNVERIFIABLE, null),
            last?.content,
            "the reply is the phrase function's sentence, never model prose",
        )
        assertTrue(last?.content.orEmpty().contains("opened"), last?.content.orEmpty())
        assertTrue(
            last?.content.orEmpty().contains("can't tell what happened next"),
            last?.content.orEmpty(),
        )
        COMPLETION_CLAIMS.forEach { claim ->
            assertFalse(
                last?.content.orEmpty().contains(claim, ignoreCase = true),
                "the reply claims '$claim': ${last?.content}",
            )
        }

        val step = last?.steps?.single()
        assertEquals("agent:maps.search", step?.id)
        assertEquals("Maps search", step?.label)
        assertEquals(ToolStepStatus.DONE, step?.status)
        assertNull(h.vm.state.value.agentNotice, "no off-state line once the assistant is on")
    }

    @Test
    fun theHonestReplyIsWhatReachesDisk() = runTest {
        val h = harness()
        h.store.save(h.store.load().copy(agentEnabled = true))
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"coffee"}""")

        send(h, "find coffee")

        val id = h.vm.state.value.conversation?.id.orEmpty()
        val stored = h.fs.read("$ROOT/conversations/$id.json".toPath()) { readUtf8() }
        assertTrue(stored.contains("can't tell what happened next"), stored)
        assertTrue(stored.contains("agent:maps.search"), "the step row is persisted with the message")
    }

    @Test
    fun anOnStateTurnThatAsksForNoToolFallsThroughToThePlainChatPath() = runTest {
        val h = harness()
        h.store.save(h.store.load().copy(agentEnabled = true))
        h.engine.scriptText("Coffee is a drink.") // the Agent Turn answers in prose
        h.engine.scriptText("${CotTags.THINK_CLOSE}\nA café is a coffee shop.")

        send(h, "what is coffee?")

        assertEquals(2, h.engine.turns.size, "the agent turn decided nothing, so the plain path answered")
        assertTrue(h.integrations.mapsQueries.isEmpty())
        assertEquals("A café is a coffee shop.", h.vm.state.value.conversation?.messages?.last()?.content)
    }

    @Test
    fun aModelThatMayNotUseToolsGetsPlainChatAndOneHonestLine() = runTest {
        val h = harness()
        h.store.save(
            h.store.load().copy(agentEnabled = true, activeModelId = BonsaiModelId.BONSAI_2B.name),
        )
        h.engine.scriptText("${CotTags.THINK_CLOSE}\nI can only chat.")

        send(h, "find a coffee shop near me")

        assertEquals(1, h.engine.turns.size, "the agent path is never entered")
        assertFalse(h.engine.turns.single().systemPrompt.orEmpty().contains(MapsSearchTool.NAME))
        assertTrue(h.integrations.mapsQueries.isEmpty())
        val notice = h.vm.state.value.agentNotice
        assertTrue(notice.orEmpty().contains("plain chat"), notice.orEmpty())
    }

    @Test
    fun anOnStateTurnOnADeviceWithoutMapsSettlesFailedAndClaimsNothing() = runTest {
        val h = harness(integrations = FakePlatformIntegrations(installedApps = emptySet()))
        h.store.save(h.store.load().copy(agentEnabled = true))
        h.engine.scriptToolCall(MapsSearchTool.NAME, """{"query":"coffee"}""")

        send(h, "find coffee")

        assertTrue(h.integrations.mapsQueries.isEmpty(), "the hand-off is never attempted")
        val last = h.vm.state.value.conversation?.messages?.last()
        assertEquals(
            stepSentence(MapsSearchTool.NAME, StepOutcome.FAILED, FailureKind.APP_NOT_INSTALLED),
            last?.content,
        )
        assertEquals(ToolStepStatus.FAILED, last?.steps?.single()?.status)
        COMPLETION_CLAIMS.forEach { claim ->
            assertFalse(
                last?.content.orEmpty().contains(claim, ignoreCase = true),
                "the reply claims '$claim': ${last?.content}",
            )
        }
    }

    // ---- harness ---------------------------------------------------------

    private class Harness(
        val fs: FakeFileSystem,
        val store: SettingsStore,
        val engine: FakeLlmEngine,
        val gate: AgentGate,
        val integrations: FakePlatformIntegrations,
        val vm: ChatViewModel,
    )

    private suspend fun TestScope.harness(
        integrations: FakePlatformIntegrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.MAPS),
            mapsSearchAccepted = true,
        ),
    ): Harness {
        val fs = FakeFileSystem()
        val store = SettingsStore(fs, ROOT)
        val repo = ChatRepository(fs, ROOT)
        val engine = FakeLlmEngine()
        // Loaded up front so the turn under test carries no model-load row and
        // the only step it can persist is the agent's.
        engine.loadModel("$ROOT/fake.gguf", ModelConfig())
        val gate = AgentGate { store.load() }
        val agentTurn = AgentTurn(
            engine = engine,
            registry = ToolRegistry(listOf(MapsSearchTool())),
            gate = gate,
            integrations = integrations,
            clock = FakeMonotonicClock(),
            modelAllowsAgentPath = { AgentModelGate.allows(store.load().activeModel) },
        )
        val vm = ChatViewModel(
            engine = engine,
            chatRepo = repo,
            settingsStore = store,
            rag = RagAugmentor(NoopSearchProvider),
            // The test scope itself, not `backgroundScope`: a turn launched on
            // the background scope is not driven by `advanceUntilIdle()`.
            scope = this,
            ensureModelLoaded = { engine.loadModel("$ROOT/fake.gguf", ModelConfig()) },
            agentGate = gate,
            agentTurnProvider = { agentTurn },
        )
        return Harness(fs, store, engine, gate, integrations, vm)
    }

    private fun TestScope.send(h: Harness, text: String) {
        h.vm.send(text)
        advanceUntilIdle()
    }

    private companion object {
        const val ROOT = "/models"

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
