package com.bonsai.chat.ui.chat

import com.bonsai.chat.chat.ToolStep
import com.bonsai.chat.chat.ToolStepOutcome
import com.bonsai.chat.chat.ToolStepStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The collapsed step pill rolls many steps into one glyph. The property this
 * file exists to protect is the core honesty rule of the whole spec: **no chip
 * state may imply a verification that did not occur**. A single step that was
 * merely launched, handed off, skipped, left in flight or that failed must drag
 * the whole pill away from the green "confirmed" glyph — the pill reads
 * [ToolStepOutcome.VERIFIED] only when *every* step verified.
 */
class ToolStepRollupTest {

    @Test
    fun everyStepVerifiedIsTheOnlyWayThePillReadsVerified() {
        assertEquals(
            ToolStepOutcome.VERIFIED,
            listOf(step(ToolStepOutcome.VERIFIED), step(ToolStepOutcome.VERIFIED)).rollupOutcome(),
        )
        assertEquals(ToolStepOutcome.VERIFIED, listOf(step(ToolStepOutcome.VERIFIED)).rollupOutcome())
    }

    @Test
    fun oneNonVerifiedStepDragsThePillAwayFromVerified() {
        // Every weaker outcome, mixed with a verified step, must NOT roll up to
        // VERIFIED — that would be the pill claiming a read-back that never happened.
        val weaker = listOf(
            ToolStepOutcome.LAUNCHED,
            ToolStepOutcome.UNVERIFIABLE,
            ToolStepOutcome.COMPLETED,
            ToolStepOutcome.PREPARED,
            ToolStepOutcome.SKIPPED,
            ToolStepOutcome.FAILED,
            ToolStepOutcome.UNKNOWN,
            ToolStepOutcome.AWAITING_USER,
            ToolStepOutcome.RUNNING,
        )
        weaker.forEach { outcome ->
            val rolled = listOf(step(ToolStepOutcome.VERIFIED), step(outcome)).rollupOutcome()
            assertNotEquals(
                ToolStepOutcome.VERIFIED,
                rolled,
                "a verified step mixed with $outcome must never roll up to VERIFIED (got $rolled)",
            )
        }
    }

    @Test
    fun thePillTakesTheMostUrgentStateNotTheMostOptimistic() {
        assertEquals(ToolStepOutcome.RUNNING, listOf(step(ToolStepOutcome.COMPLETED), step(ToolStepOutcome.RUNNING)).rollupOutcome())
        assertEquals(ToolStepOutcome.FAILED, listOf(step(ToolStepOutcome.VERIFIED), step(ToolStepOutcome.FAILED)).rollupOutcome())
        assertEquals(ToolStepOutcome.UNKNOWN, listOf(step(ToolStepOutcome.COMPLETED), step(ToolStepOutcome.UNKNOWN)).rollupOutcome())
        assertEquals(ToolStepOutcome.AWAITING_USER, listOf(step(ToolStepOutcome.LAUNCHED), step(ToolStepOutcome.AWAITING_USER)).rollupOutcome())
        assertEquals(ToolStepOutcome.UNVERIFIABLE, listOf(step(ToolStepOutcome.COMPLETED), step(ToolStepOutcome.UNVERIFIABLE)).rollupOutcome())
        assertEquals(ToolStepOutcome.LAUNCHED, listOf(step(ToolStepOutcome.COMPLETED), step(ToolStepOutcome.LAUNCHED)).rollupOutcome())
        assertEquals(ToolStepOutcome.SKIPPED, listOf(step(ToolStepOutcome.COMPLETED), step(ToolStepOutcome.SKIPPED)).rollupOutcome())
    }

    @Test
    fun aHandOffRendersAsLaunchedNotAsConfirmed() {
        // The exact case the honesty fix was written for: a step handed to another
        // app, nothing observable afterwards, must never show the verified glyph.
        val rolled = listOf(step(ToolStepOutcome.LAUNCHED)).rollupOutcome()
        assertEquals(ToolStepOutcome.LAUNCHED, rolled)
        assertNotEquals(ToolStepOutcome.VERIFIED, rolled)
        assertNotEquals(ToolStepOutcome.COMPLETED, rolled)
    }

    @Test
    fun aLegacyDoneStepMixingWithAVerifiedStepNeverClaimsEverythingVerified() {
        // A step written before the outcome field existed renders COMPLETED via its
        // status fallback; mixed with a genuinely verified step the pill must stay
        // at the weaker COMPLETED rather than climbing to VERIFIED.
        val legacy = ToolStep(id = "old", label = "Searched", status = ToolStepStatus.DONE)
        val rolled = listOf(legacy, step(ToolStepOutcome.VERIFIED)).rollupOutcome()
        assertEquals(ToolStepOutcome.COMPLETED, rolled)
        assertTrue(rolled != ToolStepOutcome.VERIFIED, "a legacy step is never promoted to verified")
    }

    private fun step(outcome: ToolStepOutcome) = ToolStep(
        id = outcome.name,
        label = outcome.name,
        // A genuinely in-flight step is persisted with status RUNNING; that is the
        // only way [ToolStep.renderedOutcome] renders RUNNING (an explicit RUNNING
        // outcome over a DONE status is the cutoff case and falls back to COMPLETED).
        status = if (outcome == ToolStepOutcome.RUNNING) ToolStepStatus.RUNNING else ToolStepStatus.DONE,
        outcome = outcome,
    )
}
