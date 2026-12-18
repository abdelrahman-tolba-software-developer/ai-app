package com.bonsai.chat.agent.memory

/** Why a Memory Command was refused. Every reason exists in both languages. */
enum class RefusalReason { UNRESOLVED, UNRESOLVED_FORGET, SECRET }

/**
 * One fact a Memory Command asks to store, before the store decides whether it
 * is new, a duplicate or a merge.
 */
data class MemoryFact(
    val text: String,
    val category: MemoryCategory,
    val provenance: MemoryProvenance,
    val importance: Int,
)

/** What the parser made of a user turn. */
sealed interface MemoryParseResult {

    /** No pattern matched in either language: the turn goes to the model unchanged. */
    data object NotACommand : MemoryParseResult

    /** An explicit instruction, resolved into one or more facts. */
    data class Save(
        val language: MemoryLanguage,
        val facts: List<MemoryFact>,
    ) : MemoryParseResult

    /**
     * An explicit instruction to forget.
     *
     * [query] is the user's own words, kept unfolded so the answer can quote
     * them back; [terms] are the separate things the instruction is about, in
     * the user's own words too. The store — not the parser — decides what those
     * terms match, how many items that is and whether the turn has to be parked.
     */
    data class Forget(
        val language: MemoryLanguage,
        val query: String,
        val terms: List<String>,
    ) : MemoryParseResult

    /** An instruction that looked like a memory command but could not be stored. */
    data class Refused(
        val reason: RefusalReason,
        val language: MemoryLanguage,
        val message: String,
    ) : MemoryParseResult
}

/**
 * The deterministic Memory Command parser.
 *
 * It runs before inference on every user turn — and only when the opt-in gate
 * is on, because it is reached exclusively through an [com.bonsai.chat.agent.AgentPreTurnHook]
 * registered on the gate. It never asks the model anything: whether to save,
 * and what to forget, is decided here, by anchored patterns over the trimmed
 * message in English and Arabic, and by nothing else.
 *
 * A message that matches no pattern in either language is not a Memory Command.
 * A message that looks like one but cannot be resolved is refused in the
 * language the user wrote in, and nothing is written.
 */
class MemoryCommandParser {

    fun parse(rawMessage: String): MemoryParseResult {
        val trimmed = rawMessage.trim()
        if (trimmed.isEmpty()) return MemoryParseResult.NotACommand

        val language = if (MemoryText.looksArabic(trimmed)) {
            MemoryLanguage.ARABIC
        } else {
            MemoryLanguage.ENGLISH
        }

        val folded = FoldedText.of(stripPoliteness(trimmed))
        if (folded.folded.isBlank()) return MemoryParseResult.NotACommand

        // The user's own language first, then the other: both lists are always
        // tried, so a form can never exist in one language only.
        val order = if (language == MemoryLanguage.ARABIC) ARABIC_FIRST else ENGLISH_FIRST

        for (candidate in order) {
            for (form in MemoryIntentTable.formsFor(candidate)) {
                val match = form.resolvable.matchEntire(folded.folded) ?: continue
                val group = match.groups[1] ?: continue
                val captured = folded.original(group.range.first, group.range.last + 1)
                return when (form.intent) {
                    MemoryIntent.SAVE -> resolve(captured, language, trimmed)
                    MemoryIntent.FORGET -> resolveForget(captured, language)
                }
            }
        }
        for (candidate in order) {
            for (form in MemoryIntentTable.formsFor(candidate)) {
                if (form.instructionShaped.matches(folded.folded)) {
                    val reason = if (form.intent == MemoryIntent.FORGET) {
                        RefusalReason.UNRESOLVED_FORGET
                    } else {
                        RefusalReason.UNRESOLVED
                    }
                    return refused(reason, language)
                }
            }
        }
        return MemoryParseResult.NotACommand
    }

