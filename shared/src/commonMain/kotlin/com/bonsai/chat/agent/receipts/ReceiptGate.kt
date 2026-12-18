package com.bonsai.chat.agent.receipts

import com.bonsai.chat.agent.StepOutcome

/**
 * What the dispatch path must do about a step, given the receipt already on file
 * for its idempotency key. This is the deduplication decision the ticket names,
 * checked immediately before a side-effecting tool is invoked.
 */
sealed interface ReceiptDecision {
    /** No receipt exists: dispatch normally, writing the DISPATCHED receipt first. */
    data object Dispatch : ReceiptDecision

    /**
     * A [ReceiptPhase.SETTLED] receipt exists: settle the step with the
     * **recorded** [Receipt.outcome] and do not call the tool. This is what makes
     * "no duplicate action after a crash or a retry" true rather than aspirational.
     */
    data class Replay(val receipt: Receipt) : ReceiptDecision

    /**
     * A [ReceiptPhase.DISPATCHED] receipt with no settle exists — the crash
     * window. The step settles [StepOutcome.UNKNOWN] and the plan parks for the
     * user; the tool is never re-invoked and the outcome is never guessed.
     */
    data class ParkUnknown(val receipt: Receipt) : ReceiptDecision
}

/**
 * The deduplication gate: a pure decision from the receipt on file, so the
 * three-way branch (dispatch / replay / park) is a property of the data and is
 * unit-testable without a store, a clock or a tool.
 *
 * It never resolves the crash window in either direction — a dispatched receipt
 * with no settle is [ReceiptDecision.ParkUnknown], never a silent replay and
 * never a silent retry, because the effect may or may not have landed and only
 * the user can say which (ADR 0006: UNKNOWN is a real outcome, resolved by the
 * user, never guessed).
 */
object ReceiptGate {

    fun decide(existing: Receipt?): ReceiptDecision = when {
        existing == null -> ReceiptDecision.Dispatch
        existing.phase == ReceiptPhase.SETTLED -> ReceiptDecision.Replay(existing)
        else -> ReceiptDecision.ParkUnknown(existing)
    }
}
