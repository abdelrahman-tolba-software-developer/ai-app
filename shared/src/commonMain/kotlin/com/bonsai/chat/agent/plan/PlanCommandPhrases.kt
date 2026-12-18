package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.stepChipLabel
import com.bonsai.chat.agent.stepSentence

/**
 * Every user-facing sentence the **plan command** path and the **resume** path
 * produce (tickets 18 and 19), in English and Arabic at parity.
 *
 * Like [PlanPhrases] these are generated from persisted records, never written
 * by a model and never preceded by a summarising turn (ADR 0006): a status or
 * outcome answer is a pure read of the [Plan] and its steps' outcomes, and the
 * unknown-decision offer is the same three-way choice ADR 0006 fixes — treat as
 * done, run again, drop — rendered in the language the user wrote in.
 *
 * This object is kept separate from [PlanPhrases] so the report/card sentences
 * ticket 16 pinned stay untouched; `PlanCommandPhrasesParityTest` holds the
 * one-to-one table for everything below, exactly as `PlanPhrasesParityTest`
 * does for the report.
 */
object PlanCommandPhrases {

    // ---- ticket 18: the unknown-decision offer -----------------------------

    /**
     * The three-way offer for a step whose outcome is [StepOutcome.UNKNOWN] —
     * the crash window (ADR 0006). It enumerates exactly the three
     * [UnknownChoice] values, in a fixed order, and never resolves the step in
     * either direction: the user decides.
     */
    fun unknownDecisionPrompt(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH ->
            "The app was interrupted while a step was running, so I don't know whether it took " +
                "effect. I won't guess — tell me what to do:\n" +
                "1. ${choiceLabel(UnknownChoice.TREAT_AS_DONE, language)}\n" +
                "2. ${choiceLabel(UnknownChoice.RUN_AGAIN, language)}\n" +
                "3. ${choiceLabel(UnknownChoice.DROP, language)}"
        ResponseLanguage.ARABIC ->
            "توقف التطبيق أثناء تنفيذ إحدى الخطوات، لذا لا أعرف ما إذا كانت قد تمت. " +
                "لن أخمّن — أخبرني بما يجب فعله:\n" +
                "1. ${choiceLabel(UnknownChoice.TREAT_AS_DONE, language)}\n" +
                "2. ${choiceLabel(UnknownChoice.RUN_AGAIN, language)}\n" +
                "3. ${choiceLabel(UnknownChoice.DROP, language)}"
    }

    /** The short label of one [UnknownChoice], used by the offer and the buttons. */
    fun choiceLabel(choice: UnknownChoice, language: ResponseLanguage): String = when (choice) {
        UnknownChoice.TREAT_AS_DONE -> when (language) {
            ResponseLanguage.ENGLISH -> "Treat it as done"
            ResponseLanguage.ARABIC -> "اعتبرها منجزة"
        }
        UnknownChoice.RUN_AGAIN -> when (language) {
            ResponseLanguage.ENGLISH -> "Run it again"
            ResponseLanguage.ARABIC -> "نفّذها مرة أخرى"
        }
        UnknownChoice.DROP -> when (language) {
            ResponseLanguage.ENGLISH -> "Drop it"
            ResponseLanguage.ARABIC -> "تجاهلها"
        }
    }

    /** The honest line after a "run it again": a fresh step was added and will run. */
    fun runAgainAdded(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH ->
            "I left the interrupted step as unknown and added a fresh one to run again."
        ResponseLanguage.ARABIC ->
            "تركت الخطوة المقطوعة كغير معروفة وأضفت خطوة جديدة لإعادة التنفيذ."
    }

    // ---- ticket 19: status, outcome, cancel, skip --------------------------

    /**
     * The status answer: the plan's own status line plus one honest line per
     * step, each rendered from the step's records — the outcome sentence for a
     * settled or abandoned step, the phase label for one still in flight. Never
     * from chat history and never from the model.
     */
    fun statusAnswer(plan: Plan, language: ResponseLanguage): String {
        val heading = when (language) {
            ResponseLanguage.ENGLISH -> "Here's where your plan stands — ${PlanPhrases.statusLabel(plan.status, language)}:"
            ResponseLanguage.ARABIC -> "إليك وضع خطتك — ${PlanPhrases.statusLabel(plan.status, language)}:"
        }
        val lines = plan.steps.mapIndexed { index, step ->
            "${index + 1}. " + stepLine(step, language)
        }
        return (listOf(heading) + lines).joinToString("\n")
    }

