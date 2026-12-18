package com.bonsai.chat.agent.schedule

import com.bonsai.chat.agent.memory.FoldedText
import com.bonsai.chat.agent.memory.MemoryText

/** Why a Schedule Command was refused. Every reason exists in both languages. */
enum class ScheduleRefusalReason {
    /** No clock time at all, so there is no instant to arm. */
    MISSING_TIME,

    /** An hour that could be morning or evening, with nothing to disambiguate it. */
    AMBIGUOUS_TIME,

    /** An hour or minute outside the clock. */
    INVALID_TIME,

    /** A time, but nothing to be reminded about. */
    MISSING_TITLE,

    /** A repeating instruction; recurrence belongs to its own ticket. */
    RECURRENCE_NOT_SUPPORTED,

    /** The instant asked for is already in the past. Raised by the service, not the parser. */
    PAST_TIME,
}

/**
 * One reminder a Schedule Command asks for, before a clock and a zone turn it
 * into an instant.
 */
data class ReminderDraft(
    val title: String,
    val day: DaySpec?,
    val hour: Int,
    val minute: Int,
)

/** What the parser made of a user turn. */
sealed interface ScheduleParseResult {

    /** No form matched in either language: the turn goes on unchanged. */
    data object NotACommand : ScheduleParseResult

    /** An explicit instruction, resolved into one reminder. */
    data class Reminder(
        val language: ScheduleLanguage,
        val draft: ReminderDraft,
    ) : ScheduleParseResult

    /** An instruction that looked like a schedule command but could not be armed. */
    data class Refused(
        val reason: ScheduleRefusalReason,
        val language: ScheduleLanguage,
        val message: String,
    ) : ScheduleParseResult
}

/**
 * The deterministic Schedule Command parser.
 *
 * It runs before inference on every user turn, and only while the assistant is
 * on, because it is reached exclusively through a pre-turn hook registered on
 * the gate. It never asks the model anything: whether to arm, and when, is
 * decided here by literal verb forms and one table of day, meridiem, connector
 * and recurrence words, in English and Arabic, and by nothing else.
 *
 * Three rules keep it honest:
 *
 *  - **A time must be introduced.** A bare number is only read as a time when
 *    it carries a marker ("at", "الساعة"), a colon or a meridiem, so "buy 12
 *    eggs" can never become noon.
 *  - **An ambiguous hour is refused, not guessed.** "at 5" is refused; "at 5pm"
 *    and "at 17:00" are not.
 *  - **A repeating instruction is refused, not flattened.** Silently turning
 *    "every monday at 9" into a single Monday would arm the wrong reminder.
 *
 * The title is read back from the user's own characters, never from the folded
 * form, so a diacritic or an Arabic-Indic digit in the title survives into the
 * stored Schedule.
 */
class ScheduleCommandParser {

