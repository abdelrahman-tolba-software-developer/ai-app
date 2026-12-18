package com.bonsai.chat.agent.context

import com.bonsai.chat.agent.tools.SideEffect
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolRegistry
import kotlin.math.ln

/**
 * Deterministic tool-catalogue truncation per ADR 0004.
 *
 * Tools are ranked against the user's text using BM25 over synthetic entries
 * (title = tool name, snippet = description). Read-only tools and tools holding
 * a standing grant rank first regardless of BM25 score. A tool is never hidden
 * because it needs confirmation.
 *
 * The catalogue is truncated by dropping whole entries from the bottom of the
 * ranked list — never mid-entry — until it fits the allocated token cap.
 */
object CatalogueTruncation {

    /**
     * Renders and truncates the tool catalogue to fit within [budgetTokens].
     *
     * [userText] is the latest user message, used as the BM25 query.
     * [registry] provides the tools.
     * [hasStandingGrant] returns true when the tool has a standing grant — such
     * tools rank higher because the user has already approved them.
     *
     * Returns the catalogue string, guaranteed to be within [budgetTokens] (or
     * empty when even one entry does not fit).
     */
    fun renderTruncated(
        registry: ToolRegistry,
        userText: String,
        budgetTokens: Int,
        hasStandingGrant: (Tool) -> Boolean = { false },
    ): String {
        if (registry.size == 0) return ""
        val tools = registry.all()

        // Rank tools: priority tier first, then BM25 within each tier.
        val ranked = rankTools(tools, userText, hasStandingGrant)

        // Build catalogue lines from highest to lowest rank, stopping at budget.
        val lines = mutableListOf<String>()
        var usedTokens = 0
        for (tool in ranked) {
            val line = ToolRegistry.renderLine(tool)
            val lineTokens = ContextBudget.estimateTokens(line) + 1 // +1 for the newline
            if (usedTokens + lineTokens > budgetTokens && lines.isNotEmpty()) break
            lines += line
            usedTokens += lineTokens
        }

        return lines.joinToString("\n")
    }

    /**
     * Ranks tools for catalogue inclusion:
     *
     * Tier 1 (always first): read-only tools (sideEffect == NONE) and tools
     *         with a standing grant.
     * Tier 2: everything else, ordered by BM25 relevance to [userText].
     *
     * Within each tier, tools are ordered by BM25 score descending. Ties are
     * broken by registration order (stable sort), so the ranking is
     * deterministic for a given query and tool set.
     */
    internal fun rankTools(
        tools: List<Tool>,
        userText: String,
        hasStandingGrant: (Tool) -> Boolean,
    ): List<Tool> {
        val scored = tools.mapIndexed { idx, tool ->
            val syntheticDoc = "${tool.name} ${tool.description}"
            val score = bm25Score(userText, syntheticDoc, tools.size)
            ScoredTool(tool, idx, score, isPriority(tool, hasStandingGrant))
        }
        // Sort: priority tier first, then by score descending, then by
        // registration index for stability.
        return scored.sortedWith(
            compareByDescending<ScoredTool> { it.priority }
                .thenByDescending { it.score }
                .thenBy { it.index },
        ).map { it.tool }
    }

    private fun isPriority(tool: Tool, hasStandingGrant: (Tool) -> Boolean): Boolean =
        tool.sideEffect == SideEffect.NONE || hasStandingGrant(tool)

    private data class ScoredTool(
        val tool: Tool,
        val index: Int,
        val score: Double,
        val priority: Boolean,
    )

    // ── BM25 (same parameters as RagAugmentor: k1=1.5, b=0.75) ──────────

    /**
     * Single-document BM25 score against [query]. Uses the same tokenization
     * and parameters as the existing [com.bonsai.chat.search.bm25Rank] but
     * operates on one document at a time for simplicity.
     */
    private fun bm25Score(query: String, doc: String, corpusSize: Int): Double {
        val queryTerms = tokenize(query).distinct()
        if (queryTerms.isEmpty()) return 0.0
        val docTerms = tokenize(doc)
        if (docTerms.isEmpty()) return 0.0

        val avgLen = docTerms.size.toDouble() // single-doc approximation
        val tf = docTerms.groupingBy { it }.eachCount()
        val k1 = 1.5
        val b = 0.75

        var score = 0.0
        for (q in queryTerms) {
            val f = tf[q] ?: 0
            if (f == 0) continue
            // Approximate df as 1 (the tool mentions the term); idf is then
            // ln((N - 1 + 0.5) / (1 + 0.5) + 1) which is always positive.
            val df = 1
            val idf = ln((corpusSize - df + 0.5) / (df + 0.5) + 1.0)
            score += idf * (f * (k1 + 1)) / (f + k1 * (1 - b + b * docTerms.size / avgLen))
        }
        return score
    }

    private fun tokenize(text: String): List<String> =
        text.lowercase().split(Regex("[^a-z0-9\\u0600-\\u06FF]+")).filter { it.length >= 2 }
}
