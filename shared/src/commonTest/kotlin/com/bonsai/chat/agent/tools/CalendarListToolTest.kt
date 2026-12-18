package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.calendar.CalendarReadCodec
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
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The calendar read tool's declared properties and its honest outcomes.
 *
 * The properties the ticket cares about, asserted directly:
 *  - read-only by declaration, so `settle` answers COMPLETED and no Grant,
 *    confirmation card or receipt is anywhere on this path;
 *  - the permission is probed before every read and asked for, once, at first
 *    need — and a denial is PERMISSION_DENIED, never an empty range dressed up
 *    as "nothing scheduled";
 *  - a range the read actually saw and found empty is the opposite case: a
 *    success carrying an empty event list, told apart from a denial by the
 *    payload shape (an empty `events` array, not a missing one);
 *  - events come back soonest-first whatever the provider order; a missing or
 *    reversed range is MISSING_ARGUMENT before any probe or read; a provider
 *    that throws is PLATFORM_ERROR — failure is always a value.
 */
class CalendarListToolTest {

    private fun context(integrations: PlatformIntegrations) = ToolContext(
        planId = "adhoc",
        stepId = CalendarListTool.NAME,
        idempotencyKey = "adhoc:calendar.list",
        clock = FakeMonotonicClock(),
        integrations = integrations,
    )

    private fun args(from: Long = FROM, to: Long = TO) =
        Json.parseToJsonElement("""{"from_epoch_ms":$from,"to_epoch_ms":$to}""").jsonObject

    private fun granted(
        events: List<CalendarEvent> = emptyList(),
        requestGranted: Boolean = false,
    ) = FakePlatformIntegrations(
        events = events,
        grantedPermissions = setOf(PlatformPermission.CALENDAR),
        permissionRequestGranted = requestGranted,
    )

    // A fixed range and three events inside it, deliberately listed out of
    // start order so the tool's own ordering is what the assertions see.
    private val standup = CalendarEvent(CalendarEventRef("e1"), "Standup", 1_200, 1_500)
    private val lunch = CalendarEvent(CalendarEventRef("e2"), "Lunch", 1_000, 1_100)
    private val review = CalendarEvent(CalendarEventRef("e3"), "Review", 1_800, 1_900)

    @Test
    fun theToolDeclaresItselfReadOnlyUnconfirmedAndSafeToRetry() {
        val tool = CalendarListTool()

        assertEquals("calendar.list", tool.name)
        assertEquals(SideEffect.NONE, tool.sideEffect, "a read has no side effect")
        assertEquals(ConfirmationPolicy.NEVER, tool.confirmation, "reading changes nothing")
        assertEquals(RetrySafety.IDEMPOTENT, tool.retrySafety)
        assertFalse(tool.verifiable, "settle never consults it for NONE: the read is its own evidence")
        assertTrue(tool.backgroundCapable, "nothing is displayed")
        assertEquals(listOf("from_epoch_ms", "to_epoch_ms"), tool.args.map { it.name })
        assertTrue(tool.args.all { it.required }, "a range needs both bounds")
        // The declared outcome the orchestrator derives from those properties:
        val settlement = settle(
            tool,
            ToolResult(
                ok = true,
                payload = CalendarReadCodec.rangePayload(FROM, TO, listOf(lunch)),
                summary = "read",
            ),
        )
        assertEquals(StepOutcome.COMPLETED, settlement.outcome)
    }

    @Test
    fun aRangeWithEventsCompletesCarryingTheEventsItRead() = runTest {
        val integrations = granted(events = listOf(lunch))

        val result = CalendarListTool().execute(args(), context(integrations))

        assertTrue(result.ok)
        assertNull(result.failure)
        assertEquals(listOf(FROM to TO), integrations.rangeReads, "one range read, exactly once")
        assertEquals(listOf(lunch), CalendarReadCodec.eventsFrom(result.payload))
        assertEquals(FROM to TO, CalendarReadCodec.rangeFrom(result.payload))
    }

    @Test
    fun eventsComeBackSoonestFirstWhateverTheProviderOrder() = runTest {
        val integrations = granted(events = listOf(standup, lunch, review))

        val result = CalendarListTool().execute(args(), context(integrations))

        assertTrue(result.ok)
        assertEquals(
            listOf(lunch, standup, review),
            CalendarReadCodec.eventsFrom(result.payload),
            "ordered by start, not by the order the provider returned",
        )
    }

