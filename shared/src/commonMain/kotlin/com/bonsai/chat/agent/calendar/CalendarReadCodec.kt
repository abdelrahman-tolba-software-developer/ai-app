package com.bonsai.chat.agent.calendar

import com.bonsai.chat.agent.platform.CalendarEvent
import com.bonsai.chat.agent.platform.CalendarEventRef
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The payload shape the calendar read tool writes and the phrase layer reads
 * back.
 *
 * Keeping the codec beside the records is what makes the two platforms answer
 * with an **identical result shape**: Android's provider rows and iOS's
 * EventKit events both become [CalendarEvent], and both are serialised through
 * this one codec, so a date-range question resolves to the same JSON on either
 * device. The range travels with every payload — including a failure — so a
 * denial still names what was asked for and never has to be inferred.
 *
 * A payload that does not decode is null, never an exception: the caller then
 * falls back to the generic honest sentence rather than guessing at a
 * calendar-shaped one. This is the same construction [ContactPickCodec] uses.
 *
 * The shape is deliberately read-only and open to extension: the later
 * calendar create, update and delete tickets add their own keys and codecs
 * beside this one without changing what a range read produces.
 */
object CalendarReadCodec {

    /** The payload for a successful range read: the range and the events inside it. */
    fun rangePayload(fromEpochMs: Long, toEpochMs: Long, events: List<CalendarEvent>): JsonObject =
        buildJsonObject {
            put(KEY_FROM, fromEpochMs)
            put(KEY_TO, toEpochMs)
            put(
                KEY_EVENTS,
                buildJsonArray {
                    events.forEach { event ->
                        add(
                            buildJsonObject {
                                put(KEY_ID, event.ref.id)
                                put(KEY_TITLE, event.title)
                                put(KEY_START, event.startEpochMs)
                                put(KEY_END, event.endEpochMs)
                            },
                        )
                    }
                },
            )
        }

    /**
     * The payload for an honest failure that still names the range asked for.
     * A permission denial carries this, never an empty event list dressed up as
     * "nothing scheduled".
     */
    fun failurePayload(fromEpochMs: Long, toEpochMs: Long): JsonObject = buildJsonObject {
        put(KEY_FROM, fromEpochMs)
        put(KEY_TO, toEpochMs)
    }

    /**
     * The events a successful range read carried, or null when the payload is
     * not a range read (a failure payload has no `events` key at all, which is
     * how a denial is told apart from a genuinely empty range).
     */
    fun eventsFrom(payload: JsonObject): List<CalendarEvent>? = runCatching {
        val array = payload[KEY_EVENTS] as? JsonArray ?: return@runCatching null
        array.mapNotNull { element ->
            val event = element.jsonObject
            val id = event[KEY_ID]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val title = event[KEY_TITLE]?.jsonPrimitive?.contentOrNull.orEmpty()
            val start = event[KEY_START]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val end = event[KEY_END]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            CalendarEvent(CalendarEventRef(id), title, start, end)
        }
    }.getOrNull()

    /** The half-open range `[from, to)` a calendar payload asked for, or null. */
    fun rangeFrom(payload: JsonObject): Pair<Long, Long>? = runCatching {
        val from = payload[KEY_FROM]?.jsonPrimitive?.longOrNull ?: return@runCatching null
        val to = payload[KEY_TO]?.jsonPrimitive?.longOrNull ?: return@runCatching null
        from to to
    }.getOrNull()

    const val KEY_FROM = "from_epoch_ms"
    const val KEY_TO = "to_epoch_ms"
    const val KEY_EVENTS = "events"
    private const val KEY_ID = "id"
    private const val KEY_TITLE = "title"
    private const val KEY_START = "start_epoch_ms"
    private const val KEY_END = "end_epoch_ms"
}
