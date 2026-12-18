package com.bonsai.chat.agent.memory

/**
 * The intent a Memory Command expresses. `SAVE` is the only intent this ticket
 * owns; forget and inspect arrive with their own tickets and slot into the same
 * table without touching the parser's shape.
 */
enum class MemoryIntent { SAVE }

/** The language an instruction was written in, and therefore the language of its refusal. */
enum class MemoryLanguage { ENGLISH, ARABIC }

/**
 * One anchored form of one intent in one language.
 *
 * [resolvable] captures the fact to store. [instructionShaped] is the same form
 * with nothing to capture — "remember that", "save this address" — which is how
 * the parser tells "not a memory command" apart from "a memory command I
 * cannot resolve". The two are always written together, in both languages, so a
 * form can never exist in one language only.
 */
data class MemoryForm(
    val intent: MemoryIntent,
    val language: MemoryLanguage,
    val id: String,
    val resolvable: Regex,
    val instructionShaped: Regex,
)

/**
 * The one intent table. Every form exists twice — once per language, in the
 * same order, with the same anchors, the same capture group and the same
 * refusal behaviour — rather than as an English matcher with an Arabic patch.
 *
 * Declaration order is precedence, and it is identical in both languages.
 *
 * Pattern sources are written in natural orthography and folded with
 * [MemoryText.fold] when the table is built, exactly as the incoming message
 * is folded before matching. That is what guarantees a diacritic, a tatweel or
 * an alef variant in either the pattern or the message can never desync them.
 */
object MemoryIntentTable {

    /** Optional separator a user may type after the verb. */
    private const val SEP = "[,،:]?"

    /**
     * Optional adverbs between the verb and the fact — "remember always that…",
     * "لا تنسَ أبداً أن…". The same set in both languages, so an adverb can
     * never make a form parse in one language and not the other.
     */
    private const val ADV = "(?: (?:always|never|just|also|please|دائما|أبدا|جدا|فقط|أيضا))*"

    private const val EN_THAT = "(?: that)?"
    private const val AR_THAT = "(?: أن)?"

    private const val EN_SAVE_NOUNS = "(?: address| number| note| task| place)?"
    private const val AR_SAVE_NOUNS = "(?: العنوان| الرقم| الملاحظة| المهمة| المكان)?"

    private fun regex(source: String): Regex = Regex(MemoryText.fold(source))

    private fun form(
        language: MemoryLanguage,
        id: String,
        verb: String,
    ): MemoryForm = MemoryForm(
        intent = MemoryIntent.SAVE,
        language = language,
        id = id,
        resolvable = regex("^$verb$ADV (.+)$"),
        instructionShaped = regex("^$verb$ADV$"),
    )

    /** English save forms, in precedence order. */
    private val englishForms: List<MemoryForm> = listOf(
        form(MemoryLanguage.ENGLISH, "save.remember", "remember$SEP$EN_THAT"),
        form(
            MemoryLanguage.ENGLISH,
            "save.save",
            "save$SEP(?: this| that)?$EN_SAVE_NOUNS",
        ),
        form(
            MemoryLanguage.ENGLISH,
            "save.dont_forget",
            "(?:don'?t|do not) forget$SEP$EN_THAT",
        ),
        form(MemoryLanguage.ENGLISH, "save.note", "note$SEP that"),
        form(MemoryLanguage.ENGLISH, "save.keep_in_mind", "keep in mind$SEP$EN_THAT"),
    )

    /** Arabic save forms, same intents in the same order. */
    private val arabicForms: List<MemoryForm> = listOf(
        form(MemoryLanguage.ARABIC, "save.tadhakkar", "تذكر$SEP$AR_THAT"),
        form(
            MemoryLanguage.ARABIC,
            "save.ahfadh",
            "احفظ(?: لي)?(?: هذا| هذه)?$AR_SAVE_NOUNS",
        ),
        form(MemoryLanguage.ARABIC, "save.la_tansa", "لا تنس(?:ي)?$SEP$AR_THAT"),
        form(MemoryLanguage.ARABIC, "save.sajjil", "سجل$SEP$AR_THAT"),
        form(MemoryLanguage.ARABIC, "save.da_fi_iatibarik", "ضع في اعتبارك$SEP$AR_THAT"),
    )

    /** Every form of every intent, English first, then Arabic. */
    val forms: List<MemoryForm> = englishForms + arabicForms

    /** The forms of one language, in precedence order. */
    fun formsFor(language: MemoryLanguage): List<MemoryForm> =
        if (language == MemoryLanguage.ENGLISH) englishForms else arabicForms

    /**
     * Politeness prefixes stripped before matching: English "please", "can you",
     * "could you", "hey"; Arabic "من فضلك", "لو سمحت", "ممكن", "يا".
     */
    private val politeness: Regex = regex(
        "^(?:(?:please|can you|could you|hey|من فضلك|لو سمحت|ممكن|يا)$SEP )+",
    )

    /** The fold-safe prefix; [MemoryCommandParser] maps it back to source text. */
    internal fun politenessPrefixLength(folded: String): Int =
        politeness.find(folded)?.range?.last?.plus(1) ?: 0
}
