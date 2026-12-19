package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.calendar.CalendarWriteCodec
import com.bonsai.chat.agent.platform.CalendarEventRef
import com.bonsai.chat.agent.platform.PlatformPermission
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * `calendar.delete` — removes an existing event from the device calendar and
 * then confirms it is gone, under the same three-way honesty the create and
 * update tools keep (ticket 15).
 *
 * A delete is verified by *absence*, and the outcome is carried entirely by
 * `ToolResult.verified` so [settle] decides it:
 *  - the event was re-read by its reference and nothing came back, so it is
 *    genuinely gone: `verified = true` and the step settles `VERIFIED`;
 *  - the provider accepted the removal but the read-back could not be completed
 *    (it threw), so absence is unconfirmed: `verified = false` and the step
 *    settles `COMPLETED` — acknowledged, never claimed as verified;
 *  - the read-back still found the event, so the removal did not take: a failure
 *    (`ok = false`) — `FAILED`, never a silent success.
 *
 * An event that cannot be found in the first place is its own honest failure: the
 * tool re-reads by reference *before* removing, and a null there is `NO_MATCH`
 * with no delete dispatched — there is nothing to remove and the assistant says
 * so rather than reporting a change it could not make. A missing reference is
 * `MISSING_ARGUMENT` before any probe or write; nothing is invented.
 *
 * The declared properties mirror the other two writes: `sideEffect = EXTERNAL`,
 * `backgroundCapable = false` (a system-store write, foreground-only, ADR 0003),
 * `confirmation = GRANTABLE` (asks once unless a standing Grant covers it,
 * ADR 0005), `verifiable = true`, and `retrySafety = NOT_IDEMPOTENT` so it is
 * never auto-retried and a timeout settles `UNKNOWN`. The removal needs
 * `WRITE_CALENDAR` on Android and full EventKit access on iOS; confirming
 * absence needs read access, which on iOS is the same full access.
 */
class CalendarDeleteTool : Tool {

    override val name: String = NAME

    override val description: String =
        "Remove an existing calendar event, then re-read to confirm it is gone."

    override val args: List<ToolArg> = listOf(
        ToolArg(
            name = ARG_ID,
            type = ArgType.STRING,
            required = true,
            description = "The reference of the event to remove, as resolved and confirmed by the user.",
        ),
    )

    override val sideEffect: SideEffect = SideEffect.EXTERNAL

    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.GRANTABLE

    override val retrySafety: RetrySafety = RetrySafety.NOT_IDEMPOTENT

    override val verifiable: Boolean = true

    override val backgroundCapable: Boolean = false

    override val timeoutMs: Long = 10_000L

    // It asks for the calendar write permission at first need, so the bound covers
    // the user answering that dialog, not just the find, delete and read-back.
    override val consentWaitMs: Long = CONSENT_WAIT_MS

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val id = (args[ARG_ID] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (id.isEmpty()) {
            return ToolResult(
                ok = false,
                payload = CalendarWriteCodec.deletePayload(CalendarWriteCodec.OP_DELETE, null),
                summary = "the event to remove is needed before anything can be deleted",
                failure = FailureKind.MISSING_ARGUMENT,
            )
        }

        val ref = CalendarEventRef(id)
        val payload = CalendarWriteCodec.deletePayload(CalendarWriteCodec.OP_DELETE, ref)

        // The write permission, asked once at first need (ADR 0005); a refusal is
        // an honest PERMISSION_DENIED and nothing is removed.
        if (!ctx.integrations.isPermissionGranted(PlatformPermission.CALENDAR_WRITE)) {
            val granted = runCatching {
                ctx.integrations.requestPermission(PlatformPermission.CALENDAR_WRITE)
            }.getOrDefault(false)
            if (!granted) {
                return ToolResult(
                    ok = false,
                    payload = payload,
                    summary = "calendar write permission was not granted, so nothing was removed",
                    failure = FailureKind.PERMISSION_DENIED,
                )
            }
        }

        // Find the event before removing it. A null is an event that cannot be
        // found — NO_MATCH, with no delete dispatched; a thrown read is a provider
        // failure. Either way nothing is reported removed that was not.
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
                summary = "no event with that reference was found, so nothing was removed",
                failure = FailureKind.NO_MATCH,
            )
        }

        // The removal itself. False means the provider refused it: a failure, with
        // no read-back to attempt.
        val accepted = runCatching { ctx.integrations.deleteCalendarEvent(ref) }
        if (accepted.isFailure || accepted.getOrDefault(false).not()) {
            return ToolResult(
                ok = false,
                payload = payload,
                summary = "the calendar provider refused the removal",
                failure = FailureKind.PLATFORM_ERROR,
            )
        }

        // Confirm absence by reading the reference back — the only path to
        // VERIFIED for a delete. Gone (null) -> verified; still present -> a
        // failure; unreadable (threw) -> acknowledged but not verified.
        val readBack = runCatching { ctx.integrations.readCalendarEvent(ref) }
        if (readBack.isFailure) {
            return ToolResult(
                ok = true,
                payload = payload,
                summary = "removed the event; the calendar reported the removal but absence could not be re-read",
                verified = false,
            )
        }
        if (readBack.getOrNull() != null) {
            return ToolResult(
                ok = false,
                payload = payload,
                summary = "the event was still on the calendar after the removal was reported",
                failure = FailureKind.PLATFORM_ERROR,
            )
        }
        return ToolResult(
            ok = true,
            payload = payload,
            summary = "removed the event and re-read the calendar to confirm it is gone",
            verified = true,
        )
    }

    companion object {
        const val NAME: String = "calendar.delete"
        const val ARG_ID: String = "id"
    }
}
