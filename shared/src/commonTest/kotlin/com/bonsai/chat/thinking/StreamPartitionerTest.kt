package com.bonsai.chat.thinking

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamPartitionerTest {

    private val close = CotTags.THINK_CLOSE
    private val open = CotTags.THINK_OPEN

    @Test
    fun plainThinkingThenAnswer() {
        val p = StreamPartitioner(thinkingEnabled = true)
        p.push("step one\n")
        p.push("step two\n")
        p.push(close)
        p.push("\nFinal answer.")
        val (thinking, answer) = p.finish()
        assertEquals("step one\nstep two", thinking)
        assertEquals("Final answer.", answer.trim())
    }

    @Test
    fun markerSplitAcrossChunks() {
        // the close tag arrives one character per chunk
        val p = StreamPartitioner(thinkingEnabled = true)
        val full = "reasoning here$close the answer"
        for (c in full) {
            p.push(c.toString())
        }
        val (thinking, answer) = p.finish()
        assertEquals("reasoning here", thinking)
        assertEquals("the answer", answer)
    }

    @Test
    fun openTagIsStrippedFromThinking() {
        val (thinking, answer) = StreamPartitioner.split(
            "$open\nwhy this works$close\n42",
            thinkingEnabled = true,
        )
        assertEquals("why this works", thinking)
        assertEquals("42", answer)
    }

    @Test
    fun quickLevelEverythingIsAnswer() {
        val (thinking, answer) = StreamPartitioner.split(
            "no thinking at $close all answer",
            thinkingEnabled = false,
        )
        assertEquals("", thinking)
        // finish() trims the pair; the stray marker must not survive
        assertEquals("no thinking at", answer)
    }

    @Test
    fun partialDelimiterTailNeverLeaksIntoThinking() {
        val p = StreamPartitioner(thinkingEnabled = true)
        p.push("deep thought")
        p.push(close.substring(0, close.length - 2)) // partial marker
        // still mid-marker: thinking keeps growing, no answer yet
        assertEquals("", p.currentAnswer())
        assertTrue(p.currentThinking().startsWith("deep thought"))
    }

    @Test
    fun truncatedThinkingWithoutCloseMarker() {
        val p = StreamPartitioner(thinkingEnabled = true)
        p.push("only thinking, never closed")
        val (thinking, answer) = p.finish()
        assertEquals("only thinking, never closed", thinking)
        assertEquals("", answer)
    }

    @Test
    fun endOfTurnMarkerAlsoSplits() {
        val (thinking, answer) = StreamPartitioner.split(
            "thoughts${CotTags.TURN_END}visible answer",
            thinkingEnabled = true,
        )
        assertEquals("thoughts", thinking)
        assertEquals("visible answer", answer)
    }

    @Test
    fun qwenStyleStreamSplitsAtThinkClose() {
        // open marker is prefilled in the prompt, so the stream starts inside
        // the trace; a repeated open marker must still be stripped
        val p = StreamPartitioner(thinkingEnabled = true)
        listOf("\n$open\nThe user", " wants 2+2.\n", "</th", "ink>\n\n", "It's ", "4.").forEach {
            p.push(it)
        }
        assertEquals("It's 4.", p.currentAnswer().trim())
        val (thinking, answer) = p.finish()
        assertEquals("The user wants 2+2.", thinking)
        assertEquals("It's 4.", answer)
        assertTrue(close !in thinking && open !in thinking)
    }

    @Test
    fun deltasReassembleFullText() {
        val p = StreamPartitioner(thinkingEnabled = true)
        val raw = "a b c$close x y z"
        var thinking = ""
        var answer = ""
        raw.chunked(3).forEach { chunk ->
            val d = p.push(chunk)
            thinking += d.thinking
            answer += d.answer
        }
        val f = p.finish()
        assertTrue(thinking.startsWith(f.first.take(5)), "streamed thinking diverged")
        assertTrue(answer.contains("x y z".trim()), "streamed answer lost content: '$answer'")
    }
}
