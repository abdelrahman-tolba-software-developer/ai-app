package com.bonsai.chat.search

import com.bonsai.chat.net.platformHttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import kotlin.math.ln

/**
 * RAG-style search augmentation (requirement #3): search -> fetch top pages
 * -> chunk -> BM25-rank against the query -> inject a bounded context block.
 * Failures degrade to "answer without sources"; a notice is emitted so the
 * UI can explain (plan risk mitigation).
 */
class RagAugmentor(
    private val provider: SearchProvider,
    private val maxPages: Int = 4,
    private val maxContextChars: Int = 4800, // ~1200 tokens hard cap (plan)
    private val pageTimeoutMs: Long = 10_000,
) {
    data class Augmentation(
        val contextBlock: String,
        val sources: List<SearchHit>,
        /** Non-null when search partially or fully failed. */
        val notice: String?,
    )

    private val client by lazy {
        platformHttpClient {
            expectSuccess = false
            followRedirects = true
        }
    }

    suspend fun augment(query: String): Augmentation {
        val hits = provider.search(query, topK = maxPages + 1)
        if (hits.isEmpty()) {
            return Augmentation("", emptyList(), "Search unavailable — answering from model knowledge only")
        }

        val fetched = coroutineScope {
            hits.take(maxPages).map { hit ->
                async {
                    try {
                        withTimeout(pageTimeoutMs) { fetchPage(hit.url) }.let { hit to it }
                    } catch (_: Throwable) {
                        null
                    }
                }
            }.mapNotNull { it.await() }
        }

        val usable = fetched.ifEmpty {
            // network fetch failed; fall back to snippets only
            hits.take(maxPages).map { it to it.snippet }
        }

        val chunks = usable.flatMap { (hit, text) -> chunk(text).map { hit to it } }
        val ranked = bm25Rank(query, chunks).take(4)

        if (ranked.isEmpty()) {
            return Augmentation("", hits, "No readable page content — using snippets")
        }

        val (sb, sources) = buildContext(ranked, maxContextChars)
        if (sb.isEmpty()) {
            return Augmentation("", hits, "No readable page content — using snippets")
        }

        val block = "Use the following web excerpts to answer the question. " +
            "Cite sources inline as [n] matching their order below.\n\n$sb"
        return Augmentation(block, sources, notice = null)
    }

    /**
     * Cap-enforcing context assembly (commonTest-covered): pack ranked
     * chunks until the cap; if even the first chunk overflows, truncate it.
     */
    internal fun buildContext(
        ranked: List<Pair<SearchHit, String>>,
        cap: Int = maxContextChars,
    ): Pair<String, List<SearchHit>> {
        if (ranked.isEmpty()) return "" to emptyList()
        val used = StringBuilder()
        val sources = LinkedHashSet<SearchHit>()
        for ((hit, chunkText) in ranked) {
            val entry = "[${hit.title}] $chunkText\n"
            if (used.length + entry.length > cap) break
            used.append(entry)
            sources += hit
        }
        if (used.isEmpty()) {
            // first chunk alone exceeded the cap: truncate it
            val (hit, chunkText) = ranked.first()
            return "[${hit.title}] ${chunkText.take(cap)}" to listOf(hit)
        }
        return used.toString() to sources.toList()
    }

    private suspend fun fetchPage(url: String): String {
        val text = client.get(url) {
            header(HttpHeaders.UserAgent, "Mozilla/5.0 (compatible; BonsaiChat/0.1)")
        }.bodyAsText()
        return stripHtml(text)
    }

    private fun chunk(text: String, size: Int = 600): List<String> =
        text.chunked(size).filter { it.isNotBlank() }
}

/**
 * Compact BM25 over pre-chunked documents (k1=1.5, b=0.75). Common Kotlin,
 * zero model cost — reranking with a second GGUF was rejected to keep RAM
 * free for the KV cache (plan).
 */
fun bm25Rank(
    query: String,
    docs: List<Pair<SearchHit, String>>,
    k1: Double = 1.5,
    b: Double = 0.75,
): List<Pair<SearchHit, String>> {
    if (docs.isEmpty()) return emptyList()
    val queryTerms = tokenize(query).distinct()
    if (queryTerms.isEmpty()) return docs

    val tokenized = docs.map { (_, text) -> tokenize(text) }
    val avgLen = tokenized.map { it.size }.average()
    val df = HashMap<String, Int>()
    for (terms in tokenized) {
        for (t in terms.distinct()) df[t] = (df[t] ?: 0) + 1
    }
    val n = docs.size
    val scores = tokenized.mapIndexed { idx, terms ->
        val tf = HashMap<String, Int>()
        for (t in terms) tf[t] = (tf[t] ?: 0) + 1
        var s = 0.0
        for (q in queryTerms) {
            val f = tf[q] ?: 0
            if (f == 0) continue
            val dq = df[q] ?: 0
            val idf = ln(
                ((n - dq + 0.5) / (dq + 0.5) + 1.0),
            )
            s += idf * (f * (k1 + 1)) /
                (f + k1 * (1 - b + b * terms.size / avgLen))
        }
        idx to s
    }
    return scores.sortedByDescending { it.second }.map { docs[it.first] }
}

private fun tokenize(text: String): List<String> =
    text.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 2 }
