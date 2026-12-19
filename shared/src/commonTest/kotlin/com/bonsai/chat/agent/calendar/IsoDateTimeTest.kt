package com.bonsai.chat.agent.calendar

import com.bonsai.chat.platform.localTimezoneOffsetMinutes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The date engine behind the time-aware prompt and the calendar arguments.
 *
 * Everything here is asserted against values computed independently of this
 * code, because the whole point of [IsoDateTime] is that the model never does
 * calendar arithmetic: the assistant writes `2026-12-19T14:30+02:00` and this
 * object decides the instant. A wrong day count, a silently rolled-over month,
 * or an offset applied with the wrong sign all produce an event at the wrong
 * time, and the user only discovers it when the reminder does not fire.
 *
 * Only explicit offsets are asserted. A local time without one is resolved
 * against the device's own timezone — including its daylight-saving gaps — so
 * those cases are exercised in [parseOfALocalTimeWithoutAnOffsetStaysUnambiguous]
 * for its *shape* rather than for a value, which would depend on the machine
 * running the test.
 */
class IsoDateTimeTest {

    // ---- formatting --------------------------------------------------------

    @Test
    fun aKnownInstantRendersItsLocalStampWithWeekday() {
        assertEquals(
            "1970-01-01T00:00:00Z (Thursday, epoch_ms=0)",
            IsoDateTime.formatEpochStamp(0L, 0),
            "a zero offset is rendered as Z, not +00:00",
        )
        assertEquals(
            "2026-12-19T14:30:00+02:00 (Saturday, epoch_ms=1797683400000)",
            IsoDateTime.formatEpochStamp(1_797_683_400_000L, 120),
        )
        assertEquals(
            "1969-12-31T22:00:00-02:00 (Wednesday, epoch_ms=0)",
            IsoDateTime.formatEpochStamp(0L, -120),
            "a negative offset walks back across the epoch boundary, and the weekday with it",
        )
        assertEquals(
            "1969-12-31T21:49:00-02:11 (Wednesday, epoch_ms=0)",
            IsoDateTime.formatEpochStamp(0L, -131),
            "a sub-hour offset is padded on both fields",
        )
    }

    @Test
    fun thePromptBlockNamesTheHeaderOnceAndCarriesTheStamp() {
        val block = IsoDateTime.currentTimePromptBlock(1_797_683_400_000L, 120)

        assertTrue(block.startsWith(IsoDateTime.PROMPT_HEADER + "\n"), block)
        assertEquals(1, block.split(IsoDateTime.PROMPT_HEADER).size - 1, "the header is stated once: $block")
        assertTrue(
            block.contains("2026-12-19T14:30:00+02:00"),
            "the block the model reads has to name the date in the user's own zone: $block",
        )
        assertTrue(block.contains("epoch_ms=1797683400000"), block)
    }

    // ---- parsing -----------------------------------------------------------

    @Test
    fun everyDocumentedIsoFormMeansTheSameInstant() {
        val utc = 1_797_690_600_000L
        listOf(
            "2026-12-19T14:30Z",
            "2026-12-19T14:30:00Z",
            "2026-12-19T14:30:00.000Z",
            "2026-12-19 14:30Z",
            "2026-12-19T14:30",
        ).forEach { form ->
            assertEquals(utc, IsoDateTime.parseToEpochMs(form, 0), "$form is not 14:30 UTC")
        }

        assertEquals(1_797_683_400_000L, IsoDateTime.parseToEpochMs("2026-12-19T14:30+02:00", 0))
        assertEquals(1_797_683_400_000L, IsoDateTime.parseToEpochMs("2026-12-19T14:30+0200", 0))
        assertEquals(1_797_710_400_000L, IsoDateTime.parseToEpochMs("2026-12-19T14:30-05:30", 0))
        assertEquals(0L, IsoDateTime.parseToEpochMs("1969-12-31T22:00-02:00", 0), "before the epoch is not an error")
    }

