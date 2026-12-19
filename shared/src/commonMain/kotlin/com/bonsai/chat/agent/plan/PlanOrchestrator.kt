package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.AgentDecision
import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.responseLanguageOf
import com.bonsai.chat.agent.settle
import com.bonsai.chat.agent.grants.ConfirmationController
import com.bonsai.chat.agent.grants.ConfirmationDecision
import com.bonsai.chat.agent.grants.GrantLanguage
import com.bonsai.chat.agent.grants.ResolvedField
import com.bonsai.chat.agent.memory.MemoryText
import com.bonsai.chat.agent.platform.MonotonicClock
import com.bonsai.chat.agent.platform.PlatformIntegrations
import com.bonsai.chat.agent.receipts.Receipt
import com.bonsai.chat.agent.receipts.ReceiptDecision
import com.bonsai.chat.agent.receipts.ReceiptGate
import com.bonsai.chat.agent.receipts.ReceiptPhase
import com.bonsai.chat.agent.receipts.ReceiptStore
import com.bonsai.chat.agent.receipts.canonicalArgsJson
import com.bonsai.chat.agent.receipts.idempotencyKey
import com.bonsai.chat.agent.stepChipLabel
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.ConfirmationPolicy
import com.bonsai.chat.agent.tools.RetrySafety
import com.bonsai.chat.agent.tools.SideEffect
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolContext
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.agent.tools.ToolResult
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.platform.currentTimeMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject

/**
 * The seam that produces the whole step list from **one** planning Agent Turn.
 *
 * It returns the model's raw text (a `{"steps":[…]}` frame, or prose when the
 * model decided no plan is needed); [PlanOrchestrator] parses and validates it.
 * [repair] carries the correction instruction for the single allowed repair turn
 * (ADR 0001: at most one repair per Agent Turn), or null on the first call.
 *
 * A seam rather than a direct engine call so the orchestrator's ordering,
 * confirmation, reporting and cap logic is testable without an engine, and so
 * the "no summarising turn" guarantee is checkable: a successful plan spends
 * exactly one call here, and the report is built from records afterwards.
 */
fun interface PlanningTurn {
    suspend fun plan(objective: String, history: List<EngineMessage>, repair: String?): String?
}

/** What one [PlanOrchestrator.run] produced. Every case is a value, never a throw. */
sealed interface PlanRunResult {
    /** The gate was off: nothing was created, dispatched or reported. */
    data object GateOff : PlanRunResult

    /** The active model may not plan at all (ADR 0001 model gate — the 2B). */
    data object ModelNotAllowed : PlanRunResult

    /** The planning turn answered in prose: no plan was requested. Legitimate. */
    data object NoPlan : PlanRunResult

    /** The plan could not be validated; nothing was persisted or dispatched. */
    data class Rejected(val kind: PlanErrorKind, val detail: String) : PlanRunResult

    /** A hard cap was hit; the plan was not started, with a plain explanation. */
    data class CapExceeded(val cap: String, val sentence: String) : PlanRunResult

    /**
     * The plan ran to a terminal status. [report] is generated from the
     * persisted records by [PlanPhrases.planReport] — never by a model — and
     * [plan] is the final persisted state the card renders from.
     */
    data class Finished(val plan: Plan, val report: String) : PlanRunResult
}

/**
 * Runs a multi-app request as one ordered [Plan]: a single planning turn, a
 * validated and persisted step list, a mandatory confirmation, strictly
 * sequential dispatch, and a report assembled from records.
 *
 * The guarantees this class exists to keep, each traced to its ADR:
 *
 *  - **Everything is behind the gate** (ADR: opt-in). [run] wraps the whole
 *    operation in [AgentGate.runSuspending]; with the assistant off it returns
 *    [PlanRunResult.GateOff] having created, resumed, dispatched and reported
 *    nothing, and the store is never touched, so a persisted plan stays
 *    read-only. Dispatch re-checks the gate too, so a switch flipped mid-plan
 *    stops the next step.
 *  - **The 2B never plans** (ADR 0001 model gate): [modelAllowsAgentPath] is
 *    consulted before any planning turn, and a gated-out model falls through to
 *    the plain chat path exactly as the single-tool turn does.
 *  - **One planning turn, at most one repair** (ADR 0001): [PlanningTurn] is
 *    called once, and once more only when the first output failed to validate —
 *    a `repairUsed`-style bound expressed as an Agent-Turn count that can never
 *    pass [Plan.MAX_AGENT_TURNS]. A successful plan spends exactly one call.
 *  - **Validated before it is persisted** (ticket 16): [PlanParser] checks every
 *    tool name and argument shape and enforces the 12-step cap, so a plan that
 *    reaches disk is executable.
 *  - **A heavy confirmation is mandatory** for any plan of two or more steps and
 *    for any destructive tool (ADR 0001), showing every step's **resolved**
 *    values through the existing [ConfirmationController] card — never a
 *    placeholder. Denying cancels the plan.
 *  - **Steps dispatch strictly sequentially** (spec): one step settles before the
 *    next is even marked dispatched. A non-optional step that fails or settles
 *    unknown stops the plan and abandons every later step as [StepOutcome.SKIPPED];
 *    an optional step failing does not.
 *  - **The report is generated from records, with no summarising model turn**
 *    (ADR 0006): [PlanPhrases.planReport] reads the persisted steps and nothing
 *    asks a model to narrate them.
 *  - **Plan status is a pure function** of the steps and the two flags
 *    ([planStatus]); this class only ever writes phases, outcomes and flags and
 *    then reads [Plan.status] back — it never stores a status of its own.
 *
 * Cancellation semantics follow the spec exactly: a step already dispatched is
 * allowed to settle and is never abandoned mid-flight, every pending step
 * becomes [StepPhase.ABANDONED] with outcome [StepOutcome.SKIPPED], the plan
 * becomes [PlanStatus.CANCELLED], and settled work is never undone.
 */
