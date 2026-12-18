package com.bonsai.chat.agent.schedule

import com.bonsai.chat.agent.AgentGate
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
import kotlinx.datetime.toLocalDateTime
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * The Schedule Service, asserted as behaviour.
 *
 * Three properties are the whole point of this file: arming asks for inexact
 * timing and reports what the platform actually used, the disclosed tolerance
 * reaches all three surfaces, and nothing at all is armed while the assistant
 * is off.
 */
class ScheduleServiceTest {

    // ---- the inexact default, and the mode actually used -------------------

    @Test
    fun armingAsksForInexactTimingAndStoresTheModeThePlatformActuallyUsed() = runTest {
        val h = harness()

        val outcome = h.service.create(ScheduleLanguage.ENGLISH, draft()) as ScheduleCreateOutcome.Created

        assertEquals(TimingMode.INEXACT, h.scheduler.requests.single().timing, "the app only ever asks for inexact")
        assertEquals(TimingMode.INEXACT, outcome.armedTimingMode, "the mode reported is the mode used")
        assertEquals(TimingMode.INEXACT, outcome.schedule.armedTimingMode)
        assertEquals(
            TimingMode.INEXACT,
            h.store.find(outcome.schedule.id)?.armedTimingMode,
            "the armed mode is persisted, so no surface has to guess",
        )
    }

    @Test
    fun everyRequestEverHandedToThePlatformCarriesInexactTiming() = runTest {
        val h = harness()

        h.service.create(ScheduleLanguage.ENGLISH, draft())
        h.scheduler.forgetEverything()
        h.service.rearmAll()

        assertTrue(h.scheduler.requests.size >= 2, "both creation and re-arming must have armed something")
        h.scheduler.requests.forEach { request ->
            assertEquals(
                TimingMode.INEXACT,
                request.timing,
                "no code path may ask the platform for exact timing",
            )
        }
    }

    @Test
    fun exactTimingIsUsedOnlyWhenThePlatformReportsThePermissionIsAlreadyHeld() = runTest {
        val h = harness(scheduler = FakePlatformScheduler(exactTimingAlreadyGranted = true))

        val outcome = h.service.create(ScheduleLanguage.ENGLISH, draft()) as ScheduleCreateOutcome.Created

        assertEquals(
            TimingMode.INEXACT,
            h.scheduler.requests.single().timing,
            "the request still asks for inexact; the platform decides what it uses",
        )
        assertEquals(TimingMode.EXACT, outcome.armedTimingMode, "the mode actually used is reported honestly")
        assertTrue(outcome.sentence.contains("Exact timing"), "an exact reminder says so")
        assertFalse(outcome.sentence.contains("15 minutes"), "and does not borrow the tolerance sentence")
    }

    @Test
    fun theSchedulerSeamOffersNoOperationThatCouldAcquireAPermission() = runTest {
        val h = harness()
        h.service.create(ScheduleLanguage.ENGLISH, draft())
        h.service.rearmAll()
        h.service.cancel("s_1")

        assertTrue(h.scheduler.operations.isNotEmpty(), "the seam must actually have been exercised")
        assertTrue(
            h.scheduler.operations.all { it in KNOWN_OPERATIONS },
            "the seam may only query, arm, enumerate and cancel: " + h.scheduler.operations,
        )
    }

    // ---- the disclosed tolerance -------------------------------------------

    @Test
    fun theToleranceIsDisclosedInTheCreationSentenceTheRowAndTheCard() = runTest {
        val h = harness()

        val english = h.service.create(ScheduleLanguage.ENGLISH, draft()) as ScheduleCreateOutcome.Created
        val arabic = h.service.create(ScheduleLanguage.ARABIC, draft()) as ScheduleCreateOutcome.Created

        assertTrue(english.sentence.contains("15 minutes"), "creation sentence: " + english.sentence)
        assertTrue(english.row.contains("15 minutes"), "schedules row: " + english.row)
        assertTrue(english.card.contains("15 minutes"), "confirmation card: " + english.card)

        assertTrue(arabic.sentence.contains("15 دقيقة"), "creation sentence: " + arabic.sentence)
        assertTrue(arabic.row.contains("15 دقيقة"), "schedules row: " + arabic.row)
        assertTrue(arabic.card.contains("15 دقيقة"), "confirmation card: " + arabic.card)
    }

