package com.bonsai.chat.thinking

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReasoningLevelTest {

    @Test
    fun budgetsMatchPlanTable() {
        // plan §Chat engine table (4B baseline)
        assertEquals(0, ReasoningLevel.QUICK.thinkingBudgetTokens)
        assertEquals(512, ReasoningLevel.QUICK.answerBudgetTokens)
        assertEquals(15, ReasoningLevel.QUICK.wallClockSeconds)
        assertTrue(!ReasoningLevel.QUICK.thinkingEnabled)

        assertEquals(1024, ReasoningLevel.STANDARD.thinkingBudgetTokens)
        assertEquals(1024, ReasoningLevel.STANDARD.answerBudgetTokens)
        assertEquals(45, ReasoningLevel.STANDARD.wallClockSeconds)

        assertEquals(4096, ReasoningLevel.EXTENDED.thinkingBudgetTokens)
        assertEquals(2048, ReasoningLevel.EXTENDED.answerBudgetTokens)
        assertEquals(120, ReasoningLevel.EXTENDED.wallClockSeconds)

        assertEquals(8192, ReasoningLevel.DEEP.thinkingBudgetTokens)
        assertEquals(4096, ReasoningLevel.DEEP.answerBudgetTokens)
        assertEquals(300, ReasoningLevel.DEEP.wallClockSeconds)
        assertEquals(3, ReasoningLevel.DEEP.mtpDraftNMax)
    }

    @Test
    fun budgetsMonotonic() {
        val levels = ReasoningLevel.entries
        for (i in 1 until levels.size) {
            assertTrue(levels[i].answerBudgetTokens >= levels[i - 1].answerBudgetTokens)
            assertTrue(levels[i].wallClockSeconds >= levels[i - 1].wallClockSeconds)
        }
    }

    @Test
    fun turnParamsUseReferenceSampling() {
        val p = ReasoningLevel.STANDARD.toTurnParams()
        // model card reference: temp 1.0 top-p 0.95 top-k 20 min-p 0
        // presence 1.0 repeat 1.0 repeat-last-n 64
        assertEquals(1.0f, p.temperature)
        assertEquals(0.95f, p.topP)
        assertEquals(20, p.topK)
        assertEquals(0f, p.minP)
        assertEquals(1.0f, p.presencePenalty)
        assertEquals(1.0f, p.repeatPenalty)
        assertEquals(64, p.repeatLastN)
        assertEquals(
            ReasoningLevel.STANDARD.thinkingBudgetTokens + ReasoningLevel.STANDARD.answerBudgetTokens,
            p.maxTokens,
        )
        // the think close separates thinking from the answer; stopping on it
        // would end every turn before the answer is written
        assertTrue(CotTags.THINK_CLOSE !in p.stopTags)
        assertTrue(CotTags.IM_END in p.stopTags)
        assertTrue(CotTags.TURN_END in p.stopTags)
    }

    @Test
    fun assistantPrefixOpensOrSkipsThinking() {
        val thinking = ReasoningLevel.STANDARD.toTurnParams().assistantPrefix
        assertEquals(CotTags.THINK_OPEN + "\n", thinking)
        val quick = ReasoningLevel.QUICK.toTurnParams().assistantPrefix
        assertTrue(quick.startsWith(CotTags.THINK_OPEN))
        assertTrue(quick.trimEnd().endsWith(CotTags.THINK_CLOSE))
    }

    @Test
    fun unknownNameFallsBackToStandard() {
        assertEquals(ReasoningLevel.STANDARD, ReasoningLevel.of("BOGUS"))
        assertEquals(ReasoningLevel.DEEP, ReasoningLevel.of("DEEP"))
    }

    @Test
    fun cotTagsAreDistinctAngleBracketDelimiters() {
        val tags = listOf(CotTags.THINK_OPEN, CotTags.THINK_CLOSE, CotTags.IM_END, CotTags.TURN_END, CotTags.EOT_ID)
        assertEquals(tags.size, tags.distinct().size)
        for (t in tags) {
            assertTrue(t.startsWith("<") && t.endsWith(">"), "malformed tag: $t")
            assertTrue(t.length > 2, "empty tag: $t")
        }
    }
}
