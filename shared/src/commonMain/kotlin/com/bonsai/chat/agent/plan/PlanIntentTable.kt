package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.memory.MemoryText

/**
 * The intent a Plan Command expresses (ticket 19).
 *
 * Six intents, all answered from persisted execution records — never from chat
 * history and never from the model. [DISAMBIGUATE] is the loosest and sits last
 * in precedence, so a real command always wins over a bare ordinal or name that
 * only makes sense as an answer to a parked clarification.
 */
enum class PlanIntent { CONTINUE, STATUS, OUTCOME, CANCEL, SKIP, DISAMBIGUATE }

/**
 * The language a Plan Command was written in, and therefore the language of its
 * answer. The per-feature language enum the memory and schedule tables use, so
 * the plan table follows the same idiom rather than inventing one.
 */
enum class PlanLanguage { ENGLISH, ARABIC }

/**
 * One anchored form of one intent in one language.
 *
 * [match] is matched against the whole folded message ([Regex.matchEntire]);
 * group 1, when present, is the tail an ordinal or a reference is read from
 * ("skip **step 2**", "**the second one**"). Declaration order is precedence and
 * is identical in both languages, and every English form has exactly one Arabic
 * counterpart under the same [id] capturing the same intent — a parity table
 * `PlanCommandParityTest` pins.
 */
data class PlanForm(
    val intent: PlanIntent,
    val language: PlanLanguage,
    val id: String,
    val match: Regex,
)

/** One ordinal word in one language, and the number it means. */
data class OrdinalWord(
    val language: PlanLanguage,
    val id: String,
    val text: String,
    val value: Int,
)

/**
 * The one Plan Command intent table. Every form exists twice — once per
 * language, in the same order, under the same id, with the same capture shape —
 * rather than as an English matcher with an Arabic patch, exactly like
 * `MemoryIntentTable` and `ScheduleIntentTable`.
 *
 * Every text is written in natural orthography and folded with [MemoryText.fold]
 * when the table is built, just as the incoming message is folded before
 * matching. That is what guarantees a diacritic, a tatweel, an alef variant or an
 * Arabic-Indic digit in either the table or the message can never desync them —
 * so "٢" and "2", "أكمل" and "أَكْمِل", resolve to the same intent.
 */
object PlanIntentTable {

    private fun regex(source: String): Regex = Regex(MemoryText.fold(source))

    private fun form(intent: PlanIntent, language: PlanLanguage, id: String, source: String) =
        PlanForm(intent, language, id, regex(source + TRAILING_PUNCTUATION))

    /** Optional separator a user may type after the verb. */
    private const val SEP = "[,،:]?"

    /**
     * Sentence punctuation a phone appends after a command, allowed at the end of
     * every form. "continue." has to mean the same thing as "continue": the
     * anchored literal forms would otherwise miss it and the catch-all
     * disambiguation form would swallow it, turning an order into an answer.
     */
    private const val TRAILING_PUNCTUATION = "[\\.!?،؛؟]*"

    /**
     * English forms, in precedence order: the specific literal commands first,
     * the loose disambiguation last. Each has exactly one Arabic counterpart
     * below, under the same id, in the same position.
     */
    private val englishForms: List<PlanForm> = listOf(
        form(PlanIntent.CONTINUE, PlanLanguage.ENGLISH, "continue.continue", "continue$SEP"),
        form(PlanIntent.CONTINUE, PlanLanguage.ENGLISH, "continue.carry_on", "carry on"),
        form(PlanIntent.CONTINUE, PlanLanguage.ENGLISH, "continue.resume", "resume"),
        form(PlanIntent.CONTINUE, PlanLanguage.ENGLISH, "continue.keep_going", "keep going"),

        form(PlanIntent.STATUS, PlanLanguage.ENGLISH, "status.whats_left", "what'?s left"),
        form(PlanIntent.STATUS, PlanLanguage.ENGLISH, "status.what_steps", "what steps are left"),
        form(PlanIntent.STATUS, PlanLanguage.ENGLISH, "status.what_doing", "what are you doing"),
        form(PlanIntent.STATUS, PlanLanguage.ENGLISH, "status.status", "status"),

        form(PlanIntent.OUTCOME, PlanLanguage.ENGLISH, "outcome.did_you_send", "did you send the message"),
        form(PlanIntent.OUTCOME, PlanLanguage.ENGLISH, "outcome.did_it_work", "did it work"),
        form(PlanIntent.OUTCOME, PlanLanguage.ENGLISH, "outcome.what_happened", "what happened"),

        form(PlanIntent.CANCEL, PlanLanguage.ENGLISH, "cancel.cancel", "cancel"),
        form(PlanIntent.CANCEL, PlanLanguage.ENGLISH, "cancel.stop_the_rest", "stop the rest"),
        form(PlanIntent.CANCEL, PlanLanguage.ENGLISH, "cancel.cancel_remaining", "cancel the remaining steps"),

        form(PlanIntent.SKIP, PlanLanguage.ENGLISH, "skip.skip", "skip$SEP (.+)"),

        // The loosest form, last in precedence: any remaining message is read as a
        // possible answer to a parked clarification ("the second one", "2",
        // "Ahmed Mansour"). [ordinalOf] pulls a position out of the capture, or
        // leaves it as a name; the router falls through when nothing is parked.
        form(PlanIntent.DISAMBIGUATE, PlanLanguage.ENGLISH, "disambiguate.answer", "(.+)"),
    )