    /**
     * The outcome-query answer. When [ordinal] names a step (1-based) the answer
     * is that step's recorded outcome; otherwise every settled step is reported,
     * in order. Both are pure reads of the persisted records.
     */
    fun outcomeAnswer(plan: Plan, ordinal: Int?, language: ResponseLanguage): String {
        if (ordinal != null) {
            val step = plan.steps.getOrNull(ordinal - 1)
                ?: return stepOutOfRange(ordinal, plan.steps.size, language)
            return if (step.phase == StepPhase.SETTLED || step.phase == StepPhase.ABANDONED) {
                stepSentence(step.toolName, step.outcome ?: StepOutcome.SKIPPED, step.failure, language)
            } else {
                stepNotFinished(ordinal, language)
            }
        }
        val settled = plan.steps.filter { it.phase == StepPhase.SETTLED || it.phase == StepPhase.ABANDONED }
        if (settled.isEmpty()) return nothingRunYet(language)
        return settled.joinToString("\n") { step ->
            stepSentence(step.toolName, step.outcome ?: StepOutcome.SKIPPED, step.failure, language)
        }
    }

    /** The honest line when a continue/resume found no unfinished plan. */
    fun noActivePlan(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "There's no plan in progress right now, so there's nothing to continue."
        ResponseLanguage.ARABIC -> "لا توجد خطة قيد التنفيذ حاليًا، لذلك لا يوجد ما أواصله."
    }

    /** The honest line when an outcome query named a step that has not finished. */
    fun stepNotFinished(ordinal: Int, language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "Step $ordinal hasn't finished yet, so there's nothing to report about it."
        ResponseLanguage.ARABIC -> "الخطوة $ordinal لم تنتهِ بعد، لذلك لا يوجد ما أُفيد به عنها."
    }

    /** The honest line when an outcome query named a step that does not exist. */
    fun stepOutOfRange(ordinal: Int, total: Int, language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "There's no step $ordinal — this plan has $total."
        ResponseLanguage.ARABIC -> "لا توجد خطوة برقم $ordinal — هذه الخطة تحتوي على $total خطوات."
    }

    /** The honest line when an outcome query found nothing settled to report. */
    fun nothingRunYet(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "No step has run yet, so there's nothing to report."
        ResponseLanguage.ARABIC -> "لم تُنفَّذ أي خطوة بعد، لذلك لا يوجد ما أُفيد به."
    }

    /**
     * The honest line when a skip named a step that could not be found, so
     * nothing was skipped. [reference] is the user's own wording, quoted back.
     */
    fun skipUnresolved(reference: String, language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH ->
            "I couldn't find a step matching \"$reference\", so nothing was skipped."
        ResponseLanguage.ARABIC ->
            "لم أجد خطوة تطابق «$reference»، لذلك لم يتم تخطّي أي خطوة."
    }

    /** The honest line when a skip named a step that has already settled. */
    fun skipAlreadySettled(ordinal: Int, language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "Step $ordinal already finished, so it can't be skipped."
        ResponseLanguage.ARABIC -> "الخطوة $ordinal انتهت بالفعل، لذلك لا يمكن تخطّيها."
    }

    // ---- ticket 19: disambiguation -----------------------------------------

    /**
     * The numbered clarification list a disambiguation parks, in the language
     * the user wrote in. The ordinals are language-neutral records, so a
     * clarification started in one language can be answered in the other.
     */
    fun clarificationChoices(
        argument: String,
        candidates: List<PlanClarificationCandidate>,
        language: ResponseLanguage,
    ): String {
        val numbered = candidates.joinToString("\n") { "${it.ordinal}. ${it.name}" }
        return when (language) {
            ResponseLanguage.ENGLISH ->
                "I need one detail before I continue: $argument. Reply with a number or a name:\n$numbered"
            ResponseLanguage.ARABIC ->
                "أحتاج إلى تفصيل واحد قبل أن أواصل: $argument. ردّ برقم أو باسم:\n$numbered"
        }
    }

    /** The honest line confirming which candidate a disambiguation resolved to. */
    fun clarificationResolved(name: String, language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "Got it — I'll use \"$name\"."
        ResponseLanguage.ARABIC -> "تمام — سأستخدم «$name»."
    }

    /** The honest line when a disambiguation named nothing on the parked list. */
    fun clarificationUnresolved(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH ->
            "That doesn't name one of the choices, so nothing was picked. Reply with one of the numbers."
        ResponseLanguage.ARABIC ->
            "هذا لا يطابق أيًا من الخيارات، لذلك لم يتم اختيار شيء. ردّ بأحد الأرقام."
    }

    // ---- internals ---------------------------------------------------------

    private fun stepLine(step: PlanStep, language: ResponseLanguage): String {
        val label = stepChipLabel(step.toolName, language)
        return if (step.phase == StepPhase.SETTLED || step.phase == StepPhase.ABANDONED) {
            stepSentence(step.toolName, step.outcome ?: StepOutcome.SKIPPED, step.failure, language)
        } else {
            "$label — ${PlanPhrases.phaseLabel(step.phase, language)}"
        }
    }
}
