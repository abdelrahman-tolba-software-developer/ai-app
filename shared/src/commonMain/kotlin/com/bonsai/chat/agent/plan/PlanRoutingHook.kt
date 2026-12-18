package com.bonsai.chat.agent.plan

import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage

/**
 * Whether the plan path claimed a turn.
 *
 * [NotRouted] means the plan path did not handle this message — no plan was
 * asked for, or the model answered in prose, or the plan could not be built — so
 * the caller must fall through to the single-tool Agent Turn and then the plain
 * chat path. [Claimed] means the plan path handled the turn end to end and
 * [Claimed.answer] is the sentence to settle with, so the caller must suppress
 * every other path: exactly one path handles a turn.
 */
sealed interface PlanRouteResult {
    /** The plan path did not handle this message; fall through to the other paths. */
    data object NotRouted : PlanRouteResult

    /**
     * The plan path handled the turn. [answer] is generated from the persisted
     * records by [PlanPhrases] (never by a summarising model turn), or is the
     * plain explanation of a hard cap that stopped the plan before it started.
     */
    data class Claimed(val answer: String) : PlanRouteResult
}

/**
 * Routes a multi-app request to the [PlanOrchestrator] and reports whether the
 * plan path claimed the turn.
 *
 * It is driven by `ChatViewModel` as an explicit, result-bearing step — the first
 * of the three paths a turn can take (plan, then single-tool Agent Turn, then
 * plain chat) — rather than as a fire-and-forget pre-turn hook. That is the whole
 * point: a routing decision whose result is discarded lets the view model run a
 * full plan and then continue down the single-tool or plain path anyway, so one
 * message dispatches work twice. Returning a [PlanRouteResult] makes "exactly one
 * path handles a turn" a property of the call graph: a [PlanRouteResult.Claimed]
 * settles the turn and suppresses the paths after it.
 *
 * The routing decision itself is deliberately **conservative**: the engine holds a
 * single inference permit, so spending a planning turn on every message would be
 * wasteful and would slow the ordinary chat path. The router fires the
 * orchestrator only when
 *
 *  - no plan is already active (one plan at a time; the engine has one permit),
 *    and
 *  - the user's text carries a sequencing cue — an explicit "and then", "after
 *    that", "first … then", or their Arabic equivalents — which is the cheap,
 *    deterministic signal that a request spans more than one action.
 *
 * The heuristic only decides whether to *ask* the model for a plan; it never
 * decides the plan itself. [PlanOrchestrator] spends the one planning turn, and
 * when the model answers in prose ([PlanRunResult.NoPlan]) nothing is created and
 * the turn is [PlanRouteResult.NotRouted], falling through to the ordinary
 * single-tool / plain-chat path. So a cue that over-fires costs at most one
 * planning turn that produces no plan, and a request the cue misses is still
 * handled by the single-tool path.
 *
 * Gating is unchanged: the router is reached only on an on-state turn (the caller
 * checks the switch, and [enabled] threads that one read through), and the
 * orchestrator is itself gated and model-gated, so with the assistant off or on a
 * gated-out model this is a no-op that returns [PlanRouteResult.NotRouted].
 *
 * This is the seam the later plan tickets refine, not a finished classifier:
 * explicit plan commands (ticket 19/27) and the inference arbiter (ticket 28)
 * replace the keyword cue with a real routing decision. It is intentionally a
 * value the orchestrator is handed rather than logic baked into it, so that
 * refinement is additive.
 */
class PlanRoutingHook(
    private val orchestrator: PlanOrchestrator,
    /**
     * Whether a turn looks like it spans more than one action. Injectable so the
     * routing decision is testable and a later ticket can swap the cue for a real
     * classifier without touching the orchestrator.
     */
    private val looksMultiStep: (String) -> Boolean = { defaultLooksMultiStep(it) },
) {

    /**
     * Decides whether the plan path handles [userText], and returns the claim.
     *
     * [enabled] is the assistant switch the caller already read once for this
     * turn, threaded in so routing costs no second settings read; an off-state
     * turn is [PlanRouteResult.NotRouted] without touching the orchestrator.
     */
    suspend fun route(userText: String, enabled: Boolean): PlanRouteResult {
        if (!enabled) return PlanRouteResult.NotRouted
        // One plan at a time: never start a second while one is running or parked.
        val active = orchestrator.activePlan.value
        if (active != null &&
            (active.status == PlanStatus.RUNNING ||
                active.status == PlanStatus.WAITING_FOR_USER ||
                active.status == PlanStatus.PENDING)
        ) {
            return PlanRouteResult.NotRouted
        }
        if (!looksMultiStep(userText)) return PlanRouteResult.NotRouted

        // The orchestrator is itself gated and model-gated, so this is a no-op
        // with the assistant off or on a gated-out model.
        val result = orchestrator.run(
            objective = userText,
            history = listOf(EngineMessage(ChatRole.USER, userText)),
            enabled = enabled,
        )
        return when (result) {
            // The plan ran to a terminal status: its report is generated from the
            // persisted records, so it settles the turn and no other path runs.
            is PlanRunResult.Finished -> PlanRouteResult.Claimed(result.report)
            // A hard cap stopped the plan before it started; the plain explanation
            // settles the turn rather than silently falling through to plain chat.
            is PlanRunResult.CapExceeded -> PlanRouteResult.Claimed(result.sentence)
            // GateOff, ModelNotAllowed, NoPlan and Rejected dispatched nothing, so
            // the turn is not claimed and falls through to the single-tool path.
            else -> PlanRouteResult.NotRouted
        }
    }

    companion object {
        /**
         * The default sequencing cue: a small, deterministic set of connectives
         * in both languages that mark a request as spanning more than one action.
         * Lower-cased substring match — cheap, and only ever a prompt to *ask* the
         * model, never to act.
         */
        fun defaultLooksMultiStep(text: String): Boolean {
            val t = text.lowercase()
            return SEQUENCE_CUES.any { it in t }
        }

        private val SEQUENCE_CUES: List<String> = listOf(
            // English
            "and then", "then ", "after that", "afterwards", "first ", "finally",
            "next ", "once that", "as well", "also ",
            // Arabic
            "ثم", "بعدها", "بعد ذلك", "أولًا", "اولا", "أخيرًا", "اخيرا", "كذلك", "أيضًا", "ايضا",
        )
    }
}
