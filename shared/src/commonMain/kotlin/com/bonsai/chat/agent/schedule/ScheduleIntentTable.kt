package com.bonsai.chat.agent.schedule

import com.bonsai.chat.agent.memory.MemoryText

/**
 * The intent a Schedule Command expresses.
 *
 * `REMIND` is the only intent this ticket owns. Recurrence arrives with its own
 * ticket and slots into the same table without changing the parser's shape;
 * automation is a different mode and never an intent of its own.
 */
enum class ScheduleIntent { REMIND }

/** The language an instruction was written in, and therefore the language of its refusal. */
enum class ScheduleLanguage { ENGLISH, ARABIC }

/**
 * Which calendar day an instruction means, before a time of day is applied.
 *
 * [Offset] counts days from today; [Weekday] names an ISO day of week (Monday =
 * 1 … Sunday = 7) and resolves to the nearest *future* occurrence.
 */
sealed interface DaySpec {

    /** [days] from today: 0 is today, 1 is tomorrow. */
    data class Offset(val days: Int) : DaySpec

    /** Monday = 1 … Sunday = 7. */
    data class Weekday(val isoDayOfWeek: Int) : DaySpec
}

/**
 * One anchored form of one intent in one language.
 *
 * [verb] is a literal folded phrase matched at the very start of the folded
 * message — never a regex, because a literal cannot drift from what the table
 * says the language accepts. Declaration order is precedence and is identical
 * in both languages.
 */
data class ScheduleForm(
    val intent: ScheduleIntent,
    val language: ScheduleLanguage,
    val id: String,
    val verb: String,
)

/** One day word in one language, and the day it means. */
data class DayWord(
    val language: ScheduleLanguage,
    val id: String,
    val text: String,
    val spec: DaySpec,
)

/** One meridiem word in one language. */
data class MeridiemWord(
    val language: ScheduleLanguage,
    val id: String,
    val text: String,
    val isPm: Boolean,
)

/** One word that introduces the reminder's title. */
data class TitleConnector(
    val language: ScheduleLanguage,
    val id: String,
    val text: String,
)

/** One word that makes an instruction recurring. */
data class RecurrenceMarker(
    val language: ScheduleLanguage,
    val id: String,
    val text: String,
)

/**
 * One decorative word that may precede a day word — English "on", "this",
 * "next", "the"; Arabic "في", "في يوم", "يوم".
 *
 * They carry no meaning of their own here: a day word resolves to the same day
 * whichever of them precedes it, so they are only stripped out of the title.
 * They are a language-specific strip list rather than a parity row, exactly
 * like the politeness prefixes the memory table keeps in one mixed pattern.
 */
data class DayPrefix(
    val language: ScheduleLanguage,
    val text: String,
)

/**
 * The one intent table. Every row exists twice — once per language, in the
 * same order, under the same id — rather than as an English matcher with an
 * Arabic patch.
 *
 * Every text is written in natural orthography and folded with
 * [MemoryText.fold] when the table is built, exactly as the incoming message is
 * folded before matching. That is what guarantees a diacritic, a tatweel, an
 * alef variant or an Arabic-Indic digit in either the table or the message can
 * never desync them.
 *
 * The clock pattern is built from [meridiems], so a meridiem word can never be
 * accepted by the pattern without existing in the table.
 */
object ScheduleIntentTable {

    private fun fold(text: String): String = MemoryText.fold(text)

    private fun form(language: ScheduleLanguage, id: String, verb: String) =
        ScheduleForm(ScheduleIntent.REMIND, language, id, fold(verb))

    private fun day(language: ScheduleLanguage, id: String, text: String, spec: DaySpec) =
        DayWord(language, id, fold(text), spec)

    private fun meridiem(language: ScheduleLanguage, id: String, text: String, isPm: Boolean) =
        MeridiemWord(language, id, fold(text), isPm)

    private fun connector(language: ScheduleLanguage, id: String, text: String) =
        TitleConnector(language, id, fold(text))

    private fun marker(language: ScheduleLanguage, id: String, text: String) =
        RecurrenceMarker(language, id, fold(text))

    private fun prefix(language: ScheduleLanguage, text: String) =
        DayPrefix(language, fold(text))

    /** English forms, in precedence order; longest opening first. */
    private val englishForms: List<ScheduleForm> = listOf(
        form(ScheduleLanguage.ENGLISH, "remind.remind_me", "remind me"),
        form(ScheduleLanguage.ENGLISH, "remind.remind", "remind"),
        form(ScheduleLanguage.ENGLISH, "remind.set_me", "set me a reminder"),
        form(ScheduleLanguage.ENGLISH, "remind.set", "set a reminder"),
        form(ScheduleLanguage.ENGLISH, "remind.create", "create a reminder"),
        form(ScheduleLanguage.ENGLISH, "remind.add", "add a reminder"),
    )

