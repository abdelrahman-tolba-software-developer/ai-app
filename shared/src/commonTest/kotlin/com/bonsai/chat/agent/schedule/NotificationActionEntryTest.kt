package com.bonsai.chat.agent.schedule

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.platform.NotificationAction
import com.bonsai.chat.agent.testing.FakePlatformNotifier
import com.bonsai.chat.agent.testing.FakePlatformScheduler
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The single notification-action entry point, asserted as behaviour.
 *
 * The property the ticket fixes is the gate: with the assistant off the same
 * entry point resolves the identifier, shows the reminder and resumes nothing —
 * the stored Schedule is neither advanced nor deleted, and the platform is never
 * reached. With the assistant on, each action is applied through the gate.
 */
class NotificationActionEntryTest {

    @Test
    fun anActionWhileTheAssistantIsOffResolvesTheIdentifierAndResumesNothing() = runTest {
        val h = harness(enabled = false)
        h.store.save(oneShot(id = "s_once", nextFireAtMs = NOW + 3_600_000L))

        val outcome = h.entry.deliver("s_once", NotificationAction.RUN_NOW)

        assertEquals(NotificationActionOutcome.GateOff, outcome)
        assertTrue(h.notices.any { it.contains("assistant is off") }, "the user is told why nothing ran: " + h.notices)
        val stored = h.store.find("s_once")
        assertEquals(ScheduleState.ACTIVE, stored?.state, "the Schedule is neither advanced nor deleted")
        assertEquals(NOW + 3_600_000L, stored?.nextFireAtMs)
        assertTrue(h.scheduler.operations.isEmpty(), "the platform was never reached")
    }

    @Test
    fun dismissAndSnoozeAlsoResumeNothingWhileTheAssistantIsOff() = runTest {
        val h = harness(enabled = false)
        h.store.save(oneShot(id = "s_once", nextFireAtMs = NOW + 3_600_000L))

        assertEquals(NotificationActionOutcome.GateOff, h.entry.deliver("s_once", NotificationAction.DISMISS))
        assertEquals(NotificationActionOutcome.GateOff, h.entry.deliver("s_once", NotificationAction.SNOOZE_10))
        assertEquals(ScheduleState.ACTIVE, h.store.find("s_once")?.state)
        assertTrue(h.scheduler.operations.isEmpty())
        assertTrue(h.notifier.cancelled.isEmpty(), "no notification is cancelled while off")
    }

    @Test
    fun runNowFiresTheReminderWhenTheAssistantIsOn() = runTest {
        val h = harness()
        h.store.save(oneShot(id = "s_once", nextFireAtMs = NOW + 3_600_000L))

        val outcome = h.entry.deliver("s_once", NotificationAction.RUN_NOW)

        assertTrue(outcome is NotificationActionOutcome.Handled, "the action must be applied: $outcome")
        assertEquals(ScheduleState.COMPLETED, h.store.find("s_once")?.state)
        assertTrue(h.notifier.posted.isNotEmpty(), "the reminder is shown")
    }

    @Test
    fun snoozeFromTheNotificationDefersByTheOfferedDuration() = runTest {
        val h = harness()
        h.store.save(oneShot(id = "s_once", nextFireAtMs = NOW + 3_600_000L))

        assertTrue(h.entry.deliver("s_once", NotificationAction.SNOOZE_10) is NotificationActionOutcome.Handled)
        assertEquals(ScheduleState.SNOOZED, h.store.find("s_once")?.state)
        assertEquals(NOW + 10 * 60_000L, h.store.find("s_once")?.nextFireAtMs)

        assertTrue(h.entry.deliver("s_once", NotificationAction.SNOOZE_60) is NotificationActionOutcome.Handled)
        assertEquals(NOW + 60 * 60_000L, h.store.find("s_once")?.nextFireAtMs)
        assertEquals(2, h.store.find("s_once")?.snoozeCount)
    }

    @Test
    fun dismissCompletesTheReminderAndCancelsItsTrigger() = runTest {
        val h = harness()
        h.store.save(oneShot(id = "s_once", nextFireAtMs = NOW + 3_600_000L))

        val outcome = h.entry.deliver("s_once", NotificationAction.DISMISS)

        assertTrue(outcome is NotificationActionOutcome.Handled, "the dismiss must be applied: $outcome")
        assertEquals(ScheduleState.COMPLETED, h.store.find("s_once")?.state)
        assertTrue(h.scheduler.cancelled.contains("s_once"), "the trigger is cancelled")
        assertTrue(h.notifier.cancelled.contains("s_once"), "the notification is cleared")
    }

    @Test
    fun anUnknownIdentifierIsReportedAndChangesNothing() = runTest {
        val h = harness()

        assertEquals(NotificationActionOutcome.Unknown, h.entry.deliver("s_missing", NotificationAction.RUN_NOW))
        assertTrue(h.scheduler.operations.isEmpty())
        assertTrue(h.notifier.posted.isEmpty())
    }

    // ---- harness ------------------------------------------------------------

    private class Harness(
        val store: ScheduleStore,
        val scheduler: FakePlatformScheduler,
        val notifier: FakePlatformNotifier,
        val entry: NotificationActionEntry,
        val notices: MutableList<String>,
    )

    private fun harness(enabled: Boolean = true): Harness {
        var on = enabled
        val fs = FakeFileSystem()
        val store = ScheduleStore(fs, ROOT)
        val scheduler = FakePlatformScheduler()
        val notifier = FakePlatformNotifier()
        val gate = AgentGate { AppSettings(agentEnabled = on) }
        val service = ScheduleService(
            store = store,
            gate = gate,
            scheduler = scheduler,
            notifier = notifier,
            nowMs = { NOW },
            zone = { TimeZone.UTC },
        )
        val notices = mutableListOf<String>()
        val entry = NotificationActionEntry(
            service = service,
            gate = gate,
            store = store,
            onNotice = { notices += it },
        )
        return Harness(store, scheduler, notifier, entry, notices)
    }

    private fun oneShot(id: String, nextFireAtMs: Long) = Schedule(
        id = id,
        title = "standup",
        trigger = ScheduleTrigger(kind = TriggerKind.ONE_SHOT, atEpochMs = nextFireAtMs),
        createdZoneId = TimeZone.UTC.id,
        nextFireAtMs = nextFireAtMs,
        createdAtMs = NOW,
    )

    private companion object {
        const val ROOT = "/models"

        /** 2026-12-18 09:00 UTC. */
        val NOW: Long = kotlinx.datetime.LocalDate(2026, 12, 18)
            .atTime(9, 0)
            .toInstant(TimeZone.UTC)
            .toEpochMilliseconds()
    }
}
