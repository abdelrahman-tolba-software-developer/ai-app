package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.tools.FailureKind
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Plan Status is a **pure function** of the steps plus the two flags (ADR 0006).
 *
 * These tests call [planStatus] — and [Plan.status], which is nothing but a call
 * to it — directly, with no orchestrator, no clock and no disk, because the whole
 * point of the three-axis model is that the lifecycle value can be recomputed from
 * the records alone. The case the ADR singles out as the one a later reader is
 * most likely to "simplify" away is pinned here explicitly: every step launched
 * and none verified is [PlanStatus.COMPLETED], because status describes the
 * workflow while the outcomes describe the truth.
 */
class PlanStatusTest {

    // ---- precedence --------------------------------------------------------

    @Test
    fun anEmptyStepListIsPendingNeverCompleted() {
        assertEquals(
            PlanStatus.PENDING,
            planStatus(emptyList(), cancelled = false, waitingReason = null),
            "an empty plan has done nothing, so it is not complete",
        )
    }

    @Test
    fun theCancelFlagWinsOverEveryOtherReading() {
        // A cancelled plan that also has a step in flight and a waiting reason is
        // still CANCELLED: the user stopped it, and that outranks the work state.
        val steps = listOf(
            step(StepPhase.DISPATCHED),
            step(StepPhase.PENDING),
        )
        assertEquals(
            PlanStatus.CANCELLED,
            planStatus(steps, cancelled = true, waitingReason = WaitingReason.AWAITING_CONFIRMATION),
        )
    }

    @Test
    fun aWaitingReasonParksThePlanOnTheUser() {
        val steps = listOf(step(StepPhase.PENDING))
        assertEquals(
            PlanStatus.WAITING_FOR_USER,
            planStatus(steps, cancelled = false, waitingReason = WaitingReason.AWAITING_CONFIRMATION),
        )
    }

    @Test
    fun anyDispatchedStepMeansThePlanIsRunning() {
        val steps = listOf(
            settled(StepOutcome.COMPLETED),
            step(StepPhase.DISPATCHED),
            step(StepPhase.PENDING),
        )
        assertEquals(PlanStatus.RUNNING, planStatus(steps, cancelled = false, waitingReason = null))
    }

    // ---- the failure rule --------------------------------------------------

    @Test
    fun aNonOptionalStepThatSettledFailedFailsThePlan() {
        val steps = listOf(
            settled(StepOutcome.FAILED, failure = FailureKind.PLATFORM_ERROR, optional = false),
            step(StepPhase.PENDING),
        )
        assertEquals(PlanStatus.FAILED, planStatus(steps, cancelled = false, waitingReason = null))
    }

    @Test
    fun aNonOptionalStepThatSettledUnknownFailsThePlan() {
        val steps = listOf(settled(StepOutcome.UNKNOWN, optional = false))
        assertEquals(PlanStatus.FAILED, planStatus(steps, cancelled = false, waitingReason = null))
    }

    @Test
    fun anOptionalStepThatFailedDoesNotFailThePlan() {
        val steps = listOf(
            settled(StepOutcome.FAILED, failure = FailureKind.TIMEOUT, optional = true),
            settled(StepOutcome.COMPLETED, optional = false),
        )
        assertEquals(
            PlanStatus.COMPLETED,
            planStatus(steps, cancelled = false, waitingReason = null),
            "an optional step the plan may continue past never fails it",
        )
    }

    // ---- the completion rule ----------------------------------------------

    @Test
    fun allLaunchedAndNoneVerifiedIsCompleted() {
        // The ADR 0006 case: status describes the workflow (every step ran and
        // settled), while the outcomes — carried on the steps and reported by the
        // phrase layer — say honestly that nothing could be read back.
        val steps = listOf(
            settled(StepOutcome.LAUNCHED),
            settled(StepOutcome.UNVERIFIABLE),
        )
        assertEquals(PlanStatus.COMPLETED, planStatus(steps, cancelled = false, waitingReason = null))
    }

    @Test
    fun abandonedStepsCountAsTerminalSoAMixedSettledAbandonedPlanCompletes() {
        val steps = listOf(
            settled(StepOutcome.COMPLETED),
            abandoned(),
        )
        assertEquals(PlanStatus.COMPLETED, planStatus(steps, cancelled = false, waitingReason = null))
    }

    @Test
    fun aPlanWithAPendingStepIsNotYetComplete() {
        val steps = listOf(
            settled(StepOutcome.COMPLETED),
            step(StepPhase.PENDING),
        )
        assertEquals(
            PlanStatus.PENDING,
            planStatus(steps, cancelled = false, waitingReason = null),
            "not every step is terminal, so the plan is neither complete nor failed",
        )
    }

    // ---- the derived getter is the same function --------------------------

    @Test
    fun thePlanStatusGetterIsThepureFunctionOverItsOwnRecords() {
        val plan = Plan(
            id = "p_1",
            objective = "two things",
            steps = listOf(settled(StepOutcome.LAUNCHED), settled(StepOutcome.UNVERIFIABLE)),
        )
        assertEquals(
            planStatus(plan.steps, plan.cancelled, plan.waitingReason),
            plan.status,
            "Plan.status is derived, never stored, so it can never drift from its steps",
        )
        assertEquals(PlanStatus.COMPLETED, plan.status)
    }

    @Test
    fun aPlanReadBackWithTheCancelFlagReportsCancelled() {
        val plan = Plan(
            id = "p_2",
            objective = "stopped",
            steps = listOf(settled(StepOutcome.COMPLETED), abandoned()),
            cancelled = true,
        )
        assertEquals(PlanStatus.CANCELLED, plan.status)
    }

    // ---- helpers ----------------------------------------------------------

    private fun step(phase: StepPhase) = PlanStep(id = "s", toolName = "fake.tool", phase = phase)

    private fun settled(
        outcome: StepOutcome,
        failure: FailureKind? = null,
        optional: Boolean = false,
    ) = PlanStep(
        id = "s",
        toolName = "fake.tool",
        optional = optional,
        phase = StepPhase.SETTLED,
        outcome = outcome,
        failure = failure,
    )

    private fun abandoned() = PlanStep(
        id = "s",
        toolName = "fake.tool",
        phase = StepPhase.ABANDONED,
        outcome = StepOutcome.SKIPPED,
    )
}