    /** Arabic forms, the same intents in the same order as [englishForms]. */
    private val arabicForms: List<PlanForm> = listOf(
        form(PlanIntent.CONTINUE, PlanLanguage.ARABIC, "continue.continue", "تابع$SEP"),
        form(PlanIntent.CONTINUE, PlanLanguage.ARABIC, "continue.carry_on", "أكمل"),
        form(PlanIntent.CONTINUE, PlanLanguage.ARABIC, "continue.resume", "كمّل"),
        form(PlanIntent.CONTINUE, PlanLanguage.ARABIC, "continue.keep_going", "واصل"),

        form(PlanIntent.STATUS, PlanLanguage.ARABIC, "status.whats_left", "ما المتبقي"),
        form(PlanIntent.STATUS, PlanLanguage.ARABIC, "status.what_steps", "ما الخطوات المتبقية"),
        form(PlanIntent.STATUS, PlanLanguage.ARABIC, "status.what_doing", "ماذا تفعل"),
        form(PlanIntent.STATUS, PlanLanguage.ARABIC, "status.status", "الحالة"),

        form(PlanIntent.OUTCOME, PlanLanguage.ARABIC, "outcome.did_you_send", "هل أرسلت الرسالة"),
        form(PlanIntent.OUTCOME, PlanLanguage.ARABIC, "outcome.did_it_work", "هل نجحت"),
        form(PlanIntent.OUTCOME, PlanLanguage.ARABIC, "outcome.what_happened", "ماذا حدث"),

        form(PlanIntent.CANCEL, PlanLanguage.ARABIC, "cancel.cancel", "ألغِ"),
        form(PlanIntent.CANCEL, PlanLanguage.ARABIC, "cancel.stop_the_rest", "أوقف الباقي"),
        form(PlanIntent.CANCEL, PlanLanguage.ARABIC, "cancel.cancel_remaining", "ألغِ الخطوات المتبقية"),

        form(PlanIntent.SKIP, PlanLanguage.ARABIC, "skip.skip", "تخطَّ$SEP (.+)"),

        form(PlanIntent.DISAMBIGUATE, PlanLanguage.ARABIC, "disambiguate.answer", "(.+)"),
    )

    /** Every form, English first, then Arabic. */
    val forms: List<PlanForm> = englishForms + arabicForms

    /** The forms of one language, in precedence order. */
    fun formsFor(language: PlanLanguage): List<PlanForm> =
        if (language == PlanLanguage.ENGLISH) englishForms else arabicForms

    private fun ordinal(language: PlanLanguage, id: String, text: String, value: Int) =
        OrdinalWord(language, id, MemoryText.fold(text), value)

