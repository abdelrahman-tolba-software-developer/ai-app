package com.bonsai.chat.agent.schedule

import com.bonsai.chat.agent.AgentDecision
import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.platform.NotificationAction
import com.bonsai.chat.agent.platform.PlatformNotifier
import com.bonsai.chat.agent.platform.PlatformScheduler
import com.bonsai.chat.agent.platform.TriggerRequest
import com.bonsai.chat.platform.currentTimeMillis
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** What creating one reminder did. */
sealed interface ScheduleCreateOutcome {

    /** The gate was off: nothing was written and nothing was armed. */
    data object GateOff : ScheduleCreateOutcome

    /** The instruction could not be turned into a future instant. */
    data class Refused(
        val reason: ScheduleRefusalReason,
        val language: ScheduleLanguage,
        val message: String,
    ) : ScheduleCreateOutcome

    /** The Schedule could not be written, so nothing was armed. */
    data class NotPersisted(val language: ScheduleLanguage) : ScheduleCreateOutcome

    /** The Schedule is stored but the platform refused to arm it. */
    data class NotArmed(
        val language: ScheduleLanguage,
        val schedule: Schedule,
        val message: String,
    ) : ScheduleCreateOutcome

    /** The reminder is stored and armed; [armedTimingMode] is what the platform used. */
    data class Created(
        val language: ScheduleLanguage,
        val schedule: Schedule,
        val armedTimingMode: TimingMode,
        val sentence: String,
        val row: String,
        val card: String,
    ) : ScheduleCreateOutcome
}

/** What one reconciliation pass did. */
data class ScheduleRearmReport(
    val armed: List<String>,
    val alreadyArmed: List<String>,
    /** Schedules whose next fire time is more than 60s + tolerance past. */
    val missed: List<String>,
    val refused: List<String>,
)

/** The outcome of a reconciliation pass. */
sealed interface ScheduleRearmOutcome {
    /** The gate was off: no trigger was touched. */
    data object GateOff : ScheduleRearmOutcome

    data class Report(val report: ScheduleRearmReport) : ScheduleRearmOutcome
}

/** What an arriving trigger did. */
sealed interface ScheduleTriggerOutcome {

    /** No stored Schedule has that id. */
    data object Unknown : ScheduleTriggerOutcome

    /**
     * The assistant is off. A plain notification was posted saying so; the
     * stored Schedule was neither advanced nor deleted.
     */
    data object AssistantOff : ScheduleTriggerOutcome

    /** The reminder fired: it notified and the one-shot is now complete. */
    data class Fired(val schedule: Schedule) : ScheduleTriggerOutcome

    /** A recurring reminder fired: it notified and re-armed for the next occurrence. */
    data class Recurred(val schedule: Schedule) : ScheduleTriggerOutcome
}

/** What a snooze did. */
sealed interface SnoozeOutcome {

    /** The gate was off: nothing was touched. */
    data object GateOff : SnoozeOutcome

    /** No stored Schedule has that id. */
    data object Unknown : SnoozeOutcome

    /** The snooze cap was reached: no further snooze is allowed on this occurrence. */
    data class Capped(val schedule: Schedule) : SnoozeOutcome

    /** The Schedule was snoozed and re-armed for the new time. */
    data class Snoozed(val schedule: Schedule) : SnoozeOutcome
}

/** What a dismiss did. */
sealed interface DismissOutcome {

    /** The gate was off: nothing was touched. */
    data object GateOff : DismissOutcome

    /** No stored Schedule has that id. */
    data object Unknown : DismissOutcome

    /** The Schedule was dismissed and its trigger cancelled. */
    data class Dismissed(val schedule: Schedule) : DismissOutcome
}

