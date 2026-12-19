package com.bonsai.chat.briefing

import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.plan.Plan
import com.bonsai.chat.agent.plan.PlanStep
import com.bonsai.chat.agent.plan.StepPhase
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The action log's day headings: a hand-rolled civil-date calculation, checked
 * against the date library rather than against the same arithmetic.
 *
 * [formatDayLabel] turns an epoch-day count into "Thu 18 Dec" with its own
 * year/month loops and its own leap-year rule, because the pure builder must not
 * depend on a clock or a zone. That code was never asserted once: no existing test
 * checks a single heading, so a slipped leap-year condition or a moved epoch
 * anchor would have shipped as a wrong date on the user's history screen.
 *
 * Each expectation here is derived from [LocalDate] — an independent implementation
 * of the same calendar — so these tests fail when the local arithmetic disagrees
 * with the real calendar, including on the edges a hand-written loop gets wrong: the
 * weekday anchor, the leap-day that only a `/400` rule allows, and the century year
 * that the `/100` rule must reject.
 *
 * The grouping half is the contract the screen renders under: one section per UTC
 * day, so a heading is defined only for the midnight-aligned value [dayStart]
 * produced, and two steps minutes apart must not split into two days.
 */
class ActionLogDayLabelTest {

    @Test
    fun theEpochAnchorIsThursdayFirstJanuary() {
        // 1970-01-01 was a Thursday. Were the anchor off by one, every heading in
        // the app would name the wrong weekday, and this is the cheapest place to
        // catch it — one literal, no library involved.
        assertEquals("Thu 1 Jan", formatDayLabel(0L))
    }

    @Test
    fun everyHeadingMatchesTheCalendarOnTheEdgesALoopGetsWrong() {
        val days = listOf(
            // Epoch, and the ordinary case the screen shows most often.
            LocalDate(1970, 1, 1),
            LocalDate(2023, 11, 14),
            // The leap day only the divisible-by-400 branch allows.
            LocalDate(2000, 2, 29),
            LocalDate(2000, 3, 1),
            // A year divisible by 4 but not 400: must NOT have a 29 February, so the
            // day after the 28th is the first of March.
            LocalDate(2100, 2, 28),
            LocalDate(2100, 3, 1),
            // A recent and a distant leap year, plus both sides of a year boundary.
            LocalDate(2024, 2, 29),
            LocalDate(2024, 12, 31),
            LocalDate(2025, 1, 1),
            LocalDate(2096, 2, 29),
        )
        for (day in days) {
            assertEquals(
                expectedHeading(day),
                formatDayLabel(utcMidnightMs(day)),
                "the heading for $day must name its real weekday and date",
            )
        }
    }

    @Test
    fun aHeadingIsStableAcrossTheWholeDayItNames() {
        // One calendar day shares one heading no matter where inside it the step
        // settled, and the aligned value the log stores round-trips to it.
        val day = LocalDate(2024, 6, 15)
        val start = utcMidnightMs(day)
        assertEquals(formatDayLabel(start), formatDayLabel(start + DAY_MS - 1))
        assertEquals(expectedHeading(day), formatDayLabel(dayStart(start)))
        assertEquals(expectedHeading(day), formatDayLabel(dayStart(start + DAY_MS - 1)))
    }

    @Test
    fun dayStartFloorsToUtcMidnightAndTurnsOverOnTheMillisecond() {
        assertEquals(0L, dayStart(0L))
        assertEquals(DAY_MS, dayStart(DAY_MS))
        assertEquals(DAY_MS, dayStart(DAY_MS + 1))
        // The last millisecond still belongs to the day it started in; the next one
        // is what opens a new section.
        assertEquals(DAY_MS, dayStart(2 * DAY_MS - 1))
        assertEquals(2 * DAY_MS, dayStart(2 * DAY_MS))
    }

    @Test
    fun stepsMinutesApartShareOneSectionAndADifferentDayOpensAnother() {
        val morning = utcMidnightMs(LocalDate(2024, 6, 15)) + 9 * 60 * 60 * 1000L
        val evening = morning + 10 * 60 * 60 * 1000L
        val nextDay = utcMidnightMs(LocalDate(2024, 6, 16)) + 60_000L

        val log = buildActionLog(
            listOf(
                plan("p_morning", morning),
                plan("p_evening", evening),
                plan("p_next", nextDay),
            ),
        )

        assertEquals(2, log.size, "three steps over two calendar days make two sections")
        assertEquals(
            listOf(dayStart(nextDay), dayStart(morning)),
            log.map { it.dayStartMs },
            "the newest day leads",
        )
        assertEquals(2, log[1].entries.size, "one section holds every step of its day")
        assertEquals(expectedHeading(LocalDate(2024, 6, 16)), log[0].dayLabel)
        assertEquals(expectedHeading(LocalDate(2024, 6, 15)), log[1].dayLabel)
        assertTrue(
            log[1].entries.map { it.planId } == listOf("p_evening", "p_morning"),
            "entries within a day read newest first: ${log[1].entries.map { it.planId }}",
        )
    }

    @Test
    fun aDayHeadingIsGeneratedForTheAlignedStartItStores() {
        // The screen sorts on dayStartMs and labels with dayLabel; if the two were
        // ever computed from different instants, a section would show the date of
        // the neighbouring day. Pin them to the same value.
        for (day in listOf(LocalDate(2022, 3, 6), LocalDate(2030, 12, 25))) {
            val log = buildActionLog(listOf(plan("p", utcMidnightMs(day) + 123L)))
            val section = log.single()
            assertEquals(formatDayLabel(section.dayStartMs), section.dayLabel)
            assertEquals(expectedHeading(day), section.dayLabel)
        }
    }

    // ---- helpers -----------------------------------------------------------

    private fun plan(id: String, updatedAtMs: Long) = Plan(
        id = id,
        objective = "Do the thing",
        steps = listOf(
            PlanStep(
                id = "$id-s1",
                toolName = "maps.search",
                phase = StepPhase.SETTLED,
                outcome = StepOutcome.UNVERIFIABLE,
            ),
        ),
        updatedAtMs = updatedAtMs,
    )

    private fun utcMidnightMs(day: LocalDate): Long =
        day.atTime(0, 0).toInstant(TimeZone.UTC).toEpochMilliseconds()

    /** The heading the real calendar gives [day], spelled the way the log spells it. */
    private fun expectedHeading(day: LocalDate): String =
        "${WEEKDAYS[day.dayOfWeek.ordinal]} ${day.day} ${MONTHS[day.monthNumber - 1]}"

    private companion object {
        const val DAY_MS = 86_400_000L

        // Declared here rather than imported: this is the vocabulary the assertion
        // is written in, so spelling it out keeps the oracle independent of the
        // production lists it is checking.
        val WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    }
}
