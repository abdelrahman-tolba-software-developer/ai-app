package com.bonsai.chat.agent.testing

import com.bonsai.chat.agent.tools.ArgType
import com.bonsai.chat.agent.tools.ConfirmationPolicy
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.RetrySafety
import com.bonsai.chat.agent.tools.SideEffect
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolArg
import com.bonsai.chat.agent.tools.ToolContext
import com.bonsai.chat.agent.tools.ToolResult
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject

/**
 * A hand-written [Tool] with a scripted outcome, a call log and switches for
 * the two ways a dispatch can fail to settle.
 *
 * The call log is what makes "this tool was invoked exactly once" — the
 * property duplicate suppression depends on — assertable in commonTest with no
 * device and no mocking library.
 */
class FakeTool(
    override val name: String = "fake.tool",
    override val description: String = "A scripted tool used by tests.",
    override val args: List<ToolArg> = emptyList(),
    override val sideEffect: SideEffect = SideEffect.EXTERNAL,
    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.ALWAYS,
    override val retrySafety: RetrySafety = RetrySafety.NOT_IDEMPOTENT,
    /** Off by default: a fake that forgets to declare itself verifiable must not settle as verified. */
    override val verifiable: Boolean = false,
    override val backgroundCapable: Boolean = false,
    override val timeoutMs: Long = 5_000L,
    /** Declared like a real permission-asking tool, so the dispatch bound is testable. */
    override val consentWaitMs: Long = 0L,
) : Tool {

    /** One dispatch: the arguments and the context the tool was handed. */
    data class Call(val args: JsonObject, val ctx: ToolContext)

    /** Every dispatch, in order. */
    val calls = mutableListOf<Call>()

    /** How many times the tool has been dispatched. */
    val callCount: Int get() = calls.size

    /** What a settling execution returns. */
    var result: ToolResult = ToolResult(
        ok = true,
        payload = JsonObject(emptyMap()),
        summary = "scripted ok",
    )

    /** When set, a settling execution throws this instead of returning. */
    var scriptedThrow: Throwable? = null

    /**
     * Simulates the process dying between dispatch and settle: the call is
     * logged, and no [ToolResult] is ever produced — the orchestrator sees
     * [SimulatedProcessDeath] instead.
     */
    var crashAfterDispatch = false

    /** Dispatches and then never settles (a tool that times out). */
    var neverSettle = false

    /**
     * How long the scripted execution stalls before it returns. Under `runTest`
     * the wait is virtual, so this stands in for a user reading a system dialog
     * without any test having to sleep for real.
     */
    var settleAfterMs = 0L

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        calls += Call(args, ctx)
        if (crashAfterDispatch) throw SimulatedProcessDeath(name)
        if (neverSettle) awaitCancellation()
        if (settleAfterMs > 0) delay(settleAfterMs)
        scriptedThrow?.let { throw it }
        return result
    }

    companion object {
        /** A failure result, for tests that script a refusal rather than a throw. */
        fun failureResult(
            kind: FailureKind,
            summary: String = "scripted failure",
        ): ToolResult = ToolResult(
            ok = false,
            payload = JsonObject(emptyMap()),
            summary = summary,
            failure = kind,
        )

        /** One declared argument, for tests that need a non-empty shape. */
        fun arg(
            name: String,
            type: ArgType = ArgType.STRING,
            required: Boolean = true,
            description: String = "scripted argument",
        ): ToolArg = ToolArg(name, type, required, description)
    }
}

/**
 * Stands in for the process dying between a dispatch and its settle write.
 * The effect may or may not have landed, which is exactly why the caller must
 * report the step as unknown rather than retry it.
 */
class SimulatedProcessDeath(toolName: String) :
    RuntimeException("the process died while $toolName was dispatched")
