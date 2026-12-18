package com.bonsai.chat.agent.calendar

import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.platform.CalendarEvent
import com.bonsai.chat.agent.tools.CalendarListTool
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.ToolResult
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * The calendar-specific answer for one settled range read.
 *
 * [answer] replaces the generic step sentence, and [chipDetail] is the step
 * chip's expanded row. A read that saw events lists them, a read that saw
 * nothing says so plainly, and a read that was refused says the permission is
 * the reason — never "nothing scheduled".
 */
data class CalendarSentence(
    val answer: String,
    val chipDetail: String,
)

/**
 * Every user-facing sentence the calendar read surface produces, in English and
 * Arabic at parity.
 *
 * Pure functions of the settled result and the language the user wrote in —
 * never model prose, and never a claim beyond what the read actually saw. The
 * load-bearing distinction this layer carries is between three outcomes that
 * all look like "no events" if you are careless:
 *
 *  - a **genuinely empty range** — access was held, the read ran, and nothing
 *    was scheduled — says "nothing is on your calendar";
 *  - a **denied or restricted** permission — the read never ran — says the
 *    permission is the reason and points at Settings, and is never allowed to
 *    read as an empty schedule;
 *  - a range that **saw events** lists them by title and start time.
 *
 * The event start time is rendered in the device's own time zone; it is the
 * only part of a sentence that is not a fixed literal, and the honesty of the
 * sentence never depends on it.
 */
object CalendarPhrases {

    /**
     * The sentence and chip detail for one calendar result, or null when the
     * result is not calendar-shaped — an unknown failure kind, for instance,
     * which keeps the generic honest sentence from the step-phrase layer.
     */
    fun forResult(toolName: String, result: ToolResult, language: ResponseLanguage): CalendarSentence? {
        if (toolName != CalendarListTool.NAME) return null
        if (result.ok) {
            // A success payload always carries the events key; when it decodes
            // to an empty list the range is genuinely empty, which is a real
            // answer rather than a failure.
            val events = CalendarReadCodec.eventsFrom(result.payload) ?: return null
            return if (events.isEmpty()) {
                CalendarSentence(emptyAnswer(language), emptyDetail(language))
            } else {
                CalendarSentence(eventsAnswer(events, language), eventsDetail(events.size, language))
            }
        }
        return when (result.failure) {
            FailureKind.PERMISSION_DENIED ->
                CalendarSentence(permissionDenied(language), permissionDeniedDetail(language))

            else -> null
        }
    }

    /** The range saw events: list them, claiming nothing beyond the read. */
    fun eventsAnswer(events: List<CalendarEvent>, language: ResponseLanguage): String {
        val lines = events.joinToString("\n") { "${timeOf(it.startEpochMs)} ${it.title}" }
        return when (language) {
            ResponseLanguage.ENGLISH ->
                "You have ${eventsPhrase(events.size, ResponseLanguage.ENGLISH)} in that range:\n$lines"
            ResponseLanguage.ARABIC ->
                "لديك ${eventsPhrase(events.size, ResponseLanguage.ARABIC)} في هذا النطاق:\n$lines"
        }
    }

    fun eventsDetail(count: Int, language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH ->
            "${eventsPhrase(count, language).replaceFirstChar { it.uppercase() }} " +
                "read from your calendar; nothing was changed."
        ResponseLanguage.ARABIC ->
            "تمت قراءة ${eventsPhrase(count, language)} من تقويمك؛ لم يتغير شيء."
    }

    /**
     * The range was read and nothing was scheduled. This is an honest answer,
     * and it is only ever produced when access was held — a denial takes the
     * [permissionDenied] path instead and never reaches here.
     */
    fun emptyAnswer(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "Nothing is on your calendar in that range."
        ResponseLanguage.ARABIC -> "لا يوجد شيء في تقويمك خلال هذا النطاق."
    }

    fun emptyDetail(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "Read from your calendar; nothing was scheduled in that range."
        ResponseLanguage.ARABIC -> "قراءة من تقويمك؛ لم يكن هناك شيء مجدول في هذا النطاق."
    }

    /**
     * A denied or restricted permission is the reason — never an empty range
     * dressed up as "nothing scheduled". iOS reaches here for a write-only,
     * denied or restricted grant exactly as Android reaches it for a denied
     * `READ_CALENDAR`, because none of those can read the events back.
     */
    fun permissionDenied(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH ->
            "I don't have permission to read your calendar, so I couldn't check what's on it. " +
                "You can change that in Settings."
        ResponseLanguage.ARABIC ->
            "ليس لدي إذن لقراءة تقويمك، لذا لم أتمكن من التحقق مما هو عليه. " +
                "يمكنك تغيير ذلك من الإعدادات."
    }

    fun permissionDeniedDetail(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "Calendar permission denied; nothing was read."
        ResponseLanguage.ARABIC -> "إذن التقويم مرفوض؛ لم تتم قراءة شيء."
    }

    // ---- helpers ------------------------------------------------------------

    /**
     * A count with its noun, in the grammar of one language: English singular
     * or plural, and Arabic singular, dual, plural (3–10) or accusative (11+).
     * The count itself is the same Western digits on both sides; only the noun
     * carries the language, which is what the parity test asserts on.
     */
    private fun eventsPhrase(count: Int, language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> if (count == 1) "1 event" else "$count events"
        ResponseLanguage.ARABIC -> when {
            count == 1 -> "حدث واحد"
            count == 2 -> "حدثان"
            count in 3..10 -> "$count أحداث"
            else -> "$count حدثًا"
        }
    }

    /** The event start, rendered as `HH:MM` in the device's own time zone. */
    private fun timeOf(epochMs: Long): String {
        val local = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault())
        val hour = local.hour.toString().padStart(2, '0')
        val minute = local.minute.toString().padStart(2, '0')
        return "$hour:$minute"
    }
}
