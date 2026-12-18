package com.bonsai.chat.agent.receipts

import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.tools.FailureKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Where an [Receipt] is in the write-ahead lifecycle (ticket 17).
 *
 * A receipt is written [DISPATCHED] *before* the tool is called and replaced
 * with [SETTLED] *after* the tool returns. The gap between the two writes is the
 * crash window: a receipt found [DISPATCHED] with no settle record means the
 * process may have died after the side effect fired but before its outcome was
 * recorded, so the truth is not knowable and must never be guessed.
 */
@Serializable
enum class ReceiptPhase { DISPATCHED, SETTLED }

/**
 * The write-ahead record of one step attempt, keyed by its idempotency key.
 *
 * It exists so an action is never performed twice and never silently assumed
 * either way after an interruption:
 *
 *  - a [SETTLED] receipt for a key replays its recorded [outcome] without calling
 *    the tool again, so a retry or a resumed plan cannot become a second action;
 *  - a [DISPATCHED] receipt with no settle is the crash window — the step settles
 *    [StepOutcome.UNKNOWN] and parks for the user rather than being retried or
 *    assumed done.
 *
 * Everything here is generated from records the orchestrator already holds; no
 * field is model-written prose. [canonicalArgs] is the deterministic, NFC-normalised,
 * key-sorted JSON the idempotency key was hashed over, kept so a receipt is
 * self-describing and a key can be recomputed from the file alone.
 *
 * Read-only tools (`SideEffect.NONE`) write no receipt, so this record only ever
 * exists for an internal or external write.
 */
@Serializable
data class Receipt(
    /** The stable SHA-256 key this receipt is filed under; also its filename. */
    val idempotencyKey: String,
    val planId: String,
    val stepId: String,
    val toolName: String,
    /** Canonical JSON of the arguments, as hashed into [idempotencyKey]. */
    val canonicalArgs: String,
    val phase: ReceiptPhase,
    /** When the write-ahead DISPATCHED receipt landed. */
    val dispatchedAtMs: Long,
    /** When the settle replaced it; null while still in the crash window. */
    val settledAtMs: Long? = null,
    /** The recorded effect, present once [phase] is [ReceiptPhase.SETTLED]. */
    val outcome: StepOutcome? = null,
    val failure: FailureKind? = null,
    /** The one-line summary the settled step produced, replayed verbatim. */
    val resultSummary: String? = null,
    /** The machine-readable payload the tool returned, for a replayed step. */
    val resultPayload: JsonObject? = null,
) {
    /** True while the receipt sits in the crash window: dispatched, never settled. */
    val isUnsettled: Boolean get() = phase == ReceiptPhase.DISPATCHED

    companion object {
        /**
         * The write-ahead receipt, written before the tool is called. It records
         * only that a dispatch is about to happen — no outcome — so a crash
         * between this write and the settle leaves an honest [isUnsettled] record.
         */
        fun dispatched(
            idempotencyKey: String,
            planId: String,
            stepId: String,
            toolName: String,
            canonicalArgs: String,
            dispatchedAtMs: Long,
        ): Receipt = Receipt(
            idempotencyKey = idempotencyKey,
            planId = planId,
            stepId = stepId,
            toolName = toolName,
            canonicalArgs = canonicalArgs,
            phase = ReceiptPhase.DISPATCHED,
            dispatchedAtMs = dispatchedAtMs,
        )
    }
}