    /** Arabic forms, the same intent in the same order as [englishForms]. */
    private val arabicForms: List<ScheduleForm> = listOf(
        form(ScheduleLanguage.ARABIC, "remind.remind_me", "ذكرني"),
        form(ScheduleLanguage.ARABIC, "remind.remind", "نبهني"),
        form(ScheduleLanguage.ARABIC, "remind.set_me", "اضبط لي تذكيرا"),
        form(ScheduleLanguage.ARABIC, "remind.set", "اضبط تذكيرا"),
        form(ScheduleLanguage.ARABIC, "remind.create", "أنشئ تذكيرا"),
        form(ScheduleLanguage.ARABIC, "remind.add", "أضف تذكيرا"),
    )

    /** Every form, English first, then Arabic. */
    val forms: List<ScheduleForm> = englishForms + arabicForms

    /** The forms of one language, in precedence order. */
    fun formsFor(language: ScheduleLanguage): List<ScheduleForm> =
        if (language == ScheduleLanguage.ENGLISH) englishForms else arabicForms

    private fun offset(days: Int) = DaySpec.Offset(days)
    private fun weekday(isoDayOfWeek: Int) = DaySpec.Weekday(isoDayOfWeek)

    /** English day words. Offsets first, then the seven weekdays, Monday to Sunday. */
    private val englishDayWords: List<DayWord> = listOf(
        day(ScheduleLanguage.ENGLISH, "day.after_tomorrow", "day after tomorrow", offset(2)),
        day(ScheduleLanguage.ENGLISH, "day.tomorrow", "tomorrow", offset(1)),
        day(ScheduleLanguage.ENGLISH, "day.tonight", "tonight", offset(0)),
        day(ScheduleLanguage.ENGLISH, "day.today", "today", offset(0)),
        day(ScheduleLanguage.ENGLISH, "day.monday", "monday", weekday(1)),
        day(ScheduleLanguage.ENGLISH, "day.tuesday", "tuesday", weekday(2)),
        day(ScheduleLanguage.ENGLISH, "day.wednesday", "wednesday", weekday(3)),
        day(ScheduleLanguage.ENGLISH, "day.thursday", "thursday", weekday(4)),
        day(ScheduleLanguage.ENGLISH, "day.friday", "friday", weekday(5)),
        day(ScheduleLanguage.ENGLISH, "day.saturday", "saturday", weekday(6)),
        day(ScheduleLanguage.ENGLISH, "day.sunday", "sunday", weekday(7)),
    )

    /** Arabic day words, the same ids in the same order as [englishDayWords]. */
    private val arabicDayWords: List<DayWord> = listOf(
        day(ScheduleLanguage.ARABIC, "day.after_tomorrow", "بعد غد", offset(2)),
        day(ScheduleLanguage.ARABIC, "day.tomorrow", "غدا", offset(1)),
        day(ScheduleLanguage.ARABIC, "day.tonight", "الليلة", offset(0)),
        day(ScheduleLanguage.ARABIC, "day.today", "اليوم", offset(0)),
        day(ScheduleLanguage.ARABIC, "day.monday", "الاثنين", weekday(1)),
        day(ScheduleLanguage.ARABIC, "day.tuesday", "الثلاثاء", weekday(2)),
        day(ScheduleLanguage.ARABIC, "day.wednesday", "الأربعاء", weekday(3)),
        day(ScheduleLanguage.ARABIC, "day.thursday", "الخميس", weekday(4)),
        day(ScheduleLanguage.ARABIC, "day.friday", "الجمعة", weekday(5)),
        day(ScheduleLanguage.ARABIC, "day.saturday", "السبت", weekday(6)),
        day(ScheduleLanguage.ARABIC, "day.sunday", "الأحد", weekday(7)),
    )

    /** Every day word, English first, then Arabic. */
    val dayWords: List<DayWord> = englishDayWords + arabicDayWords

    fun dayWordsFor(language: ScheduleLanguage): List<DayWord> =
        if (language == ScheduleLanguage.ENGLISH) englishDayWords else arabicDayWords

    private val englishDayPrefixes: List<DayPrefix> = listOf(
        prefix(ScheduleLanguage.ENGLISH, "on"),
        prefix(ScheduleLanguage.ENGLISH, "this"),
        prefix(ScheduleLanguage.ENGLISH, "next"),
        prefix(ScheduleLanguage.ENGLISH, "the"),
    )

    private val arabicDayPrefixes: List<DayPrefix> = listOf(
        prefix(ScheduleLanguage.ARABIC, "في يوم"),
        prefix(ScheduleLanguage.ARABIC, "يوم"),
        prefix(ScheduleLanguage.ARABIC, "في"),
    )

    val dayPrefixes: List<DayPrefix> = englishDayPrefixes + arabicDayPrefixes

    fun dayPrefixesFor(language: ScheduleLanguage): List<DayPrefix> =
        if (language == ScheduleLanguage.ENGLISH) englishDayPrefixes else arabicDayPrefixes

    private val englishMeridiems: List<MeridiemWord> = listOf(
        meridiem(ScheduleLanguage.ENGLISH, "meridiem.am", "am", false),
        meridiem(ScheduleLanguage.ENGLISH, "meridiem.pm", "pm", true),
    )

