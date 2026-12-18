package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.grants.ConfirmationController
import com.bonsai.chat.agent.receipts.Receipt
import com.bonsai.chat.agent.receipts.ReceiptPhase
import com.bonsai.chat.agent.receipts.ReceiptStore
import com.bonsai.chat.agent.receipts.idempotencyKey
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
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ticket 18: resume after a process death, asserted through the orchestrator's
 * real resume path over the persisted records.
 *
 * The properties this file exists to protect are exactly the ones the ticket
 * names:
 *  - reopening continues the plan from its **first unsettled step**, and a step
 *    that already settled has its tool called **zero** times;
 *  - a step the crash window left [StepOutcome.UNKNOWN] offers **exactly three**
 *    choices — treat as done, run again, drop — and **waits** for the user rather
 *    than guessing;
 *  - **run again** creates a **new step with a new idempotency key**, so the
 *    receipt machinery can never deduplicate the re-run against the interrupted
 *    attempt;
 *  - the **objective and the settled steps survive** a simulated process death,
 *    read back from disk into a cold orchestrator;
 *  - **nothing resumes while the gate is off** — a persisted plan stays read-only.
 *
 * A process death is simulated the honest way: the plan and its receipts are
 * written to a [FakeFileSystem], then a **cold** orchestrator is built over that
 * same filesystem. Its in-memory active plan is null, exactly as after a real
 * restart, so every resume has to find the plan through the store.
 */
class PlanOrchestratorResumeTest {

    @Test
    fun aSettledStepsToolIsCalledZeroTimesOnResume() = runTest {
        val h = harness(tools = listOf(ResumeTool("maps.search", "query"), ResumeTool("message.send", "to")))
        // A plan a prior process left mid-flight: step 0 already settled, step 1
        // still pending. Persisted to disk, then the process "dies".
        h.save(
            Plan(
                id = PLAN_ID,
                objective = "find coffee then message Ahmed",
                steps = listOf(
                    settledStep("s0", "maps.search", COFFEE_ARGS, KEY0, StepOutcome.COMPLETED),
                    PlanStep(id = "s1", toolName = "message.send", args = AHMED_ARGS, idempotencyKey = KEY1),
                ),
                createdAtMs = NOW,
                updatedAtMs = NOW,
            ),
        )
        h.seed(settledReceipt(KEY0, "s0", "maps.search", StepOutcome.COMPLETED))

        val resumed = assertIs<PlanResumeResult.Resumed>(h.coldOrchestrator().resumeActive())

        assertEquals(0, h.tool("maps.search").callCount, "a settled step's tool is never called again on resume")
        assertEquals(1, h.tool("message.send").callCount, "resume continues from the first unsettled step")
        assertEquals(StepPhase.SETTLED, resumed.plan.steps[0].phase)
        assertEquals(StepOutcome.COMPLETED, resumed.plan.steps[0].outcome, "the settled outcome survived")
    }

