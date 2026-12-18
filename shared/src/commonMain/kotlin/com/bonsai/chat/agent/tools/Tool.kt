package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.platform.MonotonicClock
import com.bonsai.chat.agent.platform.PlatformIntegrations
import kotlinx.serialization.json.JsonObject

/**
 * One capability the assistant can invoke.
 *
 * The shape is deliberately data, not branches: what a tool is allowed to do
 * decides its confirmation, retry and background rules, so the orchestrator
 * reads those rules instead of hard-coding them per tool name.
 *
 * Real implementations delegate to [PlatformIntegrations]; tests use
 * hand-written fakes. Failure is expressed as a value ([ToolResult.failure]),
 * never as an exception a caller has to guess about.
 */
interface Tool {
    /** Namespaced, lower-snake-case, e.g. `whatsapp.open_chat`. */
    val name: String

    /** One line, rendered into the tool catalogue the model is shown. */
    val description: String

    /** The declared argument shape, validated before anything is dispatched. */
    val args: List<ToolArg>

    val sideEffect: SideEffect

    val confirmation: ConfirmationPolicy

    val retrySafety: RetrySafety

    /** False for anything that opens another application. */
    val backgroundCapable: Boolean

    val timeoutMs: Long

    suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult
}

/**
 * `NONE` tools are read-only: no receipt, no idempotency key, no confirmation.
 * `INTERNAL` tools write only to this app's own stores and may be retried.
 * `EXTERNAL` tools reach another application or the OS: never auto-retried and
 * never run in the background.
 */
enum class SideEffect { NONE, INTERNAL, EXTERNAL }

enum class ConfirmationPolicy { NEVER, ALWAYS, GRANTABLE }

enum class RetrySafety { IDEMPOTENT, NOT_IDEMPOTENT }

enum class ArgType { STRING, NUMBER, BOOLEAN, STRING_LIST }

data class ToolArg(
    val name: String,
    val type: ArgType,
    val required: Boolean,
    val description: String,
)

data class ToolResult(
    val ok: Boolean,
    /** Machine-readable result; later steps may reference it. */
    val payload: JsonObject,
    /** One line for the plan state block. */
    val summary: String,
    val failure: FailureKind? = null,
)

/**
 * The closed set of failures the UI and the phrase generator both understand.
 * Every value maps to a sentence written for the user, never an internal
 * error string.
 */
enum class FailureKind {
    PERMISSION_DENIED,
    APP_NOT_INSTALLED,
    NO_MATCH,
    AMBIGUOUS,
    MISSING_ARGUMENT,
    UNSUPPORTED_CAPABILITY,
    NETWORK_REQUIRED,
    TIMEOUT,
    PLATFORM_ERROR,
    USER_DENIED,
    MALFORMED_TOOL_CALL,
    MISSING_DEPENDENCY,
    CONTEXT_TOO_SMALL,
    MODEL_UNAVAILABLE,
}

/**
 * Everything a tool legitimately needs, and nothing else: no platform context,
 * no activity, no view controller.
 */
data class ToolContext(
    val planId: String,
    val stepId: String,
    /** Stable across retries of the same step, so a retry cannot become a second action. */
    val idempotencyKey: String,
    val clock: MonotonicClock,
    val integrations: PlatformIntegrations,
)
