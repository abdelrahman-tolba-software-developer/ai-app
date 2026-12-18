package com.bonsai.chat.agent.memory

import kotlin.math.ln

/**
 * Deterministic memory retrieval: the ordering that decides which stored facts
 * reach a turn's memory block.
 *
 * There is no embedding model on device, so retrieval is lexical. It mirrors
 * the BM25 ranker the search package already uses ([com.bonsai.chat.search.bm25Rank])
 * — same `k1`/`b`, same idf shape — rather than inventing a second ranking
 * scheme, with two changes the memory domain needs:
 *
 *  - **The tokenizer folds.** `bm25Rank` splits on `[^a-z0-9]`, which drops
 *    Arabic entirely. Memory items are stored in either language, so tokens go
 *    through [MemoryText.fold] first and are split on anything that is not a
 *    Unicode letter or digit. An Arabic fact is therefore retrievable by an
 *    Arabic query, over the same normalisation the parser and the dedup key use.
 *  - **Ranking carries an importance weight and a recency tiebreak** (spec §
 *    Retrieval): each item's BM25 score over `(title = category, snippet = text)`
 *    is scaled by its importance, and equal scores fall back to the more
 *    recently confirmed item, then to id so the order is total and reproducible.
 *
 * On top of the relevance ordering sits the **always-included set**: at most
 * [MAX_ALWAYS_PROFILE] `USER_PROFILE` items with the highest importance, which
 * are the baseline identity the assistant carries into every turn whether or
 * not the query mentions them. They lead the result; relevance-ranked items
 * follow.
 *
 * This object is pure: it ranks the list it is handed. The caller passes
 * [MemoryStore.live], so a tombstoned or superseded item is never a candidate
 * and can never reach the prompt.
 */
object MemoryRetrieval {

    /** The spec's cap on the always-included user-profile set. */
    const val MAX_ALWAYS_PROFILE: Int = 8

    /** BM25 term-frequency saturation, matching the search ranker. */
    private const val K1: Double = 1.5

    /** BM25 length normalisation, matching the search ranker. */
    private const val B: Double = 0.75

    /**
     * The ordered facts for one turn: the always-included profile baseline
     * first, then every item the query matched by BM25 that is not already in
     * the baseline.
     *
     * [live] must be [MemoryStore.live] — neither tombstoned nor superseded.
     * The result is bounded but not token-capped; sizing to the memory block's
     * share of the Context Budget is the prompt block's job, so this stays a
     * pure ordering.
     */
    fun rank(query: String, live: List<MemoryItem>): List<MemoryItem> {
        if (live.isEmpty()) return emptyList()

        val profile = live
            .filter { MemoryCategory.USER_PROFILE in it.categories }
            .sortedWith(
                compareByDescending<MemoryItem> { it.importance }
                    .thenByDescending { recencyOf(it) }
                    .thenBy { it.id },
            )
            .take(MAX_ALWAYS_PROFILE)

        val scores = bm25(query, live)
        val matched = live
            .filter { (scores[it.id] ?: 0.0) > 0.0 }
            .sortedWith(
                compareByDescending<MemoryItem> { (scores[it.id] ?: 0.0) * importanceWeight(it) }
                    .thenByDescending { recencyOf(it) }
                    .thenBy { it.id },
            )

        val baselineIds = profile.mapTo(LinkedHashSet()) { it.id }
        return profile + matched.filterNot { it.id in baselineIds }
    }

    /**
     * BM25 over `(category, text)` documents, returning a score per item id.
     * An item with no query term in common scores 0 and is left out of the
     * relevance ordering — but it can still appear through the profile baseline.
     */
    private fun bm25(query: String, docs: List<MemoryItem>): Map<String, Double> {
        val queryTerms = tokenize(query).distinct()
        if (queryTerms.isEmpty()) return emptyMap()

        val tokenized = docs.map { tokenize(documentOf(it)) }
        val avgLen = tokenized.map { it.size }.average().takeIf { it > 0.0 } ?: return emptyMap()
        val df = HashMap<String, Int>()
        for (terms in tokenized) {
            for (t in terms.distinct()) df[t] = (df[t] ?: 0) + 1
        }
        val n = docs.size
        val out = HashMap<String, Double>()
        docs.forEachIndexed { index, item ->
            val terms = tokenized[index]
            val tf = HashMap<String, Int>()
            for (t in terms) tf[t] = (tf[t] ?: 0) + 1
            var score = 0.0
            for (q in queryTerms) {
                val f = tf[q] ?: 0
                if (f == 0) continue
                val dq = df[q] ?: 0
                val idf = ln((n - dq + 0.5) / (dq + 0.5) + 1.0)
                score += idf * (f * (K1 + 1)) / (f + K1 * (1 - B + B * terms.size / avgLen))
            }
            out[item.id] = score
        }
        return out
    }

    /**
     * The importance weight a BM25 score is scaled by: 0.6 at importance 1 up
     * to 1.0 at importance 5, so a fact the user marked absolute outranks an
     * equally-matching fact they did not, without ever letting importance alone
     * surface an item the query never mentioned.
     */
    private fun importanceWeight(item: MemoryItem): Double =
        0.5 + 0.5 * (item.importance.coerceIn(MemoryItem.MIN_IMPORTANCE, MemoryItem.MAX_IMPORTANCE)
            .toDouble() / MemoryItem.MAX_IMPORTANCE)

    /** The document BM25 ranks: the category name as title, the fact as snippet. */
    private fun documentOf(item: MemoryItem): String = "${item.category.name} ${item.text}"

    /** Folded, then split on any non-letter-or-digit; short noise tokens dropped. */
    private fun tokenize(text: String): List<String> {
        val folded = MemoryText.fold(text)
        val out = mutableListOf<String>()
        val token = StringBuilder()
        for (c in folded) {
            if (c.isLetterOrDigit()) {
                token.append(c)
            } else {
                if (token.length >= 2) out += token.toString()
                token.setLength(0)
            }
        }
        if (token.length >= 2) out += token.toString()
        return out
    }

    /**
     * How recently an item was touched: the later of its creation and its last
     * confirmation. A merged duplicate refreshes `lastConfirmedAtMs`, so a fact
     * the user restated recently outranks one they stated long ago.
     */
    private fun recencyOf(item: MemoryItem): Long =
        maxOf(item.createdAtMs, item.lastConfirmedAtMs)
}
