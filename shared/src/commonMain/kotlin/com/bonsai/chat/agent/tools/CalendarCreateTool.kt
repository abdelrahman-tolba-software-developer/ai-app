package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.calendar.CalendarWriteCodec
import com.bonsai.chat.agent.platform.CalendarEvent
import com.bonsai.chat.agent.platform.CalendarEventDraft
import com.bonsai.chat.agent.platform.PlatformPermission
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * `calendar.create` — writes a new event to the device calendar and then reads
 * it back, the one externally visible write the assistant can honestly report as
 * confirmed (ticket 14).
 *
 * The honesty this tool exists to keep is the three-way distinction ADR 0006
 * draws, and it is carried entirely by `ToolResult.verified` so [settle] — never
 * a sentence and never the model — decides the outcome:
 *  - the event was re-read by its reference and its title, start and end all
 *    matched, so `verified = true` and the step settles `VERIFIED`;
 *  - the calendar returned a reference for the write but the read-back could not
 *    confirm it (unreadable, or gone when it should be there), so `verified =
 *    false` and the step settles `COMPLETED` — the write was acknowledged, never
 *    claimed as verified;
 *  - the read-back found the event but a field differed, so the write did not
 *    take as asked and the result is a failure (`ok = false`) — the step settles
 *    `FAILED`, never a silent success.
 *
 * Nothing is invented. A create with no title, no start or no end — or an end
 * that is not after its start — is a `MISSING_ARGUMENT` failure *before* any
 * permission probe or write: the assistant asks the user for the value (the
 * Plan parks in WAITING_FOR_USER upstream) rather than guessing one.
 *
 * Everything else it declares is data the orchestrator reads:
 *  - `sideEffect = EXTERNAL` and `backgroundCapable = false`, because it writes
 *    to a system store outside this app and is therefore foreground-only
 *    (ADR 0003);
 *  - `confirmation = GRANTABLE`, so it asks once unless a standing Grant already
 *    covers it (ADR 0005);
 *  - `verifiable = true`, the property that lets a matched read-back settle
 *    `VERIFIED` rather than `UNVERIFIABLE`;
 *  - `retrySafety = NOT_IDEMPOTENT`, so it is never auto-retried and a timeout
 *    settles `UNKNOWN` rather than `FAILED` — a second create would be a second
 *    event.
 *
 * The write needs `WRITE_CALENDAR` on Android and full EventKit access on iOS;
 * the read-back needs read access, which on iOS is the same full access and on
 * Android is `READ_CALENDAR`. A missing write permission is asked for once, at
 * first need, and a refusal is an honest `PERMISSION_DENIED` with no write.
 */
class CalendarCreateTool : Tool {

    override val name: String = NAME

    override val description: String =
        "Create an event on the device calendar, then re-read it to confirm it was written."

    override val args: List<ToolArg> = listOf(
        ToolArg(
            name = ARG_TITLE,
            type = ArgType.STRING,
            required = true,
            description = "The event title, exactly as the user gave it.",
        ),
        ToolArg(
            name = ARG_START,
            type = ArgType.NUMBER,
            required = true,
            description = "Start of the event, in milliseconds since the epoch.",
        ),
        ToolArg(
            name = ARG_END,
            type = ArgType.NUMBER,
            required = true,
            description = "End of the event, in milliseconds since the epoch; must be after the start.",
        ),
    )

    override val sideEffect: SideEffect = SideEffect.EXTERNAL

    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.GRANTABLE

    override val retrySafety: RetrySafety = RetrySafety.NOT_IDEMPOTENT

    override val verifiable: Boolean = true

    override val backgroundCapable: Boolean = false

    override val timeoutMs: Long = 10_000L

