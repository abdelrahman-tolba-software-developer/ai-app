package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.AgentPromptBlock

/**
 * The plan state block: the assistant's only memory of a running plan inside a
 * prompt, rendered **from the persisted [Plan], never from chat** (spec § Step
 * result placeholders and the plan state block).
 *
 * It is registered on the gate like every other agent prompt block, so with the
 * assistant off it is not asked to render at all. When it does render it is
 * routed to the Context Assembler's `planStateBlock` seam — the one budget line
 * ADR 0004 fixes at 500 tokens shrinking to 250 — so the block is sized and
 * evicted by the same deterministic ladder as the catalogue and the memory
 * block, and can never push a prompt through the context ceiling.
 *
 * The shape is fixed by the spec:
 *
 *  - the objective, truncated to 200 characters;
 *  - one line per step, `index. toolName — phase/outcome — summary`, at most 12
 *    lines, with an "N earlier steps settled" prefix when the plan is longer;
 *  - the pending user decision, when the plan is waiting on one;
 *  - the last tool result summary, truncated to 300 characters.
 *
 * Every field is read straight off the records, so the block a re-plan reasons
 * about is exactly what actually happened — no field here is model-written, and
 * there is no summarising turn behind it.
 */
class PlanStateBlock(
    /** The plan to render, or null when nothing is running. Read fresh per turn. */
    private val activePlan: () -> Plan?,
) : AgentPromptBlock {

    override val id: String = ID

    override suspend fun render(): String? = renderPlanState(activePlan())

    companion object {
        /** Stable id, so a test can assert which blocks a prompt carried. */
        const val ID: String = "plan-state"

        /**
         * The sentinel header every rendered block starts with. The Agent Turn
         * uses it to route a block to the plan-state seam regardless of the
         * order the gate rendered blocks in, so the plan block never lands in
         * the memory slot (and a future memory block never lands in this one).
         */
        const val HEADER: String = "PLAN STATE"

        /** The spec's objective truncation. */
        const val OBJECTIVE_MAX: Int = 200

        /** The spec's last-result truncation. */
        const val LAST_RESULT_MAX: Int = 300

        /** The spec's cap on rendered step lines. */
        const val MAX_STEP_LINES: Int = 12
    }
}

/**
 * Renders the plan state block from a [Plan], or null when there is nothing to
 * say. Pure and non-suspending, so the same text serves both the gate-registered
 * [PlanStateBlock] and a re-plan's prompt (which reads it synchronously); the
 * suspend boundary in [PlanStateBlock.render] is only the [AgentPromptBlock]
 * contract, not real work.
 */
internal fun renderPlanState(plan: Plan?): String? {
    if (plan == null) return null
    // A plan with no steps has nothing to say yet; rendering an empty block
    // would only spend budget for a header.
    if (plan.steps.isEmpty()) return null
    return buildString {
        append(PlanStateBlock.HEADER)
        append('\n')
        append("Objective: ").append(truncateFor(plan.objective, PlanStateBlock.OBJECTIVE_MAX)).append('\n')

        val steps = plan.steps
        val hidden = (steps.size - PlanStateBlock.MAX_STEP_LINES).coerceAtLeast(0)
        if (hidden > 0) {
            append(hidden).append(" earlier steps settled\n")
        }
        val shown = if (hidden > 0) steps.drop(hidden) else steps
        shown.forEachIndexed { index, step ->
            val ordinal = index + 1 + hidden
            append(ordinal).append(". ").append(step.toolName)
            append(" — ").append(step.phase.name)
            step.outcome?.let { append('/').append(it.name) }
            val summary = step.resultSummary
            if (!summary.isNullOrBlank()) append(" — ").append(summary)
            append('\n')
        }

        plan.waitingReason?.let { append("Waiting for: ").append(it.name).append('\n') }

        val lastSummary = steps.lastOrNull { !it.resultSummary.isNullOrBlank() }?.resultSummary
        if (!lastSummary.isNullOrBlank()) {
            append("Last result: ").append(truncateFor(lastSummary, PlanStateBlock.LAST_RESULT_MAX))
        }
    }.trimEnd()
}

private fun truncateFor(text: String, max: Int): String =
    if (text.length <= max) text else text.take(max) + "…"

