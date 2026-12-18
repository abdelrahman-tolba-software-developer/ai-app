package com.bonsai.chat.agent.schedule

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.testing.FakePlatformNotifier
import com.bonsai.chat.agent.testing.FakePlatformScheduler
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The pre-turn hook, asserted as behaviour.
 *
 * Its whole job is to turn exactly one shape of turn into an armed reminder and
 * to leave every other turn alone — and to be unreachable while the assistant
 * is off.
 */
class ScheduleHookTest {

    @Test
    fun anExplicitReminderBecomesAnArmedScheduleAndExactlyOneNotice() = runTest {
        val h = harness()

        h.hook.onUserTurn("remind me at 5pm to call mom")

        val outcome = h.hook.lastOutcome.value
        assertTrue(outcome is ScheduleTurnOutcome.Created, "the reminder must be created: " + outcome)
        assertEquals(1, h.scheduler.requests.size, "exactly one trigger is armed")
        assertEquals(TimingMode.INEXACT, h.scheduler.requests.single().timing)
        assertTrue(outcome.sentence.contains("15 minutes"), "the notice discloses the tolerance")
        assertEquals(1, h.notices.size, "the user is told exactly once")
        assertEquals(outcome.sentence, h.notices.single())
    }

    @Test
    fun anArabicInstructionProducesAnArabicNoticeAndTheSameArmedTrigger() = runTest {
        val h = harness()

        val outcome = h.hook.handle("ذكرني الساعة ٥ مساء أن أتصل بأمي")

        assertTrue(outcome is ScheduleTurnOutcome.Created, "the reminder must be created: " + outcome)
        assertEquals(ScheduleLanguage.ARABIC, outcome.language)
        assertTrue(outcome.sentence.contains("15 دقيقة"), "the notice discloses the tolerance")
        assertEquals(1, h.scheduler.requests.size)
    }

    @Test
    fun aMemoryCommandIsClaimedBeforeAnySchedulePatternIsRead() = runTest {
        val h = harness()

        assertEquals(ScheduleTurnOutcome.MemoryCommand, h.hook.handle("remember that my manager is Ahmed"))
        assertTrue(h.scheduler.operations.isEmpty(), "a memory command arms nothing")
        assertTrue(h.notices.isEmpty(), "and the schedule hook says nothing")
    }

    @Test
    fun anOrdinaryTurnIsNotACommandAndSaysNothing() = runTest {
        val h = harness()

        assertEquals(ScheduleTurnOutcome.NotACommand, h.hook.handle("what time is it"))
        assertTrue(h.scheduler.operations.isEmpty())
        assertTrue(h.notices.isEmpty())
    }

    @Test
    fun aRefusedInstructionArmsNothingAndSaysWhy() = runTest {
        val h = harness()

        h.hook.onUserTurn("remind me at 5 to call mom")

        val outcome = h.hook.lastOutcome.value
        assertTrue(outcome is ScheduleTurnOutcome.Refused, "an ambiguous hour must be refused: " + outcome)
        assertEquals(ScheduleRefusalReason.AMBIGUOUS_TIME, outcome.reason)
        assertEquals(1, h.notices.size, "the user is told why nothing was armed")
        assertEquals(outcome.message, h.notices.single())
        assertTrue(h.scheduler.operations.isEmpty(), "nothing is armed")
    }

    @Test
    fun withTheAssistantOffTheHookIsNeverEvenInvoked() = runTest {
        val h = harness(enabled = false)
        h.gate.registerPreTurnHook(h.hook)

        h.gate.preTurn("remind me at 5pm to call mom")

        assertNull(h.hook.lastOutcome.value, "the gate runs no hook while it is off")
        assertTrue(h.scheduler.operations.isEmpty(), "and nothing is armed")
        assertTrue(h.store.all().isEmpty(), "and nothing is written")
        assertTrue(h.notices.isEmpty())
    }

    @Test
    fun withTheAssistantOffTheServiceStillRefusesToStoreOrArm() = runTest {
        val h = harness(enabled = false)

        assertEquals(ScheduleTurnOutcome.GateOff, h.hook.handle("remind me at 5pm to call mom"))
        assertTrue(h.scheduler.operations.isEmpty(), "there is no second path into the scheduler")
        assertTrue(h.store.all().isEmpty())
    }

    @Test
    fun theHookRecordsTheOutcomeOfTheTurnItHandled() = runTest {
        val h = harness()
        h.gate.registerPreTurnHook(h.hook)

        h.gate.preTurn("remind me at 5pm to call mom")

        assertTrue(h.hook.lastOutcome.value is ScheduleTurnOutcome.Created)
        assertEquals(1, h.notices.size)
    }

    // ---- harness -----------------------------------------------------------

    private class Harness(
        val gate: AgentGate,
        val store: ScheduleStore,
        val scheduler: FakePlatformScheduler,
        val hook: ScheduleHook,
        val notices: MutableList<String>,
    )

    private fun harness(enabled: Boolean = true): Harness {
        val fs = FakeFileSystem()
        val store = ScheduleStore(fs, ROOT)
        val gate = AgentGate { AppSettings(agentEnabled = enabled) }
        val scheduler = FakePlatformScheduler()
        val service = ScheduleService(
            store = store,
            gate = gate,
            scheduler = scheduler,
            notifier = FakePlatformNotifier(),
            nowMs = { NOW },
            zone = { TimeZone.UTC },
        )
        val notices = mutableListOf<String>()
        val hook = ScheduleHook(service, onNotice = { notices += it })
        return Harness(gate, store, scheduler, hook, notices)
    }

    private companion object {
        const val ROOT = "/models"

        /** 2026-12-18 09:00 UTC. */
        val NOW: Long = LocalDate(2026, 12, 18).atTime(9, 0).toInstant(TimeZone.UTC).toEpochMilliseconds()
    }
}
