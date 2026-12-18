package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.stepSentence
import com.bonsai.chat.agent.grants.ConfirmationController
import com.bonsai.chat.agent.grants.ConfirmationDecision
import com.bonsai.chat.agent.protocol.ToolCallFrame
import com.bonsai.chat.agent.receipts.Receipt
import com.bonsai.chat.agent.receipts.ReceiptPhase
import com.bonsai.chat.agent.receipts.ReceiptStore
import com.bonsai.chat.agent.receipts.idempotencyKey
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import com.bonsai.chat.agent.tools.ConfirmationPolicy
import com.bonsai.chat.agent.tools.ArgType
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.RetrySafety
import com.bonsai.chat.agent.tools.SideEffect
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolArg
import com.bonsai.chat.agent.tools.ToolContext
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.agent.tools.ToolResult
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The write-ahead action receipts of ticket 17, asserted through the orchestrator's
 * real dispatch path.
 *
 * The properties this file exists to protect are exactly the ones the ticket names:
 *  - a receipt is written **DISPATCHED before** a side-effecting tool is called, and
 *    replaced with **SETTLED after** it returns;
 *  - a **SETTLED** receipt replays its recorded outcome and never calls the tool again;
 *  - a **DISPATCHED** receipt with no settle is the crash window: the step settles
 *    [StepOutcome.UNKNOWN], the plan parks for the user, and the tool is never called;
 *  - a **read-only** tool writes no receipt;
 *  - with the assistant **off**, no receipt is written and nothing is dispatched;
 *  - an **idempotent** tool retries a certainly-did-not-land failure, while a
 *    **not-idempotent** tool is attempted once and its timeout settles UNKNOWN.
 *
 * The plan id is deterministic here (`nowMs = 1000`, a fresh store's first id), so a
 * step's key can be computed directly and a receipt seeded for it before the run —
 * which is how the replay and crash-window cases are set up without a resume path.
 */
class PlanOrchestratorReceiptTest {

    @Test
    fun aSideEffectingStepWritesADispatchedReceiptBeforeTheToolIsCalled() = runTest {
        val h = harness(planRaw = oneStepFrame(), tools = listOf(ReceiptTool("maps.search")))

        val finished = assertIs<PlanRunResult.Finished>(h.run("find coffee"))

        val tool = h.tool("maps.search")
        assertEquals(1, tool.callCount, "the step dispatched exactly once")
        assertEquals(
            listOf<ReceiptPhase?>(ReceiptPhase.DISPATCHED),
            tool.phasesSeenAtCall,
            "the receipt is DISPATCHED on file before the tool runs — write-ahead ordering",
        )
        assertEquals(StepPhase.SETTLED, finished.plan.steps[0].phase)

        val receipt = h.receipts.find(STEP_0_KEY)
        assertEquals(ReceiptPhase.SETTLED, receipt?.phase, "the settle replaced the dispatch")
        assertEquals(finished.plan.steps[0].outcome, receipt?.outcome, "the receipt records the step's outcome")
        assertEquals(listOf("$STEP_0_KEY.json"), h.receiptFiles(), "one receipt, no .tmp left behind")
    }

    @Test
    fun aSettledReceiptReplaysWithoutCallingTheToolAgain() = runTest {
        val h = harness(planRaw = oneStepFrame(), tools = listOf(ReceiptTool("maps.search")))
        h.seed(
            Receipt(
                idempotencyKey = STEP_0_KEY,
                planId = PLAN_ID,
                stepId = "s0",
                toolName = "maps.search",
                canonicalArgs = "{}",
                phase = ReceiptPhase.SETTLED,
                dispatchedAtMs = 0L,
                settledAtMs = 1L,
                outcome = StepOutcome.COMPLETED,
                resultSummary = "already done earlier",
            ),
        )

        val finished = assertIs<PlanRunResult.Finished>(h.run("find coffee"))

        assertEquals(0, h.tool("maps.search").callCount, "a settled receipt replays — the tool is not called again")
        val step = finished.plan.steps[0]
        assertEquals(StepPhase.SETTLED, step.phase)
        assertEquals(StepOutcome.COMPLETED, step.outcome, "the recorded outcome is reused")
        assertTrue(step.replayed, "the step is flagged as replayed from a receipt")
    }

    @Test
    fun aDispatchedReceiptWithNoSettleBecomesUnknownAndParksThePlan() = runTest {
        val h = harness(
            planRaw = twoStepFrame(),
            tools = listOf(ReceiptTool("maps.search"), ReceiptTool("message.send")),
        )
        // Simulate the crash window: a prior process wrote DISPATCHED and died
        // before it could settle, so the receipt for step 0 is still unsettled.
        h.seed(
            Receipt.dispatched(STEP_0_KEY, PLAN_ID, "s0", "maps.search", "{}", dispatchedAtMs = 0L),
        )

        val finished = assertIs<PlanRunResult.Finished>(h.approveAndRun("find coffee then message Ahmed"))

        assertEquals(0, h.tool("maps.search").callCount, "the interrupted step is never re-invoked")
        assertEquals(0, h.tool("message.send").callCount, "and no later step runs while the plan is parked")
        assertEquals(PlanStatus.WAITING_FOR_USER, finished.plan.status, "the plan parks for the user")
        assertEquals(WaitingReason.AWAITING_UNKNOWN_DECISION, finished.plan.waitingReason)

        val step0 = finished.plan.steps[0]
        assertEquals(StepOutcome.UNKNOWN, step0.outcome, "the interrupted effect is UNKNOWN, never guessed")
        assertEquals(StepPhase.PENDING, finished.plan.steps[1].phase, "the later step is left pending, not abandoned")

        // The crash window is preserved: the receipt is still DISPATCHED, so a
        // later resume parks again rather than silently replaying or retrying.
        assertEquals(ReceiptPhase.DISPATCHED, h.receipts.find(STEP_0_KEY)?.phase)
    }

    @Test
    fun aReadOnlyToolWritesNoReceipt() = runTest {
        val h = harness(
            planRaw = oneStepFrame(),
            tools = listOf(ReceiptTool("maps.search", sideEffect = SideEffect.NONE)),
        )

        val finished = assertIs<PlanRunResult.Finished>(h.run("look something up"))

        assertEquals(1, h.tool("maps.search").callCount, "a read runs normally")
        assertEquals(StepOutcome.COMPLETED, finished.plan.steps[0].outcome, "a read is its own evidence")
        assertTrue(h.receipts.all().isEmpty(), "a read-only tool writes no receipt")
        assertTrue(h.receiptFiles().isEmpty(), "and leaves no receipt file on disk")
    }

    @Test
    fun withTheAssistantOffNoReceiptIsWrittenAndNothingIsDispatched() = runTest {
        val h = harness(
            agentEnabled = false,
            planRaw = oneStepFrame(),
            tools = listOf(ReceiptTool("maps.search")),
        )

        val result = h.orchestrator.run("find coffee", h.history())

        assertEquals(PlanRunResult.GateOff, result)
        assertEquals(0, h.tool("maps.search").callCount, "nothing is dispatched while off")
        assertTrue(h.receipts.all().isEmpty(), "no receipt is written while off")
        assertTrue(h.receiptFiles().isEmpty(), "the receipt directory stays empty while off")
    }

    @Test
    fun anIdempotentToolRetriesAFailureThatCertainlyDidNotLand() = runTest {
        val h = harness(
            planRaw = oneStepFrame(),
            tools = listOf(
                ReceiptTool(
                    "maps.search",
                    retrySafety = RetrySafety.IDEMPOTENT,
                    results = listOf(
                        failResult(FailureKind.PLATFORM_ERROR),
                        failResult(FailureKind.PLATFORM_ERROR),
                        okResult("done on the third try"),
                    ),
                ),
            ),
        )

        val finished = assertIs<PlanRunResult.Finished>(h.run("find coffee"))

        assertEquals(3, h.tool("maps.search").callCount, "two retries after the certainly-did-not-land failures")
        assertEquals(StepPhase.SETTLED, finished.plan.steps[0].phase)
        assertEquals(1, h.receiptFiles().size, "retries reuse one receipt — they never become a second action")
        assertEquals(ReceiptPhase.SETTLED, h.receipts.find(STEP_0_KEY)?.phase)
    }

    @Test
    fun aNotIdempotentToolIsNeverRetriedAfterAFailure() = runTest {
        val h = harness(
            planRaw = oneStepFrame(),
            tools = listOf(ReceiptTool("maps.search", results = listOf(failResult(FailureKind.PLATFORM_ERROR)))),
        )

        val finished = assertIs<PlanRunResult.Finished>(h.run("find coffee"))

        assertEquals(1, h.tool("maps.search").callCount, "a not-idempotent tool is attempted exactly once")
        assertEquals(StepOutcome.FAILED, finished.plan.steps[0].outcome)
        assertEquals(FailureKind.PLATFORM_ERROR, finished.plan.steps[0].failure)
    }

    @Test
    fun aTimeoutOnANotIdempotentToolSettlesUnknownNotFailed() = runTest {
        val h = harness(
            planRaw = oneStepFrame(),
            tools = listOf(ReceiptTool("maps.search", timeoutMs = 100L, hangMs = 10_000L)),
        )

        val finished = assertIs<PlanRunResult.Finished>(h.run("find coffee"))

        assertEquals(1, h.tool("maps.search").callCount, "a not-idempotent timeout is never retried")
        assertEquals(
            StepOutcome.UNKNOWN,
            finished.plan.steps[0].outcome,
            "a timeout on a not-idempotent tool is UNKNOWN — the effect may have landed",
        )
        // We got control back, so the receipt settles (as UNKNOWN); only a crash
        // between the two writes leaves it DISPATCHED.
        val receipt = h.receipts.find(STEP_0_KEY)
        assertEquals(ReceiptPhase.SETTLED, receipt?.phase)
        assertEquals(StepOutcome.UNKNOWN, receipt?.outcome)
    }

    @Test
    fun theCrashWindowReportIsBilingualAtParity() {
        val parked = Plan(
            id = PLAN_ID,
            objective = "find coffee",
            steps = listOf(
                PlanStep(id = "s0", toolName = "maps.search", phase = StepPhase.SETTLED, outcome = StepOutcome.UNKNOWN),
            ),
            waitingReason = WaitingReason.AWAITING_UNKNOWN_DECISION,
        )

        val english = PlanPhrases.planReport(parked, ResponseLanguage.ENGLISH)
        val arabic = PlanPhrases.planReport(parked, ResponseLanguage.ARABIC)
        val enSentence = stepSentence("maps.search", StepOutcome.UNKNOWN, null, ResponseLanguage.ENGLISH)
        val arSentence = stepSentence("maps.search", StepOutcome.UNKNOWN, null, ResponseLanguage.ARABIC)

        // The parked plan surfaces the existing UNKNOWN guidance — no new sentence
        // was introduced — and that guidance exists in both languages at parity:
        // one English line, one Arabic line, distinct rather than a silent fallback.
        assertTrue(english.contains(enSentence), "the English report offers the UNKNOWN guidance")
        assertTrue(arabic.contains(arSentence), "the Arabic report offers the UNKNOWN guidance")
        assertTrue(enSentence != arSentence, "the two languages are distinct, not an English fallback")
        assertEquals(english.lines().size, arabic.lines().size, "one-to-one parity: the same number of lines")
    }

    // ---- harness ----------------------------------------------------------

    private class Harness(
        val fs: FakeFileSystem,
        val store: PlanStore,
        val receipts: ReceiptStore,
        val orchestrator: PlanOrchestrator,
        val confirmations: ConfirmationController,
        private val tools: List<ReceiptTool>,
    ) {
        init {
            // Let every tool observe its own receipt at call time, so write-ahead
            // ordering is provable from inside the tool's execute.
            tools.forEach { it.storeProvider = { receipts } }
        }

        fun history(text: String = "find coffee"): List<EngineMessage> =
            listOf(EngineMessage(ChatRole.USER, text))

        fun tool(name: String): ReceiptTool = tools.first { it.name == name }

        fun toolCallCount(name: String): Int = tool(name).callCount

        fun seed(receipt: Receipt) {
            receipts.save(receipt)
        }

        fun receiptFiles(): List<String> {
            val dir = "$ROOT/agent/receipts".toPath()
            if (!fs.exists(dir)) return emptyList()
            return fs.list(dir).map { it.name }.sorted()
        }

        /** Runs the objective with no confirmation card (a single internal/read step). */
        suspend fun run(objective: String): PlanRunResult =
            orchestrator.run(objective, history(objective))

        /** Runs the objective, approving the mandatory confirmation card. */
        suspend fun approveAndRun(objective: String): PlanRunResult = coroutineScope {
            val running = async { orchestrator.run(objective, history(objective)) }
            confirmations.pending.first { it != null }
            confirmations.decide(ConfirmationDecision.APPROVE_ONCE)
            running.await()
        }
    }

    private fun harness(
        agentEnabled: Boolean = true,
        planRaw: String?,
        tools: List<ReceiptTool>,
    ): Harness {
        val fs = FakeFileSystem()
        val store = PlanStore(fs, ROOT)
        val receipts = ReceiptStore(fs, ROOT) { NOW }
        val gate = AgentGate { AppSettings(agentEnabled = agentEnabled) }
        val confirmations = ConfirmationController()
        val orchestrator = PlanOrchestrator(
            storeProvider = { store },
            registry = ToolRegistry(tools),
            gate = gate,
            integrations = FakePlatformIntegrations(),
            clock = FakeMonotonicClock(),
            confirmations = confirmations,
            planningTurn = ScriptedPlanningTurn(planRaw),
            nowMs = { NOW },
            receiptStoreProvider = { receipts },
        )
        return Harness(fs, store, receipts, orchestrator, confirmations, tools)
    }

    /** A single-step frame with a concrete, resolvable argument. */
    private fun oneStepFrame(): String = wrapFrame("""{"steps":[{"name":"maps.search","args":{"query":"coffee"}}]}""")

    private fun twoStepFrame(): String = wrapFrame(
        """{"steps":[
           {"name":"maps.search","args":{"query":"coffee"}},
           {"name":"message.send","args":{"to":"Ahmed"}}
        ]}""",
    )

    private companion object {
        const val ROOT = "/models"
        const val NOW = 1_000L

        /** The first plan id a fresh store generates at [NOW]. */
        const val PLAN_ID = "p_1000_0"

        /** The key the orchestrator computes for step `s0` of [PLAN_ID]. */
        val STEP_0_KEY = idempotencyKey(
            PLAN_ID,
            "s0",
            "maps.search",
            buildJsonObject { put("query", "coffee") },
        )
    }
}

/** Wraps a whole-plan payload in the frame the planning turn emits. */
private fun wrapFrame(payload: String): String =
    "${ToolCallFrame.OPENER}\n$payload\n${ToolCallFrame.CLOSER}"

private fun okResult(summary: String) = ToolResult(true, JsonObject(emptyMap()), summary)

private fun failResult(kind: FailureKind) = ToolResult(false, JsonObject(emptyMap()), "did not complete", kind)

/**
 * A [Tool] whose side effect, retry safety and scripted results are configurable,
 * so the receipt behaviour around it is assertable in commonTest with no device and
 * no mocking library. The harness attaches its [ReceiptStore] via [storeProvider],
 * so the tool records the phase of its own receipt at the moment it is called —
 * which is how write-ahead ordering is proved.
 */
private class ReceiptTool(
    override val name: String,
    override val sideEffect: SideEffect = SideEffect.INTERNAL,
    override val retrySafety: RetrySafety = RetrySafety.NOT_IDEMPOTENT,
    override val verifiable: Boolean = false,
    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.NEVER,
    // Declares `query` so the frame's argument survives validation and the step's
    // key is computed over the real arguments (the validator drops undeclared args).
    override val args: List<ToolArg> = listOf(ToolArg("query", ArgType.STRING, false, "")),
    override val timeoutMs: Long = 5_000L,
    private val results: List<ToolResult> = listOf(okResult("$name done")),
    private val hangMs: Long? = null,
) : Tool {
    override val description: String = "a receipt test tool"
    override val backgroundCapable: Boolean = false

    /** Set by the harness so the tool can observe its own receipt at call time. */
    var storeProvider: (() -> ReceiptStore)? = null

    var callCount = 0
        private set

    val phasesSeenAtCall = mutableListOf<ReceiptPhase?>()

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        storeProvider?.invoke()?.let { phasesSeenAtCall += it.find(ctx.idempotencyKey)?.phase }
        callCount++
        hangMs?.let { delay(it) }
        return results.getOrElse(callCount - 1) { results.last() }
    }
}


/** A [PlanningTurn] that replays a scripted raw output. */
private class ScriptedPlanningTurn(private val first: String?) : PlanningTurn {
    override suspend fun plan(objective: String, history: List<EngineMessage>, repair: String?): String? = first
}
