package com.bonsai.chat.agent.schedule

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.platform.NotificationAction
import com.bonsai.chat.agent.testing.FakePlatformNotifier
import com.bonsai.chat.agent.testing.FakePlatformScheduler
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ticket 26 behaviour of [ScheduleService]: recurrence, snooze, honest
 * missed-occurrence handling and notification authorization.
 *
 * The properties under test are the ones the ticket fixes: a recurring reminder
 * computes and re-arms its next occurrence, snooze is capped at three per
 * occurrence, a missed occurrence is surfaced exactly once and never fired late,
 * and nothing at all is requested or armed while the assistant is off.
 */
class ScheduleTicket26Test {

    // ---- recurrence ---------------------------------------------------------

    @Test
    fun theNextOccurrenceOfADailyReminderIsTomorrowAtTheSameTime() {
        val h = harness()
        val daily = recurring(
            id = "s_daily",
            frequency = RecurrenceFrequency.DAILY,
            hour = 9,
            minute = 0,
            nextFireAtMs = NOW,
        )

        val next = h.service.nextOccurrenceMs(daily, NOW, TimeZone.UTC)

        assertEquals(TODAY.plus(DatePeriod(days = 1)).atTime(9, 0).toInstant(TimeZone.UTC).toEpochMilliseconds(), next)
    }

    @Test
    fun theNextOccurrenceOfAWeeklyReminderIsTheNextMatchingWeekday() {
        val h = harness()
        // TODAY is Friday 2026-12-18; the next Monday is three days later.
        val weekly = recurring(
            id = "s_weekly",
            frequency = RecurrenceFrequency.WEEKLY,
            weekdays = listOf(1),
            hour = 9,
            minute = 0,
            nextFireAtMs = NOW,
        )

        val next = h.service.nextOccurrenceMs(weekly, NOW, TimeZone.UTC)

        assertEquals(TODAY.plus(DatePeriod(days = 3)).atTime(9, 0).toInstant(TimeZone.UTC).toEpochMilliseconds(), next)
    }

    @Test
    fun aOneShotHasNoNextOccurrence() {
        val h = harness()
        val oneShot = oneShot(id = "s_once", nextFireAtMs = NOW + 3_600_000L)

        assertNull(h.service.nextOccurrenceMs(oneShot, NOW, TimeZone.UTC))
    }

    @Test
    fun aRecurringReminderThatFiresReArmsForItsNextOccurrence() = runTest {
        val h = harness()
        h.store.save(
            recurring(
                id = "s_daily",
                frequency = RecurrenceFrequency.DAILY,
                hour = 9,
                minute = 0,
                nextFireAtMs = NOW,
            ),
        )

        val outcome = h.service.onTrigger("s_daily")

        assertTrue(outcome is ScheduleTriggerOutcome.Recurred, "a recurring reminder recurs: $outcome")
        val stored = h.store.find("s_daily")
        assertEquals(ScheduleState.ACTIVE, stored?.state)
        assertEquals(
            TODAY.plus(DatePeriod(days = 1)).atTime(9, 0).toInstant(TimeZone.UTC).toEpochMilliseconds(),
            stored?.nextFireAtMs,
            "the next occurrence is computed and stored",
        )
        assertTrue(h.scheduler.pendingIds().contains("s_daily"), "and re-armed on the platform")
    }

    @Test
    fun aZoneChangeRecomputesARecurringReminderButLeavesAPastOneShotMissed() {
        val h = harness()
        val daily = recurring(
            id = "s_daily",
            frequency = RecurrenceFrequency.DAILY,
            hour = 9,
            minute = 0,
            nextFireAtMs = NOW,
        )
        val recomputed = h.service.recomputeForZone(daily, TimeZone.UTC, NOW)
        assertTrue(recomputed != null && recomputed > NOW, "a recurring reminder is recomputed into the future")

        val pastOneShot = oneShot(id = "s_past", nextFireAtMs = NOW - 1_000L)
        assertNull(
            h.service.recomputeForZone(pastOneShot, TimeZone.UTC, NOW),
            "a one-shot that would move into the past is surfaced as missed, not fired",
        )
    }

    // ---- snooze -------------------------------------------------------------

    @Test
    fun snoozingAdvancesTheFireTimeAndIncrementsTheCount() = runTest {
        val h = harness()
        h.store.save(oneShot(id = "s_once", nextFireAtMs = NOW + 3_600_000L))

        val outcome = h.service.snooze("s_once", 10)

        assertTrue(outcome is SnoozeOutcome.Snoozed, "the snooze must be applied: $outcome")
        val stored = h.store.find("s_once")
        assertEquals(ScheduleState.SNOOZED, stored?.state)
        assertEquals(NOW + 10 * 60_000L, stored?.nextFireAtMs)
        assertEquals(1, stored?.snoozeCount)
        assertTrue(h.scheduler.pendingIds().contains("s_once"), "the snooze is re-armed")
        val posted = h.notifier.posted.last()
        assertEquals(SchedulePhrases.snoozedBody(10), posted.body)
        assertEquals(
            listOf(
                NotificationAction.RUN_NOW,
                NotificationAction.SNOOZE_10,
                NotificationAction.SNOOZE_60,
                NotificationAction.DISMISS,
            ),
            posted.actions,
        )
    }

