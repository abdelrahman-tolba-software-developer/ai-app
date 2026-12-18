package com.bonsai.chat.agent.memory

/** Why a Memory Command was refused. Both reasons exist in both languages. */
enum class RefusalReason { UNRESOLVED, SECRET }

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
 * registered on the gate. It never asks the model anything: whether to save is
 * decided here, by anchored patterns over the trimmed message in English and
 * Arabic, and by nothing else.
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
                return resolve(captured, language, trimmed)
            }
        }
        for (candidate in order) {
            for (form in MemoryIntentTable.formsFor(candidate)) {
                if (form.instructionShaped.matches(folded.folded)) {
                    return refused(RefusalReason.UNRESOLVED, language)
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
            RefusalReason.SECRET -> when (language) {
                MemoryLanguage.ENGLISH ->
                    "That looks like a password or an access token, so I did not save it. " +
                        "Nothing was stored."
                MemoryLanguage.ARABIC ->
                    "يبدو أن هذا يحتوي على كلمة مرور أو رمز وصول، لذلك لم أحفظه. " +
                        "لم يتم تخزين أي شيء."
            }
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
