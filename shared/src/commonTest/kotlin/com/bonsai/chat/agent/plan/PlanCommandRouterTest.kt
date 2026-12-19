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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ticket 19: the plan-command path as the caller sees it — a parsed command either
 * settles the turn from persisted records or falls through, never anything else.
 *
 * The harness has **no model at all**: the [PlanningTurn] it wires returns null and
 * is never reached by these paths. So every non-blank answer these tests observe is
 * necessarily generated from the plan and its receipts, which is the property the
 * feature exists to guarantee. The rest of the file pins the boundaries around that:
 * a turn the assistant switch is off never reaches the orchestrator, a Memory Command
 * outranks a plan command, a command with no plan is answered instead of swallowed,
 * a read-only question dispatches nothing, and a loose match with nothing parked
 * falls through rather than guessing which step the user meant.
 */
class PlanCommandRouterTest {

    @Test
    fun anOffStateTurnIsNotRoutedAndTouchesNothing() = runTest {
        val h = Harness(agentEnabled = false)
        h.save(pendingPlan())

        assertEquals(
            PlanCommandResult.NotRouted,
            h.router.route("continue", enabled = false),
            "the plan-command path is gated, so an off-state turn reaches no orchestrator",
        )
        assertEquals(0, h.tool("maps.search").calls, "nothing is dispatched while off")
        assertEquals(0, h.tool("message.send").calls, "nothing is dispatched while off")
        assertEquals(
            StepPhase.PENDING,
            h.persisted(PLAN_ID)?.steps?.get(0)?.phase,
            "the persisted plan stays read-only while the switch is off",
        )
    }

    @Test
    fun aMemoryCommandOutranksAPlanCommand() = runTest {
        // "remember to continue" is a memory save: the router must defer to the
        // memory hook even though the message also contains the word "continue".
        val h = Harness(agentEnabled = true, memoryClaims = { it.contains("continue") })

        assertEquals(
            PlanCommandResult.NotRouted,
            h.router.route("please continue", enabled = true),
            "a turn the memory hook owns is never answered as a plan command",
        )
        assertEquals(0, h.tool("maps.search").calls, "deferring means no orchestrator call, not a partial one")
    }

    @Test
    fun aContinueResumesFromTheFirstUnsettledStepAndReportsThePlan() = runTest {
        val h = Harness(agentEnabled = true)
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

        val claimed = assertIs<PlanCommandResult.Claimed>(h.router.route("continue", enabled = true))

        assertEquals(0, h.tool("maps.search").calls, "a settled step is never dispatched again")
        assertEquals(1, h.tool("message.send").calls, "resume continues from the first unsettled step")
        assertEquals(
            PlanPhrases.planReport(h.persisted(PLAN_ID)!!, ResponseLanguage.ENGLISH),
            claimed.answer,
            "the answer is the record-generated report, in the language of the message",
        )
    }

    @Test
    fun anInterruptedStepAsksTheUserRatherThanGuessing() = runTest {
        val h = Harness(agentEnabled = true)
        // The crash window: a prior process dispatched s0 and died before settling it.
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

        val claimed = assertIs<PlanCommandResult.Claimed>(h.router.route("continue", enabled = true))

        assertEquals(
            PlanCommandPhrases.unknownDecisionPrompt(ResponseLanguage.ENGLISH),
            claimed.answer,
            "the turn settles with the three-way offer, not with a re-run",
        )
        assertEquals(0, h.tool("maps.search").calls, "an UNKNOWN effect is never re-dispatched on a guess")
        assertEquals(0, h.tool("message.send").calls, "and no later step runs while the plan waits")
    }

    @Test
    fun aStatusQuestionIsAnsweredFromRecordsWithoutDispatchingAnything() = runTest {
        val h = Harness(agentEnabled = true)
        h.save(pendingPlan())
        val expected = PlanCommandPhrases.statusAnswer(h.orchestrator.planForCommand(true)!!, ResponseLanguage.ENGLISH)

        val claimed = assertIs<PlanCommandResult.Claimed>(h.router.route("status", enabled = true))

        assertEquals(expected, claimed.answer, "the status answer is the plan as recorded")
        assertEquals(0, h.tool("maps.search").calls, "asking for status runs no step")
        assertEquals(0, h.tool("message.send").calls, "asking for status runs no step")
        assertEquals(
            StepPhase.PENDING,
            h.persisted(PLAN_ID)?.steps?.get(0)?.phase,
            "a status question leaves the record untouched",
        )
    }