    @Test
    fun snoozeIsCappedAtThreePerOccurrence() = runTest {
        val h = harness()
        h.store.save(oneShot(id = "s_once", nextFireAtMs = NOW + 3_600_000L))

        assertTrue(h.service.snooze("s_once", 10) is SnoozeOutcome.Snoozed)
        assertTrue(h.service.snooze("s_once", 10) is SnoozeOutcome.Snoozed)
        val third = h.service.snooze("s_once", 10)
        assertTrue(third is SnoozeOutcome.Snoozed)
        assertEquals(3, h.store.find("s_once")?.snoozeCount)

        val postedAfterThird = h.notifier.posted.size
        val fourth = h.service.snooze("s_once", 10)
        assertTrue(fourth is SnoozeOutcome.Capped, "the fourth snooze is refused: $fourth")
        assertEquals(3, h.store.find("s_once")?.snoozeCount, "the count does not move past the cap")
        assertEquals(postedAfterThird, h.notifier.posted.size, "a capped snooze posts nothing")
    }

    @Test
    fun theSnoozeActionsAreDroppedOnceTheCapIsReached() = runTest {
        val h = harness()
        h.store.save(oneShot(id = "s_once", nextFireAtMs = NOW + 3_600_000L))

        h.service.snooze("s_once", 10)
        h.service.snooze("s_once", 10)
        h.service.snooze("s_once", 10)

        assertEquals(
            listOf(NotificationAction.RUN_NOW, NotificationAction.DISMISS),
            h.notifier.posted.last().actions,
            "with no snoozes left the shade offers only Run now and Dismiss",
        )
    }

    @Test
    fun snoozingIsRefusedWhileTheAssistantIsOff() = runTest {
        val h = harness(enabled = false)
        h.store.save(oneShot(id = "s_once", nextFireAtMs = NOW + 3_600_000L))

        assertEquals(SnoozeOutcome.GateOff, h.service.snooze("s_once", 10))
        assertTrue(h.scheduler.operations.isEmpty(), "the platform is never reached while off")
    }

    @Test
    fun snoozingAnUnknownScheduleDoesNothing() = runTest {
        val h = harness()
        assertEquals(SnoozeOutcome.Unknown, h.service.snooze("s_missing", 10))
    }

    // ---- missed occurrences -------------------------------------------------

    @Test
    fun aReminderPastTheToleranceIsMarkedMissedAndSurfacedOnceWithRunNowAndDismiss() = runTest {
        val h = harness()
        // 60s + 15min tolerance + 1s, so it is unambiguously past the window.
        val longPast = NOW - (60_000L + SchedulePhrases.TOLERANCE_MINUTES * 60_000L + 1_000L)
        h.store.save(oneShot(id = "s_late", nextFireAtMs = longPast))

        val report = (h.service.rearmAll() as ScheduleRearmOutcome.Report).report

        assertEquals(listOf("s_late"), report.missed)
        val stored = h.store.find("s_late")
        assertEquals(ScheduleState.MISSED, stored?.state)
        assertEquals(0L, stored?.nextFireAtMs)
        val posted = h.notifier.posted.single()
        assertEquals(SchedulePhrases.missedBody(), posted.body)
        assertEquals(listOf(NotificationAction.RUN_NOW, NotificationAction.DISMISS), posted.actions)
        assertTrue(report.armed.isEmpty(), "a missed one-shot is never fired late")
        assertTrue(h.scheduler.requests.none { it.id == "s_late" }, "and never armed late")
    }

    @Test
    fun aMissedOccurrenceIsSurfacedExactlyOnce() = runTest {
        val h = harness()
        val longPast = NOW - (60_000L + SchedulePhrases.TOLERANCE_MINUTES * 60_000L + 1_000L)
        h.store.save(oneShot(id = "s_late", nextFireAtMs = longPast))

        h.service.rearmAll()
        assertEquals(1, h.notifier.posted.size)

        h.service.rearmAll()
        assertEquals(1, h.notifier.posted.size, "a MISSED schedule is not active, so it is not surfaced again")
    }

    @Test
    fun aReminderWithinToleranceIsReportedButNotMarkedMissed() = runTest {
        val h = harness()
        h.store.save(oneShot(id = "s_soon", nextFireAtMs = NOW - 1_000L))

        val report = (h.service.rearmAll() as ScheduleRearmOutcome.Report).report

        assertEquals(listOf("s_soon"), report.missed, "a merely late alarm is reported")
        assertEquals(ScheduleState.ACTIVE, h.store.find("s_soon")?.state, "but not marked MISSED")
        assertTrue(h.notifier.posted.isEmpty(), "and not surfaced as missed")
    }

