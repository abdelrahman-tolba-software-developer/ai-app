package com.bonsai.chat.agent.context

import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage

/**
 * Deterministic history eviction per ADR 0004.
 *
 * Keeps the first user message and the most recent messages; drops whole
 * messages from the middle, oldest first; never splits a message; replaces the
 * dropped span with one synthetic omitted-messages line. Dropping a turn drops
 * its ToolStep rows with it — at the engine-message level the step data is
 * already gone because [EngineMessage] carries only content text.
 *
 * There is no model-based summarisation anywhere in this file.
 */
object HistoryEviction {

    /**
     * The synthetic line that replaces evicted messages. The count is
     * substituted at eviction time so the model (and the user, if they ever see
     * the raw prompt) knows how much was dropped.
     */
    fun omittedLine(count: Int): String =
        "\u2026 $count earlier message${if (count == 1) "" else "s"} omitted \u2026"

    /**
     * Evicts messages from [history] until its estimated token count fits
     * within [budgetTokens].
     *
     * The history passed in must NOT include the system message — only USER and
     * ASSISTANT turns. The returned list may include a synthetic ASSISTANT
     * message carrying the omitted line, positioned after the first user
     * message.
     *
     * Returns [history] unchanged when it already fits. Returns a list with
     * only the first user message plus the omitted line plus the tail when
     * eviction is needed.
     */
    fun evict(history: List<EngineMessage>, budgetTokens: Int): List<EngineMessage> {
        if (history.isEmpty()) return history
        val currentTokens = ContextBudget.estimateMessagesTokens(
            history.map { MessageContent(it.content) },
        )
        if (currentTokens <= budgetTokens) return history

        // Identify the first user message — it is always kept.
        val firstUserIdx = history.indexOfFirst { it.role == ChatRole.USER }
        if (firstUserIdx < 0) {
            // No user message: keep only the tail that fits.
            return evictTail(history, budgetTokens)
        }

        val firstUser = history[firstUserIdx]
        val firstUserTokens = ContextBudget.estimateTokens(firstUser.content) +
            ContextBudget.PER_MESSAGE_OVERHEAD

        // The tail starts from the end and grows backward until the budget is
        // consumed (minus room for the first user message and the omitted line).
        val tail = mutableListOf<EngineMessage>()
        var tailTokens = 0
        // Reserve space for the omitted line (worst case ~20 tokens).
        val omittedLineReserve = 20

        val availableForTail = (budgetTokens - firstUserTokens - omittedLineReserve)
            .coerceAtLeast(0)

        // Walk backward from the end, stopping before the first user message.
        var i = history.lastIndex
        while (i > firstUserIdx) {
            val msg = history[i]
            val msgTokens = ContextBudget.estimateTokens(msg.content) +
                ContextBudget.PER_MESSAGE_OVERHEAD
            if (tailTokens + msgTokens > availableForTail) break
            tail.add(0, msg)
            tailTokens += msgTokens
            i--
        }

        // How many messages were dropped from the middle?
        val middleStart = firstUserIdx + 1
        val middleEnd = i // inclusive — messages from middleStart..middleEnd are dropped
        val droppedCount = if (middleEnd >= middleStart) middleEnd - middleStart + 1 else 0

        if (droppedCount == 0) {
            // Nothing was actually dropped — just the first user + tail.
            return listOf(firstUser) + tail
        }

        val omitted = EngineMessage(ChatRole.ASSISTANT, omittedLine(droppedCount))
        return listOf(firstUser, omitted) + tail
    }

    /**
     * Fallback when there is no user message: keep only the most recent
     * messages that fit.
     */
    private fun evictTail(
        history: List<EngineMessage>,
        budgetTokens: Int,
    ): List<EngineMessage> {
        val tail = mutableListOf<EngineMessage>()
        var tokens = 0
        for (i in history.indices.reversed()) {
            val msg = history[i]
            val msgTokens = ContextBudget.estimateTokens(msg.content) +
                ContextBudget.PER_MESSAGE_OVERHEAD
            if (tokens + msgTokens > budgetTokens) break
            tail.add(0, msg)
            tokens += msgTokens
        }
        return tail
    }
}