    @Test
    fun theThreeSurfacesShowTheSameTimeAndTheSameTitle() = runTest {
        val h = harness()
        val outcome = h.service.create(ScheduleLanguage.ENGLISH, draft()) as ScheduleCreateOutcome.Created

        val label = h.service.timeLabel(outcome.schedule.nextFireAtMs, outcome.schedule.createdZoneId)
        listOf(outcome.sentence, outcome.row, outcome.card).forEach { surface ->
            assertTrue(surface.contains(label), "every surface must show the time: " + surface)
            assertTrue(surface.contains("call mom"), "every surface must show the title: " + surface)
        }
    }

    @Test
    fun aScheduleThatWasNeverArmedPromisesNoTimingAtAll() {
        val h = harness()
        val never = stored(id = "s_never", armedTimingMode = null)
        h.store.save(never)

        val row = h.service.rowText(never, ScheduleLanguage.ENGLISH)
        val card = h.service.cardText(never, ScheduleLanguage.ENGLISH)

        assertTrue(row.contains("Not armed yet"), "the row must not borrow a tolerance it has not earned: " + row)
        assertTrue(card.contains("Not armed yet"), "nor may the card: " + card)
        assertFalse(row.contains("15 minutes"))
        assertFalse(card.contains("15 minutes"))
    }

    // ---- nothing is armed while the gate is off ----------------------------

    @Test
    fun nothingIsStoredOrArmedWhileTheAssistantIsOff() = runTest {
        val h = harness(enabled = false)

        assertEquals(ScheduleCreateOutcome.GateOff, h.service.create(ScheduleLanguage.ENGLISH, draft()))
        assertEquals(ScheduleRearmOutcome.GateOff, h.service.rearmAll())
        assertFalse(h.service.cancel("s_1"), "cancelling is refused while off")
        assertTrue(h.service.activeSchedules().isEmpty(), "reads are refused while off")

        assertTrue(h.scheduler.operations.isEmpty(), "the platform was never reached")
        assertTrue(h.scheduler.requests.isEmpty())
        assertTrue(h.store.all().isEmpty(), "nothing was written")
        assertFalse(h.fs.exists((ROOT + "/agent/schedules").toPath()), "not even the directory was created")
    }

    @Test
    fun switchingTheAssistantOnDoesNotArmAnythingByItself() = runTest {
        val h = harness(enabled = false)
        h.setEnabled(true)

        assertTrue(h.service.activeSchedules().isEmpty())
        assertTrue(h.scheduler.operations.isEmpty(), "turning the assistant on arms nothing and requests nothing")
    }

    @Test
    fun aTriggerThatArrivesWhileTheAssistantIsOffNotifiesPlainlyAndChangesNothing() = runTest {
        val h = harness()
        val created = h.service.create(ScheduleLanguage.ENGLISH, draft()) as ScheduleCreateOutcome.Created
        h.notifier.posted.clear()
        h.setEnabled(false)

        assertEquals(ScheduleTriggerOutcome.AssistantOff, h.service.onTrigger(created.schedule.id))

        assertEquals(1, h.notifier.posted.size, "the user is still told the reminder arrived")
        assertTrue(
            h.notifier.posted.single().body.contains("assistant is off"),
            "and is told why nothing ran",
        )
        val stored = h.store.find(created.schedule.id)
        assertEquals(ScheduleState.ACTIVE, stored?.state, "the stored Schedule is neither advanced nor deleted")
        assertEquals(created.schedule.nextFireAtMs, stored?.nextFireAtMs)
        assertNull(stored?.lastFireAtMs)
    }

    // ---- firing -------------------------------------------------------------