/**
 * The only path to a Schedule: it creates, re-arms, fires, snoozes and dismisses
 * reminders, and it does all of them behind [AgentGate].
 *
 * Two properties are the whole point of this class:
 *
 *  - **Nothing is armed while the assistant is off.** Every write and every
 *    call into [PlatformScheduler] sits inside a `gate.run` block, so with the
 *    switch off the scheduler is never reached at all — not on a turn, not on
 *    app start, not after a reboot.
 *  - **Arming asks for inexact timing and reports what it got.** The request
 *    carries [TimingMode.INEXACT]; the platform may still use exact timing when
 *    it reports the user already granted the exact-alarm permission themselves,
 *    and the mode it actually used is stored on the Schedule so no surface has
 *    to guess. The service never asks for a permission — the seam has no method
 *    that could.
 *
 * **Missed occurrences.** A Schedule whose next fire time is more than 60 seconds
 * past — plus the platform's disclosed inexact tolerance — is marked MISSED and
 * surfaced exactly once. A recurring schedule immediately computes its next
 * occurrence and re-arms. An automation that missed its window by more than 15
 * minutes is never fired late.
 *
 * **Snooze** is offered for 10 minutes and 1 hour, capped at three snoozes per
 * occurrence.
 */
class ScheduleService(
    private val store: ScheduleStore,
    private val gate: AgentGate,
    private val scheduler: PlatformScheduler,
    private val notifier: PlatformNotifier,
    private val nowMs: () -> Long = { currentTimeMillis() },
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) {

    /** The instant a draft means in the current zone, in epoch milliseconds. */
    fun resolveInstant(draft: ReminderDraft, at: Long = nowMs(), tz: TimeZone = zone()): Long {
        val today = Instant.fromEpochMilliseconds(at).toLocalDateTime(tz).date
        val date = when (val day = draft.day) {
            null -> today
            is DaySpec.Offset -> today.plus(DatePeriod(days = day.days))
            is DaySpec.Weekday -> {
                // Monday = 1 … Sunday = 7, matching DaySpec.Weekday.
                val todayIso = today.dayOfWeek.ordinal + 1
                val ahead = ((day.isoDayOfWeek - todayIso + 6) % 7) + 1
                today.plus(DatePeriod(days = ahead))
            }
        }
        return date.atTime(draft.hour, draft.minute).toInstant(tz).toEpochMilliseconds()
    }

    /**
     * The next occurrence of a recurring Schedule after [afterMs], in the
     * Schedule's own zone.
     *
     * For a DAILY recurrence, the next occurrence is the next day at the same
     * hour and minute. For a WEEKLY recurrence, it is the next matching weekday
     * at the same hour and minute. A one-shot has no next occurrence and returns
     * null.
     */
    fun nextOccurrenceMs(schedule: Schedule, afterMs: Long, tz: TimeZone): Long? {
        val recurrence = schedule.trigger.recurrence ?: return null
        val afterLocal = Instant.fromEpochMilliseconds(afterMs).toLocalDateTime(tz)
        val afterDate = afterLocal.date

        return when (recurrence.frequency) {
            RecurrenceFrequency.DAILY -> {
                // Next day at the same hour and minute.
                val nextDate = afterDate.plus(DatePeriod(days = 1))
                nextDate.atTime(recurrence.hour, recurrence.minute).toInstant(tz).toEpochMilliseconds()
            }
            RecurrenceFrequency.WEEKLY -> {
                // Next matching weekday at the same hour and minute.
                val weekdays = recurrence.weekdays.toSet()
                if (weekdays.isEmpty()) return null
                var candidate = afterDate
                repeat(8) {
                    candidate = candidate.plus(DatePeriod(days = 1))
                    val isoDay = candidate.dayOfWeek.ordinal + 1
                    if (isoDay in weekdays) {
                        val candidateMs = candidate.atTime(recurrence.hour, recurrence.minute)
                            .toInstant(tz).toEpochMilliseconds()
                        if (candidateMs > afterMs) return candidateMs
                    }
                }
                null
            }
        }
    }

    /**
     * Recomputes the next fire time for a Schedule after a zone change.
     *
     * A zone change recomputes the next fire time; a one-shot that would move
     * into the past is surfaced as MISSED rather than fired.
     */
    fun recomputeForZone(schedule: Schedule, newZone: TimeZone, now: Long): Long? {
        return when (schedule.trigger.kind) {
            TriggerKind.ONE_SHOT -> {
                // A one-shot stores an absolute instant; a zone change does not
                // move it. But if the instant is now in the past, it is missed.
                if (schedule.nextFireAtMs <= now) null else schedule.nextFireAtMs
            }
            TriggerKind.RECURRING -> {
                // A recurring schedule stores wall-clock time; recompute the next
                // occurrence in the new zone.
                nextOccurrenceMs(schedule, now, newZone)
            }
        }
    }

    /** `YYYY-MM-DD HH:mm` in the Schedule's own zone — no locale, no name tables. */
    fun timeLabel(epochMs: Long, zoneId: String): String {
        val tz = runCatching { TimeZone.of(zoneId) }.getOrNull() ?: zone()
        val local = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(tz)
        return "${local.year}-${pad(local.month.ordinal + 1)}-${pad(local.day)} " +
            "${pad(local.hour)}:${pad(local.minute)}"
    }

    /** The row text a schedules list shows, tolerance included. */
    fun rowText(schedule: Schedule, language: ScheduleLanguage): String =
        SchedulePhrases.scheduleRow(
            language = language,
            title = schedule.title,
            timeLabel = timeLabel(schedule.nextFireAtMs, schedule.createdZoneId),
            mode = schedule.armedTimingMode,
        )

    /** The confirmation card text, tolerance included. */
    fun cardText(schedule: Schedule, language: ScheduleLanguage): String =
        SchedulePhrases.confirmationCard(
            language = language,
            title = schedule.title,
            timeLabel = timeLabel(schedule.nextFireAtMs, schedule.createdZoneId),
            mode = schedule.armedTimingMode,
        )

    /** Active Schedules, read through the gate; empty while the assistant is off. */
    fun activeSchedules(): List<Schedule> = when (val decision = gate.run("schedule.read") { store.active() }) {
        is AgentDecision.Off -> emptyList()
        is AgentDecision.Ran -> decision.value
    }

    /**
     * Creates, persists and arms one reminder.
     *
     * The past is refused before anything is written, and the whole of the
     * write-and-arm pair sits inside one gate block so an off-state turn can
     * neither store nor arm a Schedule.
     */
    suspend fun create(
        language: ScheduleLanguage,
        draft: ReminderDraft,
    ): ScheduleCreateOutcome {
        val now = nowMs()
        val tz = zone()
        val at = resolveInstant(draft, now, tz)
        if (at <= now) {
            return ScheduleCreateOutcome.Refused(
                reason = ScheduleRefusalReason.PAST_TIME,
                language = language,
                message = SchedulePhrases.refusal(ScheduleRefusalReason.PAST_TIME, language),
            )
        }

        val decision = gate.runSuspending("schedule.create") {
            val createdLocal = Instant.fromEpochMilliseconds(now).toLocalDateTime(tz)
            val stored = Schedule(
                id = store.newId(now),
                title = draft.title,
                mode = ScheduleMode.REMINDER,
                trigger = ScheduleTrigger(kind = TriggerKind.ONE_SHOT, atEpochMs = at),
                createdLocalDateTime = createdLocal.toString(),
                createdZoneId = tz.id,
                nextFireAtMs = at,
                createdAtMs = now,
            )
            if (!store.save(stored)) return@runSuspending ScheduleCreateOutcome.NotPersisted(language)

            val armed = scheduler.arm(request(stored, tz.id))
            if (armed == null) {
                ScheduleCreateOutcome.NotArmed(
                    language = language,
                    schedule = stored,
                    message = SchedulePhrases.notArmed(language, stored.title),
                )
            } else {
                val schedule = stored.copy(armedTimingMode = armed.timingMode)
                store.save(schedule)
                val label = timeLabel(schedule.nextFireAtMs, schedule.createdZoneId)
                ScheduleCreateOutcome.Created(
                    language = language,
                    schedule = schedule,
                    armedTimingMode = armed.timingMode,
                    sentence = SchedulePhrases.creationSentence(
                        language,
                        schedule.title,
                        label,
                        armed.timingMode,
                    ),
                    row = rowText(schedule, language),
                    card = cardText(schedule, language),
                )
            }
        }

        return when (decision) {
            is AgentDecision.Off -> ScheduleCreateOutcome.GateOff
            is AgentDecision.Ran -> decision.value
        }
    }

    /**
     * Re-arms every active Schedule: on app start, after a reboot and after a
     * package replace.
     *
     * A trigger the platform still holds is left alone, so this is safe to run
     * on every launch. A Schedule whose next fire time is more than 60 seconds
     * past — plus the platform's disclosed inexact tolerance — is marked MISSED
     * and surfaced exactly once. A recurring schedule immediately computes its
     * next occurrence and re-arms.
     */
    suspend fun rearmAll(): ScheduleRearmOutcome {
        val decision = gate.runSuspending("schedule.rearm") {
            val now = nowMs()
            val tz = zone()
            val already = scheduler.armedIds()
            val armed = mutableListOf<String>()
            val alreadyArmed = mutableListOf<String>()
            val missed = mutableListOf<String>()
            val refused = mutableListOf<String>()

            for (schedule in store.all().filter { it.isActive || it.isSnoozed }) {
                when {
                    schedule.id in already -> alreadyArmed += schedule.id
                    isMissed(schedule, now) -> {
                        // Mark as missed and surface exactly once.
                        val missedSchedule = schedule.copy(
                            state = ScheduleState.MISSED,
                            nextFireAtMs = 0L,
                            lastFireAtMs = now,
                        )
                        store.save(missedSchedule)
                        missed += schedule.id
                        // Post a notification with Run now and Dismiss actions.
                        notifier.postWithActions(
                            id = schedule.id,
                            title = schedule.title,
                            body = SchedulePhrases.missedBody(),
                            actions = listOf(NotificationAction.RUN_NOW, NotificationAction.DISMISS),
                        )
                        // A recurring schedule immediately computes its next
                        // occurrence and re-arms.
                        if (schedule.trigger.kind == TriggerKind.RECURRING) {
                            val next = nextOccurrenceMs(schedule, now, tz)
                            if (next != null && next > now) {
                                val recurring = schedule.copy(
                                    state = ScheduleState.ACTIVE,
                                    nextFireAtMs = next,
                                    lastFireAtMs = now,
                                    snoozeCount = 0,
                                )
                                store.save(recurring)
                                val result = scheduler.arm(request(recurring, tz.id))
                                if (result != null) {
                                    store.save(recurring.copy(armedTimingMode = result.timingMode))
                                    armed += schedule.id
                                } else {
                                    refused += schedule.id
                                }
                            }
                        }
                    }
                    schedule.nextFireAtMs <= now -> {
                        // Within the tolerance window: not missed yet, but past
                        // due. Report it rather than arming it for today.
                        missed += schedule.id
                    }
                    else -> {
                        val result = scheduler.arm(request(schedule, tz.id))
                        if (result == null) {
                            refused += schedule.id
                        } else {
                            store.save(schedule.copy(armedTimingMode = result.timingMode))
                            armed += schedule.id
                        }
                    }
                }
            }
            ScheduleRearmReport(armed, alreadyArmed, missed, refused)
        }

        return when (decision) {
            is AgentDecision.Off -> ScheduleRearmOutcome.GateOff
            is AgentDecision.Ran -> ScheduleRearmOutcome.Report(decision.value)
        }
    }

    /**
     * True when a Schedule's next fire time is more than 60 seconds past, plus
     * the platform's disclosed inexact tolerance, so a merely late alarm is not
     * misreported as missed.
     *
     * The tolerance is [SchedulePhrases.TOLERANCE_MINUTES] minutes, which is what
     * the spec fixes for Android's allow-while-idle window.
     */
    private fun isMissed(schedule: Schedule, now: Long): Boolean {
        val toleranceMs = SchedulePhrases.TOLERANCE_MINUTES * 60_000L
        val threshold = schedule.nextFireAtMs + 60_000L + toleranceMs
        return schedule.nextFireAtMs > 0 && now > threshold
    }

    /**
     * Handles a trigger that arrived from the platform.
     *
     * While the assistant is on, the reminder notifies and the one-shot is
     * marked complete. A recurring reminder notifies and re-arms for the next
     * occurrence. While it is off, a plain notification says the assistant
     * is off and nothing else happens: the stored Schedule is neither advanced
     * nor deleted, so turning the assistant back on finds it exactly where it
     * was.
     */
    suspend fun onTrigger(id: String): ScheduleTriggerOutcome {
        val schedule = store.find(id) ?: return ScheduleTriggerOutcome.Unknown

        if (!gate.isEnabled) {
            notifier.post(id, schedule.title, SchedulePhrases.assistantOffBody())
            return ScheduleTriggerOutcome.AssistantOff
        }

        val decision = gate.runSuspending("schedule.fire") {
            notifier.post(id, schedule.title, SchedulePhrases.reminderBody())
            val now = nowMs()
            val tz = zone()

            when (schedule.trigger.kind) {
                TriggerKind.ONE_SHOT -> {
                    val fired = schedule.copy(
                        state = ScheduleState.COMPLETED,
                        nextFireAtMs = 0L,
                        lastFireAtMs = now,
                        snoozeCount = 0,
                    )
                    store.save(fired)
                    ScheduleTriggerOutcome.Fired(fired)
                }
                TriggerKind.RECURRING -> {
                    val next = nextOccurrenceMs(schedule, now, tz)
                    if (next != null && next > now) {
                        val recurred = schedule.copy(
                            // A snoozed occurrence that fires returns to ACTIVE,
                            // and the snooze budget resets for the next one.
                            state = ScheduleState.ACTIVE,
                            nextFireAtMs = next,
                            lastFireAtMs = now,
                            snoozeCount = 0,
                        )
                        store.save(recurred)
                        // Re-arm for the next occurrence.
                        val result = scheduler.arm(request(recurred, tz.id))
                        if (result != null) {
                            store.save(recurred.copy(armedTimingMode = result.timingMode))
                        }
                        ScheduleTriggerOutcome.Recurred(recurred)
                    } else {
                        // No next occurrence: treat as complete.
                        val fired = schedule.copy(
                            state = ScheduleState.COMPLETED,
                            nextFireAtMs = 0L,
                            lastFireAtMs = now,
                            snoozeCount = 0,
                        )
                        store.save(fired)
                        ScheduleTriggerOutcome.Fired(fired)
                    }
                }
            }
        }

        return when (decision) {
            is AgentDecision.Off -> ScheduleTriggerOutcome.AssistantOff
            is AgentDecision.Ran -> decision.value
        }
    }

    /**
     * Snoozes a Schedule by [minutes] minutes, capped at three snoozes per
     * occurrence.
     *
     * The Schedule is moved to SNOOZED state, its next fire time is advanced by
     * the snooze duration, and a new trigger is armed. When the snooze expires,
     * the trigger fires and the Schedule returns to ACTIVE state.
     */
    suspend fun snooze(id: String, minutes: Int): SnoozeOutcome {
        val schedule = store.find(id) ?: return SnoozeOutcome.Unknown

        if (!gate.isEnabled) return SnoozeOutcome.GateOff

        if (schedule.snoozeCount >= Schedule.MAX_SNOOZE_COUNT) {
            return SnoozeOutcome.Capped(schedule)
        }

        val decision = gate.runSuspending("schedule.snooze") {
            val now = nowMs()
            val tz = zone()
            val snoozeUntil = now + minutes * 60_000L
            val snoozed = schedule.copy(
                state = ScheduleState.SNOOZED,
                nextFireAtMs = snoozeUntil,
                snoozeCount = schedule.snoozeCount + 1,
            )
            store.save(snoozed)
            // Arm a new trigger for the snooze time.
            val result = scheduler.arm(request(snoozed, tz.id))
            if (result != null) {
                store.save(snoozed.copy(armedTimingMode = result.timingMode))
            }
            // Post a notification with the remaining snooze actions.
            val remainingActions = if (snoozed.snoozeCount < Schedule.MAX_SNOOZE_COUNT) {
                listOf(
                    NotificationAction.RUN_NOW,
                    NotificationAction.SNOOZE_10,
                    NotificationAction.SNOOZE_60,
                    NotificationAction.DISMISS,
                )
            } else {
                listOf(NotificationAction.RUN_NOW, NotificationAction.DISMISS)
            }
            notifier.postWithActions(
                id = id,
                title = schedule.title,
                body = SchedulePhrases.snoozedBody(minutes),
                actions = remainingActions,
            )
            SnoozeOutcome.Snoozed(snoozed)
        }

        return when (decision) {
            is AgentDecision.Off -> SnoozeOutcome.GateOff
            is AgentDecision.Ran -> decision.value
        }
    }

    /**
     * Dismisses a Schedule: cancels its trigger and marks it as completed.
     *
     * A dismissed Schedule is not deleted; it stays on disk so the user can see
     * what happened.
     */
    suspend fun dismiss(id: String): DismissOutcome {
        val schedule = store.find(id) ?: return DismissOutcome.Unknown

        if (!gate.isEnabled) return DismissOutcome.GateOff

        val decision = gate.runSuspending("schedule.dismiss") {
            scheduler.cancel(id)
            notifier.cancel(id)
            val dismissed = schedule.copy(
                state = ScheduleState.COMPLETED,
                nextFireAtMs = 0L,
                lastFireAtMs = nowMs(),
            )
            store.save(dismissed)
            DismissOutcome.Dismissed(dismissed)
        }

        return when (decision) {
            is AgentDecision.Off -> DismissOutcome.GateOff
            is AgentDecision.Ran -> decision.value
        }
    }

    /**
     * Requests notification authorization from the platform.
     *
     * Called only from a deliberate foreground path — the user reaches it through
     * a settings row or a first-run prompt, never from a background trigger and
     * never as a side effect of arming. Gated: nothing is requested while the
     * assistant is off.
     */
    suspend fun requestNotificationAuthorization(): Boolean {
        val decision = gate.runSuspending("notification.authorize") {
            notifier.requestAuthorization()
        }
        return when (decision) {
            is AgentDecision.Off -> false
            is AgentDecision.Ran -> decision.value
        }
    }

    /** True when the platform reports notification authorization is already held. */
    suspend fun isNotificationAuthorized(): Boolean = notifier.isAuthorized()

    /** Cancels a Schedule and its trigger. Nothing is touched while the gate is off. */
    suspend fun cancel(id: String): Boolean {
        val decision = gate.runSuspending("schedule.cancel") {
            scheduler.cancel(id)
            val schedule = store.find(id)
            if (schedule == null) {
                false
            } else {
                store.save(schedule.copy(state = ScheduleState.CANCELLED, nextFireAtMs = 0L))
            }
        }
        return when (decision) {
            is AgentDecision.Off -> false
            is AgentDecision.Ran -> decision.value
        }
    }

    /**
     * One arming request. The timing asked for is always inexact: the caller
     * never asks for precision, and the platform reports what it used.
     */
    private fun request(schedule: Schedule, zoneId: String): TriggerRequest = TriggerRequest(
        id = schedule.id,
        atEpochMs = schedule.nextFireAtMs,
        zoneId = zoneId,
        timing = TimingMode.INEXACT,
        title = schedule.title,
        body = SchedulePhrases.reminderBody(),
    )

    private fun pad(value: Int): String = value.toString().padStart(2, '0')
}
