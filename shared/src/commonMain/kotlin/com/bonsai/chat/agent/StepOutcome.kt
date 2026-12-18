package com.bonsai.chat.agent

import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.SideEffect
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolResult
import kotlinx.serialization.Serializable

/**
 * What is actually known about a step's side effect.
 *
 * Orthogonal to where the step is in its lifecycle and to the plan's own
 * status: a step can be finished as work and still say nothing about what
 * happened inside the application it handed off to. The two values that carry
 * that distinction are [LAUNCHED] — the platform accepted the hand-off and
 * what happened next is unobserved — and [UNVERIFIABLE], which adds that this
 * platform offers no read-back at all.
 *
 * Serializable because the plan engine persists a settled step's outcome on
 * disk (ADR 0002, ADR 0006): the outcome axis is one of the three things a
 * Plan records, so the report can be regenerated from the file with no model
 * turn. The annotation is additive — the enum's values and meaning are
 * unchanged.
 */
@Serializable
enum class StepOutcome {
    /** Arguments resolved and a payload built; nothing has left the app. */
    PREPARED,

    /** The platform accepted the hand-off; what happened next is unobserved. */
    LAUNCHED,

    /** The target system returned success for the write. */
    COMPLETED,

    /** The effect was independently read back and matched. */
    VERIFIED,

    /** Launched, and this platform offers no read-back at all. */
    UNVERIFIABLE,

    /** The integration reported an error. */
    FAILED,

    /** The process died between dispatch and result; truth is not knowable. */
    UNKNOWN,

    /** Never attempted (cancelled, denied, precondition unmet). */
    SKIPPED,
}

/** One settled step: the tool, what is known about its effect, and why it failed if it did. */
data class StepSettlement(
    val toolName: String,
    val outcome: StepOutcome,
    val failure: FailureKind? = null,
) {
    /**
     * True when the platform accepted a hand-off and nothing after it was
     * observed. Both [StepOutcome.LAUNCHED] and [StepOutcome.UNVERIFIABLE] mean
     * exactly that; they differ only in whether a read-back could ever exist.
     */
    val launched: Boolean
        get() = outcome == StepOutcome.LAUNCHED || outcome == StepOutcome.UNVERIFIABLE
}

/**
 * Settles one dispatched step from its result and the tool's declared
 * properties.
 *
 * Pure, so the honest outcome is a property of the data rather than of a
 * branch somewhere in the orchestrator:
 *
 *  - a failure settles `FAILED` with the tool's own [FailureKind];
 *  - a read-only tool settles `COMPLETED`, because the read is its own evidence;
 *  - a verifiable external tool that succeeded settles from what its read-back
 *    found ([ToolResult.verified]): `VERIFIED` when the effect was re-read and
 *    matched, `COMPLETED` when the write returned a reference but the read-back
 *    could not confirm it, and `LAUNCHED` when no read-back was attempted — so a
 *    write nobody read back is never upgraded to `VERIFIED`;
 *  - an external tool that cannot be read back settles `UNVERIFIABLE` — the
 *    hand-off happened and nothing after it can be observed.
 *
 * This is the construction that makes the honesty invariant hold: for a tool
 * declaring `verifiable = false`, no outcome this function can produce leads
 * to a sentence claiming the effect happened; and for a verifiable write, the
 * only path to `VERIFIED` is a read-back that actually matched.
 */
fun settle(tool: Tool, result: ToolResult): StepSettlement = when {
    !result.ok -> StepSettlement(
        toolName = tool.name,
        outcome = StepOutcome.FAILED,
        failure = result.failure ?: FailureKind.PLATFORM_ERROR,
    )

    tool.sideEffect == SideEffect.NONE -> StepSettlement(tool.name, StepOutcome.COMPLETED)

    tool.verifiable -> StepSettlement(
        tool.name,
        when (result.verified) {
            true -> StepOutcome.VERIFIED
            false -> StepOutcome.COMPLETED
            null -> StepOutcome.LAUNCHED
        },
    )

    else -> StepSettlement(tool.name, StepOutcome.UNVERIFIABLE)
}

