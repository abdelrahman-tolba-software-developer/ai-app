package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.tools.FailureKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * The plan-level lifecycle value, preserved verbatim from the requirements and
 * from ADR 0006. It answers *where the workflow is*, never *what is known about
 * a side effect* — that is the [StepOutcome] axis on each step. The split is the
 * whole point of the three-axis model: a plan whose steps all launched and none
 * could be verified is [COMPLETED], and the report says so.
 */
@Serializable
enum class PlanStatus { PENDING, RUNNING, WAITING_FOR_USER, COMPLETED, FAILED, CANCELLED }

/**
 * Where a step is in its execution lifecycle (ADR 0006). The only legal
 * transitions are:
 *
 * ```
 * PENDING ──grant present──▶ DISPATCHED ──result recorded──▶ SETTLED
 *    │                          └──process died──▶ (on resume) SETTLED, outcome UNKNOWN
 *    └──no grant──▶ AWAITING_GRANT ──approved──▶ DISPATCHED
 *                         └──denied / cancelled / skipped──▶ ABANDONED (outcome SKIPPED)
 * ```
 *
 * [ABANDONED] is terminal and always carries outcome [StepOutcome.SKIPPED];
 * [SETTLED] is terminal and always carries a non-null outcome. A step is never
 * left [DISPATCHED] across a process restart — resume converts it to [SETTLED]
 * with outcome [StepOutcome.UNKNOWN] (ticket 17's crash-window work; the phase is
 * modelled here so that ticket is additive).
 */
@Serializable
enum class StepPhase { PENDING, AWAITING_GRANT, DISPATCHED, SETTLED, ABANDONED }

/**
 * Why a plan is parked at [PlanStatus.WAITING_FOR_USER] rather than finished.
 * Modelled in full here — including the values later tickets act on — so the
 * pure status function and the persisted shape never need a migration:
 *
 *  - [AWAITING_CONFIRMATION] — the mandatory plan card (ADR 0001) is open;
 *  - [AWAITING_CLARIFICATION] — an argument is still missing after the repair;
 *  - [AWAITING_UNKNOWN_DECISION] — a step is in the crash window (ticket 17);
 *  - [AWAITING_FOREGROUND] — a background trigger needs an app switch (ticket 20);
 *  - [AWAITING_NOTIFICATION_ACTION] — a shade action is pending (ticket 30).
 */
@Serializable
enum class WaitingReason {
    AWAITING_CONFIRMATION,
    AWAITING_CLARIFICATION,
    AWAITING_UNKNOWN_DECISION,
    AWAITING_FOREGROUND,
    AWAITING_NOTIFICATION_ACTION,
}

/**
 * One ordered step of a [Plan]: the tool it will call, the resolved arguments it
 * will call it with, whether the plan may continue without it, and — once it has
 * run — its [phase] and its honest [outcome].
 *
 * The three axes live on this one record so the report can be regenerated from
 * the persisted file alone: [phase] says where it got to, [outcome] says what is
 * known about the effect, and [failure] carries the [FailureKind] the sentence is
 * built from. Nothing here is model-written prose.
 *
 * [idempotencyKey] is the seam ticket 17 (write-ahead receipts) fills in; this
 * ticket never writes it, so a step persisted today simply has none.
 */
@Serializable
data class PlanStep(
    val id: String,
    val toolName: String,
    val args: JsonObject = JsonObject(emptyMap()),
    /** A step the plan may continue past when it fails (ADR 0006 status rule). */
    val optional: Boolean = false,
    val phase: StepPhase = StepPhase.PENDING,
    val outcome: StepOutcome? = null,
    val failure: FailureKind? = null,
    /**
     * The one-line [com.bonsai.chat.agent.tools.ToolResult.summary] the settled
     * step produced, kept so the plan state block can render
     * `index. toolName — phase/outcome — summary` from the persisted record
     * alone (spec § Step result placeholders and the plan state block). Null
     * until the step settles; never model prose.
     */
    val resultSummary: String? = null,
    /**
     * The stable SHA-256 the step's action receipt is keyed on (ticket 17),
     * derived from the plan id, this step id, the tool name and the canonical
     * arguments. Written when the step is dispatched; null for a step persisted
     * before dispatch and for a read-only step, which writes no receipt.
     */
    val idempotencyKey: String? = null,
    /**
     * True when the step was settled from an existing action receipt rather than
     * by calling the tool again (ticket 17 deduplication). The tool was not
     * invoked for a replayed step: its recorded outcome was reused, so the effect
     * happened exactly once even though the step settled twice.
     */
    val replayed: Boolean = false,
) {
    /** True once the step can never change again: it settled or was abandoned. */
    val isTerminal: Boolean
        get() = phase == StepPhase.SETTLED || phase == StepPhase.ABANDONED
}