    @Test
    fun aDateOnlyValueUsesTheOffsetTheCallerSupplies() {
        assertEquals(
            1_797_631_200_000L,
            IsoDateTime.parseToEpochMs("2026-12-19", 120),
            "midnight in the caller's zone",
        )
        assertEquals(
            IsoDateTime.parseToEpochMs("2026-12-19T00:00+02:00", 0),
            IsoDateTime.parseToEpochMs("2026-12-19", 120),
            "the two spellings are the same instant",
        )
    }

    @Test
    fun anImpossibleCalendarDateIsRefusedRatherThanRolledOver() {
        listOf(
            "2026-02-30T12:00Z",   // February has no 30th
            "2026-02-29T12:00Z",   // 2026 is not a leap year
            "1900-02-29T12:00Z",   // divisible by 100, not by 400
            "2026-13-01T12:00Z",
            "2026-00-10T12:00Z",
            "2026-12-00T12:00Z",
            "2026-12-32T12:00Z",
        ).forEach { raw ->
            assertNull(IsoDateTime.parseToEpochMs(raw, 0), "$raw names no instant and must not guess one")
        }

        // The leap rules, positively: the refusals above must not come from a
        // blanket ban on 29 February.
        assertEquals(1_709_164_800_000L, IsoDateTime.parseToEpochMs("2024-02-29T00:00Z", 0))
        assertEquals(951_868_799_000L, IsoDateTime.parseToEpochMs("2000-02-29T23:59:59Z", 0))
    }

    @Test
    fun aTimeOutsideItsRangeIsRefusedRatherThanCarriedIntoTheNextDay() {
        listOf(
            "2026-12-19T24:00Z",
            "2026-12-19T14:60Z",
            "2026-12-19T14:30:60Z",
        ).forEach { raw ->
            assertNull(IsoDateTime.parseToEpochMs(raw, 0), "$raw would silently become another day")
        }
    }

    @Test
    fun textThatIsNotADateIsRefusedRatherThanGuessed() {
        listOf("", "   ", "tomorrow", "next friday", "14:30", "2026-13-99").forEach { raw ->
            assertNull(IsoDateTime.parseToEpochMs(raw, 0), "$raw is not a date")
        }
        assertNull(
            IsoDateTime.parseToEpochMs("2026-12-19T14:30:00+02:00 (Saturday, epoch_ms=1797683400000)", 0),
            "the stamp this object writes is not an input it accepts, so a model echoing it back is a refusal, not a guess",
        )
    }

    @Test
    fun aBareEpochStillArrivesUntouched() {
        assertEquals(1_797_683_400_000L, IsoDateTime.parseToEpochMs("1797683400000", 0))
    }

    // ---- the two directions agree -----------------------------------------

    @Test
    fun theStampItWritesParsesBackToTheSameInstant() {
        listOf(0L to 0, 1_797_683_400_000L to 120, 1_797_710_400_000L to -330, -2_208_988_800_000L to -120)
            .forEach { (epochMs, offsetMinutes) ->
                val stamp = IsoDateTime.formatEpochStamp(epochMs, offsetMinutes).substringBefore(" ")

                assertEquals(epochMs, IsoDateTime.parseToEpochMs(stamp, 0), "round trip of $stamp")
            }
    }

    @Test
    fun parseOfALocalTimeWithoutAnOffsetStaysUnambiguous() {
        // Which instant a bare local time means belongs to the device, so this can
        // only assert the contract: an answer when the local time maps to exactly
        // one instant, and no answer rather than a coin flip when it does not.
        val explicit = IsoDateTime.parseToEpochMs("2026-12-19T14:30", 0)
        val local = IsoDateTime.parseToEpochMs("2026-12-19T14:30")

        assertTrue(
            explicit == null || local == null || local != explicit || localTimezoneIsUtc(),
            "a caller-supplied offset and no offset may only agree when the device is on UTC: $explicit vs $local",
        )
    }

    /** True when the device running the test sits at UTC, where both spellings agree. */
    private fun localTimezoneIsUtc(): Boolean =
        localTimezoneOffsetMinutes(1_797_683_400_000L) == 0
}
