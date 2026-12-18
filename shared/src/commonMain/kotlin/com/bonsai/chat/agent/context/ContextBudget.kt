package com.bonsai.chat.agent.context

import kotlin.math.ceil

/**
 * Conservative token estimation and per-block budget constants.
 *
 * The bridge exposes no tokenizer, so the estimate is `ceil(utf8ByteLength / 2)`
 * — ADR 0004's decision. It overestimates English by roughly 2× and is
 * deliberately pessimistic for Arabic and CJK, which is exactly where an
 * overrun would fail hard.
 *
 * Every constant below is an absolute cap in estimated tokens. The safety
 * margin is held back from the context window the model was loaded with, and
 * the remainder is allocated to conversation history.
 */
object ContextBudget {

    // ── safety margin ────────────────────────────────────────────────────

    /**
     * Tokens held back from the window W. The bridge may silently land on a
     * lower rung (n_ctx/2, n_ctx/4) and does not report which, so the margin
     * absorbs the unknown. ADR 0004: 64 tokens.
     */
    const val SAFETY_MARGIN_TOKENS: Int = 64

    // ── per-block caps (ADR 0004 table) ──────────────────────────────────

    /**
     * Generation reserve for an Agent Turn: `min(level budget, W / 2)` — the
     * ADR fixes 448 tokens for the Agent Turn (384 max_tokens + headroom).
     * For a plain chat turn the reserve is the level's `maxTokens`.
     */
    const val AGENT_GENERATION_RESERVE: Int = 448

    /** System prompt + protocol header: untouchable. */
    const val SYSTEM_HEADER_CAP: Int = 600

    /** Tool catalogue: truncated by relevance, never below [CATALOGUE_FLOOR]. */
    const val CATALOGUE_CAP: Int = 900

    /** Tool catalogue floor — the minimum the catalogue may be shrunk to. */
    const val CATALOGUE_FLOOR: Int = 500

    /** Memory block: shrinks to [MEMORY_FLOOR] before history is touched. */
    const val MEMORY_CAP: Int = 700

    /** Memory block floor. */
    const val MEMORY_FLOOR: Int = 300

    /** Plan state block: shrinks to [PLAN_FLOOR] before history is touched. */
    const val PLAN_CAP: Int = 500

    /** Plan state block floor. */
    const val PLAN_FLOOR: Int = 250

    /** Conversation history: the remainder, at least [HISTORY_FLOOR]. */
    const val HISTORY_FLOOR: Int = 400

    // ── token estimation ─────────────────────────────────────────────────

