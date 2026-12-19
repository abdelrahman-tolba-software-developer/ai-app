package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.calendar.CalendarWriteCodec
import com.bonsai.chat.agent.platform.CalendarEvent
import com.bonsai.chat.agent.platform.CalendarEventDraft
import com.bonsai.chat.agent.platform.CalendarEventRef
import com.bonsai.chat.agent.platform.PlatformPermission
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * `calendar.update` — changes an existing event on the device calendar and then
 * reads it back, under the same three-way honesty [CalendarCreateTool] keeps
 * (ticket 15).
 *
 * The change is confirmed by re-reading, never assumed. The outcome is carried
 * entirely by `ToolResult.verified` so [settle] decides it:
 *  - the event was re-read by its reference and its title, start and end matched
 *    the change asked for, so `verified = true` and the step settles `VERIFIED`;
 *  - the provider accepted the write but the read-back could not confirm it, so
 *    `verified = false` and the step settles `COMPLETED` — acknowledged, never
 *    claimed as verified;
 *  - the read-back found the event but a field did not match, so the change did
 *    not take and the result is a failure (`ok = false`) — `FAILED`, never a
 *    silent success.
 *
 * An event that cannot be found is its own honest failure: the tool re-reads by
 * reference *before* writing, and a null there is `NO_MATCH` with no write
 * dispatched — the assistant never reports a change it could not make. Nothing
 * is invented either: a missing reference, title, start or end (or an end that
 * is not after its start) is `MISSING_ARGUMENT` before any probe or write.
 *
 * The declared properties mirror the create tool: `sideEffect = EXTERNAL`,
 * `backgroundCapable = false` (a system-store write, foreground-only, ADR 0003),
 * `confirmation = GRANTABLE` (asks once unless a standing Grant covers it,
 * ADR 0005), `verifiable = true`, and `retrySafety = NOT_IDEMPOTENT` so it is
 * never auto-retried and a timeout settles `UNKNOWN`. The write needs
 * `WRITE_CALENDAR` on Android and full EventKit access on iOS; the read-back
 * needs read access, which on iOS is the same full access.
 */
class CalendarUpdateTool : Tool {

    override val name: String = NAME

    override val description: String =
        "Change an existing calendar event's title, start or end, then re-read it to confirm."

    override val args: List<ToolArg> = listOf(
        ToolArg(
            name = ARG_ID,
            type = ArgType.STRING,
            required = true,
            description = "The reference of the event to change, as resolved and confirmed by the user.",
        ),
        ToolArg(
            name = ARG_TITLE,
            type = ArgType.STRING,
            required = true,
            description = "The new event title.",
        ),
        ToolArg(
            name = ARG_START,
            type = ArgType.NUMBER,
            required = true,
            description = "New start of the event, in milliseconds since the epoch.",
        ),
        ToolArg(
            name = ARG_END,
            type = ArgType.NUMBER,
            required = true,
            description = "New end of the event, in milliseconds since the epoch; must be after the start.",
        ),
    )

    override val sideEffect: SideEffect = SideEffect.EXTERNAL

    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.GRANTABLE

    override val retrySafety: RetrySafety = RetrySafety.NOT_IDEMPOTENT

    override val verifiable: Boolean = true

    override val backgroundCapable: Boolean = false

    override val timeoutMs: Long = 10_000L

