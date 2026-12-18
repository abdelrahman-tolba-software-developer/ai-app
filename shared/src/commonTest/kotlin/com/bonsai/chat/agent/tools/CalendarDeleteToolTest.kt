package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.calendar.CalendarWriteCodec
import com.bonsai.chat.agent.platform.AbsentPlatformIntegrations
import com.bonsai.chat.agent.platform.CalendarEvent
import com.bonsai.chat.agent.platform.CalendarEventRef
import com.bonsai.chat.agent.platform.PlatformIntegrations
import com.bonsai.chat.agent.platform.PlatformPermission
import com.bonsai.chat.agent.settle
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The calendar delete tool's declared properties and its read-back honesty
 * (ticket 15). A delete is verified by *confirmed absence*: VERIFIED only when
 * the event was re-read and nothing came back, COMPLETED when the provider
 * accepted the removal but absence could not be re-read, FAILED when the event
 * was still there. An event that cannot be found in the first place is NO_MATCH
 * with no removal dispatched.
 */
class CalendarDeleteToolTest {

    private fun context(integrations: PlatformIntegrations) = ToolContext(
        planId = "adhoc",
        stepId = CalendarDeleteTool.NAME,
        idempotencyKey = "adhoc:calendar.delete",
        clock = FakeMonotonicClock(),
        integrations = integrations,
    )

    private fun args(id: String? = REF): JsonObject {
        val body = id?.let { "{\"id\":\"$it\"}" } ?: "{}"
        return Json.parseToJsonElement(body).jsonObject
    }

    private fun writeGranted(
        events: List<CalendarEvent> = emptyList(),
        deleteAccepted: Boolean = true,
        requestGranted: Boolean = false,
    ) = FakePlatformIntegrations(
        events = events,
        deleteAccepted = deleteAccepted,
        grantedPermissions = setOf(PlatformPermission.CALENDAR_WRITE),
        permissionRequestGranted = requestGranted,
    )

    private val existing = CalendarEvent(CalendarEventRef(REF), "Standup", 1_000L, 2_000L)

    @Test
    fun theToolDeclaresItselfAnExternalGrantableNonIdempotentVerifiableWrite() {
        val tool = CalendarDeleteTool()

        assertEquals("calendar.delete", tool.name)
        assertEquals(SideEffect.EXTERNAL, tool.sideEffect)
        assertEquals(ConfirmationPolicy.GRANTABLE, tool.confirmation)
        assertEquals(RetrySafety.NOT_IDEMPOTENT, tool.retrySafety)
        assertTrue(tool.verifiable)
        assertFalse(tool.backgroundCapable)
        assertEquals(listOf("id"), tool.args.map { it.name })
        assertTrue(tool.args.all { it.required })
    }

    @Test
    fun aDeleteIsVerifiedByConfirmedAbsence() = runTest {
        val integrations = writeGranted(events = listOf(existing))

        val result = CalendarDeleteTool().execute(args(), context(integrations))
        val settlement = settle(CalendarDeleteTool(), result)

        assertTrue(result.ok)
        assertEquals(true, result.verified, "the event was re-read and it was gone")
        assertEquals(StepOutcome.VERIFIED, settlement.outcome)
        assertEquals(listOf(CalendarEventRef(REF)), integrations.deletedEvents, "one removal")
        assertEquals(CalendarWriteCodec.OP_DELETE, CalendarWriteCodec.operationFrom(result.payload))
    }

    @Test
    fun anEventThatCannotBeFoundIsNoMatchWithNoRemoval() = runTest {
        val integrations = writeGranted(events = emptyList())

        val result = CalendarDeleteTool().execute(args(), context(integrations))
        val settlement = settle(CalendarDeleteTool(), result)

        assertFalse(result.ok)
        assertEquals(FailureKind.NO_MATCH, result.failure)
        assertEquals(StepOutcome.FAILED, settlement.outcome)
        assertTrue(integrations.deletedEvents.isEmpty(), "nothing is removed for an event that is not there")
    }

    @Test
    fun anEventStillPresentAfterRemovalSettlesFailed() = runTest {
        val integrations = object : PlatformIntegrations by AbsentPlatformIntegrations {
            override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean = true
            override suspend fun deleteCalendarEvent(ref: CalendarEventRef): Boolean = true
            // A dishonest provider: it reports the removal but the event remains.
            override suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent = existing
        }

        val result = CalendarDeleteTool().execute(args(), context(integrations))
        val settlement = settle(CalendarDeleteTool(), result)

        assertFalse(result.ok, "a removal the calendar did not honour is never a success")
        assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
        assertEquals(StepOutcome.FAILED, settlement.outcome)
    }

    @Test
    fun anAcceptedRemovalWhoseReadBackThrowsSettlesCompletedNotVerified() = runTest {
        val integrations = object : PlatformIntegrations by AbsentPlatformIntegrations {
            private var reads = 0
            override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean = true
            override suspend fun deleteCalendarEvent(ref: CalendarEventRef): Boolean = true
            override suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent? {
                reads++
                if (reads == 1) return existing
                throw IllegalStateException("absence could not be re-read")
            }
        }

        val result = CalendarDeleteTool().execute(args(), context(integrations))
        val settlement = settle(CalendarDeleteTool(), result)

        assertTrue(result.ok)
        assertEquals(false, result.verified, "absence was never confirmed")
        assertEquals(StepOutcome.COMPLETED, settlement.outcome)
        assertTrue(settlement.outcome != StepOutcome.VERIFIED)
    }

    @Test
    fun aMissingIdIsAMissingArgumentBeforeAnyRemoval() = runTest {
        val integrations = writeGranted(events = listOf(existing))

        val result = CalendarDeleteTool().execute(args(id = null), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.MISSING_ARGUMENT, result.failure)
        assertTrue(integrations.deletedEvents.isEmpty())
        assertNull(result.verified)
    }

    @Test
    fun aMissingWritePermissionIsAskedOnceAndDeniedWithoutARemoval() = runTest {
        val integrations = FakePlatformIntegrations(
            events = listOf(existing),
            grantedPermissions = emptySet(),
            permissionRequestGranted = false,
        )

        val result = CalendarDeleteTool().execute(args(), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PERMISSION_DENIED, result.failure)
        assertEquals(listOf(PlatformPermission.CALENDAR_WRITE), integrations.permissionRequests)
        assertTrue(integrations.deletedEvents.isEmpty())
    }

    @Test
    fun aRefusedRemovalIsAFailureWithNoVerifiedClaim() = runTest {
        val integrations = writeGranted(events = listOf(existing), deleteAccepted = false)

        val result = CalendarDeleteTool().execute(args(), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
        assertNull(result.verified)
    }

    private companion object {
        const val REF = "evt-1"
    }
}
