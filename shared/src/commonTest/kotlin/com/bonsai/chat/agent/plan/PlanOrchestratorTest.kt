package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.grants.ConfirmationController
import com.bonsai.chat.agent.grants.ConfirmationDecision
import com.bonsai.chat.agent.protocol.ToolCallFrame
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import com.bonsai.chat.agent.tools.ArgType
import com.bonsai.chat.agent.tools.ConfirmationPolicy
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.RetrySafety
import com.bonsai.chat.agent.tools.SideEffect
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolArg
import com.bonsai.chat.agent.tools.ToolContext
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.agent.tools.ToolResult
import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * The plan engine end to end (ticket 16), asserted as behaviour.
 *
 * The properties this file exists to protect are the ones the ticket names:
 *  - a two-step plan dispatches **strictly sequentially** — step one settles
 *    before step two is even marked dispatched;
 *  - the report is **generated from the persisted records** and the planning turn
 *    is the **only** model call — there is no summarising Agent Turn;
 *  - with the assistant **off**, nothing is created, dispatched or reported, and
 *    no plan file is written;
 *  - the ADR 0001 **model gate** keeps the 2B out of planning entirely;
 *  - the mandatory **confirmation card** shows the resolved values, never a
 *    placeholder, and denying it dispatches nothing;
 *  - a non-optional failure **stops** the plan and abandons the rest as SKIPPED,
 *    leaving the settled record untouched;
 *  - **no chip state implies a verification that did not occur**: a tool that
 *    cannot be read back settles UNVERIFIABLE and the plan still reads COMPLETED
 *    while every line says it was only opened.
 */
class PlanOrchestratorTest {

    // ---- the required proofs ------------------------------------------------

    @Test
    fun aTwoStepPlanDispatchesInOrderAndReportsFromRecordsWithNoSummarisingTurn() = runTest {
        val order = mutableListOf<String>()
        val h = harness(
            planRaw = twoStepFrame(),
            tools = listOf(
                RecordingTool("maps.search", order),
                RecordingTool("message.send", order),
            ),
        )

        val result = h.approveAndRun("find coffee and then message Ahmed")

        val finished = assertIs<PlanRunResult.Finished>(result)
        assertEquals(listOf("maps.search", "message.send"), order, "steps dispatch strictly in order")
        assertEquals(1, h.toolCallCount("maps.search"))
        assertEquals(1, h.toolCallCount("message.send"))

        // Strictly sequential: the first step is terminal before the second runs.
        assertEquals(StepPhase.SETTLED, finished.plan.steps[0].phase)
        assertEquals(StepPhase.SETTLED, finished.plan.steps[1].phase)

        // The planning turn is the ONLY model call: no summarising Agent Turn.
        assertEquals(1, h.planningTurn.calls, "a finished plan spends exactly one model turn")

        // The report is the pure phrase function over the persisted records.
        assertEquals(
            PlanPhrases.planReport(finished.plan, ResponseLanguage.ENGLISH),
            finished.report,
            "the report is generated from records, never written by a model",
        )
        assertTrue(finished.report.startsWith("2 steps"), "the report leads with the count line: ${finished.report}")
    }

    @Test
    fun planStatusIsAPureFunctionOfTheStepsTheOrchestratorRecords() = runTest {
        val order = mutableListOf<String>()
        val h = harness(
            planRaw = twoStepFrame(),
            tools = listOf(
                RecordingTool("maps.search", order),
                RecordingTool("message.send", order),
            ),
        )

        val finished = assertIs<PlanRunResult.Finished>(h.approveAndRun("two things"))

        // Recomputed from the records alone, with no orchestrator, clock or disk.
        assertEquals(
            planStatus(finished.plan.steps, finished.plan.cancelled, finished.plan.waitingReason),
            finished.plan.status,
        )
        assertEquals(PlanStatus.COMPLETED, finished.plan.status)
    }

    @Test
    fun anOffStateTurnCreatesDispatchesAndReportsNothing() = runTest {
        val order = mutableListOf<String>()
        val h = harness(
            agentEnabled = false,
            planRaw = twoStepFrame(),
            tools = listOf(
                RecordingTool("maps.search", order),
                RecordingTool("message.send", order),
            ),
        )

        val result = h.orchestrator.run("find coffee and then message Ahmed", h.history())

        assertEquals(PlanRunResult.GateOff, result, "the gate was off, so nothing ran")
        assertEquals(0, h.planningTurn.calls, "no planning turn is spent while off")
        assertTrue(order.isEmpty(), "no tool is dispatched while off")
        assertNull(h.orchestrator.activePlan.value, "no plan is published while off")
        assertTrue(h.store.all().isEmpty(), "no plan is created while off")
        assertTrue(h.planFiles().isEmpty(), "no plan file is written while off — persisted plans stay read-only")
    }

