package com.bonsai.chat.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RagAugmentorTest {

    private class FakeProvider(private val hits: List<SearchHit>) : SearchProvider {
        override val name = "fake"
        override suspend fun search(query: String, topK: Int) = hits.take(topK)
    }

    private fun hit(title: String, url: String = "https://example.invalid/$title") =
        SearchHit(title = title, url = url, snippet = "")

    @Test
    fun contextCapNeverExceeded() {
        val augmentor = RagAugmentor(FakeProvider(emptyList()), maxContextChars = 120)
        val ranked = listOf(
            hit("A") to "x".repeat(100),
            hit("B") to "y".repeat(100),
            hit("C") to "z".repeat(100),
        )
        val (block, sources) = augmentor.buildContext(ranked, cap = 120)
        assertTrue(block.length <= 120, "cap breached: ${block.length}")
        assertEquals(1, sources.size) // only the first entry fits
    }

    @Test
    fun oversizedFirstChunkIsTruncatedNotDropped() {
        val augmentor = RagAugmentor(FakeProvider(emptyList()))
        val ranked = listOf(hit("BIG") to "q".repeat(500))
        val (block, sources) = augmentor.buildContext(ranked, cap = 100)
        assertEquals(1, sources.size)
        assertTrue(block.length <= "[] ".length + 100 + "BIG".length)
        assertTrue(block.startsWith("[BIG]"))
    }

    @Test
    fun emptyRankedProducesEmptyBlock() {
        val augmentor = RagAugmentor(FakeProvider(emptyList()))
        val (block, sources) = augmentor.buildContext(emptyList(), cap = 100)
        assertEquals("", block)
        assertTrue(sources.isEmpty())
    }

    @Test
    fun searchFailureDegradesWithNotice() = kotlinx.coroutines.test.runTest {
        val failing = FakeProvider(emptyList())
        val augmentor = RagAugmentor(failing)
        val result = augmentor.augment("anything")
        assertEquals("", result.contextBlock)
        assertTrue(result.sources.isEmpty())
        assertTrue(result.notice.orEmpty().contains("Search unavailable"))
    }

    @Test
    fun bm25RanksRelevantChunkFirst() {
        val h = hit("doc")
        val docs = listOf(
            h to "unrelated cooking recipe with flour and eggs",
            h to "llama.cpp quantized inference runs on-device Metal GPU",
            h to "weather forecast tomorrow rain",
        )
        val ranked = bm25Rank("quantized inference metal", docs)
        assertTrue(ranked.first().second.contains("quantized"))
    }

    @Test
    fun bm25EmptyInputsSafe() {
        assertTrue(bm25Rank("query", emptyList()).isEmpty())
        // no usable query terms -> original order preserved
        val docs = listOf(hit("a") to "!!", hit("b") to "??")
        assertEquals(2, bm25Rank("!?.", docs).size)
    }
}
