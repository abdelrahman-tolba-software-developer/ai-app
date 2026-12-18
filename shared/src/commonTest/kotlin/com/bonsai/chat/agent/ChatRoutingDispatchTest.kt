package com.bonsai.chat.agent

import com.bonsai.chat.agent.grants.ConfirmationController
import com.bonsai.chat.agent.plan.PlanOrchestrator
import com.bonsai.chat.agent.plan.PlanRoutingHook
import com.bonsai.chat.agent.plan.PlanningTurn
import com.bonsai.chat.agent.plan.PlanStore
import com.bonsai.chat.agent.protocol.ToolCallFrame
import com.bonsai.chat.agent.testing.FakeLlmEngine
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import com.bonsai.chat.agent.tools.ArgType
import com.bonsai.chat.agent.tools.ConfirmationPolicy
import com.bonsai.chat.agent.tools.RetrySafety
import com.bonsai.chat.agent.tools.SideEffect
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolArg
import com.bonsai.chat.agent.tools.ToolContext
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.agent.tools.ToolResult
import com.bonsai.chat.chat.ChatRepository
import com.bonsai.chat.chat.ChatViewModel
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.search.NoopSearchProvider
import com.bonsai.chat.search.RagAugmentor
import com.bonsai.chat.settings.AppSettings
import com.bonsai.chat.settings.SettingsStore
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * One user message must be handled by exactly one routing path.
 *
 * The three paths a turn can take are the plan path (a multi-step request routed
 * to the orchestrator), the single-tool Agent Turn, and the plain chat path. This
 * file pins the invariant the double-dispatch defect broke: a turn the plan path
 * claims must not also fall through to the single-tool Agent Turn, or the same
 * tool is dispatched twice for one message.
 */
class ChatRoutingDispatchTest {

    @Test
    fun aMultiStepMessageDispatchesEachToolExactlyOnce() = runTest {
        val h = harness(agentEnabled = true)
        // The plan path plans a single internal step and dispatches it.
        h.planningTurn.script = oneStepFrame("maps.search")
        // Were the turn to fall through, the single-tool Agent Turn would ask for
        // the same tool and dispatch it a second time.
        h.engine.scriptToolCall("maps.search", "{}")

        send(h, "find coffee and then message Ahmed")

        assertEquals(
            1,
            h.tool.callCount,
            "one user message dispatches the tool exactly once — the plan path claims the turn " +
                "and the single-tool path never runs",
        )
    }

    // ---- harness ---------------------------------------------------------

    private class Harness(
        val engine: FakeLlmEngine,
        val gate: AgentGate,
        val tool: RecordingTool,
        val planningTurn: ScriptedPlanningTurn,
        val routingHook: PlanRoutingHook,
        val vm: ChatViewModel,
    )

    private suspend fun TestScope.harness(agentEnabled: Boolean): Harness {
        val fs = FakeFileSystem()
        val store = SettingsStore(fs, ROOT)
        if (agentEnabled) store.save(AppSettings(agentEnabled = true))
        val repo = ChatRepository(fs, ROOT)
        val engine = FakeLlmEngine()
        engine.loadModel("$ROOT/fake.gguf", ModelConfig())
        val gate = AgentGate { store.load() }
        val tool = RecordingTool("maps.search")
        val registry = ToolRegistry(listOf(tool))
        val planningTurn = ScriptedPlanningTurn()
        val orchestrator = PlanOrchestrator(
            storeProvider = { PlanStore(fs, ROOT) },
            registry = registry,
            gate = gate,
            integrations = FakePlatformIntegrations(),
            clock = FakeMonotonicClock(),
            confirmations = ConfirmationController(),
            planningTurn = planningTurn,
            modelAllowsAgentPath = { true },
            nowMs = { 1_000L },
        )
        val routingHook = PlanRoutingHook(orchestrator = orchestrator)
        val agentTurn = AgentTurn(
            engine = engine,
            registry = registry,
            gate = gate,
            integrations = FakePlatformIntegrations(),
            clock = FakeMonotonicClock(),
            modelAllowsAgentPath = { true },
        )
        val vm = ChatViewModel(
            engine = engine,
            chatRepo = repo,
            settingsStore = store,
            rag = RagAugmentor(NoopSearchProvider),
            scope = this,
            ensureModelLoaded = { engine.loadModel("$ROOT/fake.gguf", ModelConfig()) },
            agentGate = gate,
            agentTurnProvider = { agentTurn },
            // PRODUCTION wiring under test: the plan router is an explicit
            // result-bearing step in the view model. A claim settles the turn and
            // suppresses the single-tool Agent Turn below it.
            planRouterProvider = { routingHook },
        )
        return Harness(engine, gate, tool, planningTurn, routingHook, vm)
    }

    private fun TestScope.send(h: Harness, text: String) {
        h.vm.send(text)
        advanceUntilIdle()
    }

    private fun oneStepFrame(tool: String): String =
        "${ToolCallFrame.OPENER}\n{\"steps\":[{\"name\":\"$tool\",\"args\":{}}]}\n${ToolCallFrame.CLOSER}"

    private companion object {
        const val ROOT = "/models"
    }
}

/** A [Tool] that counts dispatches; internal and never-confirming so a one-step plan needs no card. */
private class RecordingTool(
    override val name: String,
    override val args: List<ToolArg> = listOf(ToolArg("query", ArgType.STRING, false, "")),
) : Tool {
    override val description: String = "a recording tool"
    override val sideEffect: SideEffect = SideEffect.INTERNAL
    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.NEVER
    override val retrySafety: RetrySafety = RetrySafety.IDEMPOTENT
    override val verifiable: Boolean = true
    override val backgroundCapable: Boolean = true
    override val timeoutMs: Long = 5_000L

    var callCount = 0
        private set

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        callCount++
        return ToolResult(ok = true, payload = JsonObject(emptyMap()), summary = "$name done")
    }
}

/** A [PlanningTurn] that replays one scripted whole-plan frame and counts calls. */
private class ScriptedPlanningTurn : PlanningTurn {
    var script: String? = null
    var calls = 0
        private set

    override suspend fun plan(objective: String, history: List<EngineMessage>, repair: String?): String? {
        calls++
        return script
    }
}
