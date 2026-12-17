package com.bonsai.chat.ui.common

import com.bonsai.chat.download.DownloadEvent
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.models.ModelFile
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToLong
import kotlin.time.Instant

/**
 * Multiplatform-safe display formatting.
 *
 * `String.format` and `NumberFormat` are JVM-only, so every helper here is
 * hand-rolled; the app must render identically on iosArm64. Sizes use decimal
 * MB/GB because that is what Hugging Face publishes for these files.
 */

/** Single decimal place without locale-dependent rounding rules. */
internal fun oneDecimal(value: Double): String {
    val scaled = (value * 10).roundToLong()
    val sign = if (scaled < 0) "-" else ""
    val abs = if (scaled < 0) -scaled else scaled
    return "$sign${abs / 10}.${abs % 10}"
}

/** 546689504 -> "547 MB"; 2556640128 -> "2.6 GB". */
fun humanBytes(bytes: Long): String = when {
    bytes <= 0 -> "0 MB"
    bytes >= 1_000_000_000L -> "${oneDecimal(bytes / 1_000_000_000.0)} GB"
    else -> "${bytes / 1_000_000L} MB"
}

/** Whole percent, clamped — never negative, never above 100. */
fun percentOf(done: Long, total: Long): Int =
    if (total <= 0L) 0 else ((done * 100L) / total).toInt().coerceIn(0, 100)

/**
 * Resolved size of the transfer, or 0 while the HEAD probe has not answered.
 * `Started` already carries it, so the UI can show a determinate bar and a
 * percentage before the first 250ms `Progress` tick. Only the byte-carrying
 * events answer here — [progressFraction] and [percentFor] cover the phases
 * that have no byte counts of their own.
 */
fun totalBytesOf(event: DownloadEvent?): Long = when (event) {
    is DownloadEvent.Started -> event.totalBytes
    is DownloadEvent.Progress -> event.totalBytes
    else -> 0L
}

/** Bytes on disk for the current attempt. */
fun bytesDoneOf(event: DownloadEvent?): Long =
    if (event is DownloadEvent.Progress) event.bytesDone else 0L

fun speedOf(event: DownloadEvent?): Long =
    if (event is DownloadEvent.Progress) event.bytesPerSec else 0L

/** -1 when there are no samples yet, which [etaLabel] renders as "calculating…". */
fun etaOf(event: DownloadEvent?): Long =
    if (event is DownloadEvent.Progress) event.etaSeconds else -1L

/**
 * Bar position in 0f..1f, or null when the total is still unknown and the
 * caller should fall back to an indeterminate indicator.
 */
