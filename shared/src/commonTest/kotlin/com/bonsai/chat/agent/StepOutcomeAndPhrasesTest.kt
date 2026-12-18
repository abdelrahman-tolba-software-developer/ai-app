package com.bonsai.chat.agent

import com.bonsai.chat.agent.testing.FakeTool
import com.bonsai.chat.agent.tools.ConfirmationPolicy
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.MapsSearchTool
import com.bonsai.chat.agent.tools.RetrySafety
import com.bonsai.chat.agent.tools.SideEffect
import com.bonsai.chat.agent.tools.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The honesty invariant, asserted over the outcome space a tool can actually
 * reach: for a tool that cannot be read back, no sentence may claim the effect
 * completed.
 *
 * The invariant is not a property of the wording alone — it is a property of
 * [settle] plus the wording. [settle] decides which outcomes an unverifiable
 * tool can reach, and this file asserts that none of those sentences claims a
 * completed effect.
 */
class StepOutcomeAndPhrasesTest {

    private val okResult = ToolResult(ok = true, payload = JsonObject(emptyMap()), summary = "ok")

    /** Words that would turn a hand-off into a claim. None may appear in a reachable sentence. */
    private val completionClaims = listOf(
        "sent",
        "delivered",
        "done",
        "completed",
        "complete",
        "successfully",
        "confirmed",
        "finished",
        "it's there",
        "it worked",
    )

    @Test
    fun anUnverifiableExternalToolSettlesUnverifiable() {
        val settlement = settle(MapsSearchTool(), okResult)

        assertEquals(StepOutcome.UNVERIFIABLE, settlement.outcome)
        assertEquals(null, settlement.failure)
        assertTrue(settlement.launched, "a hand-off happened and nothing after it was observed")
    }

    @Test
    fun aFailureSettlesFailedWithTheToolsOwnKind() {
        val settlement = settle(
            MapsSearchTool(),
            ToolResult(ok = false, payload = JsonObject(emptyMap()), summary = "no", failure = FailureKind.APP_NOT_INSTALLED),
        )

        assertEquals(StepOutcome.FAILED, settlement.outcome)
        assertEquals(FailureKind.APP_NOT_INSTALLED, settlement.failure)
        assertFalse(settlement.launched)
    }

    @Test
    fun aFailureWithoutAKindStillSettlesFailed() {
        val settlement = settle(
            MapsSearchTool(),
            ToolResult(ok = false, payload = JsonObject(emptyMap()), summary = "no"),
        )

        assertEquals(StepOutcome.FAILED, settlement.outcome)
        assertEquals(FailureKind.PLATFORM_ERROR, settlement.failure)
    }

    @Test
    fun aVerifiableExternalToolSettlesLaunchedAndNeverCompleted() {
        val tool = FakeTool(sideEffect = SideEffect.EXTERNAL, verifiable = true)

        assertEquals(StepOutcome.LAUNCHED, settle(tool, okResult).outcome)
    }

    @Test
    fun aReadOnlyToolSettlesCompletedBecauseTheReadIsItsOwnEvidence() {
        val tool = FakeTool(sideEffect = SideEffect.NONE)

        assertEquals(StepOutcome.COMPLETED, settle(tool, okResult).outcome)
    }

    @Test
    fun theMapsSentenceSaysItOpenedMapsAndCannotTellWhatHappenedNext() {
        val settlement = settle(MapsSearchTool(), okResult)
        val sentence = stepSentence(settlement.toolName, settlement.outcome, settlement.failure)

        assertTrue(sentence.contains("opened", ignoreCase = true), sentence)
        assertTrue(sentence.contains("Maps"), sentence)
        assertTrue(sentence.contains("can't tell what happened next"), sentence)
    }

    @Test
    fun noReachableSentenceForAnUnverifiableToolClaimsTheEffectCompleted() {
        val tool = MapsSearchTool()
        val reachable = buildList {
            // every outcome settle() can produce for this tool
            add(settle(tool, okResult).outcome)
            add(settle(tool, okResult).outcome.let { StepOutcome.LAUNCHED })
            FailureKind.entries.forEach { kind ->
                add(settle(tool, ToolResult(false, JsonObject(emptyMap()), "no", kind)).outcome)
            }
        }

        reachable.forEach { outcome ->
            val failures = if (outcome == StepOutcome.FAILED) FailureKind.entries + listOf(null) else listOf(null)
            failures.forEach { failure ->
                val sentence = stepSentence(tool.name, outcome, failure)
                completionClaims.forEach { claim ->
                    assertFalse(
                        sentence.contains(claim, ignoreCase = true),
                        "outcome=$outcome failure=$failure claims '$claim': $sentence",
                    )
                }
            }
        }
    }

    @Test
    fun everyFailureKindHasItsOwnSentence() {
        val sentences = FailureKind.entries.map { stepSentence(MapsSearchTool.NAME, StepOutcome.FAILED, it) }

        assertEquals(sentences.size, sentences.toSet().size, "no two failures may read the same")
        sentences.forEach { assertTrue(it.isNotBlank()) }
    }

    @Test
    fun theSentenceIsAPureFunctionOfNameOutcomeAndFailure() {
        val first = stepSentence(MapsSearchTool.NAME, StepOutcome.UNVERIFIABLE, null)
        val second = stepSentence(MapsSearchTool.NAME, StepOutcome.UNVERIFIABLE, null)

        assertEquals(first, second)
        assertTrue(
            stepSentence(MapsSearchTool.NAME, StepOutcome.FAILED, FailureKind.TIMEOUT) != first,
            "a different outcome produces a different sentence",
        )
    }

    @Test
    fun theChipNamesTheToolAndNeverTheEffect() {
        assertEquals("Maps search", stepChipLabel(MapsSearchTool.NAME))

        val settlement = settle(MapsSearchTool(), okResult)
        val detail = stepChipDetail(settlement.toolName, settlement.outcome, settlement.failure)

        assertTrue(detail.contains("read back"), detail)
        completionClaims.forEach { claim ->
            assertFalse(detail.contains(claim, ignoreCase = true), "the chip claims '$claim': $detail")
        }
    }

    @Test
    fun anUnknownToolStillGetsWordingThatClaimsNothing() {
        val sentence = stepSentence("whatsapp.open_chat", StepOutcome.UNVERIFIABLE, null)

        assertTrue(sentence.contains("can't tell what happened next"), sentence)
        completionClaims.forEach { claim ->
            assertFalse(sentence.contains(claim, ignoreCase = true), sentence)
        }
    }

    @Test
    fun theToolsDeclaredPropertiesAreDataTheOrchestratorReads() {
        val tool = MapsSearchTool()

        assertEquals(SideEffect.EXTERNAL, tool.sideEffect)
        assertEquals(ConfirmationPolicy.NEVER, tool.confirmation)
        assertEquals(RetrySafety.NOT_IDEMPOTENT, tool.retrySafety)
        assertFalse(tool.verifiable)
        assertFalse(tool.backgroundCapable)
    }
}