    @Test
    fun anOutcomeQuestionAboutAPlanThatRanNothingSaysSo() = runTest {
        val h = Harness(agentEnabled = true)
        h.save(pendingPlan())

        val claimed = assertIs<PlanCommandResult.Claimed>(h.router.route("what happened", enabled = true))

        assertEquals(
            PlanCommandPhrases.outcomeAnswer(h.persisted(PLAN_ID)!!, null, ResponseLanguage.ENGLISH),
            claimed.answer,
            "the honest outcome answer is read from the records, including that there is nothing to report",
        )
        assertEquals(0, h.tool("maps.search").calls, "an outcome query never re-runs the plan")
    }

    @Test
    fun aCancelSettlesThePlanAndDispatchesNothing() = runTest {
        val h = Harness(agentEnabled = true)
        h.save(pendingPlan())

        val claimed = assertIs<PlanCommandResult.Claimed>(h.router.route("cancel", enabled = true))

        assertEquals(PlanStatus.CANCELLED, h.persisted(PLAN_ID)?.status, "the plan is cancelled on disk")
        assertEquals(0, h.tool("maps.search").calls, "cancelling runs no step")
        assertEquals(0, h.tool("message.send").calls, "cancelling runs no step")
        assertEquals(
            PlanPhrases.planReport(h.persisted(PLAN_ID)!!, ResponseLanguage.ENGLISH),
            claimed.answer,
            "the answer is the cancelled plan re-read from the record",
        )
    }

    @Test
    fun aCommandWithNoPlanIsAnsweredRatherThanLeftToTheModel() = runTest {
        val h = Harness(agentEnabled = true)

        for (message in listOf("continue", "status", "what happened", "cancel")) {
            val claimed = assertIs<PlanCommandResult.Claimed>(h.router.route(message, enabled = true), message)
            assertEquals(
                PlanCommandPhrases.noActivePlan(ResponseLanguage.ENGLISH),
                claimed.answer,
                "$message with nothing planned says there is no plan",
            )
        }
    }

    @Test
    fun aSkipRecordsTheStepAsNotAttemptedWithoutRunningIt() = runTest {
        val h = Harness(agentEnabled = true)
        h.save(pendingPlan())

        val claimed = assertIs<PlanCommandResult.Claimed>(h.router.route("skip step 1", enabled = true))

        val skipped = h.persisted(PLAN_ID)!!.steps.first()
        assertEquals(StepPhase.ABANDONED, skipped.phase, "the skipped step is settled as abandoned")
        assertEquals(StepOutcome.SKIPPED, skipped.outcome, "and recorded as not attempted, never as done")
        assertEquals(0, h.tool("maps.search").calls, "a skipped step is not dispatched")
        assertEquals(
            PlanCommandPhrases.statusAnswer(h.persisted(PLAN_ID)!!, ResponseLanguage.ENGLISH),
            claimed.answer,
            "the honest answer is the plan with that step now shown as skipped",
        )
    }

    @Test
    fun aLooseAnswerWithNothingParkedFallsThroughToTheModel() = runTest {
        val h = Harness(agentEnabled = true)
        h.save(pendingPlan())

        // "ahmed mansour" matches only the catch-all form. With no clarification
        // parked there is nothing for it to answer, so the router must not invent a
        // step to skip — it hands the turn on instead.
        assertNull(h.orchestrator.pendingClarification.value, "the harness parks no clarification")
        assertEquals(
            PlanCommandResult.NotRouted,
            h.router.route("ahmed mansour", enabled = true),
            "an unresolved command falls through rather than guessing an intent",
        )
        assertEquals(0, h.tool("maps.search").calls, "falling through dispatches nothing")
    }

    @Test
    fun anArabicCommandIsAnsweredInArabicFromTheSameRecords() = runTest {
        val h = Harness(agentEnabled = true)
        h.save(pendingPlan())
        val expected = PlanCommandPhrases.statusAnswer(h.orchestrator.planForCommand(true)!!, ResponseLanguage.ARABIC)

        val claimed = assertIs<PlanCommandResult.Claimed>(h.router.route("الحالة", enabled = true))

        assertEquals(expected, claimed.answer, "the answer language follows the message")
        assertTrue(
            claimed.answer.any { it in '\u0600'..'\u06FF' },
            "an Arabic command is never answered with the English wording: ${claimed.answer}",
        )
    }

