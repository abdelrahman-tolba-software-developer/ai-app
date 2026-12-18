package com.bonsai.chat.agent.memory

/**
 * Which stored items a forget instruction is actually about.
 *
 * The rule is deliberately conjunctive and token-level: a term matches an item
 * only when **every** significant token of the term is present as a token of
 * the item. That is what keeps "forget what I told you about my manager" from
 * deleting a fact that merely shares one word with it — a forget that removes
 * more than was asked is worse than one that removes less, because the extra
 * removal is invisible until the user notices it is gone.
 *
 * Tokens are compared on the normalised form [MemoryText.dedupKey] produces, so
 * punctuation, case, Arabic spelling variants and Arabic-Indic digits can never
 * change which items a forget matches. Two tokens are the same token when
 * [MemoryCategories.tokenMatches] says so in either direction, which is the
 * same deterministic article / proclitic / suffix rule the category tables
 * already use — no fuzzy matching, no stemming, no model.
 *
 * Function words and unspecific words carry no meaning here: a forget whose
 * every token is one of them ("forget about it", "انسَ هذا") names nothing, and
 * the parser refuses it rather than matching everything.
 */
internal object MemoryForgetMatching {

    // Declared first: object initialisers run in declaration order, so a set
    // built from a list declared later would read an uninitialised field.
    private val ENGLISH = listOf(
        "the", "a", "an", "my", "your", "our", "their", "his", "her", "its",
        "this", "that", "these", "those", "it", "them", "him", "me", "you", "us",
        "we", "i", "what", "which", "who", "whom", "about", "of", "for", "in",
        "on", "at", "to", "from", "with", "and", "or", "but", "please", "all",
        "any", "everything", "anything", "something", "nothing", "thing", "things",
        "stuff", "info", "information", "data", "memory", "memories", "saved",
        "remember", "remembered", "told", "said", "know", "there", "here", "now",
        "then", "is", "are", "was", "were", "be", "been", "do", "does", "did",
        "have", "has", "had", "can", "could", "would", "should", "will", "not",
        "no", "yes", "very", "just", "also", "too", "always", "never",
    )

    private val ARABIC = listOf(
        "من", "إلى", "على", "في", "عن", "مع", "هذا", "هذه", "ذلك", "تلك",
        "ما", "كل", "أي", "شيء", "أشياء", "أمور", "أنا", "أنت", "هو", "هي",
        "هم", "نحن", "لي", "لك", "له", "لها", "و", "أو", "ثم", "لكن",
        "لو", "سمحت", "فضلك", "تذكر", "تتذكر", "أخبرتك", "قلت", "ذكرى", "ذكريات",
        "الذاكرة", "ذاكرة", "محفوظ", "محفوظات", "الآن", "هنا", "هناك", "كان", "كانت",
        "يكون", "تكون", "هل", "لا", "نعم", "جدا", "فقط", "أيضا", "به", "بها",
        "لهم", "دائما", "أبدا",
    )

    /**
     * Words that can never identify a stored fact, in both languages at equal
     * coverage. Written in natural orthography and folded at construction, so a
     * spelling variant of a function word is still recognised as one.
     */
    private val insignificant: Set<String> = (ENGLISH + ARABIC).map(MemoryText::fold).toSet()

    /** Normalised word tokens of any text. */
    fun tokensOf(text: String): List<String> =
        MemoryText.dedupKey(text).split(' ').filter(String::isNotEmpty)

    /** The tokens of [text] that can identify a stored fact. */
    fun significantTokens(text: String): List<String> = tokensOf(text).filterNot { it in insignificant }

    /** True when the text names nothing a forget could act on. */
    fun isVague(text: String): Boolean = significantTokens(text).isEmpty()

    /** True when every significant token of [term] is a token of the item's text. */
    fun matches(item: MemoryItem, term: String): Boolean {
        val query = significantTokens(term)
        if (query.isEmpty()) return false
        val stored = tokensOf(item.text)
        if (stored.isEmpty()) return false
        return query.all { wanted ->
            stored.any { token ->
                MemoryCategories.tokenMatches(token, wanted) || MemoryCategories.tokenMatches(wanted, token)
            }
        }
    }

    /** Every item any of the [terms] is about, in the order they were given. */
    fun candidates(items: List<MemoryItem>, terms: List<String>): List<MemoryItem> =
        items.filter { item -> terms.any { term -> matches(item, term) } }
}