class PlanOrchestrator(
    private val storeProvider: () -> PlanStore,
    private val registry: ToolRegistry,
    private val gate: AgentGate,
    private val integrations: PlatformIntegrations,
    private val clock: MonotonicClock,
    private val confirmations: ConfirmationController,
    private val planningTurn: PlanningTurn,
    /** Injected so the model gate is a property of the entry point, not a comment. */
    private val modelAllowsAgentPath: () -> Boolean = { true },
    private val nowMs: () -> Long = { currentTimeMillis() },
    /**
     * The write-ahead receipt store (ticket 17), resolved on first use. Nullable
     * and defaulted so the dispatch path degrades to the pre-receipt behaviour —
     * call the tool once, settle from its result — when no store is wired. A
     * side-effecting step is only written a receipt when this is present; a
     * read-only step writes none either way.
     */
    private val receiptStoreProvider: () -> ReceiptStore? = { null },
) {

    /**
     * The plan store, resolved on first use rather than at construction. Merely
     * observing [activePlan] (the chat screen does, to render the card) therefore
     * never forces the on-disk index — with the assistant off no plan directory
     * is listed and nothing is created, resumed or reported.
     */
    private val store: PlanStore get() = storeProvider()

    private val _activePlan = MutableStateFlow<Plan?>(null)

    /** The plan the card renders: its phases, outcomes and report. */
    val activePlan: StateFlow<Plan?> = _activePlan.asStateFlow()

    private val _plans = MutableStateFlow<List<PlanSummary>>(emptyList())

    /** The compact index of every persisted plan, oldest first. */
    val plans: StateFlow<List<PlanSummary>> = _plans.asStateFlow()

    /**
     * Plans and, when the model asks for one, runs a single [objective] end to
     * end. Never throws for anything the model or a tool can cause.
     *
     * [enabled] is the switch value the caller already read for this turn, so an
     * off-state turn costs no second settings read; it defaults to a live read.
     */
    suspend fun run(
        objective: String,
        history: List<EngineMessage>,
        enabled: Boolean = gate.isEnabled,
    ): PlanRunResult {
        val decision = gate.runSuspending("orchestrator.create", enabled) {
            runGated(objective, history)
        }
        return when (decision) {
            AgentDecision.Off -> PlanRunResult.GateOff
            is AgentDecision.Ran -> decision.value
        }
    }

    /**
     * Cancels the active plan, if any: abandons every unsettled step as
     * [StepOutcome.SKIPPED], sets the cancel flag and persists. A dispatched step
     * is left to settle; settled work is never undone. Gated like every entry.
     */
    suspend fun cancelActive(enabled: Boolean = gate.isEnabled): Plan? {
        val decision = gate.runSuspending("orchestrator.cancel", enabled) {
            val current = _activePlan.value ?: mostRecentActive() ?: return@runSuspending null
            val cancelled = cancel(current)
            persist(cancelled)
            cancelled
        }
        return (decision as? AgentDecision.Ran)?.value
    }

    // ---- ticket 18: resume after process death -----------------------------

    /**
     * Resumes the most recent unfinished plan after a process death (ticket 18).
     *
     * Gated like every entry point: with the assistant off it returns
     * [PlanResumeResult.GateOff] having read, reconciled, dispatched and resolved
     * nothing, so a persisted plan stays read-only — the guarantee the spec fixes
     * for the off state.
     *
     * The plan is read from the store, not from [activePlan]: a fresh orchestrator
     * over the same filesystem has no active plan in memory, so the persisted
     * records are the only source of truth about what was in flight. Every step
     * the crash left [StepPhase.DISPATCHED] is reconciled first — a SETTLED receipt
     * replays its recorded outcome without calling the tool, a DISPATCHED receipt
     * with no settle is the crash window and becomes [StepOutcome.UNKNOWN] — and
     * only then does dispatch continue from the first unsettled step, so a settled
     * step's tool is called zero times.
     */
    suspend fun resumeActive(enabled: Boolean = gate.isEnabled): PlanResumeResult {
        val decision = gate.runSuspending("orchestrator.resume", enabled) { resumeGated() }
        return when (decision) {
            AgentDecision.Off -> PlanResumeResult.GateOff
            is AgentDecision.Ran -> decision.value
        }
    }

    private suspend fun resumeGated(): PlanResumeResult {
        val candidate = mostRecentActive() ?: return PlanResumeResult.NothingToResume

        val language = languageOf(candidate.objective)
        val plan = reconcileDispatched(candidate)

        // A step in the crash window parks the plan for the user rather than
        // continuing: only the user can resolve the UNKNOWN (ADR 0006), so the
        // later steps stay PENDING and nothing is re-dispatched or guessed.
        val unknownStep = plan.steps.firstOrNull {
            it.phase == StepPhase.SETTLED && it.outcome == StepOutcome.UNKNOWN
        }
        if (unknownStep != null && plan.waitingReason == WaitingReason.AWAITING_UNKNOWN_DECISION) {
            persist(plan)
            return PlanResumeResult.AwaitingUnknown(
                plan = plan,
                stepId = unknownStep.id,
                prompt = PlanCommandPhrases.unknownDecisionPrompt(language),
            )
        }

        // The objective and every settled step survived; dispatch continues from
        // the first unsettled step. dispatchAll skips terminal steps, so a settled
        // step's tool is never called again.
        persist(plan)
        val resumed = dispatchAll(plan)
        return PlanResumeResult.Resumed(resumed, PlanPhrases.planReport(resumed, language))
    }

    /**
     * Converts every step the crash left [StepPhase.DISPATCHED] into a settled or
     * re-runnable state, so no step is ever left DISPATCHED across a restart
     * (ADR 0006, spec § step lifecycle):
     *
     *  - a [ReceiptPhase.SETTLED] receipt on file replays its recorded outcome and
     *    marks the step [PlanStep.replayed] — the tool is not called again;
     *  - a [ReceiptPhase.DISPATCHED] receipt with no settle is the crash window:
     *    the step becomes [StepOutcome.UNKNOWN] and the plan parks;
     *  - a read-only step (no receipt is ever written for one) is simply returned
     *    to [StepPhase.PENDING], because re-running it can cause no side effect;
     *  - a side-effecting DISPATCHED step with no receipt at all is treated as
     *    UNKNOWN too, never re-run, because its effect cannot be ruled out.
     */
    private fun reconcileDispatched(plan: Plan): Plan {
        var parked = plan.waitingReason == WaitingReason.AWAITING_UNKNOWN_DECISION
        val receipts = receiptStoreProvider()
        val steps = plan.steps.map { step ->
            if (step.phase != StepPhase.DISPATCHED) return@map step
            val tool = registry.find(step.toolName)
            val readOnly = tool == null || tool.sideEffect == SideEffect.NONE
            val receipt = step.idempotencyKey?.let { receipts?.find(it) }
            when {
                receipt != null && receipt.phase == ReceiptPhase.SETTLED -> step.copy(
                    phase = StepPhase.SETTLED,
                    outcome = receipt.outcome ?: StepOutcome.UNKNOWN,
                    failure = receipt.failure ?: step.failure,
                    resultSummary = receipt.resultSummary ?: step.resultSummary,
                    replayed = true,
                )
                receipt != null && receipt.phase == ReceiptPhase.DISPATCHED -> {
                    parked = true
                    step.copy(phase = StepPhase.SETTLED, outcome = StepOutcome.UNKNOWN)
                }
                readOnly -> step.copy(phase = StepPhase.PENDING)
                else -> {
                    parked = true
                    step.copy(phase = StepPhase.SETTLED, outcome = StepOutcome.UNKNOWN)
                }
            }
        }
        return plan.copy(
            steps = steps,
            waitingReason = if (parked) WaitingReason.AWAITING_UNKNOWN_DECISION else null,
            updatedAtMs = nowMs(),
        )
    }

    /**
     * Resolves the step the crash window left [StepOutcome.UNKNOWN] with exactly
     * the three choices ADR 0006 fixes (ticket 18). The engine never picks one
     * itself and never guesses the outcome: the user decides, and the plan then
     * continues from its first unsettled step.
     *
     *  - [UnknownChoice.TREAT_AS_DONE] records the step launched-but-unverifiable
     *    ([StepOutcome.UNVERIFIABLE]) and settles its crash-window receipt; the
     *    tool is never called.
     *  - [UnknownChoice.DROP] abandons the step as [StepOutcome.SKIPPED] and
     *    settles its receipt; the tool is never called.
     *  - [UnknownChoice.RUN_AGAIN] leaves the interrupted step UNKNOWN, settles
     *    its receipt so it leaves the crash window, and appends a **new** step
     *    with a **new** id — and so a new idempotency key — that the receipt
     *    machinery cannot confuse with the interrupted attempt.
     */
    suspend fun resolveUnknown(
        choice: UnknownChoice,
        enabled: Boolean = gate.isEnabled,
    ): PlanResumeResult {
        val decision = gate.runSuspending("orchestrator.resolveUnknown", enabled) {
            resolveUnknownGated(choice)
        }
        return when (decision) {
            AgentDecision.Off -> PlanResumeResult.GateOff
            is AgentDecision.Ran -> decision.value
        }
    }

    private suspend fun resolveUnknownGated(choice: UnknownChoice): PlanResumeResult {
        val plan = currentUnknownPlan() ?: return PlanResumeResult.NothingToResume
        val index = plan.steps.indexOfFirst {
            it.phase == StepPhase.SETTLED && it.outcome == StepOutcome.UNKNOWN
        }
        if (index < 0) return PlanResumeResult.NothingToResume
        val step = plan.steps[index]
        val language = languageOf(plan.objective)

        return when (choice) {
            UnknownChoice.TREAT_AS_DONE -> {
                settleCrashReceipt(plan, step, StepOutcome.UNVERIFIABLE)
                val settled = record(
                    plan, index,
                    phase = StepPhase.SETTLED,
                    outcome = StepOutcome.UNVERIFIABLE,
                    replayed = true,
                ).unpark()
                continueAfterResolution(settled, language, null)
            }
            UnknownChoice.DROP -> {
                settleCrashReceipt(plan, step, StepOutcome.SKIPPED)
                val settled = record(
                    plan, index,
                    phase = StepPhase.ABANDONED,
                    outcome = StepOutcome.SKIPPED,
                    replayed = true,
                ).unpark()
                continueAfterResolution(settled, language, null)
            }
            UnknownChoice.RUN_AGAIN -> {
                settleCrashReceipt(plan, step, StepOutcome.UNKNOWN)
                // A NEW step id, so a NEW idempotency key: the interrupted step is
                // left UNKNOWN and the re-run can never be deduplicated against it.
                val newStep = PlanStep(
                    id = "s${plan.steps.size}r${nowMs()}",
                    toolName = step.toolName,
                    args = step.args,
                    optional = step.optional,
                )
                val appended = plan.copy(
                    steps = plan.steps + newStep,
                    waitingReason = null,
                    updatedAtMs = nowMs(),
                )
                persist(appended)
                continueAfterResolution(appended, language, PlanCommandPhrases.runAgainAdded(language))
            }
        }
    }

    /** The parked plan carrying an UNKNOWN step, read from memory then the store. */
    private fun currentUnknownPlan(): Plan? =
        (_activePlan.value?.takeIf { it.waitingReason == WaitingReason.AWAITING_UNKNOWN_DECISION })
            ?: store.active()
                .filter { it.waitingReason == WaitingReason.AWAITING_UNKNOWN_DECISION }
                .maxByOrNull { it.updatedAtMs }

    /** Continues a resolved plan from its first unsettled step and reports it. */
    private suspend fun continueAfterResolution(
        plan: Plan,
        language: ResponseLanguage,
        notice: String?,
    ): PlanResumeResult {
        val resumed = dispatchAll(plan)
        return PlanResumeResult.Resumed(resumed, PlanPhrases.planReport(resumed, language), notice)
    }

    /**
     * Settles the crash-window receipt for [step] so it leaves
     * [ReceiptPhase.DISPATCHED] and can never park a later resume. Best-effort:
     * when the DISPATCHED write itself never landed there is no receipt to settle,
     * and the step's own UNKNOWN outcome is still the honest record.
     */
    private fun settleCrashReceipt(plan: Plan, step: PlanStep, outcome: StepOutcome) {
        val store = receiptStoreProvider() ?: return
        val key = step.idempotencyKey ?: return
        val existing = store.find(key) ?: return
        if (existing.phase == ReceiptPhase.SETTLED) return
        store.save(
            Receipt(
                idempotencyKey = key,
                planId = plan.id,
                stepId = step.id,
                toolName = step.toolName,
                // The canonical args the key was hashed over are already on the
                // DISPATCHED receipt; reuse them so the settled receipt still
                // describes the same attempt.
                canonicalArgs = existing.canonicalArgs,
                phase = ReceiptPhase.SETTLED,
                dispatchedAtMs = existing.dispatchedAtMs,
                settledAtMs = nowMs(),
                outcome = outcome,
            )
        )
    }

    /** Clears the waiting reason and stamps the plan, persisting the result. */
    private fun Plan.unpark(): Plan {
        val next = copy(waitingReason = null, updatedAtMs = nowMs())
        persist(next)
        return next
    }

    /**
     * Skips one still-pending step by 1-based [ordinal] or by a [reference]
     * matched against the step's tool name (ticket 19's "skip step 2" / "skip the
     * maps one"). A step that already settled cannot be skipped — settled work is
     * never undone — and a reference that names nothing skips nothing.
     */
    fun skipStep(
        ordinal: Int? = null,
        reference: String? = null,
        enabled: Boolean = gate.isEnabled,
    ): PlanSkipResult {
        val decision = gate.run("orchestrator.skip", enabled) { skipGated(ordinal, reference) }
        return when (decision) {
            AgentDecision.Off -> PlanSkipResult.GateOff
            is AgentDecision.Ran -> decision.value
        }
    }

    private fun skipGated(ordinal: Int?, reference: String?): PlanSkipResult {
        val plan = _activePlan.value
            ?: store.active().maxByOrNull { it.updatedAtMs }
            ?: return PlanSkipResult.NoActivePlan
        val language = languageOf(plan.objective)

        val index = if (ordinal != null) {
            ordinal - 1
        } else if (!reference.isNullOrBlank()) {
            // Match on any significant token of the reference against the tool
            // name or its chip label, so "skip the maps one" resolves the step
            // whose label contains "maps". Stopwords and short tokens are ignored.
            val tokens = MemoryText.tokens(MemoryText.fold(reference))
                .map { it.trim('.', ',', '!', '?', '؟', '،') }
                .filter { it.length >= 3 && it !in SKIP_STOPWORDS }
            plan.steps.indexOfFirst { step ->
                if (step.isTerminal) return@indexOfFirst false
                val haystack = MemoryText.fold(step.toolName) + " " +
                    MemoryText.fold(stepChipLabel(step.toolName, language))
                tokens.any { haystack.contains(it) }
            }
        } else {
            -1
        }

        if (index < 0 || index >= plan.steps.size) {
            return if (ordinal != null) {
                PlanSkipResult.Unresolved(PlanCommandPhrases.stepOutOfRange(ordinal, plan.steps.size, language))
            } else {
                PlanSkipResult.Unresolved(
                    PlanCommandPhrases.skipUnresolved(reference.orEmpty(), language),
                )
            }
        }
        val step = plan.steps[index]
        if (step.isTerminal) {
            return PlanSkipResult.AlreadySettled(
                PlanCommandPhrases.skipAlreadySettled(index + 1, language),
            )
        }
        val skipped = record(
            plan, index,
            phase = StepPhase.ABANDONED,
            outcome = StepOutcome.SKIPPED,
        )
        return PlanSkipResult.Skipped(skipped, index + 1)
    }

    // ---- ticket 19: disambiguation (a parked clarification) ----------------

    private val _pendingClarification = MutableStateFlow<PlanPendingClarification?>(null)

    /** The parked disambiguation, if a plan step needs one candidate named. */
    val pendingClarification: StateFlow<PlanPendingClarification?> = _pendingClarification.asStateFlow()

    /**
     * Parks a disambiguation: an argument a step could not resolve to a single
     * value, and the numbered candidates the user picks from. Pure record-keeping
     * — no argument is repaired and the plan is not re-planned here.
     */
    fun parkClarification(
        planId: String,
        argument: String,
        candidateNames: List<String>,
        enabled: Boolean = gate.isEnabled,
    ): PlanPendingClarification? {
        val decision = gate.run("orchestrator.clarify.park", enabled) {
            val pending = PlanPendingClarification(
                planId = planId,
                argument = argument,
                candidates = candidateNames.mapIndexed { index, name ->
                    PlanClarificationCandidate(index + 1, name)
                },
                createdAtMs = nowMs(),
            )
            _pendingClarification.value = pending
            pending
        }
        return (decision as? AgentDecision.Ran)?.value
    }

    /**
     * Resolves the parked disambiguation from a user reply: an ordinal (in either
     * digit set, folded by the parser) or a name that matches exactly one
     * candidate as a substring. The reply resolves against the language-neutral
     * records, so a clarification parked in one language can be answered in the
     * other. A reply that names nothing on the list leaves it parked.
     */
    fun resolveClarification(
        ordinal: Int?,
        name: String?,
        enabled: Boolean = gate.isEnabled,
    ): PlanClarificationResolution {
        val decision = gate.run("orchestrator.clarify.resolve", enabled) {
            val parked = _pendingClarification.value ?: return@run PlanClarificationResolution.NotParked
            val chosen = when {
                ordinal != null -> parked.candidates.firstOrNull { it.ordinal == ordinal }
                !name.isNullOrBlank() -> {
                    val folded = MemoryText.fold(name)
                    val matches = parked.candidates.filter { MemoryText.fold(it.name).contains(folded) }
                    matches.singleOrNull()
                }
                else -> null
            }
            if (chosen == null) {
                PlanClarificationResolution.Unresolved
            } else {
                // The answer was given, so the parked decision is spent.
                _pendingClarification.value = null
                PlanClarificationResolution.Resolved(chosen)
            }
        }
        return when (decision) {
            AgentDecision.Off -> PlanClarificationResolution.GateOff
            is AgentDecision.Ran -> decision.value
        }
    }

    /** The language to answer in, decided by the script of the plan's own words. */
    private fun languageOf(text: String): ResponseLanguage =
        if (MemoryText.looksArabic(text)) ResponseLanguage.ARABIC else ResponseLanguage.ENGLISH

    /**
     * The most recent unfinished, uncancelled plan on disk, or null. Read from the
     * store rather than [activePlan] so a command still resolves after a process
     * death, when the in-memory active plan is null but the records survive.
     */
    private fun mostRecentActive(): Plan? =
        store.active().filterNot { it.cancelled }.maxByOrNull { it.updatedAtMs }

    /**
     * The plan a Plan Command answers from (ticket 19): the in-memory active plan,
     * else the most recent unfinished one on disk. A pure, gated record read — it
     * never waits on the inference permit and never dispatches anything, so a
     * status or outcome answer is served even while the plan is RUNNING.
     */
    fun planForCommand(enabled: Boolean = gate.isEnabled): Plan? {
        val decision = gate.run("orchestrator.read", enabled) {
            _activePlan.value ?: mostRecentActive()
        }
        return (decision as? AgentDecision.Ran)?.value
    }

    // ---- the gated body ----------------------------------------------------

    private suspend fun runGated(objective: String, history: List<EngineMessage>): PlanRunResult {
        // ADR 0001 model gate: the 2B may not plan at all.
        if (!modelAllowsAgentPath()) return PlanRunResult.ModelNotAllowed
        // Nothing to plan with: an empty catalogue could only spend a turn to be
        // told no tool exists.
        if (registry.size == 0) return PlanRunResult.NoPlan

        val language = responseLanguageOf(history)

        // ---- one planning turn, at most one repair (ADR 0001) ----
        var agentTurns = 0
        val first = planningTurn.plan(objective, history, null)
        agentTurns++
        var parsed = if (first == null) PlanParseResult.NoPlan else PlanParser.parse(first, registry)

        // A structural / unknown-tool / invalid-argument failure gets exactly one
        // repair turn. A cap breach is not repairable — a repair would only
        // re-emit the same over-long plan — so it is left terminal.
        if (parsed is PlanParseResult.PlanError &&
            parsed.kind != PlanErrorKind.TOO_MANY_STEPS &&
            agentTurns < Plan.MAX_AGENT_TURNS
        ) {
            val repaired = planningTurn.plan(objective, history, repairInstruction(parsed))
            agentTurns++
            if (repaired != null) parsed = PlanParser.parse(repaired, registry)
        }

        val planned = when (parsed) {
            PlanParseResult.NoPlan -> return PlanRunResult.NoPlan
            is PlanParseResult.PlanError -> return when (parsed.kind) {
                PlanErrorKind.TOO_MANY_STEPS -> PlanRunResult.CapExceeded(
                    cap = "at most ${Plan.MAX_STEPS} steps",
                    sentence = PlanPhrases.capExceeded("at most ${Plan.MAX_STEPS} steps", language),
                )
                else -> PlanRunResult.Rejected(parsed.kind, parsed.detail)
            }
            is PlanParseResult.Planned -> parsed.steps
        }

        // ---- build and persist the validated plan ----
        val now = nowMs()
        val id = store.newId(now)
        val steps = planned.mapIndexed { index, ps ->
            PlanStep(
                id = "s$index",
                toolName = ps.toolName,
                args = ps.args,
                optional = ps.optional,
            )
        }
        var plan = Plan(
            id = id,
            objective = objective,
            steps = steps,
            createdAtMs = now,
            updatedAtMs = now,
            agentTurnCount = agentTurns,
        )
        persist(plan)

        // ---- the mandatory confirmation card (ADR 0001) ----
        if (needsConfirmation(steps)) {
            plan = plan.copy(waitingReason = WaitingReason.AWAITING_CONFIRMATION, updatedAtMs = nowMs())
            persist(plan)
            val decision = confirmations.request(
                toolName = objective,
                language = grantLanguageOf(language),
                fields = confirmationFields(steps, language),
            )
            plan = plan.copy(waitingReason = null, updatedAtMs = nowMs())
            if (decision == ConfirmationDecision.DENY) {
                // Denying the plan cancels it: nothing runs, every step is
                // abandoned as SKIPPED, and the report says so honestly.
                plan = cancel(plan)
                persist(plan)
                return PlanRunResult.Finished(plan, PlanPhrases.planReport(plan, language))
            }
            persist(plan)
        }

        // ---- strictly sequential dispatch ----
        plan = dispatchAll(plan)

        // ---- the report, generated from records; no summarising turn ----
        return PlanRunResult.Finished(plan, PlanPhrases.planReport(plan, language))
    }

    /**
     * Dispatches every step in order, one settling before the next is marked
     * dispatched. Stops early on a non-optional failure, abandoning the rest.
     */
    private suspend fun dispatchAll(plan: Plan): Plan {
        var current = plan
        for (index in current.steps.indices) {
            if (current.cancelled) break
            val step = current.steps[index]
            if (step.isTerminal) continue

            val tool = registry.find(step.toolName)
            if (tool == null) {
                // Validated at parse, so unreachable in practice; settle honestly
                // rather than dispatch a guess, and stop if the step was required.
                current = record(
                    current,
                    index,
                    phase = StepPhase.SETTLED,
                    outcome = StepOutcome.FAILED,
                    failure = FailureKind.MISSING_DEPENDENCY,
                )
                if (!step.optional) {
                    current = abandonRemaining(current, index + 1)
                    break
                }
                continue
            }

            // A switch flipped off mid-plan stops the next dispatch: nothing runs,
            // and the step is left pending (honest — it was never attempted).
            val gateNow = gate.isEnabled
            if (!gateNow) break

            // The step's idempotency key: reused across retries, distinct for a
            // deliberate "run it again" (a new step id). A read-only step never
            // writes a receipt, but computing the key is harmless and keeps the
            // record self-describing.
            val key = step.idempotencyKey
                ?: idempotencyKey(current.id, step.id, tool.name, step.args)

            current = record(current, index, phase = StepPhase.DISPATCHED, idempotencyKey = key)
            val resolution = resolveStep(tool, step, key, current.id)
            current = record(
                current,
                index,
                phase = StepPhase.SETTLED,
                outcome = resolution.outcome,
                failure = resolution.failure,
                summary = resolution.summary,
                replayed = resolution.replayed,
            )

            // A step in the crash window (a DISPATCHED receipt with no settle)
            // parks the plan for the user rather than abandoning the rest: the
            // later steps are left PENDING, not SKIPPED, because nothing about
            // them is decided yet — only the user can resolve the UNKNOWN.
            if (resolution.parkUnknown) {
                current = current.copy(
                    waitingReason = WaitingReason.AWAITING_UNKNOWN_DECISION,
                    updatedAtMs = nowMs(),
                )
                persist(current)
                break
            }

            // A non-optional step that failed or settled unknown stops the plan;
            // an optional one does not (ADR 0006 status rule, spec § cancellation).
            if (!step.optional &&
                (resolution.outcome == StepOutcome.FAILED || resolution.outcome == StepOutcome.UNKNOWN)
            ) {
                current = abandonRemaining(current, index + 1)
                break
            }
        }
        return current
    }

    /**
     * Resolves one step against its action receipt (ticket 17), the deduplication
     * decision made **immediately before** any write is dispatched:
     *
     *  - a read-only tool, or a run with no receipt store wired, degrades to the
     *    plain path — run it (with retry) and settle honestly, writing no receipt;
     *  - a [ReceiptPhase.SETTLED] receipt on file replays its recorded outcome and
     *    never calls the tool again, so a retry or a resumed plan cannot become a
     *    second action;
     *  - a [ReceiptPhase.DISPATCHED] receipt with no settle is the crash window:
     *    the step settles [StepOutcome.UNKNOWN] and parks for the user, never
     *    retried and never guessed;
     *  - no receipt writes the DISPATCHED receipt **first**, calls the tool only
     *    once that write has landed, then replaces the receipt with SETTLED and
     *    the recorded outcome. A write whose DISPATCHED receipt could not land is
     *    failed rather than dispatched, because an action with no receipt behind
     *    it could become a duplicate on the next run.
     */
    private suspend fun resolveStep(
        tool: Tool,
        step: PlanStep,
        key: String,
        planId: String,
    ): StepResolution {
        val store = receiptStoreProvider()
        if (store == null || tool.sideEffect == SideEffect.NONE) {
            return settleExecution(tool, executeWithRetry(tool, step, key, planId))
        }

        return when (val decision = ReceiptGate.decide(store.find(key))) {
            is ReceiptDecision.Replay -> {
                val receipt = decision.receipt
                StepResolution(
                    outcome = receipt.outcome ?: StepOutcome.UNKNOWN,
                    failure = receipt.failure,
                    summary = receipt.resultSummary,
                    payload = receipt.resultPayload,
                    replayed = true,
                )
            }

            is ReceiptDecision.ParkUnknown -> StepResolution(
                outcome = StepOutcome.UNKNOWN,
                parkUnknown = true,
            )

            ReceiptDecision.Dispatch -> {
                val canonical = canonicalArgsJson(step.args)
                val dispatched = Receipt.dispatched(
                    idempotencyKey = key,
                    planId = planId,
                    stepId = step.id,
                    toolName = tool.name,
                    canonicalArgs = canonical,
                    dispatchedAtMs = nowMs(),
                )
                if (!store.save(dispatched)) {
                    return StepResolution(
                        outcome = StepOutcome.FAILED,
                        failure = FailureKind.PLATFORM_ERROR,
                        summary = "the step did not complete",
                    )
                }
                val resolution = settleExecution(tool, executeWithRetry(tool, step, key, planId))
                // Replace the receipt with SETTLED and the recorded outcome. Only
                // a crash between the two writes leaves it DISPATCHED — which is
                // exactly the crash window the next run parks on. A live timeout
                // on a NOT_IDEMPOTENT tool still settles here, as UNKNOWN.
                store.save(
                    Receipt(
                        idempotencyKey = key,
                        planId = planId,
                        stepId = step.id,
                        toolName = tool.name,
                        canonicalArgs = canonical,
                        phase = ReceiptPhase.SETTLED,
                        dispatchedAtMs = dispatched.dispatchedAtMs,
                        settledAtMs = nowMs(),
                        outcome = resolution.outcome,
                        failure = resolution.failure,
                        resultSummary = resolution.summary,
                        resultPayload = resolution.payload,
                    )
                )
                resolution
            }
        }
    }

    /**
     * Runs [tool] once, or up to three times for an [RetrySafety.IDEMPOTENT] tool
     * that failed with a kind whose effect certainly did not land
     * ([RETRYABLE_FAILURES]), with the fixed 500ms-then-2s backoff. A
     * [RetrySafety.NOT_IDEMPOTENT] tool is attempted exactly once.
     *
     * A timeout is not a retryable failure: on an idempotent tool it settles
     * `FAILED` with [FailureKind.TIMEOUT], and on a not-idempotent tool it is an
     * [Execution.Interrupted] — the effect may have landed, so the truth is
     * [StepOutcome.UNKNOWN], never `FAILED` and never retried.
     */
    private suspend fun executeWithRetry(
        tool: Tool,
        step: PlanStep,
        key: String,
        planId: String,
    ): Execution {
        val ctx = ToolContext(
            planId = planId,
            stepId = step.id,
            idempotencyKey = key,
            clock = clock,
            integrations = integrations,
        )
        val idempotent = tool.retrySafety == RetrySafety.IDEMPOTENT
        var attempt = 0
        while (true) {
            when (val tried = attemptOnce(tool, step.args, ctx)) {
                Attempt.TimedOut -> return if (idempotent) {
                    Execution.Returned(failed(FailureKind.TIMEOUT))
                } else {
                    Execution.Interrupted
                }

                is Attempt.Returned -> {
                    val result = tried.result
                    val retryable = idempotent && !result.ok &&
                        result.failure != null && result.failure in RETRYABLE_FAILURES
                    if (retryable && attempt < MAX_RETRIES) {
                        delay(RETRY_BACKOFF_MS[attempt])
                        attempt++
                        continue
                    }
                    return Execution.Returned(result)
                }
            }
        }
    }

    /**
     * One bounded attempt: the tool's own timeout, a thrown error turned into a
     * truthful [FailureKind.PLATFORM_ERROR] value, and an overrun reported as
     * [Attempt.TimedOut] so the caller can apply the retry-safety rule. A
     * [CancellationException] is rethrown — cancelling a plan is not a failure.
     */
    private suspend fun attemptOnce(tool: Tool, args: JsonObject, ctx: ToolContext): Attempt = try {
        // The bound is declared, not inferred from the tool's name: a tool that
        // asks the OS for a permission carries the wait for the answer in
        // [Tool.consentWaitMs], so a user reading a dialog is never timed out.
        Attempt.Returned(withTimeout(tool.timeoutMs + tool.consentWaitMs) { tool.execute(args, ctx) })
    } catch (_: TimeoutCancellationException) {
        Attempt.TimedOut
    } catch (c: CancellationException) {
        throw c
    } catch (_: Throwable) {
        Attempt.Returned(failed(FailureKind.PLATFORM_ERROR))
    }

    /** Turns one [Execution] into the honest [StepResolution] the step settles with. */
    private fun settleExecution(tool: Tool, execution: Execution): StepResolution = when (execution) {
        Execution.Interrupted -> StepResolution(outcome = StepOutcome.UNKNOWN)
        is Execution.Returned -> {
            val settlement = settle(tool, execution.result)
            StepResolution(
                outcome = settlement.outcome,
                failure = settlement.failure,
                summary = execution.result.summary,
                payload = execution.result.payload,
            )
        }
    }

    /** What a step settled to, and whether it parked or replayed. */
    private data class StepResolution(
        val outcome: StepOutcome,
        val failure: FailureKind? = null,
        val summary: String? = null,
        val payload: JsonObject? = null,
        val replayed: Boolean = false,
        val parkUnknown: Boolean = false,
    )

    /** The result of running a tool through the retry loop. */
    private sealed interface Execution {
        data class Returned(val result: ToolResult) : Execution
        /** A timeout on a not-idempotent tool: the effect may have landed. */
        data object Interrupted : Execution
    }

    /** One bounded attempt's outcome, before the retry-safety rule is applied. */
    private sealed interface Attempt {
        data class Returned(val result: ToolResult) : Attempt
        data object TimedOut : Attempt
    }


    // ---- plan transitions --------------------------------------------------

    /**
     * Returns [plan] with the cancel flag set and every unsettled step abandoned
     * as [StepOutcome.SKIPPED]. A dispatched step is left as it is — it is
     * allowed to settle and is never abandoned mid-flight — and settled work is
     * never undone.
     */
    private fun cancel(plan: Plan): Plan {
        val steps = plan.steps.map { step ->
            if (step.phase == StepPhase.PENDING || step.phase == StepPhase.AWAITING_GRANT) {
                step.copy(phase = StepPhase.ABANDONED, outcome = StepOutcome.SKIPPED)
            } else {
                step
            }
        }
        return plan.copy(
            steps = steps,
            cancelled = true,
            waitingReason = null,
            updatedAtMs = nowMs(),
        )
    }

    /** Abandons every non-terminal step from [from] onward as [StepOutcome.SKIPPED]. */
    private fun abandonRemaining(plan: Plan, from: Int): Plan {
        val steps = plan.steps.mapIndexed { index, step ->
            if (index >= from && !step.isTerminal) {
                step.copy(phase = StepPhase.ABANDONED, outcome = StepOutcome.SKIPPED)
            } else {
                step
            }
        }
        return withSteps(plan, steps)
    }

    /** Writes one step's phase/outcome/failure/summary and persists the result. */
    private fun record(
        plan: Plan,
        index: Int,
        phase: StepPhase,
        outcome: StepOutcome? = null,
        failure: FailureKind? = null,
        summary: String? = null,
        idempotencyKey: String? = null,
        replayed: Boolean = false,
    ): Plan {
        val steps = plan.steps.mapIndexed { i, step ->
            if (i != index) step
            else step.copy(
                phase = phase,
                outcome = outcome ?: step.outcome,
                failure = failure ?: step.failure,
                resultSummary = summary ?: step.resultSummary,
                idempotencyKey = idempotencyKey ?: step.idempotencyKey,
                replayed = replayed || step.replayed,
            )
        }
        return withSteps(plan, steps)
    }

    private fun withSteps(plan: Plan, steps: List<PlanStep>): Plan {
        val next = plan.copy(steps = steps, updatedAtMs = nowMs())
        persist(next)
        return next
    }

    /** Saves, publishes the active plan and refreshes the index. */
    private fun persist(plan: Plan) {
        store.save(plan)
        _activePlan.value = plan
        _plans.value = store.all().map { it.summary() }
    }

    // ---- the confirmation card ---------------------------------------------

    /**
     * True when ADR 0001 mandates the heavy card: any plan of two or more steps,
     * or any plan containing a destructive tool (one that reaches outside this
     * app, or whose own policy is to ask). A single read-only / internal step
     * needs no card, matching the single-tool path.
     */
    private fun needsConfirmation(steps: List<PlanStep>): Boolean {
        if (steps.size >= 2) return true
        return steps.any { step ->
            val tool = registry.find(step.toolName)
            tool != null && (tool.sideEffect == SideEffect.EXTERNAL || tool.confirmation != ConfirmationPolicy.NEVER)
        }
    }

    /**
     * One resolved field per step, in order: the ordinal and the honest step
     * label as the field label, and the concrete argument values as the field
     * value. The values come from the validated arguments, so the card shows
     * what will actually run — never a placeholder (ADR 0001, ADR 0005).
     */
    private fun confirmationFields(steps: List<PlanStep>, language: ResponseLanguage): List<ResolvedField> =
        steps.mapIndexed { index, step ->
            ResolvedField(
                label = "${index + 1}. ${stepChipLabel(step.toolName, language)}",
                value = PlanPhrases.stepArgsLine(step.args, language),
            )
        }

    private fun failed(kind: FailureKind) = ToolResult(
        ok = false,
        payload = JsonObject(emptyMap()),
        summary = "the step did not complete",
        failure = kind,
    )

    /**
     * The single repair instruction for a planning turn that failed to validate:
     * it names the specific problem and asks for the corrected whole-plan object
     * only. English, like every model instruction; the user-facing sentences are
     * elsewhere and bilingual.
     */
    private fun repairInstruction(error: PlanParseResult.PlanError): String =
        "That plan could not be used (${error.detail}). Emit exactly one corrected " +
            "whole-plan object inside the frame and nothing else: " +
            "{\"steps\":[{\"name\":\"<tool from TOOLS>\",\"args\":{...},\"optional\":false}]}. " +
            "Use only tools listed under TOOLS and supply every required argument."

    private fun grantLanguageOf(language: ResponseLanguage): GrantLanguage =
        if (language == ResponseLanguage.ARABIC) GrantLanguage.ARABIC else GrantLanguage.ENGLISH

    private companion object {
        /**
         * The failure kinds whose effect certainly did not land, so an idempotent
         * tool may be retried: a platform error before the hand-off and a
         * permission denial found on re-check. Nothing else is auto-retried.
         */
        val RETRYABLE_FAILURES = setOf(FailureKind.PLATFORM_ERROR, FailureKind.PERMISSION_DENIED)

        /** An idempotent tool is retried up to two times (three attempts total). */
        const val MAX_RETRIES = 2

        /** Fixed backoff before the first and second retry. */
        val RETRY_BACKOFF_MS = longArrayOf(500L, 2_000L)

        /**
         * Folded stopwords ignored when a skip names a step by reference rather
         * than by ordinal, so "skip the maps one" matches on "maps" and not on the
         * decoration around it. Both languages, since a reference may be either.
         */
        val SKIP_STOPWORDS = setOf(
            "the", "one", "step", "that", "this", "please", "you", "and",
            "الخطوة", "خطوة", "الواحد", "واحد", "هذا", "هذه", "من", "فضلك", "يا",
        )
    }
}
