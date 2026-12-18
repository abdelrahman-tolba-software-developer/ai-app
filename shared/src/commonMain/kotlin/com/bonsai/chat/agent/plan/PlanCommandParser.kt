package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.memory.FoldedText
import com.bonsai.chat.agent.memory.MemoryText

/** What the Plan Command parser made of a user turn. */
sealed interface PlanCommandParseResult {

    /**
     * No form matched, or the only match was the loose disambiguation form with
     * nothing parked to answer. Either way the turn goes to the model unchanged:
     * an unresolved command falls through rather than being guessed.
     */
    data object NotACommand : PlanCommandParseResult

    /**
     * One resolved Plan Command. [ordinal] is a 1-based position read from the
     * capture (a digit in either set, or an ordinal word in either language);
     * [reference] is the user's own unfolded wording when the capture named no
     * position ("the maps one", "Ahmed Mansour").
     */
    data class Command(
        val intent: PlanIntent,
        val language: PlanLanguage,
        val ordinal: Int? = null,
        val reference: String? = null,
    ) : PlanCommandParseResult
}

/** [PlanLanguage] as the [ResponseLanguage] every answer sentence is rendered in. */
fun PlanLanguage.toResponseLanguage(): ResponseLanguage =
    if (this == PlanLanguage.ARABIC) ResponseLanguage.ARABIC else ResponseLanguage.ENGLISH

/**
 * The deterministic Plan Command parser (ticket 19).
 *
 * It is a direct copy of the `MemoryCommandParser` idiom: detect the language by
 * script, strip politeness, fold, then try the user's language forms first and
 * the other language's second, so a form can never exist in one language only.
 * It never asks the model anything — whether a turn is a continue, a status
 * query, an outcome query, a cancel, a skip or an answer to a parked
 * clarification is decided here, by anchored patterns over the folded message,
 * and by nothing else.
 *
 * A message that matches only the loose disambiguation form is still returned as
 * a [PlanCommandParseResult.Command]; it is the **router** that falls through when no
 * clarification is parked, because only the router can see the parked records.
 */
class PlanCommandParser {

    fun parse(rawMessage: String): PlanCommandParseResult {
        val trimmed = rawMessage.trim()
        if (trimmed.isEmpty()) return PlanCommandParseResult.NotACommand

        val language = if (MemoryText.looksArabic(trimmed)) {
            PlanLanguage.ARABIC
        } else {
            PlanLanguage.ENGLISH
        }

        val folded = FoldedText.of(stripPoliteness(trimmed))
        if (folded.folded.isBlank()) return PlanCommandParseResult.NotACommand

        // The user's own language first, then the other: both lists are always
        // tried, so a form can never exist in one language only.
        val order = if (language == PlanLanguage.ARABIC) ARABIC_FIRST else ENGLISH_FIRST

        for (candidate in order) {
            for (form in PlanIntentTable.formsFor(candidate)) {
                val match = form.match.matchEntire(folded.folded) ?: continue
                val group = match.groups[1]
                // A literal form (continue, status, outcome, cancel) captures
                // nothing; a skip or disambiguation form captures its tail, from
                // which an ordinal or a reference is read.
                return if (group == null) {
                    PlanCommandParseResult.Command(form.intent, language)
                } else {
                    val ordinal = PlanIntentTable.ordinalOf(group.value)
                    val reference = folded.original(group.range.first, group.range.last + 1)
                        .trim(*EDGE_PUNCTUATION)
                        .trim()
                        .ifEmpty { null }
                    PlanCommandParseResult.Command(form.intent, language, ordinal, reference)
                }
            }
        }
        return PlanCommandParseResult.NotACommand
    }

    /** Strips the politeness prefix and hands back the original remainder. */
    private fun stripPoliteness(message: String): String {
        val folded = FoldedText.of(message)
        val prefix = PlanIntentTable.politenessPrefixLength(folded.folded)
        if (prefix <= 0) return message
        return folded.original(prefix, folded.folded.length).trim().ifEmpty { message }
    }

    private companion object {
        val ENGLISH_FIRST = listOf(PlanLanguage.ENGLISH, PlanLanguage.ARABIC)
        val ARABIC_FIRST = listOf(PlanLanguage.ARABIC, PlanLanguage.ENGLISH)

        val EDGE_PUNCTUATION = charArrayOf(
            ' ', '\t', '\n', '\r', '.', ',', '!', '?', '؟', '،', ':', ';',
        )
    }
}