    private val arabicMeridiems: List<MeridiemWord> = listOf(
        meridiem(ScheduleLanguage.ARABIC, "meridiem.am", "صباحا", false),
        meridiem(ScheduleLanguage.ARABIC, "meridiem.pm", "مساء", true),
    )

    val meridiems: List<MeridiemWord> = englishMeridiems + arabicMeridiems

    fun meridiemsFor(language: ScheduleLanguage): List<MeridiemWord> =
        if (language == ScheduleLanguage.ENGLISH) englishMeridiems else arabicMeridiems

    private val englishConnectors: List<TitleConnector> = listOf(
        connector(ScheduleLanguage.ENGLISH, "conn.to", "to"),
        connector(ScheduleLanguage.ENGLISH, "conn.about", "about"),
        connector(ScheduleLanguage.ENGLISH, "conn.that", "that"),
        connector(ScheduleLanguage.ENGLISH, "conn.for", "for"),
    )

    private val arabicConnectors: List<TitleConnector> = listOf(
        connector(ScheduleLanguage.ARABIC, "conn.to", "عن"),
        connector(ScheduleLanguage.ARABIC, "conn.about", "أن"),
        connector(ScheduleLanguage.ARABIC, "conn.that", "من أجل"),
        connector(ScheduleLanguage.ARABIC, "conn.for", "بشأن"),
    )

    val titleConnectors: List<TitleConnector> = englishConnectors + arabicConnectors

    fun titleConnectorsFor(language: ScheduleLanguage): List<TitleConnector> =
        if (language == ScheduleLanguage.ENGLISH) englishConnectors else arabicConnectors

    private val englishRecurrence: List<RecurrenceMarker> = listOf(
        marker(ScheduleLanguage.ENGLISH, "rec.every", "every"),
        marker(ScheduleLanguage.ENGLISH, "rec.each", "each"),
        marker(ScheduleLanguage.ENGLISH, "rec.weekly", "weekly"),
        marker(ScheduleLanguage.ENGLISH, "rec.daily", "daily"),
    )

    private val arabicRecurrence: List<RecurrenceMarker> = listOf(
        marker(ScheduleLanguage.ARABIC, "rec.every", "كل"),
        marker(ScheduleLanguage.ARABIC, "rec.each", "كل يوم"),
        marker(ScheduleLanguage.ARABIC, "rec.weekly", "أسبوعي"),
        marker(ScheduleLanguage.ARABIC, "rec.daily", "يومي"),
    )

    val recurrenceMarkers: List<RecurrenceMarker> = englishRecurrence + arabicRecurrence

    fun recurrenceMarkersFor(language: ScheduleLanguage): List<RecurrenceMarker> =
        if (language == ScheduleLanguage.ENGLISH) englishRecurrence else arabicRecurrence

    /** The word that introduces a clock time in each language. */
    private fun clockMarker(language: ScheduleLanguage): String =
        if (language == ScheduleLanguage.ENGLISH) fold("at") else fold("الساعة")

    /**
     * Hour, optional minute, optional meridiem.
     *
     * Group 1 is the introducing marker, group 2 the hour, group 3 the minute,
     * group 4 the meridiem. The trailing boundary is what stops `5pm` from being
     * read out of the middle of a longer token.
     */
    private const val CLOCK_CORE = "([0-9]{1,2})(?:\\s*:\\s*([0-9]{1,2}))?"

    /**
     * What must follow a clock time: a space, the end of the message, or the
     * punctuation a user naturally types after a time — so `5pm,` parses and
     * `5pm` inside a longer token does not.
     */
    private const val CLOCK_TAIL = "(?: |\$|[,.;:!?؟،])"

    private val englishClock: Regex = clockRegex(ScheduleLanguage.ENGLISH)

    private val arabicClock: Regex = clockRegex(ScheduleLanguage.ARABIC)

    /** The clock pattern of one language, built from that language's meridiems. */
    fun clockFor(language: ScheduleLanguage): Regex =
        if (language == ScheduleLanguage.ENGLISH) englishClock else arabicClock

    private fun clockRegex(language: ScheduleLanguage): Regex {
        val meridiemAlternation = meridiemsFor(language).joinToString("|") { it.text }
        // The space before a meridiem is optional, so both "5 pm" and "5pm" are
        // read; the trailing boundary below is what still stops the meridiem
        // from being read out of the middle of a longer token.
        return Regex(
            fold(
                "(" + clockMarker(language) + " )?" + CLOCK_CORE +
                    "(?: ?(" + meridiemAlternation + "))?" + CLOCK_TAIL,
            ),
        )
    }

    /**
     * Politeness prefixes stripped before matching: English "please", "can you",
     * "could you", "hey"; Arabic "من فضلك", "لو سمحت", "ممكن", "يا".
     */
    private val politeness: Regex = Regex(
        fold("^(?:(?:please|can you|could you|hey|من فضلك|لو سمحت|ممكن|يا)[,،:]? )+"),
    )

    /** The fold-safe prefix; the parser maps it back to source text. */
    internal fun politenessPrefixLength(folded: String): Int =
        politeness.find(folded)?.range?.last?.plus(1) ?: 0
}