    // It asks for the calendar write permission at first need, so the bound covers
    // the user answering that dialog, not just the write and its read-back.
    override val consentWaitMs: Long = CONSENT_WAIT_MS

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val title = (args[ARG_TITLE] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val start = (args[ARG_START] as? JsonPrimitive)?.longOrNull
        val end = (args[ARG_END] as? JsonPrimitive)?.longOrNull

        // A missing field asks rather than invents: no title, no start, no end,
        // or an end that is not after its start is a bad argument, resolved
        // before any permission is probed and before anything is written.
        if (title.isEmpty() || start == null || end == null || end <= start) {
            return ToolResult(
                ok = false,
                payload = CalendarWriteCodec.writePayload(CalendarWriteCodec.OP_CREATE, null, title, start ?: 0L, end ?: 0L),
                summary = "a title, a start and an end are all needed before an event can be created",
                failure = FailureKind.MISSING_ARGUMENT,
            )
        }

        val draft = CalendarEventDraft(title, start, end)

        // The write permission, asked once at first need (ADR 0005). A refusal —
        // denied, restricted, or an iOS level below full access — is an honest
        // PERMISSION_DENIED and nothing is written.
        if (!ctx.integrations.isPermissionGranted(PlatformPermission.CALENDAR_WRITE)) {
            val granted = runCatching {
                ctx.integrations.requestPermission(PlatformPermission.CALENDAR_WRITE)
            }.getOrDefault(false)
            if (!granted) {
                return ToolResult(
                    ok = false,
                    payload = CalendarWriteCodec.writePayload(CalendarWriteCodec.OP_CREATE, null, title, start, end),
                    summary = "calendar write permission was not granted, so nothing was created",
                    failure = FailureKind.PERMISSION_DENIED,
                )
            }
        }

        // The write itself. A null reference means the provider refused it: a
        // failure, with no read-back to attempt.
        val ref = runCatching { ctx.integrations.createCalendarEvent(draft) }
            .getOrElse {
                return ToolResult(
                    ok = false,
                    payload = CalendarWriteCodec.writePayload(CalendarWriteCodec.OP_CREATE, null, title, start, end),
                    summary = "the calendar provider refused the write: ${it.message ?: it::class.simpleName}",
                    failure = FailureKind.PLATFORM_ERROR,
                )
            }
        if (ref == null) {
            return ToolResult(
                ok = false,
                payload = CalendarWriteCodec.writePayload(CalendarWriteCodec.OP_CREATE, null, title, start, end),
                summary = "the calendar provider refused the write",
                failure = FailureKind.PLATFORM_ERROR,
            )
        }

        val payload = CalendarWriteCodec.writePayload(CalendarWriteCodec.OP_CREATE, ref, title, start, end)

        // Read the event back by the reference the write returned. This is the
        // only path to VERIFIED, and its three outcomes are the whole point of
        // the ticket: matched -> verified; unreadable/absent -> acknowledged but
        // not verified; present-but-different -> a failure, never a success.
        val readBack = runCatching { ctx.integrations.readCalendarEvent(ref) }
        if (readBack.isFailure) {
            return ToolResult(
                ok = true,
                payload = payload,
                summary = "created \"$title\"; the calendar reported the write but it could not be re-read",
                verified = false,
            )
        }
        val found = readBack.getOrNull()
        if (found == null) {
            return ToolResult(
                ok = true,
                payload = payload,
                summary = "created \"$title\"; the calendar reported the write but it could not be re-read",
                verified = false,
            )
        }
        if (!found.matches(draft)) {
            return ToolResult(
                ok = false,
                payload = payload,
                summary = "created \"$title\" but the re-read did not match what was asked for",
                failure = FailureKind.PLATFORM_ERROR,
            )
        }
        return ToolResult(
            ok = true,
            payload = payload,
            summary = "created \"$title\" and re-read it to confirm it is on the calendar",
            verified = true,
        )
    }

    /**
     * The honest minimum comparison ticket 15 fixes for every calendar write:
     * title, start and end, and nothing else. All-day events, time zones,
     * recurrence and writable-calendar selection differ between the platforms,
     * so a match on these three is what "the write took" can be claimed to mean.
     */
    private fun CalendarEvent.matches(draft: CalendarEventDraft): Boolean =
        title == draft.title && startEpochMs == draft.startEpochMs && endEpochMs == draft.endEpochMs

    companion object {
        const val NAME: String = "calendar.create"
        const val ARG_TITLE: String = "title"
        const val ARG_START: String = "start_epoch_ms"
        const val ARG_END: String = "end_epoch_ms"
    }
}
