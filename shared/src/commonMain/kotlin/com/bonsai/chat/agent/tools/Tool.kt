package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.platform.MonotonicClock
import com.bonsai.chat.agent.platform.PlatformIntegrations
import kotlinx.serialization.Serializable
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

    /**
     * True only when this tool's effect can be read back from the target
     * system afterwards.
     *
     * Verifiability is a per-tool property, declared as data rather than
     * inferred from the tool's name: a tool that cannot be read back settles
     * `LAUNCHED` with outcome `UNVERIFIABLE`, and the sentence the user is
     * shown says the action was opened and that the assistant cannot tell what
     * happened next. It never upgrades to `COMPLETED`.
     */
    val verifiable: Boolean

    /** False for anything that opens another application. */
    val backgroundCapable: Boolean

    val timeoutMs: Long

    /**
     * Extra wall-clock this tool may spend waiting for the user to answer an
     * operating-system permission dialog it raised itself.
     *
     * Zero for a tool that never asks: [timeoutMs] alone bounds it. A tool that
     * calls [PlatformIntegrations.requestPermission] declares the allowance, so
     * the bound is a property of the tool rather than a name prefix somewhere in
     * the orchestrator — and a person who takes a minute to read a system dialog
     * is not cut off while it is still on screen. A tool that does not declare it
     * would settle `TIMEOUT` mid-dialog and then be handed an answer nobody is
     * waiting for.
     */
    val consentWaitMs: Long get() = 0L

    suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult
}

/**
 * The one place the consent wait is measured: two minutes is long enough to read
 * a system dialog, check which app it came from and answer, and short enough that
 * a turn the user walked away from still settles rather than hanging.
 */
internal const val CONSENT_WAIT_MS: Long = 120_000L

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
    /**
     * What an independent read-back of a verifiable write found, and null for
     * every tool that attempts no read-back. This is the only honest signal
     * that separates a write that was *confirmed* from one merely *acknowledged*:
     *  - `true` — the effect was re-read from the target system and matched, so
     *    [com.bonsai.chat.agent.settle] answers `VERIFIED`;
     *  - `false` — the target returned a reference for the write but the
     *    read-back could not confirm it (unreadable, or gone when it should be
     *    there), so the step settles `COMPLETED`, never `VERIFIED`;
     *  - `null` — no read-back was attempted, so a verifiable external tool
     *    settles `LAUNCHED` exactly as before.
     *
     * It is a trailing, defaulted field so every existing construction — named
     * or positional — is unchanged, and only the calendar write tools set it.
     */
    val verified: Boolean? = null,
)

/**
 * The closed set of failures the UI and the phrase generator both understand.
 * Every value maps to a sentence written for the user, never an internal
 * error string.
 *
 * Serializable because a persisted Plan step records the [FailureKind] it
 * settled with, so the report sentence can be regenerated from the file with no
 * model turn (ADR 0006). The annotation is additive — the values are unchanged.
 */
@Serializable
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