fun progressFraction(event: DownloadEvent?): Float? = when (event) {
    is DownloadEvent.Started -> if (event.totalBytes > 0L) 0f else null
    is DownloadEvent.Progress ->
        if (event.totalBytes > 0L) {
            (event.bytesDone.toFloat() / event.totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
    // The checksum pass runs over the whole file, so the transfer is finished.
    DownloadEvent.Verifying, DownloadEvent.Completed -> 1f
    is DownloadEvent.Failed -> 0f
    null -> null
}

/**
 * Whole percent to print, or null when there is nothing honest to say — either
 * the size is unknown or the attempt failed and the last tick was discarded.
 */
fun percentFor(event: DownloadEvent?): Int? = when (event) {
    is DownloadEvent.Started -> if (event.totalBytes > 0L) 0 else null
    is DownloadEvent.Progress -> if (event.totalBytes > 0L) percentOf(event.bytesDone, event.totalBytes) else null
    DownloadEvent.Verifying, DownloadEvent.Completed -> 100
    is DownloadEvent.Failed -> null
    null -> null
}

/** "42%" style label, or null — see [percentFor]. */
fun percentLabel(event: DownloadEvent?): String? = percentFor(event)?.let { "$it%" }

/**
 * Percent to show for a tracked model, folding in what [ModelStatus] knows but
 * the event stream does not: a model restored from disk on launch is READY and
 * has never seen a tick this session, yet it is 100% downloaded. A failed
 * attempt reports no number at all — only a red bar.
 */
fun displayPercent(status: ModelStatus, event: DownloadEvent?): Int? = when {
    status == ModelStatus.READY || event == DownloadEvent.Completed -> 100
    status == ModelStatus.CORRUPT || event is DownloadEvent.Failed -> null
    else -> percentFor(event)
}

/** [displayPercent] as "42%", or null when there is nothing to print. */
fun displayPercentLabel(status: ModelStatus, event: DownloadEvent?): String? =
    displayPercent(status, event)?.let { "$it%" }

fun speedLabel(bytesPerSec: Long): String = when {
    bytesPerSec <= 0 -> "-- MB/s"
    bytesPerSec >= 1_000_000 -> "${oneDecimal(bytesPerSec / 1_000_000.0)} MB/s"
    else -> "${bytesPerSec / 1_000} KB/s"
}

/** "3m 12s", "1h 04m", or "calculating…" while the estimator has no samples. */
fun etaLabel(seconds: Long): String = when {
    seconds < 0 -> "calculating…"
    seconds < 60 -> "${seconds}s left"
    seconds < 3600 -> {
        val m = seconds / 60
        val s = seconds % 60
        if (s == 0L) "${m}m left" else "${m}m ${s.toString().padStart(2, '0')}s left"
    }
    else -> {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        "${h}h ${m.toString().padStart(2, '0')}m left"
    }
}

/** "Downloading · 42%" style caption for a download event. */
fun phaseLabel(event: DownloadEvent?): String = when (event) {
    is DownloadEvent.Started -> "Starting"
    is DownloadEvent.Progress -> "Downloading"
    DownloadEvent.Verifying -> "Verifying"
    DownloadEvent.Completed -> "Complete"
    is DownloadEvent.Failed -> "Failed"
    null -> "Queued"
}

/**
 * Quant tag pulled out of the GGUF file name ("Ternary-Bonsai-2-4B-Q2_0.gguf"
 * -> "Q2_0"). The catalog has no dedicated field for it and the quant is the
 * single most decision-relevant detail on a model card.
 */
fun quantOf(file: ModelFile): String {
    val stem = file.fileName.substringBeforeLast('.')
    val idx = stem.lastIndexOf('-').coerceAtLeast(0)
    return stem.substring(idx).removePrefix("-").ifBlank { "GGUF" }
}

/**
 * Wall-clock stamp for a message ("9:04 AM"). Returns empty for the sentinel
 * timestamps the ViewModel uses for in-flight rows (-1) and unset values (0),
 * so the bubble can simply skip drawing the label.
 */
fun clockLabel(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    val local = runCatching {
        Instant.fromEpochMilliseconds(timestampMs).toLocalDateTime(TimeZone.currentSystemDefault())
    }.getOrNull() ?: return ""
    val hour = local.hour
    val minute = local.minute.toString().padStart(2, '0')
    val suffix = if (hour < 12) "AM" else "PM"
    val display = when {
        hour == 0 -> 12
        hour > 12 -> hour - 12
        else -> hour
    }
    return "$display:$minute $suffix"
}

private val WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** "Thu, Dec 17" for the Today card header; empty if the clock is unusable. */
fun dayLabel(timestampMs: Long): String {
    val local = runCatching {
        Instant.fromEpochMilliseconds(timestampMs).toLocalDateTime(TimeZone.currentSystemDefault())
    }.getOrNull() ?: return ""
    return "${WEEKDAYS[local.dayOfWeek.ordinal]}, ${MONTHS[local.month.ordinal]} ${local.day}"
}

/** Local hour 0..23, or -1 if the clock is unusable. */
fun localHour(timestampMs: Long): Int = runCatching {
    Instant.fromEpochMilliseconds(timestampMs).toLocalDateTime(TimeZone.currentSystemDefault()).hour
}.getOrDefault(-1)

/** Time-of-day greeting for the briefing headline; "Hello" when the clock is unusable. */
fun greeting(timestampMs: Long): String = when (localHour(timestampMs)) {
    in 5..11 -> "Good morning"
    in 12..17 -> "Good afternoon"
    -1 -> "Hello"
    else -> "Good evening"
}