    @Test
    fun anUnknownStepOffersExactlyThreeChoicesAndWaits() = runTest {
        val h = harness(tools = listOf(ResumeTool("maps.search", "query"), ResumeTool("message.send", "to")))
        // The crash window: a prior process wrote DISPATCHED and died before it
        // could settle, so step 0 is still DISPATCHED with an unsettled receipt.
        h.save(
            Plan(
                id = PLAN_ID,
                objective = "find coffee then message Ahmed",
                steps = listOf(
                    PlanStep(
                        id = "s0",
                        toolName = "maps.search",
                        args = COFFEE_ARGS,
                        phase = StepPhase.DISPATCHED,
                        idempotencyKey = KEY0,
                    ),
                    PlanStep(id = "s1", toolName = "message.send", args = AHMED_ARGS, idempotencyKey = KEY1),
                ),
                createdAtMs = NOW,
                updatedAtMs = NOW,
            ),
        )
        h.seed(Receipt.dispatched(KEY0, PLAN_ID, "s0", "maps.search", "{}", dispatchedAtMs = 0L))

        val awaiting = assertIs<PlanResumeResult.AwaitingUnknown>(h.coldOrchestrator().resumeActive())

        assertEquals("s0", awaiting.stepId, "the interrupted step is the one the user is asked about")
        assertEquals(0, h.tool("maps.search").callCount, "the interrupted step is never re-invoked on resume")
        assertEquals(0, h.tool("message.send").callCount, "and no later step runs while the plan waits")

        // Exactly three choices, in the fixed order ADR 0006 names, and the offer
        // enumerates all three — the engine never picks one itself.
        assertEquals(
            listOf(UnknownChoice.TREAT_AS_DONE, UnknownChoice.RUN_AGAIN, UnknownChoice.DROP),
            UnknownChoice.values().toList(),
            "there are exactly three ways to resolve an UNKNOWN step",
        )
        for (choice in UnknownChoice.values()) {
            assertTrue(
                awaiting.prompt.contains(PlanCommandPhrases.choiceLabel(choice, ResponseLanguage.ENGLISH)),
                "the offer enumerates ${choice.name}",
            )
        }
        assertEquals(
            PlanCommandPhrases.unknownDecisionPrompt(ResponseLanguage.ENGLISH),
            awaiting.prompt,
            "the prompt is the record-generated three-way offer, in the plan's own language",
        )

        // The plan parked for the user and the interrupted effect stays UNKNOWN.
        assertEquals(PlanStatus.WAITING_FOR_USER, awaiting.plan.status)
        assertEquals(WaitingReason.AWAITING_UNKNOWN_DECISION, awaiting.plan.waitingReason)
        assertEquals(StepOutcome.UNKNOWN, awaiting.plan.steps[0].outcome, "the effect is UNKNOWN, never guessed")
    }

    @Test
    fun runAgainCreatesANewStepWithANewIdempotencyKey() = runTest {
        val h = harness(tools = listOf(ResumeTool("maps.search", "query"), ResumeTool("message.send", "to")))
        h.save(
            Plan(
                id = PLAN_ID,
                objective = "find coffee then message Ahmed",
                steps = listOf(
                    PlanStep(
                        id = "s0",
                        toolName = "maps.search",
                        args = COFFEE_ARGS,
                        phase = StepPhase.DISPATCHED,
                        idempotencyKey = KEY0,
                    ),
                    PlanStep(id = "s1", toolName = "message.send", args = AHMED_ARGS, idempotencyKey = KEY1),
                ),
                createdAtMs = NOW,
                updatedAtMs = NOW,
            ),
        )
        h.seed(Receipt.dispatched(KEY0, PLAN_ID, "s0", "maps.search", "{}", dispatchedAtMs = 0L))

        // One orchestrator parks on resume, then the user chooses "run it again".
        val orchestrator = h.coldOrchestrator()
        assertIs<PlanResumeResult.AwaitingUnknown>(orchestrator.resumeActive())
        val resumed = assertIs<PlanResumeResult.Resumed>(orchestrator.resolveUnknown(UnknownChoice.RUN_AGAIN))

        assertEquals(
            PlanCommandPhrases.runAgainAdded(ResponseLanguage.ENGLISH),
            resumed.notice,
            "the honest run-again line is reported",
        )
        val plan = resumed.plan
        assertEquals(3, plan.steps.size, "a fresh step was appended")

        val interrupted = plan.steps.first { it.id == "s0" }
        assertEquals(StepOutcome.UNKNOWN, interrupted.outcome, "the interrupted step is left UNKNOWN")

        val rerun = plan.steps.first { it.toolName == "maps.search" && it.id != "s0" }
        assertNotEquals("s0", rerun.id, "the re-run is a NEW step with a NEW id")
        assertNotEquals(KEY0, rerun.idempotencyKey, "and so a NEW idempotency key — never deduplicated against the interrupted attempt")

        // The interrupted attempt never re-ran; only the fresh step called the tool.
        assertEquals(1, h.tool("maps.search").callCount, "only the new step calls maps.search")
        assertEquals(1, h.tool("message.send").callCount, "the pending later step still runs")
        assertEquals(ReceiptPhase.SETTLED, h.receipts.find(KEY0)?.phase, "the crash-window receipt settled, so it can never park again")
    }