    fun parse(rawMessage: String): ScheduleParseResult {
        val trimmed = rawMessage.trim()
        if (trimmed.isEmpty()) return ScheduleParseResult.NotACommand

        val language = if (MemoryText.looksArabic(trimmed)) {
            ScheduleLanguage.ARABIC
        } else {
            ScheduleLanguage.ENGLISH
        }

        val foldedText = FoldedText.of(stripPoliteness(trimmed))
        val folded = foldedText.folded
        if (folded.isBlank()) return ScheduleParseResult.NotACommand

        // The user's own language first, then the other: both lists are always
        // tried, so a form can never exist in one language only.
        val order = if (language == ScheduleLanguage.ARABIC) ARABIC_FIRST else ENGLISH_FIRST
        var matchedForm: ScheduleForm? = null
        var verbEnd = 0
        for (candidate in order) {
            val form = ScheduleIntentTable.formsFor(candidate).firstNotNullOfOrNull { f ->
                matchVerb(folded, f.verb)?.let { end -> f to end }
            }
            if (form != null) {
                matchedForm = form.first
                verbEnd = form.second
                break
            }
        }
        val form = matchedForm ?: return ScheduleParseResult.NotACommand
        val tableLanguage = form.language

        // Recurrence is refused before anything else is read out of the message,
        // so a repeating instruction can never be half-armed as a one-shot.
        for (marker in ScheduleIntentTable.recurrenceMarkersFor(tableLanguage)) {
            if (findPhrase(folded, marker.text, verbEnd) != null) {
                return refused(ScheduleRefusalReason.RECURRENCE_NOT_SUPPORTED, language)
            }
        }

        val removed = mutableListOf<IntRange>()
        removed += 0 until verbEnd

        // ---- the day ------------------------------------------------------
        var day: DaySpec? = null
        var dayRange: IntRange? = null
        for (word in ScheduleIntentTable.dayWordsFor(tableLanguage)) {
            val range = findPhrase(folded, word.text, verbEnd) ?: continue
            val current = dayRange
            if (current == null || range.first < current.first ||
                (range.first == current.first && range.last > current.last)
            ) {
                dayRange = range
                day = word.spec
            }
        }
        val resolvedDayRange = dayRange
        if (resolvedDayRange != null) {
            val start = prefixBefore(
                folded,
                resolvedDayRange.first,
                verbEnd,
                ScheduleIntentTable.dayPrefixesFor(tableLanguage),
            )
            removed += start..resolvedDayRange.last
        }

        // ---- the time -----------------------------------------------------
        val clockMatch = ScheduleIntentTable.clockFor(tableLanguage)
            .findAll(folded, verbEnd)
            .firstOrNull { match ->
                val start = match.range.first
                val introduced = match.groups[1] != null ||
                    match.groups[3] != null ||
                    match.groups[4] != null
                startedAtBoundary(folded, start) && introduced
            }
            ?: return refused(ScheduleRefusalReason.MISSING_TIME, language)

        val hourText = clockMatch.groups[2]?.value
        val hourRaw = hourText?.toIntOrNull()
            ?: return refused(ScheduleRefusalReason.INVALID_TIME, language)
        val minuteRaw = clockMatch.groups[3]?.value?.toIntOrNull() ?: 0
        if (hourRaw > 23 || minuteRaw > 59) {
            return refused(ScheduleRefusalReason.INVALID_TIME, language)
        }

        val meridiemText = clockMatch.groups[4]?.value
        val meridiem = meridiemText?.let { text ->
            ScheduleIntentTable.meridiemsFor(tableLanguage).firstOrNull { it.text == text }
        }
        if (meridiem != null && hourRaw !in 1..12) {
            // "17pm" is a clock that does not exist; refuse rather than wrap it.
            return refused(ScheduleRefusalReason.INVALID_TIME, language)
        }
        if (meridiem == null && hourRaw in 1..12) {
            return refused(ScheduleRefusalReason.AMBIGUOUS_TIME, language)
        }
        val hour = when {
            meridiem == null -> hourRaw
            meridiem.isPm -> if (hourRaw == 12) 12 else hourRaw + 12
            else -> if (hourRaw == 12) 0 else hourRaw
        }
        removed += clockMatch.range

        // ---- the title ----------------------------------------------------
        val raw = keptSpans(folded.length, removed)
            .joinToString(" ") { span -> foldedText.original(span.first, span.last + 1) }
        val title = stripConnector(
            collapse(raw).trim(*EDGE_PUNCTUATION).trim(),
            tableLanguage,
        )
        if (title.isBlank() || title.none { it.isLetterOrDigit() }) {
            return refused(ScheduleRefusalReason.MISSING_TITLE, language)
        }

        return ScheduleParseResult.Reminder(
            language = language,
            draft = ReminderDraft(title = title, day = day, hour = hour, minute = minuteRaw),
        )
    }

    // ---- helpers ----------------------------------------------------------

    private fun refused(reason: ScheduleRefusalReason, language: ScheduleLanguage) =
        ScheduleParseResult.Refused(reason, language, SchedulePhrases.refusal(reason, language))