    // ── harness ─────────────────────────────────────────────────────────────

    private class Harness(
        agentEnabled: Boolean,
        memoryClaims: (String) -> Boolean = { false },
    ) {
        private val fs = FakeFileSystem()
        private val store = PlanStore(fs, ROOT)
        private val receipts = ReceiptStore(fs, ROOT) { NOW }
        private val tools = listOf(
            CommandTool("maps.search", "query"),
            CommandTool("message.send", "to"),
        )

        val orchestrator = PlanOrchestrator(
            storeProvider = { store },
            registry = ToolRegistry(tools),
            gate = AgentGate { AppSettings(agentEnabled = agentEnabled) },
            integrations = FakePlatformIntegrations(),
            clock = FakeMonotonicClock(),
            confirmations = ConfirmationController(),
            // No model on this path at all: an answer can only come from records.
            planningTurn = object : PlanningTurn {
                override suspend fun plan(
                    objective: String,
                    history: List<EngineMessage>,
                    repair: String?,
                ): String? = throw AssertionError("the plan-command path never asks the model")
            },
            nowMs = { NOW },
            receiptStoreProvider = { receipts },
        )

        val router = PlanCommandRouter(orchestrator = orchestrator, memoryClaims = memoryClaims)

        fun tool(name: String): CommandTool = tools.first { it.name == name }

        fun save(plan: Plan) {
            store.save(plan)
        }

        fun seed(receipt: Receipt) {
            receipts.save(receipt)
        }

        /** Re-read from disk, so an assertion cannot pass on a stale in-memory copy. */
        fun persisted(id: String): Plan? = PlanStore(fs, ROOT).find(id)
    }

    private companion object {
        const val ROOT = "/models"
        const val NOW = 1_000L
        const val PLAN_ID = "p_1000_0"

        val COFFEE_ARGS = buildJsonObject { put("query", "coffee") }
        val AHMED_ARGS = buildJsonObject { put("to", "Ahmed") }

        val KEY0 = idempotencyKey(PLAN_ID, "s0", "maps.search", COFFEE_ARGS)
        val KEY1 = idempotencyKey(PLAN_ID, "s1", "message.send", AHMED_ARGS)

        /** A two-step plan with nothing run yet: every step still pending. */
        fun pendingPlan() = Plan(
            id = PLAN_ID,
            objective = "find coffee then message Ahmed",
            steps = listOf(
                PlanStep(id = "s0", toolName = "maps.search", args = COFFEE_ARGS, idempotencyKey = KEY0),
                PlanStep(id = "s1", toolName = "message.send", args = AHMED_ARGS, idempotencyKey = KEY1),
            ),
            createdAtMs = NOW,
            updatedAtMs = NOW,
        )

        fun settledStep(
            id: String,
            toolName: String,
            args: JsonObject,
            key: String,
            outcome: StepOutcome,
        ) = PlanStep(
            id = id,
            toolName = toolName,
            args = args,
            phase = StepPhase.SETTLED,
            outcome = outcome,
            idempotencyKey = key,
        )

        fun settledReceipt(key: String, stepId: String, toolName: String, outcome: StepOutcome) = Receipt(
            idempotencyKey = key,
            planId = PLAN_ID,
            stepId = stepId,
            toolName = toolName,
            canonicalArgs = "{}",
            phase = ReceiptPhase.SETTLED,
            dispatchedAtMs = 0L,
            settledAtMs = 1L,
            outcome = outcome,
        )
    }
}

/**
 * A counting [Tool] with no side effect worth confirming, so a plan runs end to end
 * inside the test with no device and no mocking library. Only [calls] matters here:
 * a command that reads, cancels or skips must leave it at zero.
 */
private class CommandTool(
    override val name: String,
    argName: String,
) : Tool {
    override val description: String = "a plan command test tool"
    override val sideEffect: SideEffect = SideEffect.INTERNAL
    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.NEVER
    override val retrySafety: RetrySafety = RetrySafety.NOT_IDEMPOTENT
    override val verifiable: Boolean = false
    override val backgroundCapable: Boolean = false
    override val timeoutMs: Long = 5_000L
    override val args: List<ToolArg> = listOf(ToolArg(argName, ArgType.STRING, false, ""))

    var calls = 0
        private set

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        calls++
        return ToolResult(ok = true, payload = JsonObject(emptyMap()), summary = "$name done")
    }
}
