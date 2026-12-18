package com.bonsai.chat.agent.memory

import com.bonsai.chat.agent.AgentDecision
import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.AgentPreTurnHook
import com.bonsai.chat.platform.currentTimeMillis
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What one user turn did to memory on the forget side. */
sealed interface MemoryForgetOutcome {

    /** The turn was neither a forget command nor an answer to a parked one. */
    data object NotACommand : MemoryForgetOutcome

    /** The gate was off, so nothing was read, written or removed. */
    data object GateOff : MemoryForgetOutcome

    /** An instruction that looked like a forget but named nothing to forget. */
    data class Refused(
        val reason: RefusalReason,
        val language: MemoryLanguage,
        val message: String,
    ) : MemoryForgetOutcome

    /** Exactly one item matched and was tombstoned — not erased. */
    data class Tombstoned(
        val language: MemoryLanguage,
        val item: MemoryItem,
    ) : MemoryForgetOutcome

    /** Several items matched: nothing was removed and the turn is parked. */
    data class NeedsChoice(
        val language: MemoryLanguage,
        val pending: MemoryPendingForget,
        val message: String,
    ) : MemoryForgetOutcome

    /** Nothing matched, so nothing was removed — and the user is told so. */
    data class NothingSaved(
        val language: MemoryLanguage,
        val query: String,
    ) : MemoryForgetOutcome

    /** The reply looked like a choice but named nothing on the list. */
    data class PickUnresolved(
        val language: MemoryLanguage,
        val message: String,
    ) : MemoryForgetOutcome

    /** The tombstone could not be written, so the item is untouched. */
    data class NotPersisted(val language: MemoryLanguage) : MemoryForgetOutcome
}

/** The one user-facing sentence for an outcome, or null when there is nothing to say. */
fun MemoryForgetOutcome.notice(): String? = when (this) {
    MemoryForgetOutcome.NotACommand, MemoryForgetOutcome.GateOff -> null
    is MemoryForgetOutcome.Refused -> message
    is MemoryForgetOutcome.Tombstoned -> MemoryPhrases.forgotten(language, item.text)
    is MemoryForgetOutcome.NeedsChoice -> message
    is MemoryForgetOutcome.NothingSaved -> MemoryPhrases.nothingSaved(language, query)
    is MemoryForgetOutcome.PickUnresolved -> message
    is MemoryForgetOutcome.NotPersisted -> MemoryPhrases.notPersisted(language, emptyList())
}

/**
 * The pre-turn hook that makes an explicit "forget …" instruction tombstone
 * exactly what it names — and nothing else.
 *
 * Three rules carry the whole behaviour:
 *
 *  - **Nothing is erased.** A match is tombstoned: it records its deletion time
 *    and leaves retrieval, and its file stays on disk, restorable for
 *    [MemoryItem.TOMBSTONE_RETENTION_MS]. Only [MemoryStore.purgeExpiredTombstones]
 *    removes a file, and only after that window.
 *  - **Several matches delete nothing.** The turn is parked with a numbered
 *    list; the list and the answer are language-neutral records, so a
 *    disambiguation opened in one language can be answered in the other.
 *  - **No match says so**, in the language the user wrote in, rather than
 *    letting the user believe something was removed.
 *
 * It is registered on [AgentGate], which is the only way it is reached: with
 * the assistant off the gate runs no hook at all, so no pattern is matched, no
 * item is read and no file is written. Every store call is additionally wrapped
 * in `gate.run`, so there is no second path into the store.
 */
