package com.bonsai.chat.agent.calendar

import com.bonsai.chat.agent.platform.CalendarEvent
import com.bonsai.chat.agent.platform.CalendarEventRef
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The payload shape the calendar **write** tools (create, update, delete) emit,
 * beside — never replacing — [CalendarReadCodec]'s range-read shape.
 *
 * A write payload records what was actually resolved and dispatched: the
 * operation, the event reference the provider returned (or the one an update or
 * delete targeted), and the title/start/end the write asked for. It travels with
 * every outcome — including a failure — so a report can name the event it tried
 * to change without re-deriving it, and so the honest distinction the ticket
 * turns on is inspectable from the record rather than inferred.
 *
 * The verification verdict itself is **not** in this payload: it is carried by
 * `ToolResult.verified`, which is what [com.bonsai.chat.agent.settle] reads to
 * separate `VERIFIED` (a read-back matched) from `COMPLETED` (a reference came
 * back but the read-back could not confirm it). Keeping the verdict on the
 * result rather than in a free-form payload key means no writer can smuggle a
 * "verified" claim past the settlement rule.
 *
 * A payload that does not decode is null, never an exception, matching
 * [CalendarReadCodec]'s construction.
 */
object CalendarWriteCodec {

    /** The three write operations, named for the payload and the report. */
    const val OP_CREATE = "create"
    const val OP_UPDATE = "update"
    const val OP_DELETE = "delete"

    /**
     * The payload for a create or update: the operation, the reference the write
     * resolved to, and the fields it asked the calendar to hold. [ref] is null
     * only for a create the provider refused, which is itself a failure and so
     * carries no reference.
     */
    fun writePayload(
        operation: String,
        ref: CalendarEventRef?,
        title: String,
        startEpochMs: Long,
        endEpochMs: Long,
    ): JsonObject = buildJsonObject {
        put(KEY_OPERATION, operation)
        if (ref != null) put(KEY_ID, ref.id)
        put(KEY_TITLE, title)
        put(KEY_START, startEpochMs)
        put(KEY_END, endEpochMs)
    }

    /**
     * The payload for a delete: the operation and the reference it targeted. A
     * delete has no resolved fields to record — the event is meant to be gone —
     * so the reference is the whole of what it names.
     */
    fun deletePayload(operation: String, ref: CalendarEventRef?): JsonObject = buildJsonObject {
        put(KEY_OPERATION, operation)
        if (ref != null) put(KEY_ID, ref.id)
    }

    /** The operation a write payload named, or null when it is not a write payload. */
    fun operationFrom(payload: JsonObject): String? = runCatching {
        payload[KEY_OPERATION]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    /** The event reference a write payload carried, or null when it named none. */
    fun refFrom(payload: JsonObject): CalendarEventRef? = runCatching {
        payload[KEY_ID]?.jsonPrimitive?.contentOrNull?.let(::CalendarEventRef)
    }.getOrNull()

    /**
     * The resolved event a create or update payload asked for, or null when the
     * payload is a delete or otherwise carries no fields. Used by tests and by
     * any later surface that names the event a write targeted.
     */
    fun eventFrom(payload: JsonObject): CalendarEvent? = runCatching {
        val id = payload[KEY_ID]?.jsonPrimitive?.contentOrNull ?: return@runCatching null
        val title = payload[KEY_TITLE]?.jsonPrimitive?.contentOrNull ?: return@runCatching null
        val start = payload[KEY_START]?.jsonPrimitive?.longOrNull ?: return@runCatching null
        val end = payload[KEY_END]?.jsonPrimitive?.longOrNull ?: return@runCatching null
        CalendarEvent(CalendarEventRef(id), title, start, end)
    }.getOrNull()

    const val KEY_OPERATION = "operation"
    const val KEY_ID = "id"
    const val KEY_TITLE = "title"
    const val KEY_START = "start_epoch_ms"
    const val KEY_END = "end_epoch_ms"
}
