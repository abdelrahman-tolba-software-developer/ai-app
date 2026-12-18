package com.bonsai.chat.agent.grants

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The bridge between a waiting dispatch and the card that asks the user.
 *
 * The properties this file exists to protect:
 *  - [ConfirmationController.request] publishes the card and suspends until the
 *    user decides, so a step cannot reach the platform before an answer;
 *  - [ConfirmationController.decide] completes exactly that wait and the card is
 *    cleared afterwards;
 *  - a cancelled wait is never read as an approval, and never leaves the card up;
 *  - a late tap with nothing pending invents no decision.
 */
class ConfirmationControllerTest {

    @Test
    fun requestPublishesTheCardAndReturnsTheUsersDecision() = runTest {
        val controller = ConfirmationController()
        val fields = listOf(ResolvedField("Number", "+201001234567"))

        val waiting = async { controller.request("phone.dial", GrantLanguage.ARABIC, fields) }
        val card = controller.pending.first { it != null }!!
        assertEquals("phone.dial", card.toolName)
        assertEquals(GrantLanguage.ARABIC, card.language, "the card reads in the user's language")
        assertEquals(fields, card.fields, "it carries the resolved values, never placeholders")

        controller.decide(ConfirmationDecision.APPROVE_ALWAYS)

        assertEquals(ConfirmationDecision.APPROVE_ALWAYS, waiting.await())
        assertNull(controller.pending.value, "the card is cleared once the user has answered")
    }

    @Test
    fun cancellingTheWaitingTurnRethrowsAndIsNeverADenial() = runTest {
        val controller = ConfirmationController()
        var outcome: ConfirmationDecision? = null
        var cancellationPropagated = false
        val job = launch {
            try {
                outcome = controller.request("phone.dial", GrantLanguage.ENGLISH, emptyList())
            } catch (cancellation: CancellationException) {
                // The fix: the cancellation is rethrown, not swallowed into a
                // DENY, so structured concurrency abandons the whole turn.
                cancellationPropagated = true
                throw cancellation
            }
        }

        controller.pending.first { it != null }
        job.cancelAndJoin()

        assertNull(controller.pending.value, "a dismissed card never leaves the UI stuck on a decision")
        assertNull(outcome, "cancellation is never converted into a decision, not even DENY")
        assertTrue(cancellationPropagated, "the CancellationException is rethrown so the turn is abandoned")
        assertTrue(job.isCancelled, "structured concurrency sees the turn cancelled, not completed")
    }

    @Test
    fun aTapWithNothingPendingInventsNoDecision() = runTest {
        val controller = ConfirmationController()

        controller.decide(ConfirmationDecision.APPROVE_ALWAYS)

        assertNull(controller.pending.value, "a late tap on a dismissed card cannot invent a pending confirmation")
    }
}
