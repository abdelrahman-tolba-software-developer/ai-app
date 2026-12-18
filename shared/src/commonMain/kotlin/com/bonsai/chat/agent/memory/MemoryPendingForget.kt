package com.bonsai.chat.agent.memory

/**
 * One choice in a parked forget decision.
 *
 * The record is deliberately **language-neutral**: an ordinal, a stored id and
 * the stored text. Nothing about it says which language the user was writing
 * in, so a disambiguation parked in English can be answered in Arabic and the
 * other way round.
 */
data class MemoryForgetCandidate(
    val ordinal: Int,
    val memoryId: String,
    val text: String,
)

/**
 * A forget command that matched several items, parked until the user picks.
 *
 * Nothing has been removed when this exists: the store is untouched and only
 * the numbered list has been produced. The decision lives in memory for the
 * session only — a process death drops it, and dropping it destroys nothing
 * because nothing was deleted.
 */
data class MemoryPendingForget(
    val query: String,
    val candidates: List<MemoryForgetCandidate>,
    val createdAtMs: Long,
)

/** What the user said about a parked forget decision. */
sealed interface MemoryPickResult {

    /** Exactly one candidate was named, by ordinal or by exact text. */
    data class Chosen(val candidate: MemoryForgetCandidate) : MemoryPickResult

    /** It looks like an answer, but it names nothing on the list (or several). */
    data object Unresolved : MemoryPickResult

    /** It is not an answer to the parked question at all; the turn goes on. */
    data object NotAPick : MemoryPickResult
}

/**
 * Resolves a reply to a parked forget decision.
 *
 * Three deterministic forms, in both languages at parity:
 *
 *  - a digit — `2`, `٢` — folded to ASCII before matching;
 *  - an ordinal word — `the second one`, `الثاني` — in both languages, with or
 *    without the definite article;
 *  - an exact run of words that appears in exactly one candidate's text.
 *
 * An ordinal outside the list, or a run of words that appears in several
 * candidates, is [MemoryPickResult.Unresolved] — the decision stays parked and
 * nothing is removed. Anything else is [MemoryPickResult.NotAPick], so an
 * ordinary chat turn never deletes anything by accident.
 */
internal object MemoryPickParser {

    fun parse(message: String, candidates: List<MemoryForgetCandidate>): MemoryPickResult {
        if (candidates.isEmpty()) return MemoryPickResult.NotAPick
        val tokens = MemoryForgetMatching.tokensOf(message)
        if (tokens.isEmpty() || tokens.size > MAX_TOKENS) return MemoryPickResult.NotAPick

        val ordinals = tokens.mapNotNull { token -> ordinalOf(token) }
        if (ordinals.isNotEmpty()) {
            // An ordinal answer must be an ordinal and nothing else: a sentence
            // that merely contains "second" is a new instruction, not a pick.
            val stray = tokens.filter { token -> ordinalOf(token) == null && token !in FILLER }
            if (stray.isNotEmpty() || ordinals.size > 1) return MemoryPickResult.NotAPick
            val chosen = candidates.firstOrNull { it.ordinal == ordinals.single() }
            return if (chosen == null) MemoryPickResult.Unresolved else MemoryPickResult.Chosen(chosen)
        }

        // A text pick has to be a real name, not a one-word acknowledgement
        // that happens to appear inside a stored fact.
        if (tokens.size == 1 && tokens.single().length < MIN_SINGLE_TOKEN) return MemoryPickResult.NotAPick

        val matches = candidates.filter { candidate -> containsRun(candidate.text, tokens) }
        return when (matches.size) {
            0 -> MemoryPickResult.NotAPick
            1 -> MemoryPickResult.Chosen(matches.single())
            else -> MemoryPickResult.Unresolved
        }
    }

    /** The 1-based ordinal a token names, or null when it names none. */
    private fun ordinalOf(token: String): Int? {
        if (token.isNotEmpty() && token.all(Char::isDigit)) return token.toIntOrNull()
        return ORDINALS[token]
    }

    /** True when [tokens] appear as one contiguous run inside [text]. */
    private fun containsRun(text: String, tokens: List<String>): Boolean {
        val stored = MemoryForgetMatching.tokensOf(text)
        if (tokens.size > stored.size) return false
        for (start in 0..(stored.size - tokens.size)) {
            if ((0 until tokens.size).all { offset -> stored[start + offset] == tokens[offset] }) return true
        }
        return false
    }

    private const val MAX_TOKENS = 6
    private const val MIN_SINGLE_TOKEN = 3

    // Declared before the maps that read them: object initialisers run in
    // declaration order, so a map built from a list declared later would read
    // an uninitialised field.
    private val ENGLISH_ORDINALS = listOf(
        "first", "second", "third", "fourth", "fifth",
        "sixth", "seventh", "eighth", "ninth", "tenth",
    )

    private val ARABIC_ORDINALS = listOf(
        "الأول", "الثاني", "الثالث", "الرابع", "الخامس",
        "السادس", "السابع", "الثامن", "التاسع", "العاشر",
    )

    private val ORDINALS: Map<String, Int> = buildMap {
        ENGLISH_ORDINALS.forEachIndexed { index, word ->
            put(MemoryText.fold(word), index + 1)
            put(MemoryText.fold("${index + 1}${suffixOf(index + 1)}"), index + 1)
        }
        ARABIC_ORDINALS.forEachIndexed { index, word ->
            val folded = MemoryText.fold(word)
            put(folded, index + 1)
            put(folded.removePrefix("ال"), index + 1)
        }
    }

    private fun suffixOf(ordinal: Int): String = when {
        ordinal % 100 in 11..13 -> "th"
        ordinal % 10 == 1 -> "st"
        ordinal % 10 == 2 -> "nd"
        ordinal % 10 == 3 -> "rd"
        else -> "th"
    }

    /** Words allowed beside an ordinal, in both languages. */
    private val FILLER: Set<String> = (
        listOf(
            "the", "one", "ones", "number", "option", "item", "choice", "pick",
            "of", "them", "please", "just", "only", "that", "this", "it",
        ) + listOf(
            "ال", "رقم", "الخيار", "البند", "من", "قائمه", "قائمة", "لو", "سمحت",
            "فضلك", "اختر", "اختار", "هذا", "هذه", "ذلك", "الذي", "التي", "فقط",
        )
        ).map(MemoryText::fold).toSet()
}