    private fun resolve(
        captured: String,
        language: MemoryLanguage,
        fullMessage: String,
    ): MemoryParseResult {
        val cleaned = cleanCapture(captured)
        // A bare noun — "save this address", "remember that" — is an instruction
        // with nothing to store. Refusing beats inventing a fact from it.
        if (wordCount(cleaned) < MIN_WORDS) return refused(RefusalReason.UNRESOLVED, language)

        if (MemorySecrets.looksLikeSecret(cleaned) ||
            MemorySecrets.looksLikeSecret(MemoryText.fold(cleaned))
        ) {
            return refused(RefusalReason.SECRET, language)
        }

        val clauses = splitClauses(cleaned)
            .filter { wordCount(it) >= MIN_WORDS }
            .ifEmpty { listOf(cleaned) }
        val provenance = MemoryCategories.provenance(fullMessage)
        val facts = clauses.map { clause ->
            MemoryFact(
                text = clause,
                category = MemoryCategories.infer(clause),
                provenance = provenance,
                importance = MemoryCategories.importance(clause),
            )
        }
        return MemoryParseResult.Save(language, facts)
    }

    private fun refused(reason: RefusalReason, language: MemoryLanguage) =
        MemoryParseResult.Refused(reason, language, MemoryPhrases.refusal(reason, language))

    /**
     * What a forget instruction is about.
     *
     * The instruction is split into its separate terms the same way a save is
     * split into its separate facts, so "forget my manager and my address" is
     * two terms rather than one phrase nothing can match. A term that names
     * nothing — every token of it is a function word — is dropped, and an
     * instruction left with no term at all is refused rather than matched
     * against everything.
     */
    private fun resolveForget(captured: String, language: MemoryLanguage): MemoryParseResult {
        val cleaned = cleanCapture(captured)
        val terms = splitClauses(cleaned).filterNot(MemoryForgetMatching::isVague)
        if (terms.isEmpty()) return refused(RefusalReason.UNRESOLVED_FORGET, language)
        return MemoryParseResult.Forget(language, cleaned, terms)
    }

    /** Strips the politeness prefix and hands back the original remainder. */
    private fun stripPoliteness(message: String): String {
        val folded = FoldedText.of(message)
        val prefix = MemoryIntentTable.politenessPrefixLength(folded.folded)
        if (prefix <= 0) return message
        return folded.original(prefix, folded.folded.length).trim().ifEmpty { message }
    }

    /** Drops a leftover complementiser and edge punctuation from a capture. */
    private fun cleanCapture(text: String): String {
        var out = text.trim()
        repeat(2) {
            val folded = FoldedText.of(out)
            val leading = LEADING_COMPLEMENTISER.find(folded.folded) ?: return@repeat
            val rest = folded.original(leading.range.last + 1, folded.folded.length).trim()
            if (rest.isNotEmpty()) out = rest
        }
        return out.trim(*EDGE_PUNCTUATION).trim()
    }

    private fun wordCount(text: String): Int =
        MemoryText.tokens(FoldedText.of(text).folded)
            .count { token -> token.any(Char::isLetterOrDigit) }

    /**
     * Splits one instruction into its separate facts.
     *
     * "Remember that my manager is Ahmed and I prefer WhatsApp" is two facts,
     * not one: the conjunction is a structural marker, never part of a fact.
     * English splits on a standalone "and"; Arabic splits on a standalone و and
     * on the attached و that begins a clause ("وأفضل"), which is why the
     * clause-starting words are listed rather than guessed.
     */
    private fun splitClauses(text: String): List<String> {
        val folded = FoldedText.of(text)
        val tokens = tokensOf(folded.folded)
        if (tokens.isEmpty()) return emptyList()

        val clauses = mutableListOf<MutableList<Token>>()
        var current = mutableListOf<Token>()
        for (token in tokens) {
            val standalone = token.text in STANDALONE_CONNECTORS
            val attachedWaw = token.text.length > 2 &&
                token.text[0] == WAW &&
                token.text.substring(1) in CLAUSE_STARTERS
            when {
                standalone -> {
                    if (current.isNotEmpty()) {
                        clauses += current
                        current = mutableListOf()
                    }
                }
                attachedWaw && current.isNotEmpty() -> {
                    clauses += current
                    current = mutableListOf(token)
                }
                else -> current += token
            }
        }
        if (current.isNotEmpty()) clauses += current

        return clauses
            .map { folded.original(it.first().start, it.last().end).trim(*EDGE_PUNCTUATION).trim() }
            .filter(String::isNotEmpty)
    }

