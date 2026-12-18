package com.bonsai.chat.agent.schedule

import com.bonsai.chat.agent.memory.MemoryText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The deterministic Schedule Command parser, asserted as behaviour.
 *
 * The centre of this file is [rows]: a one-to-one parity table in which every
 * English instruction is paired with the Arabic instruction that must behave
 * identically — same day, same hour, same minute, same refusal. Parity is
 * therefore a property the suite checks row by row, not a claim in a comment.
 */
class ScheduleCommandParserTest {

    private val parser = ScheduleCommandParser()

    // ---- the one-to-one parity table --------------------------------------

    /**
     * One intent form in both languages. [id] names the row in every failure
     * message, so a broken pair says which pair broke.
     */
    private data class ParityRow(
        val id: String,
        val english: String,
        val arabic: String,
        val day: DaySpec?,
        val hour: Int,
        val minute: Int,
        val englishTitle: String,
        val arabicTitle: String,
    )

    private val rows = listOf(
        ParityRow(
            id = "remind.remind_me",
            english = "remind me at 5pm to call mom",
            arabic = "ذكرني الساعة ٥ مساء أن أتصل بأمي",
            day = null,
            hour = 17,
            minute = 0,
            englishTitle = "call mom",
            arabicTitle = "أتصل بأمي",
        ),
        ParityRow(
            id = "remind.remind",
            english = "remind at 21:30 to take the medicine",
            arabic = "نبهني الساعة 21:30 أن آخذ الدواء",
            day = null,
            hour = 21,
            minute = 30,
            englishTitle = "take the medicine",
            arabicTitle = "آخذ الدواء",
        ),
        ParityRow(
            id = "remind.set_me",
            english = "set me a reminder at 7am about the standup",
            arabic = "اضبط لي تذكيرا الساعة ٧ صباحا عن الاجتماع",
            day = null,
            hour = 7,
            minute = 0,
            englishTitle = "the standup",
            arabicTitle = "الاجتماع",
        ),
        ParityRow(
            id = "remind.set",
            english = "set a reminder at 18:00 to water the plants",
            arabic = "اضبط تذكيرا الساعة 18:00 أن أسقي النباتات",
            day = null,
            hour = 18,
            minute = 0,
            englishTitle = "water the plants",
            arabicTitle = "أسقي النباتات",
        ),
        ParityRow(
            id = "remind.create",
            english = "create a reminder at 6pm on monday to call the doctor",
            arabic = "أنشئ تذكيرا الساعة ٦ مساء في يوم الاثنين أن أتصل بالطبيب",
            day = DaySpec.Weekday(1),
            hour = 18,
            minute = 0,
            englishTitle = "call the doctor",
            arabicTitle = "أتصل بالطبيب",
        ),
        ParityRow(
            id = "remind.add",
            english = "add a reminder at 8am tomorrow to pay the rent",
            arabic = "أضف تذكيرا الساعة ٨ صباحا غدا أن أدفع الإيجار",
            day = DaySpec.Offset(1),
            hour = 8,
            minute = 0,
            englishTitle = "pay the rent",
            arabicTitle = "أدفع الإيجار",
        ),
        ParityRow(
            id = "day.after_tomorrow",
            english = "remind me at 10am the day after tomorrow to submit the report",
            arabic = "ذكرني الساعة ١٠ صباحا بعد غد أن أقدم التقرير",
            day = DaySpec.Offset(2),
            hour = 10,
            minute = 0,
            englishTitle = "submit the report",
            arabicTitle = "أقدم التقرير",
        ),
        ParityRow(
            id = "day.tonight",
            english = "remind me at 9pm tonight to call mom",
            arabic = "ذكرني الساعة ٩ مساء الليلة أن أتصل بأمي",
            day = DaySpec.Offset(0),
            hour = 21,
            minute = 0,
            englishTitle = "call mom",
            arabicTitle = "أتصل بأمي",
        ),
        ParityRow(
            id = "meridiem.spaced",
            english = "remind me at 5 pm to call mom",
            arabic = "ذكرني الساعة ٥ مساء أن أتصل بأمي",
            day = null,
            hour = 17,
            minute = 0,
            englishTitle = "call mom",
            arabicTitle = "أتصل بأمي",
        ),
        ParityRow(
            id = "politeness.prefix",
            english = "please remind me at 5pm to call mom",
            arabic = "من فضلك ذكرني الساعة ٥ مساء أن أتصل بأمي",
            day = null,
            hour = 17,
            minute = 0,
            englishTitle = "call mom",
            arabicTitle = "أتصل بأمي",
        ),
        ParityRow(
            id = "politeness.stacked",
            english = "hey, could you remind me at 5pm to call mom",
            arabic = "يا ممكن ذكرني الساعة ٥ مساء أن أتصل بأمي",
            day = null,
            hour = 17,
            minute = 0,
            englishTitle = "call mom",
            arabicTitle = "أتصل بأمي",
        ),
        ParityRow(
            id = "weekday.next",
            english = "remind me at 9am next friday to send the invoice",
            arabic = "ذكرني الساعة ٩ صباحا في يوم الجمعة أن أرسل الفاتورة",
            day = DaySpec.Weekday(5),
            hour = 9,
            minute = 0,
            englishTitle = "send the invoice",
            arabicTitle = "أرسل الفاتورة",
        ),
    )