    @Test
    fun aTriggerWhileTheAssistantIsOnNotifiesAndCompletesTheOneShot() = runTest {
        val h = harness()
        val created = h.service.create(ScheduleLanguage.ENGLISH, draft()) as ScheduleCreateOutcome.Created
        h.notifier.posted.clear()

        val outcome = h.service.onTrigger(created.schedule.id)

        assertTrue(outcome is ScheduleTriggerOutcome.Fired, "the reminder must fire")
        assertEquals(1, h.notifier.posted.size)
        assertEquals(created.schedule.title, h.notifier.posted.single().title)

        val stored = h.store.find(created.schedule.id)
        assertEquals(ScheduleState.COMPLETED, stored?.state)
        assertEquals(0L, stored?.nextFireAtMs)
        assertNotNull(stored?.lastFireAtMs)
        assertTrue(h.store.active().isEmpty(), "a one-shot is not left waiting for a second trigger")
    }

    @Test
    fun aTriggerForAnUnknownScheduleDoesNothingAtAll() = runTest {
        val h = harness()

        assertEquals(ScheduleTriggerOutcome.Unknown, h.service.onTrigger("s_missing"))
        assertTrue(h.notifier.posted.isEmpty(), "nothing may be shown for a Schedule that does not exist")
    }

    // ---- reconciliation -----------------------------------------------------

    @Test
    fun rearmingRestoresWhatThePlatformForgotAndLeavesWhatItStillHolds() = runTest {
        val h = harness()
        val created = h.service.create(ScheduleLanguage.ENGLISH, draft()) as ScheduleCreateOutcome.Created
        h.scheduler.forgetEverything()

        val first = (h.service.rearmAll() as ScheduleRearmOutcome.Report).report
        assertEquals(listOf(created.schedule.id), first.armed)
        assertTrue(first.alreadyArmed.isEmpty())
        assertEquals(setOf(created.schedule.id), h.scheduler.pendingIds())

        val second = (h.service.rearmAll() as ScheduleRearmOutcome.Report).report
        assertEquals(listOf(created.schedule.id), second.alreadyArmed, "a held trigger is left alone")
        assertTrue(second.armed.isEmpty(), "and is not armed a second time")
    }

    @Test
    fun aScheduleWhoseInstantHasPassedIsReportedRatherThanArmedForToday() = runTest {
        val h = harness()
        h.store.save(stored(id = "s_past", nextFireAtMs = NOW - 1_000L))

        val report = (h.service.rearmAll() as ScheduleRearmOutcome.Report).report

        assertEquals(listOf("s_past"), report.missed)
        assertTrue(report.armed.isEmpty())
        assertTrue(h.scheduler.requests.isEmpty(), "a missed occurrence belongs to its own ticket")
    }

    @Test
    fun aPlatformThatCannotEnumerateStillGetsEveryActiveScheduleArmed() = runTest {
        val h = harness(scheduler = FakePlatformScheduler(canEnumerate = false))
        val created = h.service.create(ScheduleLanguage.ENGLISH, draft()) as ScheduleCreateOutcome.Created

        val report = (h.service.rearmAll() as ScheduleRearmOutcome.Report).report

        assertEquals(
            listOf(created.schedule.id),
            report.armed,
            "idempotent re-arming covers a platform that cannot list",
        )
    }

    // ---- refusals and failures ---------------------------------------------

    @Test
    fun anInstantInThePastIsRefusedBeforeAnythingIsWrittenOrArmed() = runTest {
        val h = harness()
        val past = ReminderDraft(title = "call mom", day = DaySpec.Offset(0), hour = 8, minute = 0)

        val outcome = h.service.create(ScheduleLanguage.ENGLISH, past)

        assertTrue(outcome is ScheduleCreateOutcome.Refused, "a past instant must be refused")
        assertEquals(ScheduleRefusalReason.PAST_TIME, outcome.reason)
        assertTrue(h.scheduler.operations.isEmpty(), "nothing may be armed")
        assertTrue(h.store.all().isEmpty(), "and nothing may be written")
    }

