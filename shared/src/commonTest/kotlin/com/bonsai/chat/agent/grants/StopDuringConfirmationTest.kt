package com.bonsai.chat.agent.grants

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.AgentTurn
import com.bonsai.chat.agent.testing.FakeLlmEngine
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import com.bonsai.chat.agent.testing.FakeTool
import com.bonsai.chat.agent.tools.ConfirmationPolicy
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.chat.ChatRepository
import com.bonsai.chat.chat.ChatRoleDto
import com.bonsai.chat.chat.ChatViewModel
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.search.NoopSearchProvider
import com.bonsai.chat.search.RagAugmentor
import com.bonsai.chat.settings.SettingsStore
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Stop contract while a confirmation card is up (ADR 0005, finding C1).
 *
 * Pressing Stop must abandon the turn and persist nothing new: no "user denied"
 * assistant message, no dispatched tool, no Grant, and the card is cleared. This
 * is exactly what the [CancellationException] rethrow in [ConfirmationController]
 * protects — swallowing the cancellation and returning [ConfirmationDecision.DENY]
 * instead would resume the turn as an ordinary denial, persist the denial message
 * and fire the answer-ready callback, which Stop must never do.
 *
 * The turn under test is the real [ChatViewModel] over a real [AgentTurn] with
 * the [StepAuthorizer] wired the way the composition root wires it, so "nothing
 * was persisted" is asserted against the conversation on disk, not a private
 * field. [ConfirmationControllerTest] proves the rethrow at the unit level; this
 * file proves it end to end through Stop.
 */
class StopDuringConfirmationTest {

    @Test
    fun stopWhileAConfirmationIsPendingPersistsNothingAndIsNotADenial() = runTest {
        val tool = dialTool()
        val h = harness(tools = listOf(tool))
        h.engine.scriptToolCall("phone.dial", """{"number":"+201001234567"}""")

        h.vm.send("dial +201001234567")
        // The turn runs until it parks on the confirmation card.
        advanceUntilIdle()

        assertNotNull(h.controller.pending.value, "the card is up, waiting for the user")
        assertEquals(0, tool.callCount, "the step has not run before an answer")
        assertEquals(1, persisted(h).messages.size, "only the user's message exists so far")

        // The user presses Stop instead of answering the card.
        h.vm.stopGeneration()
        advanceUntilIdle()

        // The turn is abandoned: the user's message is still on disk and nothing
        // was added — in particular no "user denied" assistant message.
        val messages = persisted(h).messages
        assertEquals(1, messages.size, "Stop persists nothing new: no assistant message")
        assertEquals(ChatRoleDto.USER, messages.single().role, "the only persisted message is the user's")
        assertFalse(
            messages.any { it.content.contains("denied", ignoreCase = true) },
            "Stop is never persisted as a denial: ${messages.map { it.content }}",
        )
        assertEquals(0, tool.callCount, "the step never reaches the platform")
        assertTrue(h.grants.all().isEmpty(), "Stop creates no Grant")
        assertNull(h.controller.pending.value, "the card is cleared when the turn is abandoned")
        assertTrue(h.answers.isEmpty(), "the answer-ready callback never fires on Stop")
    }

    // ---- harness ---------------------------------------------------------

    private class Harness(
        val store: SettingsStore,
        val repo: ChatRepository,
        val engine: FakeLlmEngine,
        val grants: GrantStore,
        val controller: ConfirmationController,
        val vm: ChatViewModel,
        val answers: MutableList<String>,
    )

    private suspend fun TestScope.harness(tools: List<Tool>): Harness {
        val fs = FakeFileSystem()
        val store = SettingsStore(fs, ROOT)
        // The assistant is on, so the agent path is entered and the tool call
        // reaches the authorizer and its confirmation card.
        store.save(store.load().copy(agentEnabled = true))
        val repo = ChatRepository(fs, ROOT)
        val engine = FakeLlmEngine()
        // Loaded up front so the turn under test carries no model-load row.
        engine.loadModel("$ROOT/fake.gguf", ModelConfig())
        val gate = AgentGate { store.load() }
        val grants = GrantStore(fs, ROOT) { NOW }
        val controller = ConfirmationController()
        val authorizer = StepAuthorizer(grants, controller, gate) { NOW }
        val turn = AgentTurn(
            engine = engine,
            registry = ToolRegistry(tools),
            gate = gate,
            integrations = FakePlatformIntegrations(),
            clock = FakeMonotonicClock(),
            modelAllowsAgentPath = { true },
            authorizer = authorizer,
        )
        val answers = mutableListOf<String>()
        val vm = ChatViewModel(
            engine = engine,
            chatRepo = repo,
            settingsStore = store,
            rag = RagAugmentor(NoopSearchProvider),
            // The test scope itself, not `backgroundScope`: a turn launched on
            // the background scope is not driven by `advanceUntilIdle()`.
            scope = this,
            ensureModelLoaded = { engine.loadModel("$ROOT/fake.gguf", ModelConfig()) },
            onAnswerReady = { answers += it },
            agentGate = gate,
            agentTurnProvider = { turn },
        )
        return Harness(store, repo, engine, grants, controller, vm, answers)
    }

    /** The conversation as it stands on disk, read back through the repository. */
    private fun persisted(h: Harness): com.bonsai.chat.chat.Conversation {
        val id = h.vm.state.value.conversation?.id.orEmpty()
        return h.repo.list().single { it.id == id }
    }

    private fun dialTool(): FakeTool = FakeTool(
        name = "phone.dial",
        confirmation = ConfirmationPolicy.ALWAYS,
        args = listOf(FakeTool.arg("number")),
    )

    private companion object {
        const val ROOT = "/models"
        const val NOW = 1_700_000_000_000L
    }
}