    @Test
    fun everyEnglishInstructionHasAnArabicCounterpartThatBehavesIdentically() {
        for (row in rows) {
            val english = reminder(row.english, row.id)
            val arabic = reminder(row.arabic, row.id)

            assertEquals(
                ScheduleLanguage.ENGLISH,
                english.language,
                "${row.id}: English message detected as Arabic",
            )
            assertEquals(
                ScheduleLanguage.ARABIC,
                arabic.language,
                "${row.id}: Arabic message detected as English",
            )

            assertEquals(row.day, english.draft.day, "${row.id}: English day")
            assertEquals(english.draft.day, arabic.draft.day, "${row.id}: days must match across languages")

            assertEquals(row.hour, english.draft.hour, "${row.id}: English hour")
            assertEquals(english.draft.hour, arabic.draft.hour, "${row.id}: hours must match across languages")

            assertEquals(row.minute, english.draft.minute, "${row.id}: English minute")
            assertEquals(
                english.draft.minute,
                arabic.draft.minute,
                "${row.id}: minutes must match across languages",
            )

            assertEquals(row.englishTitle, english.draft.title, "${row.id}: English title")
            assertEquals(row.arabicTitle, arabic.draft.title, "${row.id}: Arabic title")
        }
    }

    @Test
    fun aMeridiemWordWrittenWithOrWithoutASpaceIsTheSameTime() {
        val attached = reminder("remind me at 5pm to call mom", "meridiem.attached")
        val spaced = reminder("remind me at 5 pm to call mom", "meridiem.spaced")

        assertEquals(17, attached.draft.hour)
        assertEquals(attached.draft, spaced.draft, "5pm and 5 pm are one instruction")
    }

    @Test
    fun noonAndMidnightAreNotWrappedIntoTheWrongHalfOfTheDay() {
        assertEquals(12, reminder("remind me at 12pm to eat lunch", "noon").draft.hour)
        assertEquals(0, reminder("remind me at 12am to sleep", "midnight").draft.hour)
        assertEquals(
            0,
            reminder("remind me at 00:00 to sleep", "midnight.24h").draft.hour,
            "a 24-hour time needs no meridiem",
        )
    }

    // ---- the intent table itself ------------------------------------------

    @Test
    fun theIntentTableCarriesTheSameFormsInTheSameOrderInBothLanguages() {
        val english = ScheduleIntentTable.formsFor(ScheduleLanguage.ENGLISH)
        val arabic = ScheduleIntentTable.formsFor(ScheduleLanguage.ARABIC)

        assertTrue(english.isNotEmpty(), "the remind intent must have forms")
        assertEquals(english.size, arabic.size, "a form may never exist in one language only")

        english.indices.forEach { index ->
            assertEquals(
                english[index].id,
                arabic[index].id,
                "form #$index must carry the same id in both languages",
            )
            assertEquals(english[index].intent, arabic[index].intent, "form #$index must express the same intent")
            assertEquals(ScheduleLanguage.ENGLISH, english[index].language)
            assertEquals(ScheduleLanguage.ARABIC, arabic[index].language)
        }

        assertEquals(
            ScheduleIntentTable.forms.size,
            english.size + arabic.size,
            "the table exposes exactly the two language lists",
        )
        assertEquals(
            english.size,
            english.map { it.id }.toSet().size,
            "no two forms of one language may share an id",
        )
    }

