package com.bonsai.chat.agent.contacts

import com.bonsai.chat.agent.AgentDecision
import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.AgentPreTurnHook
import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.memory.MemoryText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What one user turn did to a parked contacts pick. */
sealed interface ContactPickOutcome {

    /** Nothing was parked, so there was no question to answer. */
    data object NothingParked : ContactPickOutcome

    /** The turn was not an answer to the parked question; the park expires. */
    data object NotAnAnswer : ContactPickOutcome

    /** The user named exactly one option, by ordinal or by name. */
    data class Resolved(
        val option: ContactPickOption,
        val language: ResponseLanguage,
    ) : ContactPickOutcome

    /** The reply looked like an answer but named nobody (or several); still parked. */
    data class Unresolved(val language: ResponseLanguage) : ContactPickOutcome
}

/** The one user-facing sentence for an outcome, or null when there is nothing to say. */
fun ContactPickOutcome.notice(): String? = when (this) {
    ContactPickOutcome.NothingParked, ContactPickOutcome.NotAnAnswer -> null
    is ContactPickOutcome.Resolved -> ContactsPhrases.pickResolvedNotice(option.displayName, language)
    is ContactPickOutcome.Unresolved -> ContactsPhrases.pickUnresolvedNotice(language)
}

/**
 * The pre-turn hook that resolves a parked contacts disambiguation.
 *
 * The Agent Turn parks the numbered list here through [park] the moment a
 * lookup matched several people; the next user turn answers it. Three rules
 * carry the behaviour, the same ones the memory layer's parked forget follows:
 *
 *  - **The pick is the user's.** Resolution is [ContactPickParser] — an
 *    ordinal or an exact name, deterministic, never the model and never a
 *    guess. Several options named, or an ordinal outside the list, leaves the
 *    question parked and says so.
 *  - **The records are language-neutral.** A disambiguation parked from an
 *    English turn can be answered in Arabic and the other way round; only the
 *    notice is written in the language of the answer.
 *  - **A resolved pick does nothing by itself.** It is recorded on [resolved]
 *    — the seam a later dial tool consumes — and the notice claims no action
 *    beyond noting who the user means.
 *
 * It is registered on [AgentGate], which is the only way it is reached: with
 * the assistant off the gate runs no hook, so a parked question is never
 * resolved behind the switch. A turn that is not an answer simply expires the
 * park: a lookup changed nothing, so dropping it destroys nothing.
 */
class ContactPickHook(
    private val gate: AgentGate,
    private val onNotice: (String) -> Unit = {},
) : AgentPreTurnHook {

    private val _pending = MutableStateFlow<ContactPickList?>(null)

    /** The parked numbered list, if a lookup matched several people. */
    val pending: StateFlow<ContactPickList?> = _pending.asStateFlow()

    private val _resolved = MutableStateFlow<ContactPickOption?>(null)

    /**
     * The contact the user picked from a parked list, or null when no
     * disambiguation has been answered this session. This is the resolved
     * candidate a later tool — the dial hand-off — consumes; it is never
     * chosen on the user's behalf.
     */
    val resolved: StateFlow<ContactPickOption?> = _resolved.asStateFlow()

    /** Parks the numbered list an ambiguous lookup produced. */
    fun park(list: ContactPickList) {
        _pending.value = list
        _resolved.value = null
    }

    override suspend fun onUserTurn(userText: String) {
        val decision = gate.runSuspending("contacts.pick") { resolve(userText) }
        if (decision is AgentDecision.Ran) decision.value.notice()?.let(onNotice)
    }

    /** One turn against the parked question, exposed for tests. */
    fun resolve(userText: String): ContactPickOutcome {
        val parked = _pending.value ?: return ContactPickOutcome.NothingParked
        val language = if (MemoryText.looksArabic(userText)) {
            ResponseLanguage.ARABIC
        } else {
            ResponseLanguage.ENGLISH
        }
        return when (val pick = ContactPickParser.parse(userText, parked.options)) {
            is ContactPickResult.Chosen -> {
                _pending.value = null
                _resolved.value = pick.option
                ContactPickOutcome.Resolved(pick.option, language)
            }
            // It looks like an answer but names nobody on the list: the
            // question stays parked and nothing is chosen.
            ContactPickResult.Unresolved -> ContactPickOutcome.Unresolved(language)
            // Not an answer at all. The parked question simply expires:
            // nothing was done with any contact, so dropping it destroys nothing.
            ContactPickResult.NotAPick -> {
                _pending.value = null
                ContactPickOutcome.NotAnAnswer
            }
        }
    }
}
