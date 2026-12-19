package com.bonsai.chat.agent.calendar

import com.bonsai.chat.platform.currentTimeMillis
import com.bonsai.chat.platform.localTimezoneOffsetMinutes

/**
 * Pure-Kotlin ISO-8601 date-time formatting and parsing over UTC epoch
 * milliseconds plus a local timezone offset.
 *
 * Exists so the agent prompt can tell an on-device model what day and time it
 * is right now, and so calendar tools can accept human-readable ISO-8601
 * strings (e.g. `2026-12-20T15:00`) instead of asking a 4B/9B model to compute
 * 13-digit Unix epoch milliseconds in its head.
 *
 * Uses Howard Hinnant's exact civil-from-days / days-from-civil Gregorian
 * algorithms so Android and iOS agree down to the millisecond with no
 * platform-formatter divergence.
 */
object IsoDateTime {

    const val PROMPT_HEADER: String = "CURRENT TIME"

    /**
     * Renders the prompt block telling the model the current local date, time,
     * weekday, timezone offset, and Unix epoch milliseconds.
     */
    fun currentTimePromptBlock(
        epochMs: Long = currentTimeMillis(),
        offsetMinutes: Int = localTimezoneOffsetMinutes(epochMs),
    ): String = "$PROMPT_HEADER\n${formatEpochStamp(epochMs, offsetMinutes)}"

    /**
     * Formats [epochMs] in the timezone at [offsetMinutes] as:
     * `2026-12-19T14:30:00+02:00 (Saturday, epoch_ms=1797683400000)`.
     *
     * The name says what it returns rather than who asks: the prompt block stamps
     * the current instant with it, and a confirmation card stamps the event's own
     * instant, so the same rendering serves both without either claiming "now".
     */
    fun formatEpochStamp(epochMs: Long, offsetMinutes: Int): String {
        val localMs = epochMs + offsetMinutes * 60_000L
        val totalSeconds = floorDiv(localMs, 1_000L)
        val days = floorDiv(totalSeconds, 86_400L)
        val secOfDay = (totalSeconds - days * 86_400L).toInt()

        val (year, month, day) = civilFromDays(days)
        val hour = secOfDay / 3600
        val minute = (secOfDay % 3600) / 60
        val second = secOfDay % 60
        val weekday = weekdayName(days)
        val tz = formatOffset(offsetMinutes)

        val datePart = "${pad4(year)}-${pad2(month)}-${pad2(day)}"
        val timePart = "${pad2(hour)}:${pad2(minute)}:${pad2(second)}"
        return "${datePart}T${timePart}$tz ($weekday, epoch_ms=$epochMs)"
    }

    /**
     * Parses an ISO-8601 date-time string into UTC epoch milliseconds, or
     * returns null if [raw] is not a valid date/time.
     *
     * Accepted forms:
     *  - `YYYY-MM-DDTHH:MM` or `YYYY-MM-DD HH:MM` (interpreted in [defaultOffsetMinutes])
     *  - `YYYY-MM-DDTHH:MM:SS` or `YYYY-MM-DDTHH:MM:SS.SSS`
     *  - Any of the above with trailing `Z`, `+HH:MM`, `-HH:MM`, `+HHMM`, or `-HHMM`
     *  - Date-only `YYYY-MM-DD` (00:00:00 in [defaultOffsetMinutes])
     */
    fun parseToEpochMs(
        raw: String,
        defaultOffsetMinutes: Int? = null,
    ): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        // Accept a bare numeric epoch string as a lenient fallback.
        trimmed.toLongOrNull()?.let { return it }

        val match = ISO_REGEX.matchEntire(trimmed) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        val hour = match.groupValues[4].ifEmpty { "0" }.toIntOrNull() ?: return null
        val minute = match.groupValues[5].ifEmpty { "0" }.toIntOrNull() ?: return null
        val second = match.groupValues[6].ifEmpty { "0" }.toIntOrNull() ?: return null
        val fracStr = match.groupValues[7]
        val tzStr = match.groupValues[8]