/**
 * One ordered, user-visible workflow: the objective the user asked for, the
 * validated [steps] that will carry it out, and the two flags — [cancelled] and
 * [waitingReason] — the pure status function reads alongside the steps.
 *
 * [status] is derived, never stored: it is [planStatus] over the steps and the
 * two flags, so a plan read back from disk reports the same status its steps
 * imply, and the value can never drift from the records it summarises.
 *
 * [rePlanCount] and [agentTurnCount] are the seams the cap enforcement of
 * tickets 18 and 28 reads; this ticket increments [agentTurnCount] for the one
 * planning turn it spends and leaves [rePlanCount] at zero, because bounded
 * re-planning is deliberately not built here.
 */
@Serializable
data class Plan(
    val id: String,
    val objective: String,
    val steps: List<PlanStep> = emptyList(),
    val cancelled: Boolean = false,
    val waitingReason: WaitingReason? = null,
    val createdAtMs: Long = 0,
    val updatedAtMs: Long = 0,
    val agentTurnCount: Int = 0,
    val rePlanCount: Int = 0,
) {
    /** The lifecycle value, derived from the steps and the two flags. */
    val status: PlanStatus
        get() = planStatus(steps, cancelled, waitingReason)

    /** The compact form the index and the briefing list show. */
    fun summary(): PlanSummary = PlanSummary(
        id = id,
        objective = objective,
        status = status,
        stepCount = steps.size,
        createdAtMs = createdAtMs,
    )

    companion object {
        /** At most 12 steps per plan (ticket 16 hard cap; ADR 0001). */
        const val MAX_STEPS: Int = 12

        /** At most 6 Agent Turns per plan (ADR 0001). */
        const val MAX_AGENT_TURNS: Int = 6

        /** At most 2 re-plans per plan — the seam ticket 18/28 enforces. */
        const val MAX_RE_PLANS: Int = 2

        /** At most 1 repair turn per Agent Turn (ADR 0001). */
        const val MAX_REPAIR_TURNS: Int = 1
    }
}

/**
 * The compact, list-facing view of a [Plan]: enough to show "what was asked and
 * where it got to" in the index and the briefing without carrying every step.
 */
@Serializable
data class PlanSummary(
    val id: String,
    val objective: String,
    val status: PlanStatus,
    val stepCount: Int,
    val createdAtMs: Long,
)

/**
 * Plan Status as a **pure function** of the steps plus the two flags, exactly as
 * ADR 0006 and the spec fix it, in this precedence:
 *
 *  1. [PlanStatus.CANCELLED] when the cancel flag is set — cancellation wins over
 *     every other reading, because the user stopped the plan;
 *  2. [PlanStatus.WAITING_FOR_USER] when a waiting reason is present — the plan
 *     is parked on a human, not on work;
 *  3. [PlanStatus.RUNNING] when any step is [StepPhase.DISPATCHED] — work is in
 *     flight right now;
 *  4. [PlanStatus.FAILED] when a **non-optional** step settled
 *     [StepOutcome.FAILED] or [StepOutcome.UNKNOWN] — an optional step failing
 *     never fails the plan;
 *  5. [PlanStatus.COMPLETED] when every step is [StepPhase.SETTLED] or
 *     [StepPhase.ABANDONED] and no non-optional step failed;
 *  6. [PlanStatus.PENDING] otherwise.
 *
 * It is pure and total — no orchestrator, no clock, no disk — so it is
 * unit-testable on its own, including the case ADR 0006 calls out as the one a
 * later reader is most likely to "simplify" away: **every step launched and none
 * could be verified is [PlanStatus.COMPLETED]**, because status describes the
 * workflow while the outcomes describe the truth. An empty step list is
 * [PlanStatus.PENDING], never [PlanStatus.COMPLETED]: a validated plan always has
 * at least one step, and an empty one has done nothing.
 */
fun planStatus(
    steps: List<PlanStep>,
    cancelled: Boolean,
    waitingReason: WaitingReason?,
): PlanStatus {
    if (cancelled) return PlanStatus.CANCELLED
    if (waitingReason != null) return PlanStatus.WAITING_FOR_USER
    if (steps.any { it.phase == StepPhase.DISPATCHED }) return PlanStatus.RUNNING

    val nonOptionalFailed = steps.any { step ->
        !step.optional &&
            step.phase == StepPhase.SETTLED &&
            (step.outcome == StepOutcome.FAILED || step.outcome == StepOutcome.UNKNOWN)
    }
    if (nonOptionalFailed) return PlanStatus.FAILED

    val allTerminal = steps.isNotEmpty() &&
        steps.all { it.phase == StepPhase.SETTLED || it.phase == StepPhase.ABANDONED }
    if (allTerminal) return PlanStatus.COMPLETED

    return PlanStatus.PENDING
}
