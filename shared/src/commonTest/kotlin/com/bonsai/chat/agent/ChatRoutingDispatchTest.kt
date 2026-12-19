package com.bonsai.chat.agent

import com.bonsai.chat.agent.grants.ConfirmationController
import com.bonsai.chat.agent.plan.Plan
import com.bonsai.chat.agent.plan.PlanCommandRouter
import com.bonsai.chat.agent.plan.PlanOrchestrator
import com.bonsai.chat.agent.plan.PlanRoutingHook
import com.bonsai.chat.agent.plan.PlanningTurn
import com.bonsai.chat.agent.plan.PlanStep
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
 * The paths a turn can take are the plan-command path (an explicit continue /
 * status / cancel answered from records), the plan path (a multi-step request
 * routed to the orchestrator), the single-tool Agent Turn, and the plain chat
 * path. This file pins the invariant the double-dispatch defect broke: a turn an
 * earlier path claims must not also fall through to a later one, or the same tool
 * is dispatched twice for one message — or a model is asked something the records
 * already answer.
 */
class ChatRoutingDispatchTest {

    @Test
    fun aTurnThePlanPathClaimsNeverReachesTheSingleToolAgentTurn() = runTest {
        val h = harness(agentEnabled = true)
        // A single internal step needs no confirmation card (ADR 0001), so the plan
        // path runs it here and the routing claim is what this test is about.
        h.planningTurn.script = oneStepFrame("maps.search")
        // Were the turn to fall through, the single-tool Agent Turn would ask for
        // the same tool and dispatch it a second time.
        h.engine.scriptToolCall("maps.search", "{}")

        send(h, "find coffee and then message Ahmed")

        assertEquals(
            1,
            h.tool("maps.search").callCount,
            "one user message dispatches the tool exactly once — the plan path claims the turn " +
                "and the single-tool path never runs",
        )
        assertEquals(
            0,
            h.engine.turns.size,
            "a plan the orchestrator settled is reported from its records; no model turn follows it",
        )
    }

    @Test
    fun aTypedPlanCommandIsAnsweredFromRecordsBeforeTheModelIsEverAsked() = runTest {
        val h = harness(agentEnabled = true)
        // A plan a previous turn left on disk with nothing dispatched yet.
        h.save(
            Plan(
                id = "p_1000_0",
                objective = "find coffee then message Ahmed",
                steps = listOf(
                    PlanStep(id = "s0", toolName = "maps.search", args = EMPTY_ARGS),
                    PlanStep(id = "s1", toolName = "message.send", args = EMPTY_ARGS),
                ),
                createdAtMs = 1_000L,
                updatedAtMs = 1_000L,
            ),
        )
        // Both later paths are baited: had the command path failed to claim the turn,
        // the plan-creation router or the Agent Turn would have taken it instead.
        h.planningTurn.script = twoStepFrame("maps.search", "message.send")
        h.engine.scriptToolCall("maps.search", "{}")

        send(h, "continue")

        assertEquals(
            0,
            h.engine.turns.size,
            "a plan command is answered from its records, so no generation ever waits on the inference permit",
        )
        assertEquals(
            0,
            h.planningTurn.calls,
            "\"continue\" resumes the existing plan; it is never planned again as a new objective",
        )
        assertEquals(1, h.tool("maps.search").callCount, "the resume runs each recorded step once")
        assertEquals(1, h.tool("message.send").callCount, "and continues from the first unsettled one")
    }

    // ---- harness ---------------------------------------------------------

    private class Harness(
        val fs: FakeFileSystem,
        val engine: FakeLlmEngine,
        val gate: AgentGate,
        val tools: List<RecordingTool>,
        val planningTurn: ScriptedPlanningTurn,
        val routingHook: PlanRoutingHook,
        val vm: ChatViewModel,
    ) {
        fun tool(name: String): RecordingTool = tools.first { it.name == name }

        /** Writes a plan as a previous turn would have left it. */
        fun save(plan: Plan) {
            PlanStore(fs, ROOT).save(plan)
        }
    }

    private suspend fun TestScope.harness(agentEnabled: Boolean): Harness {
        val fs = FakeFileSystem()
        val store = SettingsStore(fs, ROOT)
        if (agentEnabled) store.save(AppSettings(agentEnabled = true))
        val repo = ChatRepository(fs, ROOT)
        val engine = FakeLlmEngine()
        engine.loadModel("$ROOT/fake.gguf", ModelConfig())
        val gate = AgentGate { store.load() }
        val tools = listOf(RecordingTool("maps.search"), RecordingTool("message.send"))
        val registry = ToolRegistry(tools)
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
            // PRODUCTION wiring under test: the plan-command router runs first, so
            // "continue" is answered by resuming the persisted plan — with no model
            // turn and no new plan created for the same message.
            planCommandRouterProvider = { PlanCommandRouter(orchestrator = orchestrator) },
            // PRODUCTION wiring under test: the plan router is an explicit
            // result-bearing step in the view model. A claim settles the turn and
            // suppresses the single-tool Agent Turn below it.
            planRouterProvider = { routingHook },
        )
        return Harness(fs, engine, gate, tools, planningTurn, routingHook, vm)
    }

    private fun TestScope.send(h: Harness, text: String) {
        h.vm.send(text)
        advanceUntilIdle()
    }

    /** A whole-plan frame of one internal step, which needs no confirmation card. */
    private fun oneStepFrame(tool: String): String =
        "${ToolCallFrame.OPENER}\n{\"steps\":[{\"name\":\"$tool\",\"args\":{}}]}\n${ToolCallFrame.CLOSER}"

    /** A whole-plan frame of two steps over two distinct tools. */
    private fun twoStepFrame(first: String, second: String): String =
        "${ToolCallFrame.OPENER}\n" +
            "{\"steps\":[" +
            "{\"name\":\"$first\",\"args\":{}}," +
            "{\"name\":\"$second\",\"args\":{}}" +
            "]}\n${ToolCallFrame.CLOSER}"

    private companion object {
        const val ROOT = "/models"

        /** Every test tool declares one optional argument, so an empty object validates. */
        val EMPTY_ARGS = JsonObject(emptyMap())
    }
}

/** A [Tool] that counts dispatches; internal and never-confirming so no plan step needs a card. */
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