    /**
     * English ordinal words. A bare digit needs no word — [MemoryText.fold] maps
     * both digit sets to ASCII, and the parser reads a digit run directly.
     */
    private val englishOrdinals: List<OrdinalWord> = listOf(
        ordinal(PlanLanguage.ENGLISH, "ord.1", "first", 1),
        ordinal(PlanLanguage.ENGLISH, "ord.2", "second", 2),
        ordinal(PlanLanguage.ENGLISH, "ord.3", "third", 3),
        ordinal(PlanLanguage.ENGLISH, "ord.4", "fourth", 4),
        ordinal(PlanLanguage.ENGLISH, "ord.5", "fifth", 5),
        ordinal(PlanLanguage.ENGLISH, "ord.6", "sixth", 6),
        ordinal(PlanLanguage.ENGLISH, "ord.7", "seventh", 7),
        ordinal(PlanLanguage.ENGLISH, "ord.8", "eighth", 8),
        ordinal(PlanLanguage.ENGLISH, "ord.9", "ninth", 9),
        ordinal(PlanLanguage.ENGLISH, "ord.10", "tenth", 10),
        ordinal(PlanLanguage.ENGLISH, "ord.11", "eleventh", 11),
        ordinal(PlanLanguage.ENGLISH, "ord.12", "twelfth", 12),
    )

    /** Arabic ordinal words, the same values in the same order. */
    private val arabicOrdinals: List<OrdinalWord> = listOf(
        ordinal(PlanLanguage.ARABIC, "ord.1", "الأول", 1),
        ordinal(PlanLanguage.ARABIC, "ord.2", "الثاني", 2),
        ordinal(PlanLanguage.ARABIC, "ord.3", "الثالث", 3),
        ordinal(PlanLanguage.ARABIC, "ord.4", "الرابع", 4),
        ordinal(PlanLanguage.ARABIC, "ord.5", "الخامس", 5),
        ordinal(PlanLanguage.ARABIC, "ord.6", "السادس", 6),
        ordinal(PlanLanguage.ARABIC, "ord.7", "السابع", 7),
        ordinal(PlanLanguage.ARABIC, "ord.8", "الثامن", 8),
        ordinal(PlanLanguage.ARABIC, "ord.9", "التاسع", 9),
        ordinal(PlanLanguage.ARABIC, "ord.10", "العاشر", 10),
        ordinal(PlanLanguage.ARABIC, "ord.11", "الحادي عشر", 11),
        ordinal(PlanLanguage.ARABIC, "ord.12", "الثاني عشر", 12),
    )

    /** Every ordinal word, both languages. A reply may come in the other language. */
    val ordinals: List<OrdinalWord> = englishOrdinals + arabicOrdinals

    /**
     * Reads an ordinal from a folded span: a digit run (either digit set, already
     * folded to ASCII) or one of the ordinal words above, in either language, so
     * a clarification parked in one language can be answered in the other. Null
     * when the span names no position — a free reference or a name.
     */
    fun ordinalOf(foldedSpan: String): Int? {
        val span = foldedSpan.trim().lowercase()
        // A multi-word ordinal ("الحادي عشر") is a single table entry but several
        // whitespace-separated tokens, so it can only be recognised from the span
        // as a whole. Read token by token it would never match, leaving the two
        // highest declared ordinals unreachable.
        ordinals.firstOrNull { it.text == span.trim(*EDGE_PUNCTUATION) }?.let { return it.value }
        val tokens = MemoryText.tokens(span)
        for (token in tokens) {
            val cleaned = token.trim(*EDGE_PUNCTUATION)
            if (cleaned.isEmpty()) continue
            if (cleaned.all { it.isDigit() }) {
                cleaned.toIntOrNull()?.let { return it }
                continue
            }
            ordinals.firstOrNull { it.text == cleaned }?.let { return it.value }
        }
        return null
    }

    /**
     * Politeness prefixes stripped before matching, the same set the memory and
     * schedule tables use, so a plan command can never be looser or tighter than
     * they are: English "please", "can you", "could you", "hey"; Arabic "من فضلك",
     * "لو سمحت", "ممكن", "يا".
     */
    private val politeness: Regex = regex(
        "^(?:(?:please|can you|could you|hey|من فضلك|لو سمحت|ممكن|يا)$SEP )+",
    )

    /** The fold-safe prefix; the parser maps it back to source text. */
    internal fun politenessPrefixLength(folded: String): Int =
        politeness.find(folded)?.range?.last?.plus(1) ?: 0

    private val EDGE_PUNCTUATION = charArrayOf(
        ' ', '\t', '\n', '\r', '.', ',', '!', '?', '؟', '،', ':', ';',
    )
}
