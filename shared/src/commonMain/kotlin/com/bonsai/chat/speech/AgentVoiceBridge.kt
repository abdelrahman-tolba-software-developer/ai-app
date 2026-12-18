package com.bonsai.chat.speech

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.grants.ConfirmationController
import com.bonsai.chat.agent.grants.ConfirmationDecision
import com.bonsai.chat.agent.grants.GrantLanguage
import com.bonsai.chat.agent.grants.GrantPhrases
import com.bonsai.chat.agent.grants.PendingConfirmation
import com.bonsai.chat.agent.voice.VoiceApprovalResolver
import com.bonsai.chat.agent.voice.VoiceApprovalTable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The voice side of a pending confirmation (ticket 30, spec § Voice interaction,
 * ADR 0005).
 *
 * A plan report is already spoken: the turn's answer travels through
 * `ChatViewModel.onTurnFinished` into [VoiceSession.onTurnEnded], so this bridge
 * deliberately does **not** observe the plan and never re-speaks a report. What a
 * report cannot do is ask a question mid-turn — a step that reaches the
 * confirmation gate suspends the turn inside [ConfirmationController.request]
 * while the voice session sits in `THINKING` with the mic closed. Without help a
 * voice user could only answer that by pressing Stop, which cancels the plan.
 * This bridge is that help:
 *
 *  1. it watches [ConfirmationController.pending] and, when a confirmation is
 *     waiting and it should be voiced, **speaks the card** — assembled from the
 *     record-generated [GrantPhrases] sentences and the very approval words in
 *     [VoiceApprovalTable], never from new model prose;
 *  2. when the voice overlay is engaged it then **opens the mic for one answer**
 *     and routes the transcript through [VoiceApprovalResolver] to
 *     [ConfirmationController.decide] — the exact entry point a tap uses, so a
 *     spoken "yes" creates the Grant the same way a tapped "Approve once" does;
 *  3. it exposes [tryResolveSpoken] so the hands-free loop's own transcript can
 *     answer a pending confirmation before it is ever sent as a chat turn.
 *
 * Resolution is deterministic: the model is never asked whether a phrase is an
 * approval, so a misheard "no" cannot become a yes. Everything is behind the
 * [AgentGate] — with the assistant off no prompt is spoken and [tryResolveSpoken]
 * resolves nothing, so no agent voice path is reachable and plain voice chat is
 * unchanged. Speaking obeys the existing [SpeechController.autoSpeak] setting
 * plus the voice overlay; it adds no competing switch.
 */
class AgentVoiceBridge(
    private val speech: SpeechController,
    private val confirmations: ConfirmationController,
    private val gate: AgentGate,
    private val resolver: VoiceApprovalResolver,
    /** True while the full-screen voice overlay is open (the hands-free loop). */
    private val voiceEngaged: () -> Boolean,
    private val scope: CoroutineScope,
) {

    private var collector: Job? = null

    /** True while this bridge — not the voice loop — owns the open mic. */
    private var approvalListening = false

    /** Begin watching for pending confirmations. Idempotent. */
    fun start() {
        if (collector?.isActive == true) return
        collector = scope.launch {
            confirmations.pending.collect { pending ->
                if (pending == null) stopApprovalListen() else onPending(pending)
            }
        }
    }

    /** Stop watching and release any mic this bridge opened. */
    fun stop() {
        collector?.cancel()
        collector = null
        stopApprovalListen()
    }

    /**
     * Answers the pending confirmation with [text] if — and only if — it
     * deterministically resolves to a decision. Returns false when the gate is
     * off, nothing is pending, or the phrase is not an approval word, so the
     * caller can fall through to the ordinary chat path. It reaches exactly
     * [ConfirmationController.decide], the entry point a tap uses.
     */
    fun tryResolveSpoken(text: String): Boolean {
        if (!gate.isEnabled) return false
        if (confirmations.pending.value == null) return false
        val decision = resolver.resolve(text) ?: return false
        confirmations.decide(decision)
        return true
    }

    // ---- internals ---------------------------------------------------------

    private fun onPending(pending: PendingConfirmation) {
        // Off means nothing is spoken and no mic is opened for an agent card.
        if (!gate.isEnabled) return
        // Respect the existing auto-speak setting; the voice overlay always
        // voices a card so a hands-free user is never asked in silence.
        if (!voiceEngaged() && !speech.autoSpeak) return
        speech.speakNow(confirmationPrompt(pending)) {
            // The card may have been answered (or the turn cancelled) while the
            // prompt was still playing; only listen for one that is still live.
            if (!gate.isEnabled) return@speakNow
            if (confirmations.pending.value !== pending) return@speakNow
            // Auto-opening the mic belongs to the voice overlay alone: a typed
            // turn that merely auto-speaks the card is answered on the card, and
            // is never turned into a surprise hot mic.
            if (voiceEngaged()) openApprovalListen(pending)
        }
    }

    private fun openApprovalListen(pending: PendingConfirmation) {
        if (approvalListening) return
        if (confirmations.pending.value !== pending) return
        approvalListening = true
        speech.startListening(
            onPartial = {},
            onResult = { text ->
                // Deterministic only: an unmatched phrase decides nothing, so it
                // leaves the card pending and says the words that do answer.
                if (!tryResolveSpoken(text)) {
                    speech.postNotice(unresolvedHint(pending.language))
                }
            },
            onEnd = { approvalListening = false },
        )
    }

    private fun stopApprovalListen() {
        if (!approvalListening) return
        approvalListening = false
        speech.stopListening()
    }

    /**
     * The spoken card, assembled entirely from record-generated sentences: the
     * [GrantPhrases] heading and its own approve / always / deny labels, the
     * resolved field values the step will actually use, and the approval words
     * from [VoiceApprovalTable]. No literal here is new, so every word spoken is
     * already pinned bilingual by the phrase and resolver parity tests.
     */
    internal fun confirmationPrompt(pending: PendingConfirmation): String {
        val language = pending.language
        val fields = pending.fields.joinToString(", ") { "${it.label}: ${it.value}" }
        return buildString {
            append(GrantPhrases.cardHeading(language)).append(". ")
            append(GrantPhrases.actionLabel(language)).append(": ")
                .append(pending.toolName).append(". ")
            if (fields.isNotBlank()) append(fields).append(". ")
            append(GrantPhrases.approveOnce(language)).append(": ")
                .append(approvalWords(language, ConfirmationDecision.APPROVE_ONCE)).append(". ")
            append(GrantPhrases.approveAlways(language)).append(": ")
                .append(approvalWords(language, ConfirmationDecision.APPROVE_ALWAYS)).append(". ")
            append(GrantPhrases.deny(language)).append(": ")
                .append(approvalWords(language, ConfirmationDecision.DENY)).append(".")
        }
    }

    private fun unresolvedHint(language: GrantLanguage): String =
        "${GrantPhrases.approveOnce(language)}: " +
            approvalWords(language, ConfirmationDecision.APPROVE_ONCE) +
            " — ${GrantPhrases.deny(language)}: " +
            approvalWords(language, ConfirmationDecision.DENY)

    private fun approvalWords(
        language: GrantLanguage,
        decision: ConfirmationDecision,
    ): String = VoiceApprovalTable.formsFor(language)
        .filter { it.decision == decision }
        .joinToString(" / ") { it.phrase }
}
