package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.platform.PlatformPermission
import com.bonsai.chat.agent.platform.TargetApp
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * `phone.dial` — hands a resolved number to the phone application.
 *
 * The default path opens the dialler with the number already filled in and
 * places no call, so the user presses call themselves and no call permission is
 * needed for a call the user did not consciously place. Placing the call
 * directly is a separate, opt-in path: it is reached only when [ARG_DIRECT] is
 * true, which the confirmation layer admits only under a standing Grant, and
 * only when the OS call permission is held. Neither substitutes for the other
 * (ADR 0005): the Grant is checked upstream by the authorizer, the permission
 * here.
 *
 * Wrong-person risk is not this tool's to guess at. The number arrives already
 * resolved — an ambiguous contact was settled through the candidate list and the
 * confirmation card before any dialler was opened — so this tool never picks a
 * number and never dials a person the user did not confirm.
 *
 * Everything it declares is data the orchestrator reads:
 *  - `sideEffect = EXTERNAL` and `backgroundCapable = false`, because it opens
 *    another application and is therefore foreground-only (ADR 0003);
 *  - `verifiable = false`, because no call state is ever read back, so the step
 *    settles `LAUNCHED` + `UNVERIFIABLE` and no sentence for it claims the call
 *    happened;
 *  - `retrySafety = NOT_IDEMPOTENT`, so it is never auto-retried and a timeout
 *    settles `UNKNOWN` rather than `FAILED` — the effect may well have landed;
 *  - `confirmation = GRANTABLE`, so it asks once and the user may approve once
 *    or standing.
 */
class PhoneDialTool : Tool {

    override val name: String = NAME

    override val description: String =
        "Open the phone app with a number ready to call; the user presses call."

    override val args: List<ToolArg> = listOf(
        ToolArg(
            name = ARG_NUMBER,
            type = ArgType.STRING,
            required = true,
            // The same words `sms.compose` uses, because it is the same rule: a
            // name is refused rather than dialled, so the catalogue says how to
            // get the number instead of leaving the model to guess.
            description = "Resolved phone number; look up a contact first if needed.",
        ),
        ToolArg(
            name = ARG_DIRECT,
            type = ArgType.BOOLEAN,
            required = false,
            description = "Place the call directly instead of opening the dialler. " +
                "Needs a standing approval and the call permission.",
        ),
    )

    override val sideEffect: SideEffect = SideEffect.EXTERNAL

    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.GRANTABLE

    override val retrySafety: RetrySafety = RetrySafety.NOT_IDEMPOTENT

    override val verifiable: Boolean = false

    override val backgroundCapable: Boolean = false

    override val timeoutMs: Long = 10_000L

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val number = (args[ARG_NUMBER] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (number.isEmpty()) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "no number was supplied",
                failure = FailureKind.MISSING_ARGUMENT,
            )
        }
        // A word where a number belongs is refused here rather than at the
        // dialler: `tel:Sara` opens a phone application showing a name, and the
        // step would settle as a successful hand-off of something nobody can
        // call. MISSING_ARGUMENT is the kind that makes the turn ask.
        if (!PhoneNumber.diallable(number)) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "\"$number\" is not a diallable phone number",
                failure = FailureKind.MISSING_ARGUMENT,
            )
        }
        val direct = (args[ARG_DIRECT] as? JsonPrimitive)?.booleanOrNull ?: false

        // Capability before hand-off: a device with no phone application gets a
        // truthful failure, never an exception from the platform.
        if (!ctx.integrations.isTargetAppInstalled(TargetApp.DIALER)) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "no phone application is installed",
                failure = FailureKind.APP_NOT_INSTALLED,
            )
        }

        // Direct placement is the only path that touches the OS call permission.
        // A missing permission is an honest denial that points at Settings; it is
        // never requested here as a side effect, and it is never treated as
        // satisfied by the Grant the authorizer already checked.
        if (direct && !ctx.integrations.isPermissionGranted(PlatformPermission.CALL)) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "the call permission is not held, so no call was placed directly",
                failure = FailureKind.PERMISSION_DENIED,
            )
        }

        val opened = runCatching { ctx.integrations.openDialer(number, direct) }.getOrDefault(false)
        if (!opened) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "the system refused the phone hand-off",
                failure = FailureKind.PLATFORM_ERROR,
            )
        }

        return ToolResult(
            ok = true,
            payload = buildJsonObject {
                put(ARG_NUMBER, number)
                put(ARG_DIRECT, direct)
            },
            // One line for the plan state block. It states the hand-off and
            // nothing about whether a call connected — no call state is read.
            summary = if (direct) {
                "opened the phone app for a direct call to \"$number\""
            } else {
                "opened the dialler with \"$number\" ready"
            },
        )
    }

    companion object {
        const val NAME: String = "phone.dial"
        const val ARG_NUMBER: String = "number"
        const val ARG_DIRECT: String = "direct"
    }
}
