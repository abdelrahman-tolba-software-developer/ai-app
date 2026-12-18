package com.bonsai.chat.agent.voice

import com.bonsai.chat.agent.plan.Plan
import com.bonsai.chat.agent.plan.WaitingReason
import com.bonsai.chat.agent.tools.Tool

/**
 * Whether one tool may be dispatched right now, given the microphone state.
 *
 * The rule (ADR 0003 foreground-only intent tools, spec § Voice interaction):
 * **no tool that opens another application is dispatched while the microphone is
 * open.** A dictation must not have another app switched in over it, so such a
 * step waits — the plan parks at [WaitingReason.AWAITING_FOREGROUND] and the
 * session is told it is waiting rather than failing or silently skipping.
 *
 * Whether a tool opens another application is a declared property of the tool
 * ([Tool.backgroundCapable] is false for exactly those), never a name check, so
 * this guard reads the same data the rest of the agent layer does.
 */
sealed interface DispatchWindow {
    /** Nothing is holding the mic, or the tool switches no app: dispatch now. */
    data object Open : DispatchWindow

    /** An app-opening tool must wait: a dictation session is live. */
    data object AwaitingForeground : DispatchWindow
}

/** What [VoiceForegroundGuard.guard] did with one dispatch. */
sealed interface GuardedDispatch<out T> {
    /** The window was open: [dispatch] ran and produced [value]. */
    data class Dispatched<T>(val value: T) : GuardedDispatch<T>

    /** The window was shut: [dispatch] was never invoked, so no app was opened. */
    data object Awaited : GuardedDispatch<Nothing>
}

/**
 * The dispatch-time guard for the microphone rule.
 *
 * It is a pure decision over two facts — is the mic engaged, and does this tool
 * open another application — so it is unit-testable with no device and no
 * orchestrator. The orchestrator's dispatch loop is meant to call [guard] around
 * each step: a [GuardedDispatch.Awaited] means the step must be parked with
 * [parkAwaitingForeground] rather than run, and the plan then reports
 * [WaitingReason.AWAITING_FOREGROUND] through [com.bonsai.chat.agent.plan.planStatus].
 *
 * [micOpen] is a live read rather than a cached flag: it is wired to the voice
 * session's dictation state, which spans the brief window between a transcript
 * being taken and the turn ending — precisely when a plan dispatched from that
 * transcript would otherwise switch apps out from under an open overlay.
 */
class VoiceForegroundGuard(private val micOpen: () -> Boolean) {

    /** The dispatch window for [tool] right now. */
    fun windowFor(tool: Tool): DispatchWindow =
        if (!tool.backgroundCapable && micOpen()) DispatchWindow.AwaitingForeground
        else DispatchWindow.Open

    /**
     * Runs [dispatch] only when the window is open for [tool]. When it is shut
     * the dispatch is never invoked — the guarantee is that no app-opening call
     * is made while the mic is engaged, not that it is made and then ignored.
     */
    suspend fun <T> guard(tool: Tool, dispatch: suspend () -> T): GuardedDispatch<T> =
        when (windowFor(tool)) {
            DispatchWindow.Open -> GuardedDispatch.Dispatched(dispatch())
            DispatchWindow.AwaitingForeground -> GuardedDispatch.Awaited
        }

    /**
     * Parks [plan] at [WaitingReason.AWAITING_FOREGROUND]: a pure copy the
     * orchestrator persists so the plan reads as [com.bonsai.chat.agent.plan.PlanStatus.WAITING_FOR_USER]
     * and the report says it is waiting for the foreground rather than failing.
     * No step is abandoned and no outcome is invented — the work simply has not
     * been dispatched yet.
     */
    fun parkAwaitingForeground(plan: Plan, nowMs: Long): Plan =
        plan.copy(waitingReason = WaitingReason.AWAITING_FOREGROUND, updatedAtMs = nowMs)
}