    @Test
    fun aModelThatMayNotEnterTheAgentPathPlansNothing() = runTest {
        val order = mutableListOf<String>()
        val h = harness(
            modelAllows = { false },
            planRaw = twoStepFrame(),
            tools = listOf(RecordingTool("maps.search", order), RecordingTool("message.send", order)),
        )

        val result = h.orchestrator.run("find coffee and then message Ahmed", h.history())

        assertEquals(PlanRunResult.ModelNotAllowed, result, "ADR 0001: the 2B stays out of planning entirely")
        assertEquals(0, h.planningTurn.calls, "a gated-out model spends no planning turn")
        assertTrue(order.isEmpty(), "and dispatches nothing")
    }

    @Test
    fun noChipStateImpliesAVerificationThatDidNotOccur() = runTest {
        val order = mutableListOf<String>()
        // Both tools hand off to another app and cannot be read back.
        val h = harness(
            planRaw = twoStepFrame(),
            tools = listOf(
                RecordingTool("maps.search", order, verifiable = false),
                RecordingTool("message.send", order, verifiable = false),
            ),
        )

        val finished = assertIs<PlanRunResult.Finished>(h.approveAndRun("two hand-offs"))

        finished.plan.steps.forEach { step ->
            assertEquals(
                StepOutcome.UNVERIFIABLE,
                step.outcome,
                "a hand-off that cannot be read back never settles VERIFIED or COMPLETED",
            )
        }
        // All launched, none verified: the workflow is COMPLETED, but the report
        // says honestly that nothing could be confirmed.
        assertEquals(PlanStatus.COMPLETED, finished.plan.status)
        assertTrue(
            finished.report.contains("opened but unverifiable"),
            "the count line names the unverifiable bucket: ${finished.report}",
        )
        COMPLETION_CLAIMS.forEach { claim ->
            assertTrue(
                !finished.report.contains(claim, ignoreCase = true),
                "the report must not claim a confirmation that was never read back ('$claim'): ${finished.report}",
            )
        }
    }

    // ---- the confirmation card --------------------------------------------

    @Test
    fun theConfirmationCardShowsResolvedValuesNeverPlaceholders() = runTest {
        val order = mutableListOf<String>()
        val h = harness(
            planRaw = twoStepFrame(),
            tools = listOf(
                RecordingTool("maps.search", order, args = listOf(ToolArg("query", ArgType.STRING, true, ""))),
                RecordingTool("message.send", order, args = listOf(ToolArg("to", ArgType.STRING, true, ""))),
            ),
        )

        val running = async { h.orchestrator.run("find coffee and then message Ahmed", h.history()) }
        val card = h.confirmations.pending.first { it != null }!!

        assertEquals("find coffee and then message Ahmed", card.toolName, "the card is titled with the objective")
        assertEquals(2, card.fields.size, "one resolved field per step, in order")
        assertTrue(card.fields[0].value.contains("coffee"), "step one shows its concrete argument: ${card.fields[0].value}")
        assertTrue(card.fields[1].value.contains("Ahmed"), "step two shows its concrete argument: ${card.fields[1].value}")
        card.fields.forEach { field ->
            assertTrue(!field.value.contains("<"), "no placeholder survives into the card: ${field.value}")
            assertTrue(!field.value.contains("..."), "no placeholder survives into the card: ${field.value}")
        }

        h.confirmations.decide(ConfirmationDecision.APPROVE_ONCE)
        assertIs<PlanRunResult.Finished>(running.await())
    }

    @Test
    fun denyingTheConfirmationCancelsThePlanAndDispatchesNothing() = runTest {
        val order = mutableListOf<String>()
        val h = harness(
            planRaw = twoStepFrame(),
            tools = listOf(RecordingTool("maps.search", order), RecordingTool("message.send", order)),
        )

        val running = async { h.orchestrator.run("find coffee and then message Ahmed", h.history()) }
        h.confirmations.pending.first { it != null }
        h.confirmations.decide(ConfirmationDecision.DENY)

        val finished = assertIs<PlanRunResult.Finished>(running.await())
        assertTrue(order.isEmpty(), "a denied plan dispatches nothing")
        assertEquals(PlanStatus.CANCELLED, finished.plan.status)
        finished.plan.steps.forEach { step ->
            assertEquals(StepPhase.ABANDONED, step.phase, "every pending step is abandoned")
            assertEquals(StepOutcome.SKIPPED, step.outcome, "and reported as never attempted")
        }
    }