    private data class Token(val text: String, val start: Int, val end: Int)

    private fun tokensOf(folded: String): List<Token> {
        val out = mutableListOf<Token>()
        var i = 0
        while (i < folded.length) {
            while (i < folded.length && folded[i] == ' ') i++
            if (i >= folded.length) break
            var j = i
            while (j < folded.length && folded[j] != ' ') j++
            out += Token(folded.substring(i, j), i, j)
            i = j
        }
        return out
    }

    private companion object {
        const val MIN_WORDS = 2

        const val WAW = 'و'

        val ENGLISH_FIRST = listOf(MemoryLanguage.ENGLISH, MemoryLanguage.ARABIC)
        val ARABIC_FIRST = listOf(MemoryLanguage.ARABIC, MemoryLanguage.ENGLISH)

        val LEADING_COMPLEMENTISER = Regex(MemoryText.fold("^(?:that|أن) "))

        val EDGE_PUNCTUATION = charArrayOf(
            ' ', '\t', '\n', '\r', '.', ',', '!', '?', '؟', '،', ':', ';',
        )

        val STANDALONE_CONNECTORS = setOf("and", "and,", WAW.toString(), "$WAW،")

        /** Folded Arabic words that begin a clause, so an attached و splits before them. */
        val CLAUSE_STARTERS = setOf(
            "ان", "انا", "هو", "هي", "هم", "عندي", "لدي", "احتاج", "يجب", "لازم",
            "افضل", "احب", "اكره", "اريد", "مدير", "زوجي", "زوجتي", "اخي", "اختي",
            "امي", "ابي", "صديقي", "طبيبي", "عنوان", "شارع", "مكان", "بيتي", "منزلي",
            "عملي", "مكتبي", "رقمي", "مهمتي", "ملاحظه", "رقم", "اسمي", "شخص",
        )
    }
}

/**
 * Every user-facing sentence the memory layer produces, in both languages.
 *
 * A refusal is never language-specific: an instruction the parser cannot
 * resolve in English is refused in English, and the same instruction in Arabic
 * is refused in Arabic.
 */
internal object MemoryPhrases {

    fun refusal(reason: RefusalReason, language: MemoryLanguage): String =
        when (reason) {
            RefusalReason.UNRESOLVED -> when (language) {
                MemoryLanguage.ENGLISH ->
                    "I could not tell what to remember from that, so I saved nothing. " +
                        "Say it as \"remember that …\" and I will store exactly that."
                MemoryLanguage.ARABIC ->
                    "لم أتمكن من معرفة ما يجب تذكره، لذلك لم أحفظ شيئًا. " +
                        "اكتبها بصيغة «تذكّر أن …» وسأحفظها كما هي."
            }
            RefusalReason.UNRESOLVED_FORGET -> when (language) {
                MemoryLanguage.ENGLISH ->
                    "I could not tell what to forget from that, so I removed nothing. " +
                        "Name what should go, for example \"forget what I told you about my manager\"."
                MemoryLanguage.ARABIC ->
                    "لم أتمكن من معرفة ما يجب نسيانه، لذلك لم أحذف شيئًا. " +
                        "حدّد ما تريد حذفه، مثل «انسَ ما أخبرتك عن مديري»."
            }
            RefusalReason.SECRET -> when (language) {
                MemoryLanguage.ENGLISH ->
                    "That looks like a password or an access token, so I did not save it. " +
                        "Nothing was stored."
                MemoryLanguage.ARABIC ->
                    "يبدو أن هذا يحتوي على كلمة مرور أو رمز وصول، لذلك لم أحفظه. " +
                        "لم يتم تخزين أي شيء."
            }
        }