class MemoryForgetHook(
    private val store: MemoryStore,
    private val gate: AgentGate,
    private val parser: MemoryCommandParser = MemoryCommandParser(),
    private val nowMs: () -> Long = { currentTimeMillis() },
    private val onNotice: (String) -> Unit = {},
) : AgentPreTurnHook {

    private val _pending = MutableStateFlow<MemoryPendingForget?>(null)

    /** The parked decision, if a forget command matched several items. */
    val pending: StateFlow<MemoryPendingForget?> = _pending.asStateFlow()

    private val _lastOutcome = MutableStateFlow<MemoryForgetOutcome?>(null)

    /** The outcome of the most recent turn, for the UI and for tests. */
    val lastOutcome: StateFlow<MemoryForgetOutcome?> = _lastOutcome.asStateFlow()

    override suspend fun onUserTurn(userText: String) {
        val outcome = handle(userText)
        _lastOutcome.value = outcome
        outcome.notice()?.let(onNotice)
    }

    /** One turn: a parked answer if there is one, otherwise a forget command. */
    fun handle(userText: String): MemoryForgetOutcome {
        val language = if (MemoryText.looksArabic(userText)) {
            MemoryLanguage.ARABIC
        } else {
            MemoryLanguage.ENGLISH
        }

        val parked = _pending.value
        if (parked != null) {
            when (val pick = MemoryPickParser.parse(userText, parked.candidates)) {
                is MemoryPickResult.Chosen -> return resolvePick(pick.candidate, parked, language)
                // It looks like an answer but names nothing on the list: the
                // decision stays parked and nothing is removed.
                MemoryPickResult.Unresolved ->
                    return MemoryForgetOutcome.PickUnresolved(language, MemoryPhrases.pickUnresolved(language))
                // Not an answer at all. The parked decision simply expires:
                // nothing was deleted, so dropping it destroys nothing.
                MemoryPickResult.NotAPick -> _pending.value = null
            }
        }

        val parsed = when (val result = parser.parse(userText)) {
            is MemoryParseResult.NotACommand -> return MemoryForgetOutcome.NotACommand
            // A save is owned by MemorySaveHook, registered on the same gate.
            is MemoryParseResult.Save -> return MemoryForgetOutcome.NotACommand
            is MemoryParseResult.Refused ->
                return MemoryForgetOutcome.Refused(result.reason, result.language, result.message)
            is MemoryParseResult.Forget -> result
        }
        return resolveForget(parsed)
    }

    private fun resolveForget(parsed: MemoryParseResult.Forget): MemoryForgetOutcome {
        val decision = gate.run("memory.forget") {
            // Maintenance runs on a forget turn, behind the gate: a tombstone
            // older than the retention window may finally be purged.
            store.purgeExpiredTombstones()
            val matches = MemoryForgetMatching.candidates(store.live(), parsed.terms)
            when {
                matches.isEmpty() -> Resolution.Nothing
                matches.size == 1 -> Resolution.Done(store.tombstone(matches.single().id))
                else -> Resolution.Several(matches)
            }
        }

        return when (decision) {
            is AgentDecision.Off -> MemoryForgetOutcome.GateOff
            is AgentDecision.Ran -> when (val resolution = decision.value) {
                Resolution.Nothing -> MemoryForgetOutcome.NothingSaved(parsed.language, parsed.query)
                is Resolution.Done -> outcomeOf(resolution.result, parsed.language, parsed.query)
                is Resolution.Several -> {
                    val pending = MemoryPendingForget(
                        query = parsed.query,
                        candidates = resolution.items.mapIndexed { index, item ->
                            MemoryForgetCandidate(index + 1, item.id, item.text)
                        },
                        createdAtMs = nowMs(),
                    )
                    _pending.value = pending
                    MemoryForgetOutcome.NeedsChoice(
                        parsed.language,
                        pending,
                        MemoryPhrases.needsChoice(parsed.language, parsed.query, pending.candidates),
                    )
                }
            }
        }
    }

    private fun resolvePick(
        candidate: MemoryForgetCandidate,
        parked: MemoryPendingForget,
        language: MemoryLanguage,
    ): MemoryForgetOutcome {
        val decision = gate.run("memory.forget") { store.tombstone(candidate.memoryId) }
        return when (decision) {
            is AgentDecision.Off -> MemoryForgetOutcome.GateOff
            is AgentDecision.Ran -> {
                // The answer was given, so the parked decision is spent whether
                // or not the write landed.
                _pending.value = null
                outcomeOf(decision.value, language, parked.query)
            }
        }
    }

    private fun outcomeOf(
        result: MemoryForgetResult,
        language: MemoryLanguage,
        query: String,
    ): MemoryForgetOutcome = when (result) {
        is MemoryForgetResult.Tombstoned -> MemoryForgetOutcome.Tombstoned(language, result.item)
        // The tombstone was lifted underneath the parked list, so the item is
        // retrievable again. Claiming it was removed would be a lie, so this
        // says nothing was removed instead.
        is MemoryForgetResult.Restored -> MemoryForgetOutcome.NothingSaved(language, query)
        MemoryForgetResult.NotFound -> MemoryForgetOutcome.NothingSaved(language, query)
        MemoryForgetResult.NotPersisted -> MemoryForgetOutcome.NotPersisted(language)
    }

    /** What one gated forget resolution found, before any sentence is written. */
    private sealed interface Resolution {
        data object Nothing : Resolution
        data class Done(val result: MemoryForgetResult) : Resolution
        data class Several(val items: List<MemoryItem>) : Resolution
    }
}