    /** Strips the politeness prefix and hands back the original remainder. */
    private fun stripPoliteness(message: String): String {
        val foldedText = FoldedText.of(message)
        val prefix = ScheduleIntentTable.politenessPrefixLength(foldedText.folded)
        if (prefix <= 0) return message
        return foldedText.original(prefix, foldedText.folded.length).trim().ifEmpty { message }
    }

    /** The end of [verb] when the folded message opens with it as a whole phrase. */
    private fun matchVerb(folded: String, verb: String): Int? {
        if (!folded.startsWith(verb)) return null
        val end = verb.length
        if (end == folded.length) return end
        return if (isBoundary(folded[end])) end else null
    }

    private fun startedAtBoundary(folded: String, index: Int): Boolean =
        index == 0 || isBoundary(folded[index - 1])

    private fun isBoundary(c: Char): Boolean = c == ' ' || c in PUNCTUATION

    /** [phrase] as a whole word or phrase at or after [from], or null. */
    private fun findPhrase(folded: String, phrase: String, from: Int): IntRange? {
        var index = folded.indexOf(phrase, from)
        while (index >= 0) {
            val end = index + phrase.length
            val beforeOk = index == 0 || isBoundary(folded[index - 1])
            val afterOk = end == folded.length || isBoundary(folded[end])
            if (beforeOk && afterOk) return index until end
            index = folded.indexOf(phrase, index + 1)
        }
        return null
    }

    /** The start of a decorative prefix immediately before [dayStart], or [dayStart]. */
    private fun prefixBefore(
        folded: String,
        dayStart: Int,
        verbEnd: Int,
        prefixes: List<DayPrefix>,
    ): Int {
        for (prefix in prefixes.sortedByDescending { it.text.length }) {
            val start = dayStart - prefix.text.length - 1
            if (start < verbEnd) continue
            if (folded[start + prefix.text.length] != ' ') continue
            if (!folded.startsWith(prefix.text, start)) continue
            return start
        }
        return dayStart
    }

    /** The spans of `0 until length` that no removed range covers, in order. */
    private fun keptSpans(length: Int, removed: List<IntRange>): List<IntRange> {
        val sorted = removed.sortedBy { it.first }
        val kept = mutableListOf<IntRange>()
        var cursor = 0
        for (range in sorted) {
            if (range.first > cursor) kept += cursor until range.first
            cursor = maxOf(cursor, range.last + 1)
        }
        if (cursor < length) kept += cursor until length
        return kept
    }

    /** Drops a leading connector word ("to", "about", "عن", "أن") from the title. */
    private fun stripConnector(text: String, language: ScheduleLanguage): String {
        var out = text
        repeat(2) {
            val foldedText = FoldedText.of(out)
            val folded = foldedText.folded
            val connector = ScheduleIntentTable.titleConnectorsFor(language)
                .sortedByDescending { it.text.length }
                .firstOrNull { word ->
                    folded.startsWith(word.text) &&
                        (folded.length == word.text.length || isBoundary(folded[word.text.length]))
                } ?: return@repeat
            out = foldedText.original(connector.text.length, folded.length).trim()
        }
        return out
    }

    private fun collapse(text: String): String = text.replace(WHITESPACE_RUN, " ")

    private companion object {
        val ENGLISH_FIRST = listOf(ScheduleLanguage.ENGLISH, ScheduleLanguage.ARABIC)
        val ARABIC_FIRST = listOf(ScheduleLanguage.ARABIC, ScheduleLanguage.ENGLISH)

        val WHITESPACE_RUN = Regex("\\s+")

        val PUNCTUATION = charArrayOf(',', '.', ':', ';', '!', '?', '؟', '،', '·')

        val EDGE_PUNCTUATION = charArrayOf(
            ' ', '\t', '\n', '\r', '.', ',', '!', '?', '؟', '،', ':', ';', '·',
        )
    }
}
