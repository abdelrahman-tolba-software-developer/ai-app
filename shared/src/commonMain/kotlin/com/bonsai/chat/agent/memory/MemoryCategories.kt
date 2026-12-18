package com.bonsai.chat.agent.memory

/**
 * The bilingual keyword tables that decide a Memory Item's category, importance
 * and provenance.
 *
 * Nothing here asks the model anything. Every table carries an English and an
 * Arabic entry set of equal coverage, and both sides are matched against the
 * same folded text, so a fact written in either language is filed the same way.
 *
 * **Precedence**, highest first:
 *  1. `CONTACTS` — a person word *and* a name-like token, the only rule that
 *     needs two conditions, so it wins over a stray location or profile word.
 *  2. `LOCATIONS` — a location keyword.
 *  3. `USER_PROFILE` — a preference keyword.
 *  4. `TASKS` — a task keyword, or a date preposition with a date word.
 *  5. `CONTEXT` — everything else.
 */
object MemoryCategories {

    /** One keyword table: the same coverage in English and in Arabic. */
    data class BilingualKeywords(val english: List<String>, val arabic: List<String>) {
        /**
         * Every keyword folded, plus — for an Arabic keyword whose teh marbuta
         * was folded to heh — the spelling it takes when a possessive suffix
         * attaches: "زوجة" is written "زوجتي" for "my wife", and the parser has
         * to find the first from the second without a morphological analyser.
         */
        val folded: List<String> = (english + arabic)
            .map(MemoryText::fold)
            .flatMap { keyword ->
                if (keyword.endsWith(TEH_MARBUTA_FOLDED)) {
                    listOf(keyword, keyword.dropLast(1) + TEH)
                } else {
                    listOf(keyword)
                }
            }

        private companion object {
            const val TEH_MARBUTA_FOLDED = 'ه'
            const val TEH = 'ت'
        }
    }

    val locations = BilingualKeywords(
        english = listOf(
            "address", "street", "place", "home", "house", "work",
            "office", "city", "country", "road", "apartment",
        ),
        arabic = listOf(
            "عنوان", "شارع", "مكان", "بيت", "منزل", "عمل",
            "مكتب", "مدينة", "دولة", "طريق", "شقة",
        ),
    )

    val personWords = BilingualKeywords(
        english = listOf(
            "manager", "colleague", "wife", "husband", "brother", "sister",
            "mother", "father", "friend", "doctor", "boss", "son",
            "daughter", "uncle", "aunt", "cousin", "neighbour",
        ),
        arabic = listOf(
            "مدير", "زميل", "زوجة", "زوج", "أخ", "أخت",
            "أم", "أب", "صديق", "طبيب", "رئيس", "ابن",
            "ابنة", "عم", "خالة", "قريب", "جار",
        ),
    )

    val profileWords = BilingualKeywords(
        english = listOf(
            "prefer", "prefers", "preferred", "favourite", "favorite",
            "usually", "always", "normally", "rather",
        ),
        arabic = listOf(
            "أفضل", "مفضل", "مفضلة", "عادة", "دائما",
            "غالبا", "أرغب", "أميل", "اعتدت",
        ),
    )

    val taskWords = BilingualKeywords(
        english = listOf(
            "need to", "must", "have to", "should", "task",
            "due", "deadline", "reminder", "remind me",
        ),
        arabic = listOf(
            "أحتاج", "يجب", "لازم", "ينبغي", "مهمة",
            "موعد", "موعد نهائي", "تذكير", "ذكرني",
        ),
    )

    val dateWords = BilingualKeywords(
        english = listOf(
            "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
            "tomorrow", "today", "tonight",
            "next week", "next month", "next year",
            "january", "february", "march", "april", "may", "june",
            "july", "august", "september", "october", "november", "december",
        ),
        arabic = listOf(
            "الاثنين", "الثلاثاء", "الأربعاء", "الخميس", "الجمعة", "السبت", "الأحد",
            "غدا", "اليوم", "الليلة",
            "الأسبوع القادم", "الشهر القادم", "السنة القادمة",
            "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
            "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر",
        ),
    )

    val datePrepositions = BilingualKeywords(
        english = listOf("by", "before"),
        arabic = listOf("قبل", "بحلول"),
    )