    @Test
    fun anEmptyRangeIsASuccessCarryingNoEventsAndNeverAFailure() = runTest {
        val integrations = granted(events = emptyList())

        val result = CalendarListTool().execute(args(), context(integrations))

        assertTrue(result.ok, "a range the read saw and found empty is an honest answer")
        assertNull(result.failure)
        assertEquals(listOf(FROM to TO), integrations.rangeReads, "the read actually ran")
        // The load-bearing shape: the events key is present but empty, which is
        // how a genuinely empty range is told apart from a denial (no key).
        assertEquals(emptyList(), CalendarReadCodec.eventsFrom(result.payload))
    }

    @Test
    fun aMissingPermissionIsAskedOnceAtFirstNeedAndThenReads() = runTest {
        val integrations = FakePlatformIntegrations(
            events = listOf(lunch),
            grantedPermissions = emptySet(),
            permissionRequestGranted = true,
        )

        val result = CalendarListTool().execute(args(), context(integrations))

        assertTrue(result.ok, "iOS suspends to the dialog result, so the same turn can read")
        assertEquals(listOf(PlatformPermission.CALENDAR), integrations.permissionRequests, "asked exactly once")
        assertEquals(listOf(FROM to TO), integrations.rangeReads)
    }

    @Test
    fun aDeniedPermissionIsPermissionDeniedAndNeverLooksLikeAnEmptyRange() = runTest {
        val integrations = FakePlatformIntegrations(
            events = emptyList(),
            grantedPermissions = emptySet(),
            permissionRequestGranted = false,
        )

        val result = CalendarListTool().execute(args(), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PERMISSION_DENIED, result.failure)
        assertTrue(integrations.rangeReads.isEmpty(), "nothing is read without the permission")
        assertEquals(listOf(PlatformPermission.CALENDAR), integrations.permissionRequests)
        // The denial still names the range asked for, but carries NO events key:
        // eventsFrom is null here, where an empty range answers an empty list.
        assertEquals(FROM to TO, CalendarReadCodec.rangeFrom(result.payload))
        assertNull(CalendarReadCodec.eventsFrom(result.payload), "a denial is not an empty schedule")
    }

    @Test
    fun aHeldPermissionIsNeverReAsked() = runTest {
        val integrations = granted(events = listOf(lunch))

        CalendarListTool().execute(args(), context(integrations))

        assertTrue(integrations.permissionRequests.isEmpty(), "ADR 0005: ask at first need, never again")
        assertEquals(listOf(PlatformPermission.CALENDAR), integrations.permissionProbes)
    }

    @Test
    fun aMissingRangeIsAMissingArgumentBeforeAnyProbeOrRead() = runTest {
        val integrations = granted()

        val missing = CalendarListTool().execute(Json.parseToJsonElement("{}").jsonObject, context(integrations))

        assertEquals(FailureKind.MISSING_ARGUMENT, missing.failure)
        assertTrue(integrations.permissionProbes.isEmpty())
        assertTrue(integrations.rangeReads.isEmpty())
    }

    @Test
    fun anEmptyOrReversedRangeIsAMissingArgumentNeverAnEmptySchedule() = runTest {
        val integrations = granted()

        val reversed = CalendarListTool().execute(args(from = TO, to = FROM), context(integrations))
        val empty = CalendarListTool().execute(args(from = FROM, to = FROM), context(integrations))

        assertEquals(FailureKind.MISSING_ARGUMENT, reversed.failure)
        assertEquals(FailureKind.MISSING_ARGUMENT, empty.failure)
        // Refusing a bad range before the read keeps "nothing scheduled" meaning
        // only a range the read actually saw and found empty.
        assertTrue(integrations.rangeReads.isEmpty())
        assertEquals(TO to FROM, CalendarReadCodec.rangeFrom(reversed.payload), "the reversed range is still named")
    }

    @Test
    fun aProviderThatThrowsIsAValueNeverAnException() = runTest {
        val integrations = object : PlatformIntegrations by AbsentPlatformIntegrations {
            override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean = true
            override suspend fun readCalendarEvents(fromEpochMs: Long, toEpochMs: Long): List<CalendarEvent> =
                throw IllegalStateException("provider died")
        }

        val result = CalendarListTool().execute(args(), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
        assertEquals(FROM to TO, CalendarReadCodec.rangeFrom(result.payload))
        assertNull(CalendarReadCodec.eventsFrom(result.payload))
    }

    private companion object {
        const val FROM = 1_000L
        const val TO = 2_000L
    }
}
