package com.bonsai.chat.agent.memory

import com.bonsai.chat.agent.AgentDecision
import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.AgentPreTurnHook
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What one user turn did to memory. */
sealed interface MemoryTurnOutcome {

    /** The turn was not a Memory Command; it went to the model unchanged. */
    data object NotACommand : MemoryTurnOutcome

    /** The gate was off, so nothing was written. */
    data object GateOff : MemoryTurnOutcome

    data class Saved(
        val language: MemoryLanguage,
        val created: List<MemoryItem>,
        val merged: List<MemoryItem>,
        val failed: List<String>,
        /** New items that replaced an earlier one with the same subject. */
        val superseded: List<MemoryItem> = emptyList(),
        /** The earlier items those corrections took out of retrieval. */
        val replaced: List<MemoryItem> = emptyList(),
    ) : MemoryTurnOutcome

    data class Refused(
        val reason: RefusalReason,
        val language: MemoryLanguage,
        val message: String,
    ) : MemoryTurnOutcome

    /** Nothing at all could be written. */
    data class NotPersisted(val language: MemoryLanguage) : MemoryTurnOutcome
}

/** The one user-facing sentence for an outcome, or null when there is nothing to say. */
fun MemoryTurnOutcome.notice(): String? = when (this) {
    MemoryTurnOutcome.NotACommand, MemoryTurnOutcome.GateOff -> null
    is MemoryTurnOutcome.Refused -> message
    is MemoryTurnOutcome.NotPersisted -> MemoryPhrases.notPersisted(language, emptyList())
    is MemoryTurnOutcome.Saved -> buildList {
        if (created.isNotEmpty()) add(MemoryPhrases.saved(language, created.map { it.text }))
        if (merged.isNotEmpty()) add(MemoryPhrases.alreadySaved(language, merged.map { it.text }))
        superseded.zip(replaced).forEach { (new, old) ->
            add(MemoryPhrases.superseded(language, old.text, new.text))
        }
        if (failed.isNotEmpty()) add(MemoryPhrases.notPersisted(language, failed))
    }.joinToString(" ").ifBlank { null }
}

/**
 * The pre-turn hook that makes an explicit "remember that…" instruction store a
 * Memory Item, and makes everything else store nothing.
 *
 * It is registered on [AgentGate], which is the only way it is reached: with
 * the assistant off the gate runs no hook at all, so this object is never
 * invoked, no pattern is matched and no file is written. The write itself is
 * wrapped in `gate.run("memory.write")` as well, so there is no second path
 * into the store.
 */
class MemorySaveHook(
    private val store: MemoryStore,
    private val gate: AgentGate,
    private val parser: MemoryCommandParser = MemoryCommandParser(),
    private val onNotice: (String) -> Unit = {},
) : AgentPreTurnHook {

    private val _lastOutcome = MutableStateFlow<MemoryTurnOutcome?>(null)

    /** The outcome of the most recent turn, for the UI and for tests. */
    val lastOutcome: StateFlow<MemoryTurnOutcome?> = _lastOutcome.asStateFlow()

    override suspend fun onUserTurn(userText: String) {
        val outcome = handle(userText)
        _lastOutcome.value = outcome
        outcome.notice()?.let(onNotice)
    }

    /** One turn, parsed and — only through the gate — persisted. */
    fun handle(userText: String): MemoryTurnOutcome {
        val parsed = when (val result = parser.parse(userText)) {
            is MemoryParseResult.NotACommand -> return MemoryTurnOutcome.NotACommand
            // A forget is owned by MemoryForgetHook, which is registered on the
            // same gate; this hook must not write anything for it.
            is MemoryParseResult.Forget -> return MemoryTurnOutcome.NotACommand
            is MemoryParseResult.Refused ->
                return MemoryTurnOutcome.Refused(result.reason, result.language, result.message)
            is MemoryParseResult.Save -> result
        }

        val decision = gate.run("memory.write") {
            parsed.facts.map { fact ->
                store.save(
                    MemorySaveRequest(
                        text = fact.text,
                        category = fact.category,
                        provenance = fact.provenance,
                        importance = fact.importance,
                    ),
                )
            }
        }
        val results = when (decision) {
            is AgentDecision.Off -> return MemoryTurnOutcome.GateOff
            is AgentDecision.Ran -> decision.value
        }

        val created = results.filterIsInstance<MemorySaveResult.Created>().map { it.item }
        val merged = results.filterIsInstance<MemorySaveResult.Merged>().map { it.item }
        val superseded = results.filterIsInstance<MemorySaveResult.Superseded>()
        val failed = parsed.facts
            .filterIndexed { index, _ -> results[index] is MemorySaveResult.NotPersisted }
            .map { it.text }

        if (created.isEmpty() && merged.isEmpty() && superseded.isEmpty()) {
            return MemoryTurnOutcome.NotPersisted(parsed.language)
        }
        return MemoryTurnOutcome.Saved(
            language = parsed.language,
            created = created,
            merged = merged,
            failed = failed,
            superseded = superseded.map { it.item },
            replaced = superseded.map { it.replaced },
        )
    }
}
