package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.platform.TargetApp
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * `maps.search` — hands a place search to the platform's maps application.
 *
 * The first tool the assistant can actually invoke, and deliberately the
 * smallest one: it is read-only in effect, so it needs no confirmation, no
 * Grant and no Action Receipt, and it is the one capability whose honest
 * outcome is easy to state — the hand-off was made and nothing after it can be
 * observed.
 *
 * Everything it declares is data the orchestrator reads:
 *  - `sideEffect = EXTERNAL` and `backgroundCapable = false`, because it opens
 *    another application and must therefore run in the foreground only;
 *  - `verifiable = false`, because no platform offers a read-back of what the
 *    user did inside Maps, so the step settles `LAUNCHED` + `UNVERIFIABLE` and
 *    the sentence shown to the user never claims the search produced anything;
 *  - `confirmation = NEVER`, because opening a search changes nothing.
 *
 * Failure is always a value. A device with no maps application settles
 * `FAILED` / `APP_NOT_INSTALLED` rather than throwing, and a system that
 * refuses the hand-off settles `FAILED` / `PLATFORM_ERROR`.
 */
class MapsSearchTool : Tool {

    override val name: String = NAME

    override val description: String =
        "Search the maps application for a place, address or business."

    override val args: List<ToolArg> = listOf(
        ToolArg(
            name = "query",
            type = ArgType.STRING,
            required = true,
            description = "What to search for, as the user said it.",
        ),
    )

    override val sideEffect: SideEffect = SideEffect.EXTERNAL

    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.NEVER

    override val retrySafety: RetrySafety = RetrySafety.NOT_IDEMPOTENT

    override val verifiable: Boolean = false

    override val backgroundCapable: Boolean = false

    override val timeoutMs: Long = 10_000L

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val query = (args[ARG_QUERY] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (query.isEmpty()) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "no search query was supplied",
                failure = FailureKind.MISSING_ARGUMENT,
            )
        }

        // Capability before hand-off: a device without a maps application gets a
        // truthful failure, never an exception from the platform.
        if (!ctx.integrations.isTargetAppInstalled(TargetApp.MAPS)) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "no maps application is installed",
                failure = FailureKind.APP_NOT_INSTALLED,
            )
        }

        val opened = runCatching { ctx.integrations.openMapsSearch(query) }.getOrDefault(false)
        if (!opened) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "the system refused the maps hand-off",
                failure = FailureKind.PLATFORM_ERROR,
            )
        }

        return ToolResult(
            ok = true,
            payload = buildJsonObject { put("query", query) },
            // One line for the plan state block; it states the hand-off and
            // nothing about what happened inside the maps application.
            summary = "opened a maps search for \"$query\"",
        )
    }

    companion object {
        const val NAME: String = "maps.search"
        const val ARG_QUERY: String = "query"
    }
}
