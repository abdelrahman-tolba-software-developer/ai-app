package com.bonsai.chat.agent.memory

/**
 * Deterministic text folding for the memory layer.
 *
 * Everything the Memory Command parser matches, and every duplicate key the
 * Memory Store compares, goes through here — so an Arabic spelling variant
 * that differs only by alef form, teh marbuta, alef maqsura, tatweel,
 * diacritics or Arabic-Indic digits can never change a parse or split one fact
 * into two items.
 *
 * Nothing here is model-driven and nothing here is language-detection by
 * heuristics beyond script: [looksArabic] only asks whether the message
 * contains Arabic script, which is what decides the language a refusal is
 * written in.
 */
object MemoryText {

    private const val TATWEEL = '\u0640'

    /** Tashkeel plus the Quranic annotation marks; all stripped before matching. */
    private val DIACRITIC_RANGES = listOf('\u064B'..'\u065F', '\u0670'..'\u0670', '\u06D6'..'\u06ED')

    /** Arabic, Arabic Supplement, Arabic Presentation Forms A and B. */
    private val ARABIC_RANGES = listOf('\u0600'..'\u06FF', '\u0750'..'\u077F', '\uFB50'..'\uFDFF', '\uFE70'..'\uFEFF')

    fun isArabicChar(c: Char): Boolean = ARABIC_RANGES.any { c in it }

    /** True when the message contains Arabic script — the refusal-language decision. */
    fun looksArabic(text: String): Boolean = text.any(::isArabicChar)

    /**
     * One character folded, or null when the character is dropped entirely.
     *
     * Folds Arabic-Indic and Extended Arabic-Indic digits to ASCII, alef
     * variants to bare alef, teh marbuta to heh, alef maqsura to yeh, drops
     * tatweel and diacritics, and lowercases everything else.
     */
    fun foldChar(c: Char): Char? = when {
        c == TATWEEL -> null
        DIACRITIC_RANGES.any { c in it } -> null
        c in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
        c in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
        c == '\u0623' || c == '\u0625' || c == '\u0622' || c == '\u0671' -> '\u0627'
        c == '\u0629' -> '\u0647'
        c == '\u0649' -> '\u064A'
        // typographic apostrophes, so "don't" written on a phone still matches
        c == '\u2018' || c == '\u2019' -> '\''
        else -> c.lowercaseChar()
    }

    /** [foldChar] over a whole string. Whitespace is left alone; see [FoldedText]. */
    fun fold(input: String): String {
        val out = StringBuilder(input.length)
        for (c in input) foldChar(c)?.let(out::append)
        return out.toString()
    }

    /**
     * The duplicate-comparison key: folded, lowercased, punctuation stripped
     * and whitespace collapsed. Two saves with the same key are the same fact.
     */
    fun dedupKey(text: String): String {
        val out = StringBuilder(text.length)
        for (c in fold(text)) {
            when {
                c.isLetterOrDigit() -> out.append(c)
                c.isWhitespace() -> out.append(' ')
                else -> Unit // punctuation is stripped, not replaced
            }
        }
        return out.toString().split(' ').filter(String::isNotEmpty).joinToString(" ")
    }

    /** Word tokens of a folded string, punctuation kept so patterns can see it. */
    fun tokens(text: String): List<String> =
        text.split(' ').map(String::trim).filter(String::isNotEmpty)
}

/**
 * A folded, whitespace-normalised view of one message that can still hand back
 * the original characters for a captured span.
 *
 * Folding is lossy — diacritics and tatweel disappear — so a naive
 * `substring` on the folded string would store folded text as the Memory Item
 * and quietly rewrite what the user said. This keeps the index of the original
 * character each folded character came from, so a capture is always read back
 * from the source text.
 */
internal class FoldedText private constructor(
    private val source: String,
    val folded: String,
    private val origin: IntArray,
) {
    /** The original characters behind [start] until [endExclusive] in [folded]. */
    fun original(start: Int, endExclusive: Int): String {
        if (start < 0 || endExclusive > folded.length || endExclusive <= start) return ""
        val from = origin[start]
        val to = origin[endExclusive - 1] + 1
        return source.substring(from, to)
    }

    companion object {
        /** Trimmed, folded and whitespace-collapsed; empty spans collapse to nothing. */
        fun of(source: String): FoldedText {
            val folded = StringBuilder(source.length)
            val origin = ArrayList<Int>(source.length)
            for (i in source.indices) {
                val mapped = MemoryText.foldChar(source[i]) ?: continue
                if (mapped.isWhitespace()) {
                    if (folded.isEmpty() || folded.last() == ' ') continue
                    folded.append(' ')
                    origin.add(i)
                } else {
                    folded.append(mapped)
                    origin.add(i)
                }
            }
            if (folded.isNotEmpty() && folded.last() == ' ') {
                folded.deleteCharAt(folded.length - 1)
                origin.removeAt(origin.size - 1)
            }
            return FoldedText(source, folded.toString(), origin.toIntArray())
        }
    }
}