    @Test
    fun theObjectiveAndSettledStepsSurviveAProcessDeath() = runTest {
        val h = harness(tools = listOf(ResumeTool("maps.search", "query"), ResumeTool("message.send", "to")))
        h.save(
            Plan(
                id = PLAN_ID,
                objective = "find coffee then message Ahmed",
                steps = listOf(
                    settledStep("s0", "maps.search", COFFEE_ARGS, KEY0, StepOutcome.COMPLETED, summary = "found 3 places"),
                    PlanStep(id = "s1", toolName = "message.send", args = AHMED_ARGS, idempotencyKey = KEY1),
                ),
                createdAtMs = NOW,
                updatedAtMs = NOW,
            ),
        )
        h.seed(settledReceipt(KEY0, "s0", "maps.search", StepOutcome.COMPLETED, summary = "found 3 places"))

        // A cold orchestrator reads the plan back from disk after the "death".
        val resumed = assertIs<PlanResumeResult.Resumed>(h.coldOrchestrator().resumeActive())

        assertEquals("find coffee then message Ahmed", resumed.plan.objective, "the objective survived")
        val step0 = resumed.plan.steps[0]
        assertEquals(StepPhase.SETTLED, step0.phase)
        assertEquals(StepOutcome.COMPLETED, step0.outcome, "the settled outcome survived")
        assertEquals("found 3 places", step0.resultSummary, "the recorded summary survived")
        assertEquals(0, h.tool("maps.search").callCount, "and the settled step's tool was not called to reconstruct it")
    }

    @Test
    fun nothingResumesWhileTheGateIsOff() = runTest {
        val h = harness(
            agentEnabled = false,
            tools = listOf(ResumeTool("maps.search", "query"), ResumeTool("message.send", "to")),
        )
        val plan = Plan(
            id = PLAN_ID,
            objective = "find coffee then message Ahmed",
            steps = listOf(
                PlanStep(id = "s0", toolName = "maps.search", args = COFFEE_ARGS, idempotencyKey = KEY0),
                PlanStep(id = "s1", toolName = "message.send", args = AHMED_ARGS, idempotencyKey = KEY1),
            ),
            createdAtMs = NOW,
            updatedAtMs = NOW,
        )
        h.save(plan)

        val orchestrator = h.coldOrchestrator()
        assertEquals(PlanResumeResult.GateOff, orchestrator.resumeActive(), "resume is gated off")
        assertEquals(PlanResumeResult.GateOff, orchestrator.resolveUnknown(UnknownChoice.RUN_AGAIN), "and so is unknown resolution")

        assertEquals(0, h.tool("maps.search").callCount, "nothing is dispatched while off")
        assertEquals(0, h.tool("message.send").callCount, "nothing is dispatched while off")
        // The persisted plan stayed read-only: still pending, no step touched.
        val onDisk = h.persisted(PLAN_ID)
        assertEquals(StepPhase.PENDING, onDisk?.steps?.get(0)?.phase, "the persisted plan is unchanged while off")
        assertNull(onDisk?.waitingReason)
    }

    // ---- harness ----------------------------------------------------------