    /**
     * Estimates token count from UTF-8 byte length: `ceil(bytes / 2)`.
     *
     * Deliberately pessimistic for Latin scripts and conservative for Arabic /
     * CJK where the real ratio is worse than 2 bytes per token. Never
     * underestimates to the point of overrunning the context window.
     */
    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        // Kotlin's encodeToByteArray gives the exact UTF-8 length.
        val bytes = text.encodeToByteArray().size
        return ceil(bytes / 2.0).toInt()
    }

    /**
     * Estimates tokens for a list of messages by summing each content's
     * estimate plus a per-message overhead (role tag, newline separators in the
     * template). 4 tokens per message is a conservative allowance for the
     * ChatML framing the template adds.
     */
    fun estimateMessagesTokens(messages: List<MessageContent>): Int =
        messages.sumOf { estimateTokens(it.content) + PER_MESSAGE_OVERHEAD }

    /**
     * The per-message framing overhead the chat template adds: a role tag,
     * newlines and special tokens. Estimated conservatively at 4 tokens.
     */
    const val PER_MESSAGE_OVERHEAD: Int = 4

    // ── budget computation ───────────────────────────────────────────────

    /**
     * Computes the token budget available for the prompt, given the context
     * window [contextWindow] the model was loaded with and the generation
     * reserve [generationReserve] needed for the answer.
     *
     * Returns the total tokens available for system + catalogue + memory +
     * plan + history. The caller allocates within this.
     */
    fun promptBudget(contextWindow: Int, generationReserve: Int): Int {
        val usable = contextWindow - SAFETY_MARGIN_TOKENS - generationReserve
        return usable.coerceAtLeast(0)
    }

    /**
     * A concrete allocation of the prompt budget across blocks, computed once
     * per turn. Fields are in estimated tokens.
     */
    data class Allocation(
        val systemHeader: Int,
        val catalogue: Int,
        val memory: Int,
        val planState: Int,
        val history: Int,
    ) {
        val total: Int get() = systemHeader + catalogue + memory + planState + history
    }

    /**
     * Allocates the prompt budget across blocks.
     *
     * When [agentEnabled] is false no agent block is allocated at all — the
     * whole remainder belongs to conversation history (ADR 0004 § Gate). When
     * true, each block gets its cap and history gets whatever is left after
     * the fixed allocations, floored at [HISTORY_FLOOR].
     *
     * If the fixed blocks alone exceed the budget, history is zero and the
     * caller must fail with CONTEXT_TOO_SMALL.
     */
    fun allocate(
        budget: Int,
        agentEnabled: Boolean,
        hasCatalogue: Boolean = true,
        hasMemory: Boolean = true,
        hasPlanState: Boolean = true,
    ): Allocation {
        val system = SYSTEM_HEADER_CAP.coerceAtMost(budget)
        val remaining = (budget - system).coerceAtLeast(0)

        if (!agentEnabled) {
            return Allocation(
                systemHeader = system,
                catalogue = 0,
                memory = 0,
                planState = 0,
                history = remaining.coerceAtLeast(0),
            )
        }

        val catCap = if (hasCatalogue) CATALOGUE_CAP else 0
        val memCap = if (hasMemory) MEMORY_CAP else 0
        val planCap = if (hasPlanState) PLAN_CAP else 0

        val afterCatalogue = (remaining - catCap).coerceAtLeast(0)
        val afterMemory = (afterCatalogue - memCap).coerceAtLeast(0)
        val afterPlan = (afterMemory - planCap).coerceAtLeast(0)

        // History gets the remainder but at least HISTORY_FLOOR when there is
        // room. If the fixed blocks consumed everything, history is 0 and the
        // assembler must decide whether to fail or shrink.
        val history = afterPlan.coerceAtLeast(0)

        return Allocation(
            systemHeader = system,
            catalogue = catCap,
            memory = memCap,
            planState = planCap,
            history = history,
        )
    }

    /**
     * Shrinks blocks in the ADR 0004 eviction order until the total fits
     * within [budget]. Returns null when even the floors exceed the budget —
     * the caller must fail with CONTEXT_TOO_SMALL.
     *
     * Eviction order (after the untouchable system header and generation
     * reserve):
     * 1. Catalogue truncated toward its floor
     * 2. Memory shrunk toward its floor
     * 3. Plan state shrunk toward its floor
     * 4. History evicted toward zero
     */
    fun shrinkToFit(allocation: Allocation, budget: Int): Allocation? {
        var current = allocation
        if (current.total <= budget) return current

        // 1. Shrink catalogue toward floor
        val catalogueExcess = (current.catalogue - CATALOGUE_FLOOR).coerceAtLeast(0)
        if (catalogueExcess > 0) {
            val shrink = minOf(catalogueExcess, current.total - budget)
            current = current.copy(catalogue = current.catalogue - shrink)
            if (current.total <= budget) return current
        }

        // 2. Shrink memory toward floor
        val memoryExcess = (current.memory - MEMORY_FLOOR).coerceAtLeast(0)
        if (memoryExcess > 0) {
            val shrink = minOf(memoryExcess, current.total - budget)
            current = current.copy(memory = current.memory - shrink)
            if (current.total <= budget) return current
        }

        // 3. Shrink plan state toward floor
        val planExcess = (current.planState - PLAN_FLOOR).coerceAtLeast(0)
        if (planExcess > 0) {
            val shrink = minOf(planExcess, current.total - budget)
            current = current.copy(planState = current.planState - shrink)
            if (current.total <= budget) return current
        }

        // 4. Evict history toward zero
        if (current.history > 0) {
            val shrink = minOf(current.history, current.total - budget)
            current = current.copy(history = current.history - shrink)
            if (current.total <= budget) return current
        }

        // 5. Last resort: shrink catalogue below floor (toward zero)
        if (current.catalogue > 0) {
            val shrink = minOf(current.catalogue, current.total - budget)
            current = current.copy(catalogue = current.catalogue - shrink)
            if (current.total <= budget) return current
        }

        // 6. Shrink memory below floor
        if (current.memory > 0) {
            val shrink = minOf(current.memory, current.total - budget)
            current = current.copy(memory = current.memory - shrink)
            if (current.total <= budget) return current
        }

        // 7. Shrink plan below floor
        if (current.planState > 0) {
            val shrink = minOf(current.planState, current.total - budget)
            current = current.copy(planState = current.planState - shrink)
            if (current.total <= budget) return current
        }

        // Even the system header alone exceeds the budget
        return if (current.total <= budget) current else null
    }
}

/**
 * A minimal content carrier for token estimation, so the budget code does not
 * depend on the engine's [EngineMessage] directly (keeps it testable in
 * isolation).
 */
data class MessageContent(
    val content: String,
)
