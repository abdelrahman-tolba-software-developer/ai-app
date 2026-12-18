package com.bonsai.chat.agent.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The retrieval ordering, asserted as a pure function over a list of items.
 *
 * `MemoryRetrieval.rank` is handed `MemoryStore.live()` in production, so these
 * tests build the candidate list directly and check the three guarantees the
 * spec names: BM25 relevance, an importance weight over it, a recency tiebreak
 * when relevance is equal, and the capped always-included user-profile baseline
 * that leads the result whether or not the query mentions it.
 */
class MemoryRetrievalTest {

    // ---- relevance -------------------------------------------------------

    @Test
    fun anItemTheQueryNeverMentionsIsNotPulledInByRelevance() {
        val live = listOf(
            context("m_coffee", "prefers dark roast coffee", recency = 100),
            context("m_tea", "prefers green tea", recency = 200),
        )

        val ranked = MemoryRetrieval.rank("coffee", live)

        assertEquals(listOf("m_coffee"), ranked.map { it.id }, "only the matching fact is relevant")
    }

    @Test
    fun anEmptyLiveListRanksToNothing() {
        assertEquals(emptyList(), MemoryRetrieval.rank("coffee", emptyList()))
    }

    // ---- the importance weight ------------------------------------------

    @Test
    fun atEqualRelevanceTheMoreImportantFactRanksFirst() {
        // Identical text and identical recency, so BM25 and the tiebreaks are
        // equal and only the importance weight can decide the order.
        val live = listOf(
            context("m_low", "prefers dark mode", recency = 1_000, importance = 1),
            context("m_high", "prefers dark mode", recency = 1_000, importance = 5),
        )

        val ranked = MemoryRetrieval.rank("dark mode", live)

        assertEquals(listOf("m_high", "m_low"), ranked.map { it.id }, "importance 5 outranks importance 1")
    }

    // ---- the recency tiebreak -------------------------------------------

    @Test
    fun atEqualRelevanceAndImportanceTheMoreRecentlyConfirmedFactRanksFirst() {
        val live = listOf(
            context("m_old", "prefers dark mode", recency = 100),
            context("m_new", "prefers dark mode", recency = 500),
        )

        val ranked = MemoryRetrieval.rank("dark mode", live)

        assertEquals(listOf("m_new", "m_old"), ranked.map { it.id }, "the recently confirmed fact wins the tie")
    }

    @Test
    fun aRestatedFactOutranksAnIdenticalOneStatedLongAgo() {
        // Same creation date, but one was restated recently: recency is the
        // later of creation and last confirmation, so the restated fact leads.
        val live = listOf(
            MemoryItem(
                id = "m_stale",
                text = "prefers dark mode",
                categories = listOf(MemoryCategory.CONTEXT),
                importance = 3,
                createdAtMs = 100,
                lastConfirmedAtMs = 100,
            ),
            MemoryItem(
                id = "m_fresh",
                text = "prefers dark mode",
                categories = listOf(MemoryCategory.CONTEXT),
                importance = 3,
                createdAtMs = 100,
                lastConfirmedAtMs = 900,
            ),
        )

        val ranked = MemoryRetrieval.rank("dark mode", live)

        assertEquals(listOf("m_fresh", "m_stale"), ranked.map { it.id })
    }

    // ---- the always-included profile baseline ---------------------------

    @Test
    fun theProfileBaselineLeadsEvenWhenTheQueryMatchesNothing() {
        val live = listOf(
            context("m_coffee", "prefers dark roast coffee", recency = 100),
            profile("m_name", "my name is Layla", recency = 200),
        )

        val ranked = MemoryRetrieval.rank("zzzz qqqq", live)

        assertEquals(listOf("m_name"), ranked.map { it.id }, "a profile fact is carried whether or not it is mentioned")
    }

    @Test
    fun theProfileBaselineLeadsAheadOfRelevanceMatches() {
        val live = listOf(
            context("m_coffee", "prefers dark roast coffee", recency = 100),
            profile("m_name", "my name is Layla", recency = 50),
        )

        val ranked = MemoryRetrieval.rank("coffee", live)

        assertEquals(listOf("m_name", "m_coffee"), ranked.map { it.id }, "the profile leads, the match follows")
    }

    @Test
    fun atMostEightProfileItemsAreAlwaysIncluded() {
        val live = (1..10).map { i -> profile("m_p$i", "profile fact number $i", recency = i.toLong() * 100) }

        val ranked = MemoryRetrieval.rank("", live)

        assertEquals(MemoryRetrieval.MAX_ALWAYS_PROFILE, ranked.size, "the always-included set is capped at eight")
        assertEquals(8, MemoryRetrieval.MAX_ALWAYS_PROFILE)
    }

    @Test
    fun theProfileCapKeepsTheMostImportantNotTheMostRecent() {
        val live = buildList {
            // One old but absolute fact...
            add(profile("m_important", "my name is Layla", recency = 10, importance = 5))
            // ...eight middling fillers, more recent...
            (1..8).forEach { i -> add(profile("m_f$i", "filler fact $i", recency = i.toLong() * 100 + 100, importance = 3)) }
            // ...and one recent but low-importance fact that must lose the last slot.
            add(profile("m_trivial", "sometimes hums", recency = 99_999, importance = 1))
        }

        val ranked = MemoryRetrieval.rank("", live)
        val ids = ranked.map { it.id }

        assertEquals(8, ids.size)
        assertTrue("m_important" in ids, "importance pulls an old fact into the always-set")
        assertTrue("m_trivial" !in ids, "a low-importance fact is dropped even when it is the most recent")
    }

    // ---- helpers --------------------------------------------------------

    private fun context(id: String, text: String, recency: Long, importance: Int = 3) = MemoryItem(
        id = id,
        text = text,
        categories = listOf(MemoryCategory.CONTEXT),
        importance = importance,
        createdAtMs = recency,
        lastConfirmedAtMs = recency,
    )

    private fun profile(id: String, text: String, recency: Long, importance: Int = 3) = MemoryItem(
        id = id,
        text = text,
        categories = listOf(MemoryCategory.USER_PROFILE),
        importance = importance,
        createdAtMs = recency,
        lastConfirmedAtMs = recency,
    )
}
