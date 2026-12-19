package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.calendar.CalendarReadCodec
import com.bonsai.chat.agent.platform.PlatformPermission
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * `calendar.list` — answers "what's on my calendar tomorrow" from the device
 * calendar, over a half-open date range `[from, to)`, with no network and no
 * confirmation.
 *
 * Read-only by construction, and everything it declares is data the
 * orchestrator reads:
 *  - `sideEffect = NONE`, so it settles COMPLETED on success — the read is its
 *    own evidence (ADR 0006); no confirmation card, no Grant and no Action
 *    Receipt is involved, per the spec's per-tool verifiability table;
 *  - `confirmation = NEVER`, because reading changes nothing;
 *  - `retrySafety = IDEMPOTENT` and `backgroundCapable = true`, because the
 *    same range twice reads the same calendar and nothing is displayed.
 *
 * The permission is asked at the moment the tool first needs it (ADR 0005),
 * never at startup. On both platforms the grant that is required is the one
 * that can *read*: `READ_CALENDAR` on Android and **full EventKit access** on
 * iOS — the write-only level is never requested and never accepted, because a
 * level that cannot read cannot answer a date-range question. A denial, or an
 * iOS grant that is anything less than full access, is a value: `FAILED` /
 * `PERMISSION_DENIED`, which the calendar phrase layer renders as "the
 * permission is the reason" — never an empty range dressed up as "nothing
 * scheduled".
 *
 * A range the read actually saw and found empty is the opposite case: it is a
 * success (`ok = true`) carrying an empty event list, and the phrase layer says
 * so honestly. The payload shape is [CalendarReadCodec]'s, shared with the
 * phrase layer, and identical on both platforms.
 *
 * This is the read seam the later calendar create, update and delete tickets
 * extend additively: it establishes the permission gate, the range argument and
 * the result shape those tools build on, and implements none of them.
 */
class CalendarListTool : Tool {

    override val name: String = NAME

    override val description: String =
        "List the events on the device calendar within a date range."

    override val args: List<ToolArg> = listOf(
        ToolArg(
            name = ARG_FROM,
            type = ArgType.NUMBER,
            required = true,
            description = "Start of the range, in milliseconds since the epoch (inclusive).",
        ),
        ToolArg(
            name = ARG_TO,
            type = ArgType.NUMBER,
            required = true,
            description = "End of the range, in milliseconds since the epoch (exclusive).",
        ),
    )

    override val sideEffect: SideEffect = SideEffect.NONE

    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.NEVER

    override val retrySafety: RetrySafety = RetrySafety.IDEMPOTENT

    override val verifiable: Boolean = false

    override val backgroundCapable: Boolean = true

    override val timeoutMs: Long = 10_000L

    // It asks for the calendar permission at first need, so the bound covers the
    // user answering that dialog, not just the provider read.
    override val consentWaitMs: Long = CONSENT_WAIT_MS

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val from = (args[ARG_FROM] as? JsonPrimitive)?.longOrNull
        val to = (args[ARG_TO] as? JsonPrimitive)?.longOrNull
        if (from == null || to == null) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "no date range was supplied",
                failure = FailureKind.MISSING_ARGUMENT,
            )
        }
        // An empty or reversed range is a bad argument, not an empty schedule:
        // refusing it here keeps "nothing scheduled" meaning only a range the
        // read actually saw and found empty.
        if (to <= from) {
            return ToolResult(
                ok = false,
                payload = CalendarReadCodec.failurePayload(from, to),
                summary = "the date range was empty or reversed",
                failure = FailureKind.MISSING_ARGUMENT,
            )
        }

        // Permission before reading: held → read; missing → ask once, here, at
        // first need; still missing (denied, restricted, or an iOS write-only
        // grant) → an honest denial that names the reason. An empty list is
        // never allowed to mean "nothing scheduled" when the real reason is the
        // permission.
        if (!ctx.integrations.isPermissionGranted(PlatformPermission.CALENDAR)) {
            val granted = runCatching {
                ctx.integrations.requestPermission(PlatformPermission.CALENDAR)
            }.getOrDefault(false)
            if (!granted) {
                return ToolResult(
                    ok = false,
                    payload = CalendarReadCodec.failurePayload(from, to),
                    summary = "calendar permission was not granted",
                    failure = FailureKind.PERMISSION_DENIED,
                )
            }
        }

        val events = runCatching { ctx.integrations.readCalendarEvents(from, to) }
            .getOrElse {
                return ToolResult(
                    ok = false,
                    payload = CalendarReadCodec.failurePayload(from, to),
                    summary = "the calendar provider failed: ${it.message ?: it::class.simpleName}",
                    failure = FailureKind.PLATFORM_ERROR,
                )
            }

        // A stable order for the answer: soonest first, whatever order the
        // provider or EventKit returned them in.
        val ordered = events.sortedBy { it.startEpochMs }
        return ToolResult(
            ok = true,
            payload = CalendarReadCodec.rangePayload(from, to, ordered),
            summary = if (ordered.isEmpty()) {
                "no events fell inside the range"
            } else {
                "${ordered.size} events fell inside the range"
            },
        )
    }

    companion object {
        const val NAME = "calendar.list"
        const val ARG_FROM = "from_epoch_ms"
        const val ARG_TO = "to_epoch_ms"
    }
}
