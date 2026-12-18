package com.bonsai.chat.agent.plan

/**
 * The three ways a user may resolve a step the crash window left
 * [com.bonsai.chat.agent.StepOutcome.UNKNOWN] (ticket 18, ADR 0006).
 *
 * Exactly three, and the engine never picks one itself: UNKNOWN is the user's
 * decision, never a guess. The order here is the order the offer enumerates
 * them in, and [PlanCommandPhrases.choiceLabel] renders each in both languages.
 *
 *  - [TREAT_AS_DONE] — the user asserts the effect landed. The step is recorded
 *    as launched-but-unverifiable; the tool is never called again.
 *  - [RUN_AGAIN] — the interrupted step is left UNKNOWN and a **new** step with a
 *    **new** id — and so a new idempotency key — is appended, so the receipt
 *    machinery can never confuse the re-run with the interrupted attempt.
 *  - [DROP] — the step is abandoned as skipped; the tool is never called.
 */
enum class UnknownChoice { TREAT_AS_DONE, RUN_AGAIN, DROP }

/**
 * What one resume or unknown-resolution produced. Every case is a value, never a
 * throw, mirroring [PlanRunResult].
 */
sealed interface PlanResumeResult {

    /** The gate was off: nothing was read, reconciled, dispatched or resolved. */
    data object GateOff : PlanResumeResult

    /** There was no unfinished plan to resume, or no UNKNOWN step to resolve. */
    data object NothingToResume : PlanResumeResult

    /**
     * A step is in the crash window, so the plan parked for the user rather than
     * continuing. [prompt] is the three-way offer generated from records by
     * [PlanCommandPhrases.unknownDecisionPrompt]; [stepId] names the step the
     * user is being asked about. Nothing was re-dispatched and nothing guessed.
     */
    data class AwaitingUnknown(
        val plan: Plan,
        val stepId: String,
        val prompt: String,
    ) : PlanResumeResult

    /**
     * The plan continued from its first unsettled step to a terminal status.
     * [report] is generated from the persisted records by [PlanPhrases.planReport]
     * — never by a model and never a summarising turn. [notice] carries an
     * optional extra honest line (the "run it again" confirmation), or null.
     */
    data class Resumed(
        val plan: Plan,
        val report: String,
        val notice: String? = null,
    ) : PlanResumeResult
}

/**
 * One numbered candidate in a parked plan clarification (ticket 19's
 * disambiguation).
 *
 * The list and its [ordinal]s are language-neutral records, exactly like the
 * memory layer's `MemoryForgetCandidate`: a clarification parked in one language
 * can be answered in the other, because the answer resolves against these records
 * rather than against the sentence that rendered them. [name] is the candidate's
 * own text, matched as a substring so "Ahmed Mansour" resolves a reply of
 * "Ahmed".
 */
data class PlanClarificationCandidate(
    val ordinal: Int,
    val name: String,
)

/**
 * A disambiguation the plan parked while it waits for the user to name one
 * candidate. Mirrors `MemoryPendingForget`: an argument the plan could not
 * resolve to a single value, and the numbered candidates the user picks from.
 */
data class PlanPendingClarification(
    val planId: String,
    /** The argument being clarified, quoted back to the user in the offer. */
    val argument: String,
    val candidates: List<PlanClarificationCandidate>,
    val createdAtMs: Long,
)

/** What one reply to a parked clarification resolved to. */
sealed interface PlanClarificationResolution {
    /** The gate was off: nothing was read or resolved. */
    data object GateOff : PlanClarificationResolution

    /** No clarification is parked, so there was nothing to answer. */
    data object NotParked : PlanClarificationResolution

    /** The reply named exactly one candidate. */
    data class Resolved(val candidate: PlanClarificationCandidate) : PlanClarificationResolution

    /** The reply looked like an answer but named nothing on the parked list. */
    data object Unresolved : PlanClarificationResolution
}

/** What one skip command produced (ticket 19's "skip step 2" / "skip the maps one"). */
sealed interface PlanSkipResult {

    /** The gate was off: nothing was read or skipped. */
    data object GateOff : PlanSkipResult

    /** There is no unfinished plan, so there is nothing to skip. */
    data object NoActivePlan : PlanSkipResult

    /** One still-pending step was abandoned as skipped. [ordinal] is 1-based. */
    data class Skipped(val plan: Plan, val ordinal: Int) : PlanSkipResult

    /** The named step already settled, so it cannot be skipped. [sentence] says so. */
    data class AlreadySettled(val sentence: String) : PlanSkipResult

    /** Nothing matched the reference, so nothing was skipped. [sentence] says so. */
    data class Unresolved(val sentence: String) : PlanSkipResult
}