    /** Words that raise importance to 5: the user said this one is absolute. */
    val absolutenessMarkers = BilingualKeywords(
        english = listOf("always", "never", "important", "essential", "critical", "must always"),
        arabic = listOf("دائما", "أبدا", "مهم", "ضروري", "أساسي", "حرج"),
    )

    /** Words that make a save a correction of something stated earlier. */
    val correctionMarkers = BilingualKeywords(
        english = listOf("actually", "correction", "i meant", "no wait", "that's wrong", "not anymore"),
        arabic = listOf("في الواقع", "تصحيح", "أقصد", "لا بل", "هذا خطأ", "ليس بعد الآن"),
    )

    /** Copulas: the word a name typically follows. */
    val copulas = BilingualKeywords(
        english = listOf("is", "are", "was", "were", "named", "called"),
        arabic = listOf("هو", "هي", "اسمه", "اسمها", "اسم", "يدعى"),
    )

    /** Every table, for the parity assertions and for keyword exclusion. */
    val allTables: List<BilingualKeywords> = listOf(
        locations, personWords, profileWords, taskWords, dateWords,
        datePrepositions, absolutenessMarkers, correctionMarkers, copulas,
    )

    /** Closed-class words that can never be a name, folded. */
    private val CLOSED_CLASS = listOf(
        "my", "the", "a", "an", "is", "are", "was", "were", "be", "to", "of", "and", "or",
        "but", "i", "me", "you", "your", "his", "her", "our", "their", "for", "in", "on",
        "at", "with", "from", "by", "that", "this", "it", "its", "not", "no", "do", "does",
        "did", "please", "remember", "save", "note", "keep", "mind", "don't", "dont",
        "forget", "want", "as", "so", "if", "then", "than", "he", "she", "they", "we",
        "him", "them", "us", "who", "what", "when", "where", "which", "will", "would",
        "can", "could", "about", "into", "over", "under", "next", "last", "new", "old",
        "very", "just", "also", "too", "he", "hey",
        "من", "الي", "على", "في", "عن", "مع", "هذا", "هذه", "ذلك", "تلك", "ان", "انا",
        "انت", "هو", "هي", "هم", "نحن", "لي", "لك", "له", "لها", "ما", "لا", "و", "او",
        "ثم", "لكن", "كل", "بعض", "جدا", "ايضا", "فقط", "الان", "هنا", "هناك", "عند",
        "لدي", "عندي", "اريد", "قبل", "بعد", "اليوم", "غدا", "الليلة", "الاسبوع",
        "الشهر", "السنه", "القادم", "القادمه", "تذكر", "احفظ", "سجل", "ضع", "اعتبارك",
        "تنس", "تنسي", "فضلك", "سمحت", "ممكن", "يا", "شخص", "شخصا", "اسمه", "اسمها",
    )

    /** A keyword, or any word of a multi-word keyword, folded. */
    private val keywordTokens: Set<String> =
        allTables.flatMap { it.folded }.flatMap { it.split(' ') }.toSet()

    private val stopwords: Set<String> = CLOSED_CLASS.map(MemoryText::fold).toSet() + keywordTokens

    /** Arabic possessive and pronoun suffixes, longest first. */
    private val arabicSuffixes = listOf("هما", "كما", "هم", "هن", "ها", "نا", "كم", "ي", "ك", "ه")

    /** Single-letter Arabic proclitics: "ب", "ل", "و", "ف", "ك". */
    private val proclitics = charArrayOf('ب', 'ل', 'و', 'ف', 'ك')

    private val englishSuffixes = listOf("'s", "es", "s")

    private val punctuation = charArrayOf('.', ',', '!', '?', '؟', '،', ':', ';', '\'', '"')

    /**
     * One token against one folded keyword.
     *
     * Arabic is matched after peeling the definite article, a single-letter
     * proclitic and a possessive suffix, because "مديري", "بالمكان" and "زوجتي"
     * must all find their keyword without a morphological analyser. A medial
     * substring match is deliberately *not* accepted: "إمكانية" contains
     * "مكان", and filing it as a location would be a wrong fact rather than a
     * missed one.
     */
    internal fun tokenMatches(token: String, keyword: String): Boolean {
        if (token == keyword) return true
        if (englishSuffixes.any { token.length - it.length >= 2 && token.removeSuffix(it) == keyword }) {
            return true
        }
        val candidates = buildList {
            add(token)
            add(token.removePrefix("ال"))
            if (token.length > 2 && token[0] in proclitics) {
                val stripped = token.substring(1)
                add(stripped)
                add(stripped.removePrefix("ال"))
            }
        }
        return candidates.any { candidate ->
            candidate == keyword ||
                arabicSuffixes.any { suffix ->
                    candidate.length - suffix.length >= 2 &&
                        candidate.removeSuffix(suffix) == keyword
                }
        }
    }