    private class Harness(
        val fs: FakeFileSystem,
        var receipts: ReceiptStore,
        private val store: PlanStore,
        private val tools: List<ResumeTool>,
        private val agentEnabled: Boolean,
    ) {
        fun tool(name: String): ResumeTool = tools.first { it.name == name }

        fun save(plan: Plan) {
            store.save(plan)
        }

        fun persisted(id: String): Plan? = PlanStore(fs, ROOT).find(id)

        fun seed(receipt: Receipt) {
            receipts.save(receipt)
        }

        /**
         * Builds a **cold** orchestrator over the same filesystem, simulating a
         * process restart: its in-memory active plan is null and the plan store is
         * re-read from disk, so a resume has to find the plan through the records.
         */
        fun coldOrchestrator(): PlanOrchestrator {
            val coldStore = PlanStore(fs, ROOT)
            val coldReceipts = ReceiptStore(fs, ROOT) { NOW }
            // Re-point the harness at the cold receipt store so assertions after a
            // resume read the same store the orchestrator settled into.
            receipts = coldReceipts
            return PlanOrchestrator(
                storeProvider = { coldStore },
                registry = ToolRegistry(tools),
                gate = AgentGate { AppSettings(agentEnabled = agentEnabled) },
                integrations = FakePlatformIntegrations(),
                clock = FakeMonotonicClock(),
                confirmations = ConfirmationController(),
                planningTurn = NoPlanningTurn,
                nowMs = { NOW },
                receiptStoreProvider = { coldReceipts },
            )
        }
    }

    private fun harness(
        agentEnabled: Boolean = true,
        tools: List<ResumeTool>,
    ): Harness {
        val fs = FakeFileSystem()
        return Harness(fs, ReceiptStore(fs, ROOT) { NOW }, PlanStore(fs, ROOT), tools, agentEnabled)
    }

    private fun settledStep(
        id: String,
        toolName: String,
        args: JsonObject,
        key: String,
        outcome: StepOutcome,
        summary: String? = null,
    ) = PlanStep(
        id = id,
        toolName = toolName,
        args = args,
        phase = StepPhase.SETTLED,
        outcome = outcome,
        resultSummary = summary,
        idempotencyKey = key,
    )

    private fun settledReceipt(
        key: String,
        stepId: String,
        toolName: String,
        outcome: StepOutcome,
        summary: String? = null,
    ) = Receipt(
        idempotencyKey = key,
        planId = PLAN_ID,
        stepId = stepId,
        toolName = toolName,
        canonicalArgs = "{}",
        phase = ReceiptPhase.SETTLED,
        dispatchedAtMs = 0L,
        settledAtMs = 1L,
        outcome = outcome,
        resultSummary = summary,
    )

    private companion object {
        const val ROOT = "/models"
        const val NOW = 1_000L
        const val PLAN_ID = "p_1000_0"

        val COFFEE_ARGS = buildJsonObject { put("query", "coffee") }
        val AHMED_ARGS = buildJsonObject { put("to", "Ahmed") }

        val KEY0 = idempotencyKey(PLAN_ID, "s0", "maps.search", COFFEE_ARGS)
        val KEY1 = idempotencyKey(PLAN_ID, "s1", "message.send", AHMED_ARGS)
    }
}

/** A [PlanningTurn] that is never used on the resume path; it plans nothing. */
private object NoPlanningTurn : PlanningTurn {
    override suspend fun plan(objective: String, history: List<EngineMessage>, repair: String?): String? = null
}

/**
 * A counting [Tool] with a configurable side effect and one declared argument, so
 * the resume behaviour around it is assertable in commonTest with no device and no
 * mocking library. Only [callCount] matters here: the resume path either calls a
 * tool exactly once (an unsettled step) or zero times (a settled or interrupted one).
 */
private class ResumeTool(
    override val name: String,
    argName: String,
    override val sideEffect: SideEffect = SideEffect.INTERNAL,
    override val retrySafety: RetrySafety = RetrySafety.NOT_IDEMPOTENT,
    override val verifiable: Boolean = false,
    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.NEVER,
    override val timeoutMs: Long = 5_000L,
) : Tool {
    override val description: String = "a resume test tool"
    override val backgroundCapable: Boolean = false
    override val args: List<ToolArg> = listOf(ToolArg(argName, ArgType.STRING, false, ""))

    var callCount = 0
        private set

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        callCount++
        return ToolResult(true, JsonObject(emptyMap()), "$name done")
    }
}