    /** One item was tombstoned; it stays recoverable for the retention window. */
    fun forgotten(language: MemoryLanguage, text: String): String = when (language) {
        MemoryLanguage.ENGLISH ->
            "Removed from memory: $text. It stays recoverable for 30 days."
        MemoryLanguage.ARABIC ->
            "تم الحذف من الذاكرة: $text. يبقى قابلًا للاسترجاع لمدة ٣٠ يومًا."
    }

    /**
     * Several items matched. Nothing has been removed: the list is the question,
     * and the ordinals are language-neutral, so the answer may come in the other
     * language.
     */
    fun needsChoice(language: MemoryLanguage, query: String, candidates: List<MemoryForgetCandidate>): String {
        val numbered = candidates.joinToString("\n") { "${it.ordinal}. ${it.text}" }
        return when (language) {
            MemoryLanguage.ENGLISH ->
                "I found ${candidates.size} things saved about \"$query\". " +
                    "Nothing has been removed — reply with a number to choose which one goes:\n$numbered"
            MemoryLanguage.ARABIC ->
                "وجدت ${candidates.size} عناصر محفوظة حول «$query». " +
                    "لم يتم حذف شيء — اختر رقمًا لتحديد ما تريد حذفه:\n$numbered"
        }
    }

    /** Nothing matched: saying so is the whole point, in the user's language. */
    fun nothingSaved(language: MemoryLanguage, query: String): String = when (language) {
        MemoryLanguage.ENGLISH -> "I have nothing saved about \"$query\", so nothing was removed."
        MemoryLanguage.ARABIC -> "لا يوجد لديّ شيء محفوظ حول «$query»، لذلك لم يتم حذف شيء."
    }

    /** The reply looked like a choice but named nothing on the list. */
    fun pickUnresolved(language: MemoryLanguage): String = when (language) {
        MemoryLanguage.ENGLISH ->
            "That does not name one of the choices, so nothing was removed. " +
                "Reply with one of the numbers."
        MemoryLanguage.ARABIC ->
            "هذا لا يطابق أيًا من الخيارات، لذلك لم يتم حذف شيء. اختر أحد الأرقام."
    }

    /** A correction replaced what was stored rather than sitting beside it. */
    fun superseded(language: MemoryLanguage, old: String, new: String): String = when (language) {
        MemoryLanguage.ENGLISH ->
            "That replaces what I had saved: \"$old\" is now \"$new\"."
        MemoryLanguage.ARABIC ->
            "هذا يستبدل ما كان محفوظًا: «$old» صار «$new»."
    }

    fun saved(language: MemoryLanguage, texts: List<String>): String = when (language) {
        MemoryLanguage.ENGLISH -> "Saved to memory: " + texts.joinToString(" · ")
        MemoryLanguage.ARABIC -> "تم الحفظ في الذاكرة: " + texts.joinToString(" · ")
    }

    fun alreadySaved(language: MemoryLanguage, texts: List<String>): String = when (language) {
        MemoryLanguage.ENGLISH -> "Already saved, so I refreshed it: " + texts.joinToString(" · ")
        MemoryLanguage.ARABIC -> "محفوظ مسبقًا، لذلك قمت بتحديثه: " + texts.joinToString(" · ")
    }

    fun notPersisted(language: MemoryLanguage, texts: List<String>): String = when (language) {
        MemoryLanguage.ENGLISH ->
            if (texts.isEmpty()) {
                "I could not write that to memory, so nothing was stored."
            } else {
                "I could not write that to memory, so nothing was stored: " + texts.joinToString(" · ")
            }
        MemoryLanguage.ARABIC ->
            if (texts.isEmpty()) {
                "لم أتمكن من حفظ ذلك في الذاكرة، لذلك لم يتم تخزين أي شيء."
            } else {
                "لم أتمكن من حفظ ذلك في الذاكرة، لذلك لم يتم تخزين أي شيء: " + texts.joinToString(" · ")
            }
    }
}