    private fun anyTokenMatches(tokens: List<String>, table: BilingualKeywords): Boolean =
        tokens.any { token -> table.folded.any { keyword -> tokenMatches(token, keyword) } }

    private fun anyPhraseMatches(paddedFolded: String, table: BilingualKeywords): Boolean =
        table.folded.any { keyword -> paddedFolded.contains(" $keyword ") }

    private fun mentions(paddedFolded: String, tokens: List<String>, table: BilingualKeywords): Boolean =
        anyPhraseMatches(paddedFolded, table) || anyTokenMatches(tokens, table)

    private fun tokenize(original: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (raw in original.split(' ', '\t', '\n', '\r')) {
            val stripped = raw.trim(*punctuation)
            val folded = MemoryText.fold(stripped)
            if (folded.isBlank()) continue
            out += stripped to folded
        }
        return out
    }

    /**
     * True when the text names a person: a capitalised Latin word, or an Arabic
     * word sitting next to a person word or a copula. Neither may itself be a
     * keyword or a function word.
     */
    fun hasName(originalText: String): Boolean {
        val pairs = tokenize(originalText)
        val folded = pairs.map { it.second }
        for (i in pairs.indices) {
            val (source, token) = pairs[i]
            if (token in stopwords || token.length < 2) continue
            val latinName = source.first().isUpperCase() &&
                source.all { it.isLetter() || it == '\'' || it == '-' }
            val adjacent = (i > 0 && isPersonOrCopula(folded[i - 1])) ||
                (i + 1 < folded.size && isPersonOrCopula(folded[i + 1]))
            val arabicName = MemoryText.looksArabic(source) && adjacent && token.length >= 3
            if (latinName || arabicName) return true
        }
        return false
    }

    private fun isPersonOrCopula(token: String): Boolean =
        personWords.folded.any { tokenMatches(token, it) } ||
            copulas.folded.any { tokenMatches(token, it) }

    /** Folded text with a space on both ends, so a phrase match is a plain `contains`. */
    private fun padded(originalText: String): String =
        " " + MemoryText.fold(originalText).split(' ').filter(String::isNotEmpty).joinToString(" ") + " "

    private fun foldedTokens(originalText: String): List<String> = tokenize(originalText).map { it.second }

    private fun mentions(originalText: String, table: BilingualKeywords): Boolean =
        mentions(padded(originalText), foldedTokens(originalText), table)

    /** The category this fact belongs to, from the keyword tables alone. */
    fun infer(originalText: String): MemoryCategory {
        val tokens = foldedTokens(originalText)
        if (anyTokenMatches(tokens, personWords) && hasName(originalText)) return MemoryCategory.CONTACTS
        if (mentions(originalText, locations)) return MemoryCategory.LOCATIONS
        if (mentions(originalText, profileWords)) return MemoryCategory.USER_PROFILE
        val dateAnchored = anyTokenMatches(tokens, datePrepositions) &&
            mentions(originalText, dateWords)
        if (mentions(originalText, taskWords) || dateAnchored) return MemoryCategory.TASKS
        return MemoryCategory.CONTEXT
    }

    /** 3 by default, 5 when the text carries an absoluteness marker. */
    fun importance(originalText: String): Int =
        if (mentions(originalText, absolutenessMarkers)) {
            MemoryItem.MAX_IMPORTANCE
        } else {
            MemoryItem.DEFAULT_IMPORTANCE
        }

    /** A correction when the instruction itself corrects an earlier statement. */
    fun provenance(originalText: String): MemoryProvenance =
        if (mentions(originalText, correctionMarkers)) {
            MemoryProvenance.USER_CORRECTION
        } else {
            MemoryProvenance.USER_EXPLICIT
        }
}