    // ---- failure and cancellation semantics -------------------------------

    @Test
    fun aNonOptionalFailureStopsThePlanAndAbandonsTheRestWithoutUndoingTheSettledRecord() = runTest {
        val order = mutableListOf<String>()
        val h = harness(
            planRaw = twoStepFrame(),
            tools = listOf(
                RecordingTool("maps.search", order, ok = false, failure = FailureKind.PLATFORM_ERROR),
                RecordingTool("message.send", order),
            ),
        )

        val finished = assertIs<PlanRunResult.Finished>(h.approveAndRun("two things, first fails"))

        assertEquals(listOf("maps.search"), order, "the second step is never dispatched after a required failure")
        assertEquals(PlanStatus.FAILED, finished.plan.status)
        assertEquals(StepOutcome.FAILED, finished.plan.steps[0].outcome, "the settled failure record is kept")
        assertEquals(FailureKind.PLATFORM_ERROR, finished.plan.steps[0].failure)
        assertEquals(StepPhase.ABANDONED, finished.plan.steps[1].phase, "the later step is abandoned")
        assertEquals(StepOutcome.SKIPPED, finished.plan.steps[1].outcome)
    }

    @Test
    fun cancelActiveFlipsTheFlagButNeverUndoesSettledWork() = runTest {
        val order = mutableListOf<String>()
        val h = harness(
            planRaw = twoStepFrame(),
            tools = listOf(RecordingTool("maps.search", order), RecordingTool("message.send", order)),
        )
        val finished = assertIs<PlanRunResult.Finished>(h.approveAndRun("two things"))
        assertEquals(PlanStatus.COMPLETED, finished.plan.status)

        val cancelled = h.orchestrator.cancelActive()

        assertTrue(cancelled != null, "the active plan is cancelled")
        assertEquals(PlanStatus.CANCELLED, cancelled!!.status)
        cancelled.steps.forEachIndexed { index, step ->
            assertEquals(
                finished.plan.steps[index].outcome,
                step.outcome,
                "cancellation never undoes a settled step's recorded outcome",
            )
        }
    }

    @Test
    fun cancelActiveWithNoActivePlanReturnsNull() = runTest {
        val h = harness(planRaw = twoStepFrame(), tools = listOf(RecordingTool("maps.search", mutableListOf())))
        assertNull(h.orchestrator.cancelActive())
    }

    // ---- persistence ------------------------------------------------------

    @Test
    fun aRunPersistsThePlanOnTheOnDiskLayout() = runTest {
        val order = mutableListOf<String>()
        val h = harness(
            planRaw = twoStepFrame(),
            tools = listOf(RecordingTool("maps.search", order), RecordingTool("message.send", order)),
        )

        val finished = assertIs<PlanRunResult.Finished>(h.approveAndRun("two things"))

        val files = h.planFiles()
        assertEquals(listOf("${finished.plan.id}.json"), files, "one file per plan, no .tmp left behind")
        assertEquals(finished.plan, h.store.find(finished.plan.id), "the index serves the persisted plan")
    }

    // ---- the planning turn seam -------------------------------------------

    @Test
    fun proseFromThePlanningTurnIsNoPlanAndNothingIsPersisted() = runTest {
        val h = harness(
            planRaw = "I can just answer that directly.",
            tools = listOf(RecordingTool("maps.search", mutableListOf())),
        )
        val result = h.orchestrator.run("a plain question", h.history())
        assertEquals(PlanRunResult.NoPlan, result)
        assertTrue(h.store.all().isEmpty(), "prose persists no plan")
    }

    @Test
    fun aPlanThatFailsValidationGetsOneRepairTurnAndThenRuns() = runTest {
        val order = mutableListOf<String>()
        val h = harness(
            planRaw = frame("""{"steps":[{"name":"nope.notatool","args":{}}]}"""),
            onRepair = twoStepFrame(),
            tools = listOf(RecordingTool("maps.search", order), RecordingTool("message.send", order)),
        )

        val finished = assertIs<PlanRunResult.Finished>(h.approveAndRun("two things"))

        assertEquals(2, h.planningTurn.calls, "exactly one repair turn (ADR 0001), no more")
        assertEquals(listOf("maps.search", "message.send"), order)
        assertEquals(PlanStatus.COMPLETED, finished.plan.status)
    }

