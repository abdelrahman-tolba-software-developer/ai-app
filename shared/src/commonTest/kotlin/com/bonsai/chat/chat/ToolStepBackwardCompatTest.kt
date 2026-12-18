package com.bonsai.chat.chat

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The honesty fix is a persistence-contract change: [ToolStep] grew a nullable
 * [ToolStep.outcome] field, and that field is serialised into conversation
 * history. This file pins the backward-compatibility guarantee the ticket asks
 * for — a conversation written *before* the field existed must still decode, and
 * when it does, its chips must render exactly as they did before and must never
 * invent a verification that was not recorded.
 *
 * It uses the same [Json] configuration [ChatRepository] decodes with
 * (`ignoreUnknownKeys = true`, defaults filled in) so the assertion is about the
 * real on-disk contract, not a private test codec.
 */
class ToolStepBackwardCompatTest {

    /** A conversation exactly as it was written before the outcome field existed. */
    private val legacyJson = """
        {
          "id": "c_legacy",
          "title": "Older chat",
          "modelId": "BONSAI_4B",
          "createdAtMs": 1,
          "messages": [
            {
              "role": "ASSISTANT",
              "content": "done",
              "steps": [
                {"id": "s0", "label": "Searched the web", "status": "DONE"},
                {"id": "s1", "label": "Loaded model", "status": "FAILED"},
                {"id": "s2", "label": "Opening Maps", "status": "RUNNING"},
                {"id": "s3", "label": "An even older step with no status"}
              ]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun aConversationWrittenBeforeTheOutcomeFieldStillDecodes() {
        val decoded = json.decodeFromString(Conversation.serializer(), legacyJson)

        assertEquals("c_legacy", decoded.id)
        val steps = decoded.messages.single().steps
        assertEquals(4, steps.size, "no step is dropped because it predates the field")
    }

    @Test
    fun legacyStepsDecodeWithANullOutcomeAndFallBackToTheirCoarseStatus() {
        val steps = json.decodeFromString(Conversation.serializer(), legacyJson).messages.single().steps

        steps.forEach { step ->
            assertNull(step.outcome, "a step written before the field existed decodes with no outcome")
        }

        // The honest fallbacks: DONE -> COMPLETED (never VERIFIED), FAILED -> FAILED,
        // RUNNING -> RUNNING, and a step with no status at all defaults to DONE.
        assertEquals(ToolStepOutcome.COMPLETED, steps[0].renderedOutcome, "a legacy DONE step renders as completed, not confirmed")
        assertEquals(ToolStepOutcome.FAILED, steps[1].renderedOutcome)
        assertEquals(ToolStepOutcome.RUNNING, steps[2].renderedOutcome)
        assertEquals(ToolStepStatus.DONE, steps[3].status, "status is defaulted for the oldest shape")
        assertEquals(ToolStepOutcome.COMPLETED, steps[3].renderedOutcome)
    }

    @Test
    fun noLegacyStepEverImpliesAVerificationThatWasNotRecorded() {
        val steps = json.decodeFromString(Conversation.serializer(), legacyJson).messages.single().steps

        steps.forEach { step ->
            assertTrue(
                step.renderedOutcome != ToolStepOutcome.VERIFIED,
                "a message written before the outcome field recorded no read-back, so no chip may claim one: ${step.label}",
            )
        }
    }

    @Test
    fun aStepPersistedAfterTheChangeKeepsItsExplicitOutcome() {
        // The forward direction: a step that *did* record an outcome round-trips it.
        val step = ToolStep(id = "s", label = "Sent", status = ToolStepStatus.DONE, outcome = ToolStepOutcome.LAUNCHED)
        val roundTripped = json.decodeFromString(ToolStep.serializer(), json.encodeToString(ToolStep.serializer(), step))

        assertNotNull(roundTripped.outcome)
        assertEquals(ToolStepOutcome.LAUNCHED, roundTripped.outcome)
        assertEquals(ToolStepOutcome.LAUNCHED, roundTripped.renderedOutcome, "the explicit outcome wins over the status fallback")
    }

    private val json = Json { ignoreUnknownKeys = true }
}
