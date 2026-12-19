package com.bonsai.chat.briefing

import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.plan.Plan
import com.bonsai.chat.agent.plan.PlanStep
import com.bonsai.chat.agent.plan.StepPhase
import com.bonsai.chat.agent.stepChipLabel
import com.bonsai.chat.agent.stepSentence

/**
 * One line in the action log: a settled step's honest outcome phrase, the tool's
 * plain-language label, and the timestamp it settled at.
 *
 * The log is **append-only history** — it never rewrites a recorded outcome and
 * never upgrades an unverifiable hand-off to "completed". Each entry is derived
 * from the persisted [PlanStep] alone: the same pure [stepSentence] function the
 * plan report uses, so the honesty invariant holds here exactly as it does there.
 */
data class ActionLogEntry(
    val planId: String,
    val stepId: String,
    val toolName: String,
    val toolLabel: String,
    val outcome: StepOutcome,
    /** The honest outcome sentence, generated from the step record. */
    val sentence: String,
    /** Epoch millis of the plan's last update — the closest we have to a settle time. */
    val timestampMs: Long,
)

/**
 * One day's worth of action log entries, grouped for display.
 *
 * [dayLabel] is the human-readable day heading (e.g. "Thu 18 Dec"); the UI
 * renders it as a section header. Entries within a day are ordered newest first.
 */
data class ActionLogDay(
    val dayLabel: String,
    /** Epoch millis of the start of the day, used for sorting. */
    val dayStartMs: Long,
    val entries: List<ActionLogEntry>,
)

/**
 * Builds the action log from persisted plans: every settled step becomes one
 * entry, grouped by day, newest day first.
 *
 * This is a **pure function** over the plan list — no disk, no clock, no
 * Compose — so it is unit-testable on its own. The honesty invariant is
 * structural: [stepSentence] for an [StepOutcome.UNVERIFIABLE] or
 * [StepOutcome.LAUNCHED] step can never produce a completion claim, and this
 * function never overrides or rewrites what [stepSentence] returns.
 *
 * Steps that never settled (phase is not [StepPhase.SETTLED]) are excluded:
 * the log records what actually happened, not what was planned.
 */
fun buildActionLog(
    plans: List<Plan>,
    language: ResponseLanguage = ResponseLanguage.ENGLISH,
): List<ActionLogDay> {
    val entries = plans.flatMap { plan ->
        plan.steps
            .filter { it.phase == StepPhase.SETTLED && it.outcome != null }
            .map { step ->
                ActionLogEntry(
                    planId = plan.id,
                    stepId = step.id,
                    toolName = step.toolName,
                    toolLabel = stepChipLabel(step.toolName, language),
                    outcome = step.outcome!!,
                    sentence = stepSentence(step.toolName, step.outcome, step.failure, language),
                    timestampMs = plan.updatedAtMs,
                )
            }
    }

    // Group by day (using the timestamp's day boundary) and sort newest first.
    return entries
        .groupBy { dayStart(it.timestampMs) }
        .entries
        .sortedByDescending { (dayMs, _) -> dayMs }
        .map { (dayMs, dayEntries) ->
            ActionLogDay(
                dayLabel = formatDayLabel(dayMs),
                dayStartMs = dayMs,
                entries = dayEntries.sortedByDescending { it.timestampMs },
            )
        }
}

/**
 * Computes the start-of-day (midnight UTC) for a timestamp. The action log
 * groups by calendar day; using UTC keeps the grouping deterministic and
 * testable without a timezone dependency.
 */
internal fun dayStart(timestampMs: Long): Long {
    val days = timestampMs / DAY_MS
    return days * DAY_MS
}

private const val DAY_MS = 86_400_000L

/**
 * Formats a day-start timestamp into a human-readable label: "Thu 18 Dec".
 *
 * Self-contained on purpose — no clock, no zone, no platform dependency — so the
 * pure builder stays deterministic. It is **not** the same function, or the same
 * format, as `ui/common/Format.kt`'s [dayLabel]: that one spells "Thu, Dec 18" and
 * reads the device's local zone, while this one is UTC because [dayStart] groups in
 * UTC. The two therefore name different days for the same instant either side of
 * local midnight, which is visible wherever the two surfaces sit next to each other.
 * Changing either half without the other would move a heading away from the entries
 * under it, so both are pinned by `ActionLogDayLabelTest`.
 */
internal fun formatDayLabel(dayStartMs: Long): String {
    val days = dayStartMs / DAY_MS
    // 1970-01-01 was a Thursday (day 4 of the week, Mon=1).
    val dayOfWeek = ((days % 7) + 3).toInt().mod(7) + 1 // Mon=1..Sun=7
    val weekday = WEEKDAYS[dayOfWeek - 1]

    // Simple date computation from epoch days.
    var remaining = days.toInt()
    var year = 1970
    while (true) {
        val daysInYear = if (isLeapYear(year)) 366 else 365
        if (remaining < daysInYear) break
        remaining -= daysInYear
        year++
    }
    val months = if (isLeapYear(year)) DAYS_IN_MONTH_LEAP else DAYS_IN_MONTH
    var month = 0
    while (month < 12 && remaining >= months[month]) {
        remaining -= months[month]
        month++
    }
    val day = remaining + 1
    return "$weekday $day ${MONTHS[month]}"
}

private fun isLeapYear(year: Int): Boolean =
    (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

private val WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val DAYS_IN_MONTH = intArrayOf(31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
private val DAYS_IN_MONTH_LEAP = intArrayOf(31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
