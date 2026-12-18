package com.bonsai.chat.agent.schedule

import kotlinx.serialization.Serializable

/**
 * What a Schedule does when its trigger arrives. `REMINDER` notifies and
 * waits; `AUTOMATION` executes a plan, which is ticket 27's job — this ticket
 * only ever creates and arms `REMINDER`.
 */
@Serializable
enum class ScheduleMode { REMINDER, AUTOMATION }

/** Where a Schedule is in its life. Nothing in this ticket moves one to [SNOOZED] or [MISSED]. */
@Serializable
enum class ScheduleState { ACTIVE, SNOOZED, COMPLETED, CANCELLED, MISSED }

/**
 * The precision a trigger was actually armed with.
 *
 * [INEXACT] is the default and the only mode the app asks for unless the
 * platform reports that the user already granted the exact-alarm permission
 * themselves. The armed mode is stored so the UI never has to guess what the
 * platform did.
 */
@Serializable
enum class TimingMode { INEXACT, EXACT }

/** One-shot at an instant, or repeating. Repeating maths arrives with ticket 26. */
@Serializable
enum class TriggerKind { ONE_SHOT, RECURRING }

@Serializable
enum class RecurrenceFrequency { DAILY, WEEKLY }

/**
 * The repeating shape of a Schedule, carried so the persisted file is the
 * shape the spec describes.
 *
 * Nothing in this ticket computes a next occurrence from it: the Schedule
 * Command parser refuses a repeating instruction rather than quietly turning it
 * into a one-shot, and a `RECURRING` trigger is never armed here.
 */
@Serializable
data class Recurrence(
    val frequency: RecurrenceFrequency = RecurrenceFrequency.WEEKLY,
    /** ISO day-of-week numbers, Monday = 1 … Sunday = 7. */
    val weekdays: List<Int> = emptyList(),
    val hour: Int = 0,
    val minute: Int = 0,
)

/** When a Schedule fires. */
@Serializable
data class ScheduleTrigger(
    val kind: TriggerKind = TriggerKind.ONE_SHOT,
    /** The instant the one-shot fires, in epoch milliseconds. */
    val atEpochMs: Long = 0,
    val recurrence: Recurrence? = null,
)

/**
 * One persisted future trigger.
 *
 * The shape is the one the spec fixes, field for field: identifier, title,
 * mode, trigger, the wall-clock local time and zone captured at creation, the
 * plan template, the grant it depends on, the next and last fire times, the
 * timing mode it was last armed with, and its state. Fields that belong to
 * later tickets (`planTemplateId`, `grantId`, [Recurrence]) exist so those
 * tickets need no migration; nothing here writes them.
 *
 * [armedTimingMode] is null until a trigger has actually been armed, which is
 * how "never armed" stays distinguishable from "armed inexactly".
 *
 * [snoozeCount] tracks how many times this occurrence has been snoozed, capped
 * at three per the spec. It resets when a recurring schedule advances to its
 * next occurrence.
 */
@Serializable
data class Schedule(
    val id: String,
    val title: String,
    val mode: ScheduleMode = ScheduleMode.REMINDER,
    val trigger: ScheduleTrigger = ScheduleTrigger(),
    /** ISO wall-clock local time at creation, e.g. `2026-12-18T09:15`. */
    val createdLocalDateTime: String = "",
    /** IANA zone id captured at creation, e.g. `Africa/Cairo`. */
    val createdZoneId: String = "",
    val planTemplateId: String? = null,
    val grantId: String? = null,
    val nextFireAtMs: Long = 0,
    val lastFireAtMs: Long? = null,
    val armedTimingMode: TimingMode? = null,
    val state: ScheduleState = ScheduleState.ACTIVE,
    val createdAtMs: Long = 0,
    /** Snoozes used on the current occurrence, capped at [MAX_SNOOZE_COUNT]. */
    val snoozeCount: Int = 0,
) {
    /** True when the Schedule is waiting for a trigger to arrive. */
    val isActive: Boolean get() = state == ScheduleState.ACTIVE

    /** True when the Schedule is snoozed and waiting for the snooze to expire. */
    val isSnoozed: Boolean get() = state == ScheduleState.SNOOZED

    companion object {
        /** The spec caps snooze at three per occurrence. */
        const val MAX_SNOOZE_COUNT: Int = 3
    }
}
