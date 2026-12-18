package com.bonsai.chat.agent.context

import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Deterministic history eviction (ADR 0004): keep the first user message and
 * the most recent messages, drop whole messages from the middle oldest first,
 * never split a message, and replace the dropped span with one synthetic
 * omitted-messages line. There is no model-based summarisation anywhere.
 */
class HistoryEvictionTest {

    private fun user(text: String) = EngineMessage(ChatRole.USER, text)
    private fun assistant(text: String) = EngineMessage(ChatRole.ASSISTANT, text)

    private fun tokensOf(message: EngineMessage) =
        ContextBudget.estimateTokens(message.content) + ContextBudget.PER_MESSAGE_OVERHEAD

    @Test
    fun historyThatFitsTheBudgetIsReturnedUnchanged() {
        val history = listOf(user("hello"), assistant("hi"), user("bye"))
        val total = ContextBudget.estimateMessagesTokens(history.map { MessageContent(it.content) })

        assertEquals(history, HistoryEviction.evict(history, total))
        assertEquals(history, HistoryEviction.evict(history, total + 1000))
    }

    @Test
    fun emptyHistoryEvictsToEmpty() {
        assertEquals(emptyList(), HistoryEviction.evict(emptyList(), 10))
    }

    @Test
    fun evictionKeepsTheFirstUserAndTheRecentTailAndDropsTheMiddle() {
        val big = "x".repeat(200)
        val history = listOf(
            user("first question"),
            assistant(big),
            user(big),
            assistant(big),
            user(big),
            assistant(big),
            assistant("a7"),
        )
        // A budget with room for the first user message, the omitted line and
        // exactly the most recent message — so the whole middle must be dropped.
        val budget = tokensOf(history.first()) + 20 + tokensOf(history.last())

        val evicted = HistoryEviction.evict(history, budget)

        assertEquals(history.first(), evicted.first(), "the first user message is always kept")
        assertEquals(history.last(), evicted.last(), "the most recent message is kept")
        assertTrue(evicted.size < history.size, "eviction dropped messages")
        assertEquals(3, evicted.size, "first + one omitted line + the recent tail")

        // Exactly one synthetic line, sitting right after the first user message.
        assertEquals(ChatRole.ASSISTANT, evicted[1].role)
        assertTrue(evicted[1].content.contains("omitted"), evicted[1].content)
        assertEquals(1, evicted.count { it.content.contains("omitted") }, "one omitted line only")

        // The bulky middle messages are gone.
        assertFalse(evicted.contains(assistant(big)), "a middle message was dropped")
        assertFalse(evicted.contains(user(big)), "a middle message was dropped")
    }

    @Test
    fun evictionNeverSplitsOrInventsAMessage() {
        val history = (0 until 12).map { i ->
            if (i == 0) user("first") else if (i % 2 == 0) user("u$i") else assistant("a$i")
        }
        val budget = tokensOf(history.first()) + 20 + tokensOf(history.last()) + tokensOf(history.last())

        val evicted = HistoryEviction.evict(history, budget)

        // Every message that is not the synthetic omitted line is a whole
        // message from the original history — never a fragment, never invented.
        evicted.filterNot { it.content.contains("omitted") }.forEach { message ->
            assertTrue(history.contains(message), "kept message came from history: $message")
        }
    }

    @Test
    fun historyWithNoUserMessageKeepsOnlyTheRecentTail() {
        val history = listOf(assistant("a0"), assistant("a1"), assistant("a2"), assistant("a3"))
        val budget = tokensOf(history.last()) + tokensOf(history[3])

        val evicted = HistoryEviction.evict(history, budget)

        assertTrue(evicted.isNotEmpty())
        assertTrue(evicted.all { it.role == ChatRole.ASSISTANT })
        assertTrue(evicted.all { history.contains(it) }, "tail messages come from history")
        assertFalse(evicted.any { it.content.contains("omitted") }, "no user message, no omitted line")
        assertEquals(history.last(), evicted.last(), "the most recent is kept")
    }

    @Test
    fun theOmittedLineIsSingularForOneAndPluralOtherwise() {
        assertEquals("\u2026 1 earlier message omitted \u2026", HistoryEviction.omittedLine(1))
        assertEquals("\u2026 2 earlier messages omitted \u2026", HistoryEviction.omittedLine(2))
        assertEquals("\u2026 7 earlier messages omitted \u2026", HistoryEviction.omittedLine(7))
    }
}
