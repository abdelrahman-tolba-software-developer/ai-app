package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.calendar.CalendarWriteCodec
import com.bonsai.chat.agent.platform.AbsentPlatformIntegrations
import com.bonsai.chat.agent.platform.CalendarEvent
import com.bonsai.chat.agent.platform.CalendarEventDraft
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
 * The calendar update tool's declared properties and its read-back honesty
 * (ticket 15). An update is VERIFIED only when the changed event was re-read and
 * its title, start and end matched; COMPLETED when the provider accepted the
 * write but the read-back could not confirm it; FAILED on a mismatch. An event
 * that cannot be found is NO_MATCH with no write dispatched — the assistant never
 * reports a change it could not make.
 */
class CalendarUpdateToolTest {

    private fun context(integrations: PlatformIntegrations) = ToolContext(
        planId = "adhoc",
        stepId = CalendarUpdateTool.NAME,
        idempotencyKey = "adhoc:calendar.update",
        clock = FakeMonotonicClock(),
        integrations = integrations,
    )

    private fun args(
        id: String? = REF,
        title: String? = NEW_TITLE,
        start: Long? = NEW_START,
        end: Long? = NEW_END,
    ): JsonObject {
        val parts = buildList {
            id?.let { add("\"id\":\"$it\"") }
            title?.let { add("\"title\":\"$it\"") }
            start?.let { add("\"start_epoch_ms\":$it") }
            end?.let { add("\"end_epoch_ms\":$it") }
        }
        return Json.parseToJsonElement("{${parts.joinToString(",")}}").jsonObject
    }

    private fun writeGranted(
        events: List<CalendarEvent> = emptyList(),
        updateAccepted: Boolean = true,
        requestGranted: Boolean = false,
    ) = FakePlatformIntegrations(
        events = events,
        updateAccepted = updateAccepted,
        grantedPermissions = setOf(PlatformPermission.CALENDAR_WRITE),
        permissionRequestGranted = requestGranted,
    )

    private val existing = CalendarEvent(CalendarEventRef(REF), "Old title", 1_000L, 2_000L)

    @Test
    fun theToolDeclaresItselfAnExternalGrantableNonIdempotentVerifiableWrite() {
        val tool = CalendarUpdateTool()

        assertEquals("calendar.update", tool.name)
        assertEquals(SideEffect.EXTERNAL, tool.sideEffect)
        assertEquals(ConfirmationPolicy.GRANTABLE, tool.confirmation)
        assertEquals(RetrySafety.NOT_IDEMPOTENT, tool.retrySafety)
        assertTrue(tool.verifiable)
        assertFalse(tool.backgroundCapable)
        assertEquals(listOf("id", "title", "start_epoch_ms", "end_epoch_ms"), tool.args.map { it.name })
        assertTrue(tool.args.all { it.required })
    }

    @Test
    fun aMatchingReadBackSettlesVerified() = runTest {
        val integrations = writeGranted(events = listOf(existing))

        val result = CalendarUpdateTool().execute(args(), context(integrations))
        val settlement = settle(CalendarUpdateTool(), result)

        assertTrue(result.ok)
        assertEquals(true, result.verified)
        assertEquals(StepOutcome.VERIFIED, settlement.outcome)
        assertEquals(
            listOf(CalendarEventRef(REF) to CalendarEventDraft(NEW_TITLE, NEW_START, NEW_END)),
            integrations.updatedEvents,
            "one update, with the reference it targeted",
        )
        assertEquals(CalendarWriteCodec.OP_UPDATE, CalendarWriteCodec.operationFrom(result.payload))
    }

    @Test
    fun anEventThatCannotBeFoundIsNoMatchWithNoWrite() = runTest {
        val integrations = writeGranted(events = emptyList())

        val result = CalendarUpdateTool().execute(args(), context(integrations))
        val settlement = settle(CalendarUpdateTool(), result)

        assertFalse(result.ok)
        assertEquals(FailureKind.NO_MATCH, result.failure)
        assertEquals(StepOutcome.FAILED, settlement.outcome)
        assertTrue(integrations.updatedEvents.isEmpty(), "nothing is written for an event that is not there")
    }

    @Test
    fun anAcceptedWriteWhoseReadBackThrowsSettlesCompletedNotVerified() = runTest {
        val integrations = object : PlatformIntegrations by AbsentPlatformIntegrations {
            private var reads = 0
            override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean = true
            override suspend fun updateCalendarEvent(ref: CalendarEventRef, draft: CalendarEventDraft): Boolean = true
            override suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent? {
                reads++
                // The pre-check finds the event; the confirming read-back fails.
                if (reads == 1) return existing
                throw IllegalStateException("read-back unreachable")
            }
        }

        val result = CalendarUpdateTool().execute(args(), context(integrations))
        val settlement = settle(CalendarUpdateTool(), result)

        assertTrue(result.ok)
        assertEquals(false, result.verified)
        assertEquals(StepOutcome.COMPLETED, settlement.outcome)
    }

    @Test
    fun aReadBackThatDoesNotMatchSettlesFailed() = runTest {
        val integrations = object : PlatformIntegrations by AbsentPlatformIntegrations {
            private var reads = 0
            override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean = true
            override suspend fun updateCalendarEvent(ref: CalendarEventRef, draft: CalendarEventDraft): Boolean = true
            override suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent? {
                reads++
                if (reads == 1) return existing
                // The provider stored something other than what was asked for.
                return CalendarEvent(ref, "Not what was asked", NEW_START, NEW_END)
            }
        }

        val result = CalendarUpdateTool().execute(args(), context(integrations))
        val settlement = settle(CalendarUpdateTool(), result)

        assertFalse(result.ok)
        assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
        assertEquals(StepOutcome.FAILED, settlement.outcome)
    }

    @Test
    fun aPreCheckReadThatThrowsIsAPlatformErrorNotANoMatch() = runTest {
        val integrations = object : PlatformIntegrations by AbsentPlatformIntegrations {
            override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean = true
            override suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent? =
                throw IllegalStateException("could not read to find the event")
        }

        val result = CalendarUpdateTool().execute(args(), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
    }

    @Test
    fun aMissingIdIsAMissingArgumentBeforeAnyWrite() = runTest {
        val integrations = writeGranted(events = listOf(existing))

        val result = CalendarUpdateTool().execute(args(id = null), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.MISSING_ARGUMENT, result.failure)
        assertTrue(integrations.updatedEvents.isEmpty())
        assertNull(result.verified)
    }

    @Test
    fun aMissingWritePermissionIsAskedOnceAndDeniedWithoutAWrite() = runTest {
        val integrations = FakePlatformIntegrations(
            events = listOf(existing),
            grantedPermissions = emptySet(),
            permissionRequestGranted = false,
        )

        val result = CalendarUpdateTool().execute(args(), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PERMISSION_DENIED, result.failure)
        assertEquals(listOf(PlatformPermission.CALENDAR_WRITE), integrations.permissionRequests)
        assertTrue(integrations.updatedEvents.isEmpty())
    }

    @Test
    fun aRefusedUpdateIsAFailureWithNoVerifiedClaim() = runTest {
        val integrations = writeGranted(events = listOf(existing), updateAccepted = false)

        val result = CalendarUpdateTool().execute(args(), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
        assertNull(result.verified)
    }

    private companion object {
        const val REF = "evt-1"
        const val NEW_TITLE = "New title"
        const val NEW_START = 5_000L
        const val NEW_END = 6_000L
    }
}