    @Test
    fun everyWordTableCoversTheSameGroundUnderTheSameIdsInBothLanguages() {
        assertSameIds(
            "day words",
            ScheduleIntentTable.dayWordsFor(ScheduleLanguage.ENGLISH).map { it.id to it.spec },
            ScheduleIntentTable.dayWordsFor(ScheduleLanguage.ARABIC).map { it.id to it.spec },
        )
        assertSameIds(
            "meridiems",
            ScheduleIntentTable.meridiemsFor(ScheduleLanguage.ENGLISH).map { it.id to it.isPm },
            ScheduleIntentTable.meridiemsFor(ScheduleLanguage.ARABIC).map { it.id to it.isPm },
        )
        assertSameIds(
            "title connectors",
            ScheduleIntentTable.titleConnectorsFor(ScheduleLanguage.ENGLISH).map { it.id },
            ScheduleIntentTable.titleConnectorsFor(ScheduleLanguage.ARABIC).map { it.id },
        )
        assertSameIds(
            "recurrence markers",
            ScheduleIntentTable.recurrenceMarkersFor(ScheduleLanguage.ENGLISH).map { it.id },
            ScheduleIntentTable.recurrenceMarkersFor(ScheduleLanguage.ARABIC).map { it.id },
        )

        assertTrue(ScheduleIntentTable.dayWordsFor(ScheduleLanguage.ENGLISH).isNotEmpty())
        assertTrue(ScheduleIntentTable.dayPrefixesFor(ScheduleLanguage.ENGLISH).isNotEmpty())
        assertTrue(ScheduleIntentTable.dayPrefixesFor(ScheduleLanguage.ARABIC).isNotEmpty())
    }

    @Test
    fun theClockPatternOfEachLanguageIsBuiltFromThatLanguagesMeridiems() {
        val english = ScheduleIntentTable.clockFor(ScheduleLanguage.ENGLISH)
            .find(MemoryText.fold("at 5 pm"))
        assertEquals("pm", english?.groups?.get(4)?.value)

        val englishWithoutAMeridiem = ScheduleIntentTable.clockFor(ScheduleLanguage.ENGLISH)
            .find(MemoryText.fold("at 5 مساء"))
        assertNull(
            englishWithoutAMeridiem?.groups?.get(4)?.value,
            "an Arabic meridiem must never be accepted by the English pattern",
        )

        val arabic = ScheduleIntentTable.clockFor(ScheduleLanguage.ARABIC)
            .find(MemoryText.fold("الساعة 5 مساء"))
        assertEquals(MemoryText.fold("مساء"), arabic?.groups?.get(4)?.value)
    }

    // ---- Arabic normalisation ---------------------------------------------

    @Test
    fun everyArabicSpellingVariantOfOneInstructionResolvesToTheSameReminder() {
        val variants = listOf(
            "ذكرني الساعة ٥ مساء أن أتصل بأمي",
            "ذَكِّرْنِي الساعة ٥ مساء أن أتصل بأمي",
            "ذكــرني الساعة ٥ مساء أن أتصل بأمي",
            "ذكرني الساعه 5 مساء ان اتصل بامي",
        )

        val baseline = reminder(variants.first(), "normalisation")
        variants.forEach { variant ->
            val parsed = reminder(variant, "normalisation")
            assertEquals(baseline.draft.hour, parsed.draft.hour, "$variant must resolve to the same hour")
            assertEquals(baseline.draft.minute, parsed.draft.minute, "$variant must resolve to the same minute")
            assertEquals(
                MemoryText.dedupKey(baseline.draft.title),
                MemoryText.dedupKey(parsed.draft.title),
                "$variant must resolve to the same title",
            )
        }
    }

    @Test
    fun theStoredTitleIsTheUsersOwnWordsNotTheFoldedForm() {
        val tashkeel = reminder("ذكرني الساعة ٥ مساء أن أَتَّصِلَ بأمي", "own.words")
        assertEquals("أَتَّصِلَ بأمي", tashkeel.draft.title, "folding is for matching only")

        val digits = reminder("ذكرني الساعة ٥ مساء أن أشتري ٣ بيضات", "own.words")
        assertTrue(
            digits.draft.title.contains("٣"),
            "Arabic-Indic digits must survive into the stored title: ${digits.draft.title}",
        )

        val english = reminder("remind me at 5pm to call Mom", "own.words")
        assertEquals("call Mom", english.draft.title)
    }

    // ---- anything that is not an explicit instruction arms nothing ---------

    @Test
    fun aMessageThatIsNotAnInstructionIsNotAScheduleCommand() {
        val notCommands = listOf(
            "call mom at 5pm",
            "what time is it",
            "I will remind you tomorrow",
            "reminder",
            "buy 12 eggs",
            "سأتصل بأمي الساعة ٥ مساء",
            "متى أتصل بأمي؟",
            "تذكير",
            "",
            "   ",
        )

        notCommands.forEach { message ->
            assertEquals(
                ScheduleParseResult.NotACommand,
                parser.parse(message),
                "\"$message\" must not be a Schedule Command",
            )
        }
    }