    @Test
    fun aPlanOverTheStepCapIsRejectedWithoutARepairTurn() = runTest {
        val overCap = (1..(Plan.MAX_STEPS + 1)).joinToString(",") { """{"name":"maps.search","args":{}}""" }
        val h = harness(
            planRaw = frame("""{"steps":[$overCap]}"""),
            tools = listOf(RecordingTool("maps.search", mutableListOf())),
        )

        val result = h.orchestrator.run("too many steps", h.history())

        val cap = assertIs<PlanRunResult.CapExceeded>(result)
        assertTrue(cap.sentence.isNotBlank(), "the cap is explained in a user-facing sentence")
        assertEquals(1, h.planningTurn.calls, "a cap breach is not repairable, so no repair turn is spent")
        assertTrue(h.store.all().isEmpty(), "and nothing is persisted")
    }

    // ---- harness ----------------------------------------------------------

    private class Harness(
        val fs: FakeFileSystem,
        val store: PlanStore,
        val orchestrator: PlanOrchestrator,
        val confirmations: ConfirmationController,
        val planningTurn: FakePlanningTurn,
        private val tools: List<RecordingTool>,
    ) {
        fun history(text: String = "find coffee and then message Ahmed"): List<EngineMessage> =
            listOf(EngineMessage(ChatRole.USER, text))

        fun toolCallCount(name: String): Int = tools.first { it.name == name }.callCount

        fun planFiles(): List<String> {
            val dir = "$ROOT/agent/plans".toPath()
            if (!fs.exists(dir)) return emptyList()
            return fs.list(dir).map { it.name }.sorted()
        }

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
        modelAllows: () -> Boolean = { true },
        planRaw: String?,
        onRepair: String? = planRaw,
        tools: List<RecordingTool>,
    ): Harness {
        val fs = FakeFileSystem()
        val store = PlanStore(fs, ROOT)
        val gate = AgentGate { AppSettings(agentEnabled = agentEnabled) }
        val confirmations = ConfirmationController()
        val planningTurn = FakePlanningTurn(planRaw, onRepair)
        val orchestrator = PlanOrchestrator(
            storeProvider = { store },
            registry = ToolRegistry(tools),
            gate = gate,
            integrations = FakePlatformIntegrations(),
            clock = FakeMonotonicClock(),
            confirmations = confirmations,
            planningTurn = planningTurn,
            modelAllowsAgentPath = modelAllows,
            nowMs = { 1_000L },
        )
        return Harness(fs, store, orchestrator, confirmations, planningTurn, tools)
    }

    /** A two-step whole-plan frame with concrete, resolvable arguments. */
    private fun twoStepFrame(): String = frame(
        """{"steps":[
           {"name":"maps.search","args":{"query":"coffee"}},
           {"name":"message.send","args":{"to":"Ahmed"}}
        ]}""",
    )

    private companion object {
        const val ROOT = "/models"

        /** Words that would turn an unverifiable hand-off into a false confirmation. */
        val COMPLETION_CLAIMS = listOf("confirmed", "verified", "read back")
    }
}

/** Wraps a whole-plan payload in the frame the planning turn emits. */
private fun frame(payload: String): String =
    "${ToolCallFrame.OPENER}\n$payload\n${ToolCallFrame.CLOSER}"

/**
 * A [Tool] that logs the order it was dispatched in and returns a scripted
 * result, so "step one settled before step two ran" is assertable in commonTest
 * with no device and no mocking library.
 */
private class RecordingTool(
    override val name: String,
    private val order: MutableList<String>,
    override val sideEffect: SideEffect = SideEffect.EXTERNAL,
    override val verifiable: Boolean = false,
    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.NEVER,
    override val args: List<ToolArg> = emptyList(),
    private val ok: Boolean = true,
    private val failure: FailureKind? = null,
) : Tool {
    override val description: String = "a recording tool used by plan tests"
    override val retrySafety: RetrySafety = RetrySafety.NOT_IDEMPOTENT
    override val backgroundCapable: Boolean = false
    override val timeoutMs: Long = 5_000L

    var callCount = 0
        private set

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        callCount++
        order += name
        return ToolResult(
            ok = ok,
            payload = JsonObject(emptyMap()),
            summary = if (ok) "$name done" else "$name failed",
            failure = failure,
        )
    }
}

/** A [PlanningTurn] that replays a scripted raw output and counts model calls. */
private class FakePlanningTurn(
    private val first: String?,
    private val onRepair: String? = first,
) : PlanningTurn {
    var calls = 0
        private set

    override suspend fun plan(objective: String, history: List<EngineMessage>, repair: String?): String? {
        calls++
        return if (repair == null) first else onRepair
    }
}
