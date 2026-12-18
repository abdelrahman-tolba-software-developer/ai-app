package com.bonsai.chat.agent.memory

/**
 * The subject of a fact: the text before its first copula.
 *
 * "my manager is Ahmed" has the subject `my manager`; the corrected
 * "my manager is Sara" has the same subject and a different rest, which is
 * exactly the condition the Memory Store supersedes on. Anything looser than
 * that — a shared word, a similar phrase — is left to the user in the
 * inspector, because fuzzy merging deletes facts the user wanted.
 *
 * The splitter set is written as **pairs**: one English word and the Arabic
 * word that plays the same role. That keeps the two languages one-to-one by
 * construction rather than by convention, and covers every word the spec names
 * (`is`, `are`, `was`, `were`, `that`, `to`; `هو`, `هي`, `أنّ`, `أن`, `إلى`)
 * — `أنّ` and `أن` fold to the same token through [MemoryText.foldChar].
 */
internal object MemorySubjects {

    /** One splitter in both languages; the pair is never split up. */
    private val pairs: List<Pair<String, String>> = listOf(
        "is" to "هو",
        "are" to "هي",
        "was" to "كان",
        "were" to "كانت",
        "that" to "أن",
        "to" to "إلى",
    )

    /** The English half of every pair, for the parity assertions. */
    val english: List<String> = pairs.map { it.first }

    /** The Arabic half of every pair, for the parity assertions. */
    val arabic: List<String> = pairs.map { it.second }

    private val folded: Set<String> = (english + arabic).map(MemoryText::fold).toSet()

    /**
     * Correction markers as token runs, longest first.
     *
     * "remember that actually my manager is Sara" names the subject `my
     * manager`, not `actually my manager`: the marker is the wording of the
     * instruction, never part of what the fact is about. Without this a user
     * who corrects a fact the natural way — "actually …" — would get a second
     * item sitting beside the first, which is exactly what supersede exists to
     * prevent. The markers are normalised the same way the subject tokens are,
     * so a punctuation difference can never make one fail to match.
     */
    private val correctionMarkers: List<List<String>> =
        MemoryCategories.correctionMarkers.folded
            .map { phrase -> MemoryText.dedupKey(phrase).split(' ').filter(String::isNotEmpty) }
            .filter(List<String>::isNotEmpty)
            .sortedByDescending(List<String>::size)

    /**
     * The normalised subject of [text], or null when the text has no copula or
     * nothing before it — in which case there is nothing to supersede on.
     */
    fun subjectOf(text: String): String? {
        val tokens = MemoryText.dedupKey(text).split(' ').filter(String::isNotEmpty)
        val index = tokens.indexOfFirst { it in folded }
        if (index <= 0) return null
        val subject = tokens.take(index).toMutableList()
        while (true) {
            val marker = correctionMarkers.firstOrNull { run ->
                run.size <= subject.size && run.indices.all { offset -> subject[offset] == run[offset] }
            } ?: break
            repeat(marker.size) { subject.removeAt(0) }
        }
        return subject.joinToString(" ").ifBlank { null }
    }
}