    @Test
    fun aPlatformThatRefusesToArmLeavesTheScheduleStoredAndSaysSo() = runTest {
        val h = harness(scheduler = FakePlatformScheduler(accepts = false))

        val outcome = h.service.create(ScheduleLanguage.ENGLISH, draft())

        assertTrue(outcome is ScheduleCreateOutcome.NotArmed, "the refusal must be reported")
        assertTrue(outcome.message.contains("will not fire"), "and must not promise a reminder")
        assertNull(h.store.find(outcome.schedule.id)?.armedTimingMode, "nothing may claim to be armed")
    }

    @Test
    fun aScheduleThatCannotBeWrittenArmsNothing() = runTest {
        val fs = FakeFileSystem()
        fs.createDirectories(ROOT.toPath())
        fs.write((ROOT + "/agent").toPath()) { writeUtf8("not a directory") }
        val h = harness(fs = fs)

        val outcome = h.service.create(ScheduleLanguage.ENGLISH, draft())

        assertTrue(outcome is ScheduleCreateOutcome.NotPersisted, "the failed write must be reported")
        assertTrue(h.scheduler.operations.isEmpty(), "nothing may be armed for a Schedule that does not exist")
    }

    // ---- day resolution -----------------------------------------------------

    @Test
    fun anOffsetCountsDaysFromTodayAndANamedWeekdayIsTheNextFutureOccurrence() {
        val h = harness()

        val tomorrow = h.service.resolveInstant(
            ReminderDraft("x", DaySpec.Offset(1), 9, 0),
            NOW,
            TimeZone.UTC,
        )
        assertEquals(TODAY.plus(DatePeriod(days = 1)), localDate(tomorrow))

        val monday = h.service.resolveInstant(
            ReminderDraft("x", DaySpec.Weekday(1), 9, 0),
            NOW,
            TimeZone.UTC,
        )
        assertEquals(TODAY.plus(DatePeriod(days = 3)), localDate(monday), "Monday is three days after a Friday")

        val sameWeekday = h.service.resolveInstant(
            ReminderDraft("x", DaySpec.Weekday(TODAY_ISO), 9, 0),
            NOW,
            TimeZone.UTC,
        )
        assertEquals(
            TODAY.plus(DatePeriod(days = 7)),
            localDate(sameWeekday),
            "naming today's weekday means the next one, never today",
        )
    }

    // ---- harness -----------------------------------------------------------

    private class Harness(
        val fs: FakeFileSystem,
        val store: ScheduleStore,
        val scheduler: FakePlatformScheduler,
        val notifier: FakePlatformNotifier,
        val service: ScheduleService,
        val setEnabled: (Boolean) -> Unit,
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
        return Harness(fs, store, scheduler, notifier, service) { on = it }
    }

    private fun draft() = ReminderDraft(title = "call mom", day = DaySpec.Offset(1), hour = 17, minute = 0)

    private fun stored(
        id: String,
        nextFireAtMs: Long = NOW + 3_600_000L,
        armedTimingMode: TimingMode? = null,
    ) = Schedule(
        id = id,
        title = "call mom",
        trigger = ScheduleTrigger(kind = TriggerKind.ONE_SHOT, atEpochMs = nextFireAtMs),
        createdZoneId = TimeZone.UTC.id,
        nextFireAtMs = nextFireAtMs,
        armedTimingMode = armedTimingMode,
        createdAtMs = NOW,
    )

    private fun localDate(epochMs: Long) = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.UTC).date

    private companion object {
        const val ROOT = "/models"

        /** 2026-12-18 09:00 UTC — a Friday. */
        val TODAY: LocalDate = LocalDate(2026, 12, 18)

        val NOW: Long = TODAY.atTime(9, 0).toInstant(TimeZone.UTC).toEpochMilliseconds()

        val TODAY_ISO: Int = TODAY.dayOfWeek.ordinal + 1

        /** Every operation the scheduler seam is allowed to expose. */
        val KNOWN_OPERATIONS = setOf("exactTimingAvailable", "arm", "armedIds", "cancel")
    }
}