    @Test
    fun aBareNumberIsNeverReadAsATime() {
        val refused = refused("remind me to buy 12 eggs", "bare.number")
        assertEquals(ScheduleRefusalReason.MISSING_TIME, refused.reason)

        val arabic = refused("ذكرني أن أشتري ١٢ بيضة", "bare.number.ar")
        assertEquals(ScheduleRefusalReason.MISSING_TIME, arabic.reason)
    }

    // ---- refusals, in the language the user wrote in -----------------------

    private data class RefusalRow(
        val id: String,
        val english: String,
        val arabic: String,
        val reason: ScheduleRefusalReason,
    )

    private val refusalRows = listOf(
        RefusalRow(
            "missing.time",
            "remind me to call mom",
            "ذكرني أن أتصل بأمي",
            ScheduleRefusalReason.MISSING_TIME,
        ),
        RefusalRow(
            "ambiguous.hour",
            "remind me at 5 to call mom",
            "ذكرني الساعة ٥ أن أتصل بأمي",
            ScheduleRefusalReason.AMBIGUOUS_TIME,
        ),
        RefusalRow(
            "invalid.hour",
            "remind me at 25:00 to call mom",
            "ذكرني الساعة 25:00 أن أتصل بأمي",
            ScheduleRefusalReason.INVALID_TIME,
        ),
        RefusalRow(
            "invalid.meridiem",
            "remind me at 17pm to call mom",
            "ذكرني الساعة 17 مساء أن أتصل بأمي",
            ScheduleRefusalReason.INVALID_TIME,
        ),
        RefusalRow(
            "missing.title",
            "remind me at 5pm",
            "ذكرني الساعة ٥ مساء",
            ScheduleRefusalReason.MISSING_TITLE,
        ),
        RefusalRow(
            "recurrence",
            "remind me every monday at 9am to stand up",
            "ذكرني كل يوم اثنين الساعة ٩ صباحا أن أقف",
            ScheduleRefusalReason.RECURRENCE_NOT_SUPPORTED,
        ),
    )

    @Test
    fun anUnarmableInstructionIsRefusedInBothLanguagesAndArmsNothing() {
        refusalRows.forEach { row ->
            val english = refused(row.english, row.id)
            val arabic = refused(row.arabic, row.id)

            assertEquals(row.reason, english.reason, "${row.id}: English refusal reason")
            assertEquals(row.reason, arabic.reason, "${row.id}: Arabic refusal reason")

            assertEquals(ScheduleLanguage.ENGLISH, english.language, "${row.id}: English refusal language")
            assertEquals(ScheduleLanguage.ARABIC, arabic.language, "${row.id}: Arabic refusal language")

            assertFalse(
                MemoryText.looksArabic(english.message),
                "${row.id}: an English refusal must be written in English",
            )
            assertTrue(
                MemoryText.looksArabic(arabic.message),
                "${row.id}: an Arabic refusal must be written in Arabic",
            )
        }
    }

    @Test
    fun aRepeatingInstructionIsRefusedRatherThanFlattenedIntoAOneShot() {
        val refused = refused("remind me every monday at 9am to stand up", "recurrence")
        assertEquals(ScheduleRefusalReason.RECURRENCE_NOT_SUPPORTED, refused.reason)

        // The day and the time are both present, so nothing but the recurrence
        // marker stands between this instruction and a one-shot reminder.
        assertEquals(
            DaySpec.Weekday(1),
            reminder("remind me on monday at 9am to stand up", "recurrence.control").draft.day,
        )
    }

    // ---- helpers ----------------------------------------------------------

    private fun reminder(message: String, id: String): ScheduleParseResult.Reminder {
        val result = parser.parse(message)
        assertTrue(
            result is ScheduleParseResult.Reminder,
            "$id: \"$message\" must resolve to a reminder, got $result",
        )
        return result as ScheduleParseResult.Reminder
    }

    private fun refused(message: String, id: String): ScheduleParseResult.Refused {
        val result = parser.parse(message)
        assertTrue(
            result is ScheduleParseResult.Refused,
            "$id: \"$message\" must be refused, got $result",
        )
        return result as ScheduleParseResult.Refused
    }

    private fun <T> assertSameIds(what: String, english: List<T>, arabic: List<T>) {
        assertTrue(english.isNotEmpty(), "the $what table must not be empty")
        assertEquals(english.size, arabic.size, "the $what table must have equal coverage in both languages")
        assertEquals(english, arabic, "the $what table must carry the same rows in the same order")
    }
}
