package com.bonsai.chat.agent.grants

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The language a confirmation and its outcome are spoken in. */
enum class GrantLanguage { ENGLISH, ARABIC }

/** What the user tapped on the confirmation card. */
enum class ConfirmationDecision {
    /** Approve this one action; the Grant is consumed when the step settles. */
    APPROVE_ONCE,

    /** Approve this tool standing; the Grant lasts until it expires or is revoked. */
    APPROVE_ALWAYS,

    /** Abandon the step with outcome SKIPPED and reason USER_DENIED. */
    DENY,
}

/**
 * One resolved argument the card shows: a bilingual [label] and the [value]
 * verbatim. The value is never a placeholder — it is the concrete recipient,
 * number, message text or destination the step will actually use (ADR 0005).
 */
data class ResolvedField(val label: String, val value: String)

/**
 * The confirmation the UI is showing right now, or null when nothing is pending.
 *
 * A plain value with no coroutine machinery in it, so the card composable can
 * render straight from the [ConfirmationController.pending] flow. The decision
 * travels back through [ConfirmationController.decide].
 */
data class PendingConfirmation(
    val toolName: String,
    val language: GrantLanguage,
    val fields: List<ResolvedField>,
)

/**
 * The bridge between a dispatch that must wait for a human and the card that
 * asks them.
 *
 * A tool call runs on the turn coroutine; a tap happens on the UI thread some
 * seconds later. [request] publishes a [PendingConfirmation] and suspends on a
 * [CompletableDeferred] until [decide] completes it, so the step cannot reach the
 * platform before the user has answered. The pending value is always cleared —
 * even if the waiting turn is cancelled — so a dismissed card never leaves the
 * UI stuck on a decision nothing is listening for.
 *
 * Only one confirmation is pending at a time: the engine holds a single
 * inference permit and dispatches one step at a time, so there is never a second
 * card competing for the same slot.
 */
class ConfirmationController {

    private val _pending = MutableStateFlow<PendingConfirmation?>(null)

    /** The card the UI shows; null while no step is waiting for a decision. */
    val pending: StateFlow<PendingConfirmation?> = _pending.asStateFlow()

    private var completer: CompletableDeferred<ConfirmationDecision>? = null

    /**
     * Publishes the card and suspends until the user decides.
     *
     * A cancelled wait is never read as a decision: the [CancellationException]
     * is rethrown after the pending card is cleared, so structured concurrency
     * propagates the cancellation and the whole turn is abandoned. Swallowing it
     * and returning [ConfirmationDecision.DENY] instead would resume the turn as
     * an ordinary denial — persisting a "user denied" answer and firing the
     * answer-ready callback — which is exactly what pressing Stop must not do.
     * The `finally` still clears the card, so a dismissed confirmation never
     * leaves the UI stuck on a decision nothing is listening for.
     */
    suspend fun request(
        toolName: String,
        language: GrantLanguage,
        fields: List<ResolvedField>,
    ): ConfirmationDecision {
        val deferred = CompletableDeferred<ConfirmationDecision>()
        completer = deferred
        _pending.value = PendingConfirmation(toolName, language, fields)
        try {
            return deferred.await()
        } finally {
            completer = null
            _pending.value = null
        }
    }

    /**
     * The user's tap. Completes the waiting [request]; a no-op when nothing is
     * pending, so a late tap on a dismissed card cannot invent a decision.
     */
    fun decide(decision: ConfirmationDecision) {
        completer?.complete(decision)
    }
}
