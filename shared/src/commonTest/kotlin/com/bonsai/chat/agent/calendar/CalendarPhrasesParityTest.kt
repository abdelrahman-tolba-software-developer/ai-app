package com.bonsai.chat.agent.calendar

import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.platform.CalendarEvent
import com.bonsai.chat.agent.platform.CalendarEventRef
import com.bonsai.chat.agent.stepChipLabel
import com.bonsai.chat.agent.tools.CalendarListTool
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.MapsSearchTool
import com.bonsai.chat.agent.tools.ToolResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The one-to-one English/Arabic parity table for every sentence the calendar
 * read surface produces, in the shape the contacts and grant phrases' parity
 * tests established: both sides present, never collapsed into one string, the
 * Arabic side in Arabic script and the English side not.
 *
 * The second half pins the honest-reporting rules to the result shapes, and
 * above all the distinction the ticket turns on: a genuinely empty range says
 * "nothing is on your calendar", while a denied or restricted permission names
 * the permission as the reason and is never allowed to read as an empty
 * schedule. The two are told apart at the payload too — an empty range carries
 * an empty `events` array, a denial carries none.
 */
class CalendarPhrasesParityTest {

    private data class Row(val key: String, val english: String, val arabic: String)

    // Latin titles only: the parity table asserts the English side carries no
    // Arabic script, and an event line is embedded verbatim in both languages.
    private val events = listOf(
        CalendarEvent(CalendarEventRef("e1"), "Standup", 1_700_000_000_000, 1_700_000_900_000),
        CalendarEvent(CalendarEventRef("e2"), "Review", 1_700_003_600_000, 1_700_004_500_000),
    )

    @Test
    fun everyPhraseIsPresentInBothLanguagesAndTheyNeverCollapseIntoOne() {
        val table = parityTable()
        assertTrue(table.isNotEmpty(), "the table must cover the phrases")
        table.forEach { row ->
            assertTrue(row.english.isNotBlank(), "${row.key}: English side is blank")
            assertTrue(row.arabic.isNotBlank(), "${row.key}: Arabic side is blank")
            assertNotEquals(row.english, row.arabic, "${row.key}: the two languages collapsed into one string")
            assertTrue(row.arabic.hasArabic(), "${row.key}: Arabic side carries no Arabic script -> ${row.arabic}")
            assertFalse(row.english.hasArabic(), "${row.key}: English side carries Arabic script -> ${row.english}")
        }
    }

    @Test
    fun theLoadBearingSentencesArePinnedToTheirExactLiterals() {
        // A genuinely empty range says so, and only ever on the read-succeeded path.
        assertEquals(
            "Nothing is on your calendar in that range.",
            CalendarPhrases.emptyAnswer(ResponseLanguage.ENGLISH),
        )
        assertEquals(
            "لا يوجد شيء في تقويمك خلال هذا النطاق.",
            CalendarPhrases.emptyAnswer(ResponseLanguage.ARABIC),
        )
        // A denial names the permission and points at Settings — never "nothing".
        assertTrue(
            CalendarPhrases.permissionDenied(ResponseLanguage.ENGLISH).contains("permission"),
            "the denial names its reason",
        )
        assertTrue(
            CalendarPhrases.permissionDenied(ResponseLanguage.ENGLISH).contains("Settings"),
            "and points at where the user can change it",
        )
        assertFalse(
            CalendarPhrases.permissionDenied(ResponseLanguage.ENGLISH)
                .contains("Nothing is on your calendar"),
            "a denial never reads as an empty schedule",
        )
        assertFalse(
            CalendarPhrases.permissionDenied(ResponseLanguage.ARABIC).contains("لا يوجد شيء"),
            "a denial never reads as an empty schedule, in Arabic either",
        )
    }

    @Test
    fun theArabicEventCountCarriesRealGrammarNotACopyOfTheDigits() {
        // Arabic distinguishes singular, dual and plural; the answer must too.
        assertTrue(
            CalendarPhrases.eventsAnswer(events.take(1), ResponseLanguage.ARABIC).contains("حدث واحد"),
            "one event uses the singular",
        )
        assertTrue(
            CalendarPhrases.eventsAnswer(events, ResponseLanguage.ARABIC).contains("حدثان"),
            "two events use the dual",
        )
        assertTrue(
            CalendarPhrases.eventsAnswer(events, ResponseLanguage.ENGLISH).contains("2 events"),
            "English uses the plural",
        )
    }

    @Test
    fun theChipLabelIsBilingual() {
        assertEquals("Calendar read", stepChipLabel(CalendarListTool.NAME, ResponseLanguage.ENGLISH))
        assertEquals("قراءة التقويم", stepChipLabel(CalendarListTool.NAME, ResponseLanguage.ARABIC))
        // The other chips are untouched by the calendar addition.
        assertEquals("Maps search", stepChipLabel(MapsSearchTool.NAME, ResponseLanguage.ENGLISH))
    }