        if (month !in 1..12) return null
        val maxDay = daysInMonth(year, month)
        if (day !in 1..maxDay) return null
        if (hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null

        val millis = if (fracStr.isEmpty()) {
            0
        } else {
            fracStr.take(3).padEnd(3, '0').toIntOrNull() ?: return null
        }

        val days = daysFromCivil(year, month, day)
        val localMs = (days * 86_400L + hour * 3600L + minute * 60L + second) * 1_000L + millis
        if (tzStr.isNotEmpty()) return localMs - (parseOffsetMinutes(tzStr) ?: return null) * 60_000L
        if (defaultOffsetMinutes != null) return localMs - defaultOffsetMinutes * 60_000L
        // Resolve the timezone at the requested date, not today's offset.
        // Gaps and repeated local times require an explicit offset from the user.
        val offsets = listOf(-86_400_000L, 0L, 86_400_000L)
            .map { localTimezoneOffsetMinutes(localMs + it) }.distinct()
        return offsets.map { localMs - it * 60_000L }.filter { utc ->
            utc + localTimezoneOffsetMinutes(utc) * 60_000L == localMs
        }.singleOrNull()
    }

    private fun parseOffsetMinutes(tz: String): Int? {
        if (tz.equals("Z", ignoreCase = true)) return 0
        val sign = when (tz.firstOrNull()) {
            '+' -> 1
            '-' -> -1
            else -> return null
        }
        val body = tz.substring(1).replace(":", "")
        if (body.length != 4) return null
        val hh = body.substring(0, 2).toIntOrNull() ?: return null
        val mm = body.substring(2, 4).toIntOrNull() ?: return null
        if (hh > 14 || mm !in 0..59) return null
        return sign * (hh * 60 + mm)
    }

    private fun formatOffset(offsetMinutes: Int): String {
        if (offsetMinutes == 0) return "Z"
        val sign = if (offsetMinutes >= 0) "+" else "-"
        val abs = kotlin.math.abs(offsetMinutes)
        return "$sign${pad2(abs / 60)}:${pad2(abs % 60)}"
    }

    private fun weekdayName(daysSinceEpoch: Long): String {
        // 1970-01-01 was a Thursday (index 4 when 0 = Sunday).
        val idx = floorMod(daysSinceEpoch + 4L, 7L).toInt()
        return WEEKDAYS[idx]
    }

    /** Exact Gregorian days since 1970-01-01 (Howard Hinnant's algorithm). */
    internal fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = (year - if (month <= 2) 1 else 0).toLong()
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val m = month.toLong()
        val doy = (153 * (m + if (m > 2) -3 else 9) + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097L + doe - 719_468L
    }

    /** Exact Gregorian (year, month, day) from days since 1970-01-01. */
    internal fun civilFromDays(daysSinceEpoch: Long): Triple<Int, Int, Int> {
        val z = daysSinceEpoch + 719_468L
        val era = (if (z >= 0) z else z - 146_096L) / 146_097L
        val doe = z - era * 146_097L
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146_096L) / 365
        val y = yoe + era * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = mp + if (mp < 10) 3 else -9
        val year = y + if (m <= 2) 1 else 0
        return Triple(year.toInt(), m.toInt(), d.toInt())
    }

    private fun isLeapYear(year: Int): Boolean =
        (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)

    private fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if (isLeapYear(year)) 29 else 28
        else -> 0
    }

    private fun floorDiv(a: Long, b: Long): Long {
        var q = a / b
        if ((a xor b) < 0 && q * b != a) q -= 1
        return q
    }

    private fun floorMod(a: Long, b: Long): Long = a - floorDiv(a, b) * b

    private fun pad2(v: Int): String = v.toString().padStart(2, '0')
    private fun pad4(v: Int): String = v.toString().padStart(4, '0')

    private val WEEKDAYS = listOf(
        "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday",
    )

    private val ISO_REGEX = Regex(
        """^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2})(?::(\d{2})(?:\.(\d+))?)?)?(Z|[+-]\d{2}:?\d{2})?$""",
        RegexOption.IGNORE_CASE,
    )
}
