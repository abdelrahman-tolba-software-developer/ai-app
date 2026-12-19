package com.bonsai.chat.agent.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The permission bridge as the Activity sees it: a dialog is shown, a person
 * answers — or does not — and the turn learns the truth.
 *
 * The properties this file exists to protect:
 *  - a displayed dialog is never reported as a denial; the wait ends with the
 *    actual answer;
 *  - an answer that arrives while nobody is waiting authorises nothing later, so a
 *    stale `onRequestPermissionsResult` cannot grant a future action;
 *  - one dialog is on screen at a time, and a queued request still gets to ask
 *    once the first is answered;
 *  - a turn that is cancelled, or an Activity that goes away, never leaves the
 *    bridge unable to ask again.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PermissionRequestTest {
    @Test fun firstGrantResumesTheWaitingTurn() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val bridge = PermissionRequest()
            var launched = false
            bridge.requester = { launched = true }
            val result = async { bridge.request() }
            runCurrent()
            assertTrue(launched)
            assertFalse(result.isCompleted, "A displayed dialog is not a denial")
            bridge.complete(true)
            runCurrent()
            assertTrue(result.await())
        } finally { Dispatchers.resetMain() }
    }

    @Test fun destructionResolvesWithoutAuthorizingAnAction() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val bridge = PermissionRequest()
            bridge.requester = {}
            val result = async { bridge.request() }
            runCurrent()
            bridge.clear()
            runCurrent()
            assertFalse(result.await())
            assertFalse(bridge.request())
        } finally { Dispatchers.resetMain() }
    }

    @Test fun anAnswerWithNobodyWaitingAuthorisesNothingLater() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val bridge = PermissionRequest()
            var launched = false
            bridge.requester = { launched = true }
            // A callback from a dialog that already ended — the turn it belonged to
            // is gone, and its answer must not carry over to the next action.
            bridge.complete(true)
            runCurrent()

            val result = async { bridge.request() }
            runCurrent()
            assertTrue(launched, "the request shows its own dialog")
            assertFalse(result.isCompleted, "and a stale answer does not fill it in")

            bridge.complete(false)
            runCurrent()
            assertFalse(result.await())
        } finally { Dispatchers.resetMain() }
    }

    @Test fun aQueuedRequestAsksOnceTheFirstDialogIsAnswered() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val bridge = PermissionRequest()
            var launches = 0
            bridge.requester = { launches++ }

            val first = async { bridge.request() }
            val second = async { bridge.request() }
            advanceUntilIdle()
            assertEquals(1, launches, "one dialog on screen, never two stacked")

            bridge.complete(false)
            advanceUntilIdle()
            assertFalse(first.await())
            assertEquals(2, launches, "the queued request gets its own answer")

            bridge.complete(true)
            advanceUntilIdle()
            assertTrue(second.await())
        } finally { Dispatchers.resetMain() }
    }

    @Test fun aCancelledTurnLeavesTheBridgeAbleToAskAgain() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val bridge = PermissionRequest()
            var launches = 0
            bridge.requester = { launches++ }
            val first = async { bridge.request() }
            advanceUntilIdle()
            assertEquals(1, launches)

            // The step was timed out or the user pressed stop while the dialog was
            // up: whoever asked is gone, and the next action must still be able to.
            first.cancel()
            advanceUntilIdle()

            val second = async { bridge.request() }
            advanceUntilIdle()
            assertEquals(2, launches, "permission asking did not die with the cancelled turn")
            bridge.complete(true)
            advanceUntilIdle()
            assertTrue(second.await())
        } finally { Dispatchers.resetMain() }
    }

    @Test fun noLauncherMeansNoDialogAndAnHonestDenial() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val bridge = PermissionRequest()

            assertFalse(bridge.request(), "with no Activity alive there is nothing to ask from")
        } finally { Dispatchers.resetMain() }
    }
}
