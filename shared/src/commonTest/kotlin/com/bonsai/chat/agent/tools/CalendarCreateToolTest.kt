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
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The calendar create tool's declared properties and the three-way honesty
 * ticket 14 turns on: a create is reported VERIFIED only when an independent
 * read-back matched, COMPLETED when the calendar returned a reference but the
 * read-back could not confirm it, and FAILED when the read-back found the event
 * but a field differed. Nothing is invented — a missing title, start or end asks
 * rather than guessing — and nothing is written without the write permission.
 *
 * The distinction is asserted at both layers: on `ToolResult.verified` (the
 * honest signal) and on [settle]'s outcome (what the report and the sentence are
 * built from), so no path can claim a verification that did not occur.
 */
class CalendarCreateToolTest {

    private fun context(integrations: PlatformIntegrations) = ToolContext(
        planId = "adhoc",
        stepId = CalendarCreateTool.NAME,
        idempotencyKey = "adhoc:calendar.create",
        clock = FakeMonotonicClock(),
        integrations = integrations,
    )

    private fun args(
        title: String? = TITLE,
        start: Long? = START,
        end: Long? = END,
    ): kotlinx.serialization.json.JsonObject {
        val parts = buildList {
            title?.let { add("\"title\":\"$it\"") }
            start?.let { add("\"start_epoch_ms\":$it") }
            end?.let { add("\"end_epoch_ms\":$it") }
        }
        return Json.parseToJsonElement("{${parts.joinToString(",")}}").jsonObject
    }

    private fun writeGranted(
        events: List<CalendarEvent> = emptyList(),
        createdRef: CalendarEventRef? = CalendarEventRef(REF),
        requestGranted: Boolean = false,
    ) = FakePlatformIntegrations(
        events = events,
        createdEventRef = createdRef,
        grantedPermissions = setOf(PlatformPermission.CALENDAR_WRITE),
        permissionRequestGranted = requestGranted,
    )

    @Test
    fun theToolDeclaresItselfAnExternalGrantableNonIdempotentVerifiableWrite() {
        val tool = CalendarCreateTool()

        assertEquals("calendar.create", tool.name)
        assertEquals(SideEffect.EXTERNAL, tool.sideEffect, "it writes to a system store outside this app")
        assertEquals(
            ConfirmationPolicy.GRANTABLE,
            tool.confirmation,
            "confirmation is required unless a standing Grant covers it",
        )
        assertEquals(RetrySafety.NOT_IDEMPOTENT, tool.retrySafety, "a second create would be a second event")
        assertTrue(tool.verifiable, "the write is read back, so it can settle VERIFIED")
        assertFalse(tool.backgroundCapable, "a foreground-only write (ADR 0003)")
        assertEquals(listOf("title", "start_epoch_ms", "end_epoch_ms"), tool.args.map { it.name })
        assertTrue(tool.args.all { it.required }, "date, time and title are all needed")
    }

    @Test
    fun aMatchingReadBackSettlesVerified() = runTest {
        val integrations = writeGranted(
            events = listOf(CalendarEvent(CalendarEventRef(REF), TITLE, START, END)),
        )

        val result = CalendarCreateTool().execute(args(), context(integrations))
        val settlement = settle(CalendarCreateTool(), result)

        assertTrue(result.ok)
        assertEquals(true, result.verified, "the event was re-read and matched")
        assertEquals(StepOutcome.VERIFIED, settlement.outcome)
        assertEquals(listOf(CalendarEventDraft(TITLE, START, END)), integrations.createdDrafts, "one write")
        assertEquals(listOf(CalendarEventRef(REF)), integrations.eventReads, "one read-back by the reference")
        assertEquals(CalendarWriteCodec.OP_CREATE, CalendarWriteCodec.operationFrom(result.payload))
    }

    @Test
    fun aReturnedReferenceWhoseReadBackFindsNothingSettlesCompletedNotVerified() = runTest {
        // The provider returned a reference but the event is not there to re-read.
        val integrations = writeGranted(events = emptyList())

        val result = CalendarCreateTool().execute(args(), context(integrations))
        val settlement = settle(CalendarCreateTool(), result)

        assertTrue(result.ok, "the write was acknowledged")
        assertEquals(false, result.verified, "but not confirmed")
        assertEquals(StepOutcome.COMPLETED, settlement.outcome)
        assertTrue(
            settlement.outcome != StepOutcome.VERIFIED,
            "a reference alone is never a verification",
        )
    }

