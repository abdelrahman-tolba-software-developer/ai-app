package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.platform.TargetApp
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * `maps.navigate` — hands a confirmed destination to the maps application as a
 * navigation route.
 *
 * Navigation starts only after the destination is confirmed: the tool declares
 * `confirmation = GRANTABLE`, so the authorizer shows the resolved destination
 * and asks unless a matching standing Grant already covers it. The card carries
 * the destination the step will actually use, never the model's paraphrase. A
 * denied confirmation abandons the step with outcome `SKIPPED`, and the Plan
 * continues only if the step was marked optional — both decided by the
 * authorization layer, not here.
 *
 * Resolution of a name like "home" from a stored location Memory Item, and the
 * pass-through of a destination with no stored match, happen before dispatch: the
 * destination arrives here already resolved and already confirmed, so this tool
 * never looks one up and never guesses.
 *
 * Everything it declares is data the orchestrator reads:
 *  - `sideEffect = EXTERNAL` and `backgroundCapable = false`, because it opens
 *    another application and is therefore foreground-only (ADR 0003) — never
 *    dispatched from a background trigger;
 *  - `verifiable = false`, because nothing after the hand-off can be read back,
 *    so the step settles `LAUNCHED` + `UNVERIFIABLE` and its sentence says
 *    navigation was opened and that the assistant cannot tell what happened next;
 *  - `retrySafety = NOT_IDEMPOTENT`, so it is never auto-retried and a timeout
 *    settles `UNKNOWN` rather than `FAILED`.
 *
 * A missing maps application settles `FAILED` / `APP_NOT_INSTALLED`.
 */
class MapsNavigateTool : Tool {

    override val name: String = NAME

    override val description: String =
        "Open the maps application with a route to a confirmed destination."

    override val args: List<ToolArg> = listOf(
        ToolArg(
            name = ARG_DESTINATION,
            type = ArgType.STRING,
            required = true,
            description = "The resolved destination, as confirmed by the user.",
        ),
    )

    override val sideEffect: SideEffect = SideEffect.EXTERNAL

    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.GRANTABLE

    override val retrySafety: RetrySafety = RetrySafety.NOT_IDEMPOTENT

    override val verifiable: Boolean = false

    override val backgroundCapable: Boolean = false

    override val timeoutMs: Long = 10_000L

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val destination = (args[ARG_DESTINATION] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (destination.isEmpty()) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "no destination was supplied",
                failure = FailureKind.MISSING_ARGUMENT,
            )
        }

        // Capability before hand-off: a device with no maps application gets a
        // truthful failure, never an exception from the platform.
        if (!ctx.integrations.isTargetAppInstalled(TargetApp.MAPS)) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "no maps application is installed",
                failure = FailureKind.APP_NOT_INSTALLED,
            )
        }

        val opened = runCatching { ctx.integrations.openMapsNavigation(destination) }
            .getOrDefault(false)
        if (!opened) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "the system refused the navigation hand-off",
                failure = FailureKind.PLATFORM_ERROR,
            )
        }

        return ToolResult(
            ok = true,
            payload = buildJsonObject { put(ARG_DESTINATION, destination) },
            // One line for the plan state block. It states the hand-off and
            // nothing about whether routing actually began or where it led.
            summary = "opened the maps app with a route to \"$destination\"",
        )
    }

    companion object {
        const val NAME: String = "maps.navigate"
        const val ARG_DESTINATION: String = "destination"
    }
}
