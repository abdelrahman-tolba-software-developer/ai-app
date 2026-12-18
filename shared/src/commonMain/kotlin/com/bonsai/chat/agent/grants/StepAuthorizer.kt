package com.bonsai.chat.agent.grants

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.tools.ConfirmationPolicy
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.platform.currentTimeMillis
import kotlinx.serialization.json.JsonObject

/**
 * What the authorizer decided about one step, as a value the orchestrator acts
 * on rather than a branch hidden inside it.
 *
 * The three cases map exactly onto the three things a step can be told:
 *  - [Proceed] — run it; either it needed no confirmation or a live standing
 *    Grant already covers it, so nothing is consumed at settle;
 *  - [ProceedConsumeOnce] — run it under a once Grant that must be spent when
 *    the step settles, so the same approval cannot authorise a second action;
 *  - [Denied] — do not run it; the step is abandoned with outcome `SKIPPED` and
 *    reason `USER_DENIED`, in the language the user wrote in.
 */
sealed interface Authorization {
    data object Proceed : Authorization

    /** Proceed, and spend this once Grant when the step settles. */
    data class ProceedConsumeOnce(val grantId: String) : Authorization

    /** The user declined, or the gate is off: nothing runs. */
    data class Denied(val language: GrantLanguage) : Authorization
}

/**
 * The dispatch-time decision point for the confirmation card and the Grants it
 * creates (ADR 0005).
 *
 * It sits between a validated tool call and its execution and answers one
 * question: may this step run right now? The answer is derived, never assumed:
 *
 *  - a [ConfirmationPolicy.NEVER] tool runs without asking — nothing externally
 *    visible changes, or the change is to this app's own store;
 *  - an [ConfirmationPolicy.ALWAYS] or [ConfirmationPolicy.GRANTABLE] tool runs
 *    without asking only when a live standing Grant already covers it; otherwise
 *    the user is shown the resolved card and asked;
 *  - **Approve once** records a [GrantMode.ONCE] Grant bound to this step, which
 *    [settle] consumes when the step is done, so it can never cover a later
 *    invocation;
 *  - **Approve always** records a [GrantMode.STANDING] Grant that expires on its
 *    own (30 days by default, never extended silently) and covers this tool from
 *    now on;
 *  - **Deny** records nothing and returns [Authorization.Denied].
 *
 * Two rules the shape of this class enforces rather than comments:
 *
 *  - **A Grant is created only by an explicit user action.** The only calls to
 *    [GrantStore.create] here happen on the `APPROVE_ONCE` / `APPROVE_ALWAYS`
 *    branches — that is, after [ConfirmationController.request] returned a
 *    decision the user made. There is no path that creates a Grant on a model
 *    output, a plan or a timer, and the recorded source is always
 *    [GrantSource.USER_TURN].
 *  - **The gate is never bypassed.** If the assistant is off, [authorize] denies
 *    before it can publish a card or write a Grant. In the live turn the
 *    orchestrator is already inside the gate, so this is defence in depth; it
 *    also makes the authorizer safe to call from a future schedule fire, where
 *    the same "off means no" must hold.
 *
 * A Grant is never a substitute for an OS permission and vice versa: this class
 * only ever consults the Grant store, and a tool that needs a runtime permission
 * still fails `PERMISSION_DENIED` at execution time regardless of any Grant.
 */
class StepAuthorizer(
    private val store: GrantStore,
    private val confirmations: ConfirmationController,
    private val gate: AgentGate,
    private val nowMs: () -> Long = { currentTimeMillis() },
) {

    /**
     * Decides whether [tool] at [args] may run, asking the user through
     * [confirmations] when the tool's policy and the current Grants require it.
     *
     * [language] is the language the user wrote the turn in, so the card and any
     * denial read in their own words.
     *
     * Scope is left open by ADR 0005 — how a destination string is normalised
     * and matched is undecided — so this slice requests coverage at a null scope
     * ("any argument") and never invents a finer one.
     */
    suspend fun authorize(
        tool: Tool,
        args: JsonObject,
        language: GrantLanguage,
    ): Authorization {
        // Off means no card and no Grant, before anything is published or written.
        if (!gate.isEnabled) return Authorization.Denied(language)

        if (tool.confirmation == ConfirmationPolicy.NEVER) return Authorization.Proceed

        // A live standing Grant already covers this tool: run without asking.
        // Revocation and expiry are honoured here because coveringStanding reads
        // the store's live index, so a Grant withdrawn a moment ago is not seen.
        val scope: GrantScope? = null
        if (store.coveringStanding(tool.name, scope, nowMs()) != null) return Authorization.Proceed

        val fields = ConfirmationFields.resolve(tool, args, language)
        return when (confirmations.request(tool.name, language, fields)) {
            ConfirmationDecision.APPROVE_ONCE -> {
                val grant = store.create(
                    toolName = tool.name,
                    scope = scope,
                    mode = GrantMode.ONCE,
                    source = GrantSource.USER_TURN,
                    now = nowMs(),
                )
                // No write, no authorisation: a Grant that did not land cannot
                // cover the step, so the honest answer is to deny it.
                if (grant == null) Authorization.Denied(language)
                else Authorization.ProceedConsumeOnce(grant.id)
            }

            ConfirmationDecision.APPROVE_ALWAYS -> {
                val grant = store.create(
                    toolName = tool.name,
                    scope = scope,
                    mode = GrantMode.STANDING,
                    source = GrantSource.USER_TURN,
                    now = nowMs(),
                )
                if (grant == null) Authorization.Denied(language) else Authorization.Proceed
            }

            ConfirmationDecision.DENY -> Authorization.Denied(language)
        }
    }

    /**
     * Called once the step has settled, to spend a once Grant. Only
     * [Authorization.ProceedConsumeOnce] carries a Grant to consume; a standing
     * Grant is deliberately left alone so it keeps covering the tool until it
     * expires or is revoked. Idempotent through the store.
     */
    fun settle(authorization: Authorization) {
        if (authorization is Authorization.ProceedConsumeOnce) {
            store.consume(authorization.grantId, nowMs())
        }
    }
}