    @Test
    fun aMissedRecurringReminderIsSurfacedOnceThenReArmedForItsNextOccurrence() = runTest {
        val h = harness()
        val longPast = NOW - (60_000L + SchedulePhrases.TOLERANCE_MINUTES * 60_000L + 1_000L)
        h.store.save(
            recurring(
                id = "s_daily",
                frequency = RecurrenceFrequency.DAILY,
                hour = 9,
                minute = 0,
                nextFireAtMs = longPast,
            ),
        )

        val report = (h.service.rearmAll() as ScheduleRearmOutcome.Report).report

        assertEquals(listOf("s_daily"), report.missed, "the missed occurrence is surfaced")
        assertEquals(listOf("s_daily"), report.armed, "and the next occurrence is re-armed")
        val stored = h.store.find("s_daily")
        assertEquals(ScheduleState.ACTIVE, stored?.state)
        assertTrue(stored!!.nextFireAtMs > NOW, "the re-armed time is in the future")
        assertEquals(1, h.notifier.posted.size, "surfaced exactly once")
    }

    // ---- notification authorization ----------------------------------------

    @Test
    fun authorizationIsRequestedThroughTheGateWhenTheAssistantIsOn() = runTest {
        val h = harness(notifier = FakePlatformNotifier(grantsAuthorization = true))

        assertTrue(h.service.requestNotificationAuthorization())
        assertEquals(1, h.notifier.authorizationRequests.size, "the platform was asked exactly once")
    }

    @Test
    fun nothingIsRequestedWhileTheAssistantIsOff() = runTest {
        val h = harness(enabled = false, notifier = FakePlatformNotifier(grantsAuthorization = true))

        assertFalse(h.service.requestNotificationAuthorization())
        assertTrue(h.notifier.authorizationRequests.isEmpty(), "the gate stops the request before the platform")
    }

    @Test
    fun aDeniedAuthorizationIsReportedHonestly() = runTest {
        val h = harness(notifier = FakePlatformNotifier(authorized = false, grantsAuthorization = false))

        assertFalse(h.service.requestNotificationAuthorization())
        assertFalse(h.service.isNotificationAuthorized())
    }

    @Test
    fun isAuthorizedReflectsThePlatformWithoutRequesting() = runTest {
        val h = harness(notifier = FakePlatformNotifier(authorized = true))

        assertTrue(h.service.isNotificationAuthorized())
        assertTrue(h.notifier.authorizationRequests.isEmpty(), "a query never requests")
    }

    // ---- harness ------------------------------------------------------------

    private class Harness(
        val scheduler: FakePlatformScheduler,
        val notifier: FakePlatformNotifier,
        val store: ScheduleStore,
        val service: ScheduleService,
    )

    private fun harness(
        enabled: Boolean = true,
        scheduler: FakePlatformScheduler = FakePlatformScheduler(),
        notifier: FakePlatformNotifier = FakePlatformNotifier(),
        fs: FakeFileSystem = FakeFileSystem(),
    ): Harness {
        var on = enabled
        val store = ScheduleStore(fs, ROOT)
        val gate = AgentGate { AppSettings(agentEnabled = on) }
        val service = ScheduleService(
            store = store,
            gate = gate,
            scheduler = scheduler,
            notifier = notifier,
            nowMs = { NOW },
            zone = { TimeZone.UTC },
        )
        return Harness(scheduler, notifier, store, service)
    }

    private fun oneShot(id: String, nextFireAtMs: Long) = Schedule(
        id = id,
        title = "standup",
        trigger = ScheduleTrigger(kind = TriggerKind.ONE_SHOT, atEpochMs = nextFireAtMs),
        createdZoneId = TimeZone.UTC.id,
        nextFireAtMs = nextFireAtMs,
        createdAtMs = NOW,
    )

    private fun recurring(
        id: String,
        frequency: RecurrenceFrequency,
        hour: Int,
        minute: Int,
        nextFireAtMs: Long,
        weekdays: List<Int> = emptyList(),
    ) = Schedule(
        id = id,
        title = "standup",
        trigger = ScheduleTrigger(
            kind = TriggerKind.RECURRING,
            atEpochMs = nextFireAtMs,
            recurrence = Recurrence(frequency = frequency, weekdays = weekdays, hour = hour, minute = minute),
        ),
        createdZoneId = TimeZone.UTC.id,
        nextFireAtMs = nextFireAtMs,
        createdAtMs = NOW,
    )

    private companion object {
        const val ROOT = "/models"

        /** 2026-12-18 09:00 UTC — a Friday. */
        val TODAY: LocalDate = LocalDate(2026, 12, 18)

        val NOW: Long = TODAY.atTime(9, 0).toInstant(TimeZone.UTC).toEpochMilliseconds()
    }
}