    @Test
    fun aReturnedReferenceWhoseReadBackThrowsSettlesCompletedNotVerified() = runTest {
        val integrations = object : PlatformIntegrations by AbsentPlatformIntegrations {
            override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean = true
            override suspend fun createCalendarEvent(draft: CalendarEventDraft): CalendarEventRef =
                CalendarEventRef(REF)
            override suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent? =
                throw IllegalStateException("provider unreachable on read-back")
        }

        val result = CalendarCreateTool().execute(args(), context(integrations))
        val settlement = settle(CalendarCreateTool(), result)

        assertTrue(result.ok)
        assertEquals(false, result.verified)
        assertEquals(StepOutcome.COMPLETED, settlement.outcome)
    }

    @Test
    fun aReadBackThatDoesNotMatchSettlesFailed() = runTest {
        // The provider stored a different title than the one asked for.
        val integrations = writeGranted(
            events = listOf(CalendarEvent(CalendarEventRef(REF), "Something else", START, END)),
        )

        val result = CalendarCreateTool().execute(args(), context(integrations))
        val settlement = settle(CalendarCreateTool(), result)

        assertFalse(result.ok, "a mismatch is never a success")
        assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
        assertEquals(StepOutcome.FAILED, settlement.outcome)
    }

    @Test
    fun aMissingTitleAsksRatherThanInventingAndWritesNothing() = runTest {
        val integrations = writeGranted()

        val result = CalendarCreateTool().execute(args(title = null), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.MISSING_ARGUMENT, result.failure)
        assertTrue(integrations.createdDrafts.isEmpty(), "nothing is written for a missing field")
        assertTrue(integrations.permissionProbes.isEmpty(), "and no permission is even probed")
        assertNull(result.verified, "no read-back was attempted")
    }

    @Test
    fun aMissingStartOrEndIsAMissingArgumentBeforeAnyWrite() = runTest {
        val integrations = writeGranted()

        val noStart = CalendarCreateTool().execute(args(start = null), context(integrations))
        val noEnd = CalendarCreateTool().execute(args(end = null), context(integrations))

        assertEquals(FailureKind.MISSING_ARGUMENT, noStart.failure)
        assertEquals(FailureKind.MISSING_ARGUMENT, noEnd.failure)
        assertTrue(integrations.createdDrafts.isEmpty())
    }

    @Test
    fun anEndThatIsNotAfterTheStartIsAMissingArgumentNeverAWrite() = runTest {
        val integrations = writeGranted()

        val reversed = CalendarCreateTool().execute(args(start = END, end = START), context(integrations))

        assertEquals(FailureKind.MISSING_ARGUMENT, reversed.failure)
        assertTrue(integrations.createdDrafts.isEmpty())
    }

    @Test
    fun aMissingWritePermissionIsAskedOnceAndDeniedWithoutAWrite() = runTest {
        val integrations = FakePlatformIntegrations(
            grantedPermissions = emptySet(),
            permissionRequestGranted = false,
        )

        val result = CalendarCreateTool().execute(args(), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PERMISSION_DENIED, result.failure)
        assertEquals(
            listOf(PlatformPermission.CALENDAR_WRITE),
            integrations.permissionRequests,
            "the write permission is asked for once, at first need",
        )
        assertTrue(integrations.createdDrafts.isEmpty(), "denied means nothing is written")
    }

    @Test
    fun aRefusedWriteIsAFailureWithNoReadBack() = runTest {
        val integrations = writeGranted(createdRef = null)

        val result = CalendarCreateTool().execute(args(), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
        assertTrue(integrations.eventReads.isEmpty(), "no reference means nothing to read back")
    }

    private companion object {
        const val TITLE = "Standup"
        const val START = 1_000L
        const val END = 2_000L
        const val REF = "evt-1"
    }
}