    // It asks for the calendar write permission at first need, so the bound covers
    // the user answering that dialog, not just the find, write and read-back.
    override val consentWaitMs: Long = CONSENT_WAIT_MS

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val id = (args[ARG_ID] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val title = (args[ARG_TITLE] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val start = (args[ARG_START] as? JsonPrimitive)?.longOrNull
        val end = (args[ARG_END] as? JsonPrimitive)?.longOrNull

        // Nothing is invented: a missing reference, title, start or end — or an
        // end that is not after its start — is resolved before any probe or write.
        if (id.isEmpty() || title.isEmpty() || start == null || end == null || end <= start) {
            return ToolResult(
                ok = false,
                payload = CalendarWriteCodec.writePayload(
                    CalendarWriteCodec.OP_UPDATE,
                    id.takeIf { it.isNotEmpty() }?.let(::CalendarEventRef),
                    title,
                    start ?: 0L,
                    end ?: 0L,
                ),
                summary = "the event to change and its new title, start and end are all needed",
                failure = FailureKind.MISSING_ARGUMENT,
            )
        }

        val ref = CalendarEventRef(id)
        val draft = CalendarEventDraft(title, start, end)
        val payload = CalendarWriteCodec.writePayload(CalendarWriteCodec.OP_UPDATE, ref, title, start, end)

        // The write permission, asked once at first need (ADR 0005); a refusal is
        // an honest PERMISSION_DENIED and nothing is written.
        if (!ctx.integrations.isPermissionGranted(PlatformPermission.CALENDAR_WRITE)) {
            val granted = runCatching {
                ctx.integrations.requestPermission(PlatformPermission.CALENDAR_WRITE)
            }.getOrDefault(false)
            if (!granted) {
                return ToolResult(
                    ok = false,
                    payload = payload,
                    summary = "calendar write permission was not granted, so nothing was changed",
                    failure = FailureKind.PERMISSION_DENIED,
                )
            }
        }

        // Find the event before changing it. A null is an event that cannot be
        // found — NO_MATCH, with no write dispatched; a thrown read is a provider
        // failure. Either way the assistant never reports a change it could not
        // make.
        val existing = runCatching { ctx.integrations.readCalendarEvent(ref) }
        if (existing.isFailure) {
            return ToolResult(
                ok = false,
                payload = payload,
                summary = "the calendar could not be read to find the event: ${existing.exceptionOrNull()?.message ?: "provider error"}",
                failure = FailureKind.PLATFORM_ERROR,
            )
        }
        if (existing.getOrNull() == null) {
            return ToolResult(
                ok = false,
                payload = payload,
                summary = "no event with that reference was found, so nothing was changed",
                failure = FailureKind.NO_MATCH,
            )
        }

        // The write itself. False means the provider refused it: a failure, with
        // no read-back to attempt.
        val accepted = runCatching { ctx.integrations.updateCalendarEvent(ref, draft) }
        if (accepted.isFailure || accepted.getOrDefault(false).not()) {
            return ToolResult(
                ok = false,
                payload = payload,
                summary = "the calendar provider refused the change",
                failure = FailureKind.PLATFORM_ERROR,
            )
        }

        // Read the event back by reference — the only path to VERIFIED. Matched ->
        // verified; unreadable/absent -> acknowledged but not verified; present
        // but different -> a failure, never a success.
        val readBack = runCatching { ctx.integrations.readCalendarEvent(ref) }
        if (readBack.isFailure) {
            return ToolResult(
                ok = true,
                payload = payload,
                summary = "changed \"$title\"; the calendar reported the write but it could not be re-read",
                verified = false,
            )
        }
        val found = readBack.getOrNull()
        if (found == null) {
            return ToolResult(
                ok = true,
                payload = payload,
                summary = "changed \"$title\"; the calendar reported the write but it could not be re-read",
                verified = false,
            )
        }
        if (!found.matches(draft)) {
            return ToolResult(
                ok = false,
                payload = payload,
                summary = "changed \"$title\" but the re-read did not match what was asked for",
                failure = FailureKind.PLATFORM_ERROR,
            )
        }
        return ToolResult(
            ok = true,
            payload = payload,
            summary = "changed \"$title\" and re-read it to confirm the change is on the calendar",
            verified = true,
        )
    }

    /**
     * The honest minimum comparison ticket 15 fixes for every calendar write:
     * title, start and end, and nothing else.
     */
    private fun CalendarEvent.matches(draft: CalendarEventDraft): Boolean =
        title == draft.title && startEpochMs == draft.startEpochMs && endEpochMs == draft.endEpochMs

    companion object {
        const val NAME: String = "calendar.update"
        const val ARG_ID: String = "id"
        const val ARG_TITLE: String = "title"
        const val ARG_START: String = "start_epoch_ms"
        const val ARG_END: String = "end_epoch_ms"
    }
}
