package com.bonsai.chat.agent.voice

import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.plan.Plan
import com.bonsai.chat.agent.plan.PlanPhrases
import com.bonsai.chat.agent.plan.PlanStatus
import com.bonsai.chat.agent.plan.PlanStep
import com.bonsai.chat.agent.plan.WaitingReason
import com.bonsai.chat.agent.testing.FakeTool
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The microphone-open dispatch guard (ADR 0003, spec § Voice interaction):
 * **no tool that opens another application is dispatched while the microphone is
 * open**, and a plan that needs such an app switch reports that it is awaiting
 * the foreground rather than failing or silently skipping.
 *
 * "Opens another application" is the tool's own declared [backgroundCapable]
 * flag — false for exactly those — never a name check, so this reads the same
 * data the rest of the agent layer does.
 */
class VoiceForegroundGuardTest {

    // ---- the window decision ----------------------------------------------

    @Test
    fun anAppOpeningToolIsAwaitingForegroundWhileTheMicIsOpen() {
        var mic = true
        val guard = VoiceForegroundGuard { mic }
        val opensApp = FakeTool(name = "whatsapp.open_chat", backgroundCapable = false)

        assertEquals(DispatchWindow.AwaitingForeground, guard.windowFor(opensApp))

        mic = false
        assertEquals(DispatchWindow.Open, guard.windowFor(opensApp), "the same tool is fine once the mic is closed")
    }

    @Test
    fun aBackgroundCapableToolIsNeverBlockedByTheMic() {
        val guard = VoiceForegroundGuard { true }
        val internal = FakeTool(name = "calendar.create", backgroundCapable = true)

        // A tool that switches no app may run even mid-dictation.
        assertEquals(DispatchWindow.Open, guard.windowFor(internal))
    }

    // ---- the dispatch guarantee -------------------------------------------

    @Test
    fun noAppOpeningToolIsDispatchedWhileTheMicIsOpen() = runTest {
        val guard = VoiceForegroundGuard { true }
        val opensApp = FakeTool(name = "maps.navigate", backgroundCapable = false)
        var dispatched = false

        val outcome = guard.guard(opensApp) {
            dispatched = true
            opensApp.execute(args(), ctx())
        }

        assertIs<GuardedDispatch.Awaited>(outcome)
        assertFalse(dispatched, "the dispatch lambda must never run while the window is shut")
        assertEquals(0, opensApp.callCount, "no app-opening call is made — not made-then-ignored")
    }

    @Test
    fun anAppOpeningToolDispatchesOnceTheMicIsClosed() = runTest {
        val guard = VoiceForegroundGuard { false }
        val opensApp = FakeTool(name = "maps.navigate", backgroundCapable = false)
        var dispatched = false

        val outcome = guard.guard(opensApp) {
            dispatched = true
            opensApp.execute(args(), ctx())
        }

        assertIs<GuardedDispatch.Dispatched<*>>(outcome)
        assertTrue(dispatched, "an open window runs the dispatch")
        assertEquals(1, opensApp.callCount, "the app-opening tool ran exactly once")
    }

    @Test
    fun aBackgroundCapableToolDispatchesEvenWhileTheMicIsOpen() = runTest {
        val guard = VoiceForegroundGuard { true }
        val internal = FakeTool(name = "calendar.create", backgroundCapable = true)

        val outcome = guard.guard(internal) { internal.execute(args(), ctx()) }

        assertIs<GuardedDispatch.Dispatched<*>>(outcome)
        assertEquals(1, internal.callCount)
    }

    // ---- the park ---------------------------------------------------------

    @Test
    fun parkingSetsAwaitingForegroundAndThePlanReadsAsWaitingForUser() {
        val guard = VoiceForegroundGuard { true }
        val plan = Plan(
            id = "p_fg",
            objective = "open WhatsApp for Sam",
            steps = listOf(PlanStep(id = "s1", toolName = "whatsapp.open_chat")),
            createdAtMs = 1_000L,
            updatedAtMs = 1_000L,
        )

        val parked = guard.parkAwaitingForeground(plan, nowMs = 5_000L)

        assertEquals(WaitingReason.AWAITING_FOREGROUND, parked.waitingReason)
        assertEquals(5_000L, parked.updatedAtMs)
        // The pure status function reads the waiting reason, so the plan is
        // parked on the foreground — not failed and not silently finished.
        assertEquals(PlanStatus.WAITING_FOR_USER, parked.status)
        assertEquals(plan.steps, parked.steps, "no step is abandoned and no outcome is invented")
    }

    // ---- the spoken report is bilingual -----------------------------------

    @Test
    fun theAwaitingForegroundReportIsBilingualAtParity() {
        val english = PlanPhrases.awaitingForeground(ResponseLanguage.ENGLISH)
        val arabic = PlanPhrases.awaitingForeground(ResponseLanguage.ARABIC)

        assertTrue(english.isNotBlank())
        assertTrue(arabic.isNotBlank())
        assertNotEquals(english, arabic, "the two languages must not collapse into one string")
        assertTrue(arabic.any { it.code in 0x0600..0x06FF }, "the Arabic side carries Arabic script")
        assertFalse(english.any { it.code in 0x0600..0x06FF }, "the English side carries no Arabic script")
    }

    // ---- helpers ----------------------------------------------------------

    private fun args() = kotlinx.serialization.json.JsonObject(emptyMap())

    private fun ctx() = com.bonsai.chat.agent.tools.ToolContext(
        planId = "p_fg",
        stepId = "s1",
        idempotencyKey = "k1",
        clock = com.bonsai.chat.agent.testing.FakeMonotonicClock(),
        integrations = com.bonsai.chat.agent.testing.FakePlatformIntegrations(),
    )
}