    // ---- forResult: the honest-reporting rules on the result shapes --------

    @Test
    fun aRangeThatSawEventsListsThemInTheAnswer() {
        val result = ToolResult(
            ok = true,
            payload = CalendarReadCodec.rangePayload(1_700_000_000_000, 1_700_090_000_000, events),
            summary = "2 events",
        )

        val sentence = CalendarPhrases.forResult(CalendarListTool.NAME, result, ResponseLanguage.ENGLISH)
        assertNotNull(sentence)

        assertTrue(sentence.answer.contains("Standup"), sentence.answer)
        assertTrue(sentence.answer.contains("Review"), sentence.answer)
        val arabic = CalendarPhrases.forResult(CalendarListTool.NAME, result, ResponseLanguage.ARABIC)
        assertTrue(arabic?.answer?.contains("Standup") == true, "the title is carried, not translated")
    }

    @Test
    fun anEmptyRangeSaysNothingIsScheduledAndNotPermission() {
        val result = ToolResult(
            ok = true,
            payload = CalendarReadCodec.rangePayload(1_700_000_000_000, 1_700_090_000_000, emptyList()),
            summary = "no events",
        )

        val sentence = CalendarPhrases.forResult(CalendarListTool.NAME, result, ResponseLanguage.ENGLISH)
        assertNotNull(sentence)

        assertEquals(CalendarPhrases.emptyAnswer(ResponseLanguage.ENGLISH), sentence.answer)
        assertFalse(sentence.answer.contains("permission"), "an empty range is not a denial")
        // The payload shape behind the sentence: an empty events array, present.
        assertEquals(emptyList(), CalendarReadCodec.eventsFrom(result.payload))
    }

    @Test
    fun aDeniedPermissionSaysThePermissionIsTheReasonAndNeverAnEmptyRange() {
        val result = ToolResult(
            ok = false,
            payload = CalendarReadCodec.failurePayload(1_700_000_000_000, 1_700_090_000_000),
            summary = "denied",
            failure = FailureKind.PERMISSION_DENIED,
        )

        val sentence = CalendarPhrases.forResult(CalendarListTool.NAME, result, ResponseLanguage.ENGLISH)
        assertNotNull(sentence)

        assertEquals(CalendarPhrases.permissionDenied(ResponseLanguage.ENGLISH), sentence.answer)
        assertFalse(
            sentence.answer.contains(CalendarPhrases.emptyAnswer(ResponseLanguage.ENGLISH)),
            "a denial is never dressed up as 'nothing scheduled'",
        )
        // The payload shape behind the sentence: no events key at all.
        assertNull(CalendarReadCodec.eventsFrom(result.payload))
    }

    @Test
    fun anythingNotCalendarShapedFallsBackToTheGenericPhrases() {
        val platformError = ToolResult(
            ok = false,
            payload = CalendarReadCodec.failurePayload(1_700_000_000_000, 1_700_090_000_000),
            summary = "provider died",
            failure = FailureKind.PLATFORM_ERROR,
        )
        assertNull(
            CalendarPhrases.forResult(CalendarListTool.NAME, platformError, ResponseLanguage.ENGLISH),
            "an unknown failure kind keeps the generic honest sentence",
        )
        val ok = ToolResult(
            ok = true,
            payload = CalendarReadCodec.rangePayload(1_700_000_000_000, 1_700_090_000_000, events),
            summary = "hand-off",
        )
        assertNull(
            CalendarPhrases.forResult(MapsSearchTool.NAME, ok, ResponseLanguage.ENGLISH),
            "another tool's result is never answered with a calendar sentence",
        )
    }

    // ---- the table ----------------------------------------------------------

    private fun parityTable(): List<Row> = buildList {
        add(bilingual("eventsAnswer") { CalendarPhrases.eventsAnswer(events, it) })
        add(bilingual("eventsDetail") { CalendarPhrases.eventsDetail(2, it) })
        add(bilingual("emptyAnswer") { CalendarPhrases.emptyAnswer(it) })
        add(bilingual("emptyDetail") { CalendarPhrases.emptyDetail(it) })
        add(bilingual("permissionDenied") { CalendarPhrases.permissionDenied(it) })
        add(bilingual("permissionDeniedDetail") { CalendarPhrases.permissionDeniedDetail(it) })
        add(
            Row(
                key = "chipLabel",
                english = stepChipLabel(CalendarListTool.NAME, ResponseLanguage.ENGLISH),
                arabic = stepChipLabel(CalendarListTool.NAME, ResponseLanguage.ARABIC),
            ),
        )
    }

    private fun bilingual(key: String, phrase: (ResponseLanguage) -> String): Row =
        Row(key, phrase(ResponseLanguage.ENGLISH), phrase(ResponseLanguage.ARABIC))

    private fun String.hasArabic(): Boolean = any { it in '\u0600'..'\u06FF' }
}
