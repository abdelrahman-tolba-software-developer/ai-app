package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.stepSentence
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Every user-facing sentence the plan engine produces — the report, its count
 * line, and the plan card's status and phase labels — in English and Arabic at
 * parity.
 *
 * These are **generated from records, never written by the model** (ADR 0006):
 * the report is [planReport] over the persisted steps, and the per-step sentence
 * is the same pure [stepSentence] the single-tool turn already uses, so an
 * unverifiable hand-off can no more claim completion here than it can there.
 * There is deliberately no summarising function that takes a plan and asks a
 * model to narrate it.
 *
 * Each function is a pure lookup on [ResponseLanguage]; `PlanPhrasesParityTest`
 * holds the one-to-one table that pins every string below to its two literals,
 * so a new sentence that forgets its Arabic fails there rather than silently
 * falling back to English.
 */
object PlanPhrases {

    // ---- the report --------------------------------------------------------

    /**
     * The completion report: a count line followed by one honest sentence per
     * step, in order. Assembled entirely from the persisted [Plan] — the model
     * never writes a word of it, and no summarising Agent Turn exists.
     *
     * A step that never settled (an abandoned or cancelled step) reports as
     * [StepOutcome.SKIPPED], so the report never leaves a line blank and never
     * implies a step ran when it did not.
     */
    fun planReport(plan: Plan, language: ResponseLanguage = ResponseLanguage.ENGLISH): String {
        val lines = buildList {
            add(countLine(plan.steps, language))
            plan.steps.forEachIndexed { index, step ->
                add("${index + 1}. ${stepSentence(step.toolName, step.outcome ?: StepOutcome.SKIPPED, step.failure, language)}")
            }
        }
        return lines.joinToString("\n")
    }

    /**
     * The count line that leads the report — the spec's canonical example is
     * "3 steps: 1 confirmed, 1 opened but unverifiable, 1 not attempted". Only
     * non-zero buckets are named, in a fixed order, so the line reads the same
     * for the same outcomes every time.
     */
    fun countLine(steps: List<PlanStep>, language: ResponseLanguage = ResponseLanguage.ENGLISH): String {
        val total = steps.size
        val head = "$total ${stepsWord(total, language)}"
        val buckets = ReportBucket.entries.mapNotNull { bucket ->
            val count = steps.count { bucket.matches(it.outcome) }
            if (count == 0) null else "$count ${bucketLabel(bucket, language)}"
        }
        return if (buckets.isEmpty()) head else "$head: ${buckets.joinToString(", ")}"
    }

    /**
     * The resolved-argument line one step shows on the mandatory plan
     * confirmation card: `key: value` pairs in the step's own argument order,
     * joined. The values are the concrete ones the step will use — never a
     * placeholder (ADR 0001) — because they come from the validated arguments.
     */
    fun stepArgsLine(args: JsonObject, language: ResponseLanguage = ResponseLanguage.ENGLISH): String {
        if (args.isEmpty()) return noArguments(language)
        return args.entries.joinToString(", ") { (key, value) -> "$key: ${render(value)}" }
    }

    // ---- the plan card -----------------------------------------------------

    /** The card's title, above the objective the user asked for. */
    fun cardHeading(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "Your plan"
        ResponseLanguage.ARABIC -> "خطتك"
    }

    /** The label above the ordered step list on the card. */
    fun stepsHeader(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "Steps"
        ResponseLanguage.ARABIC -> "الخطوات"
    }

    /** The label above the report once the plan has finished. */
    fun reportHeader(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "What happened"
        ResponseLanguage.ARABIC -> "ما الذي حدث"
    }

    /** The button that stops a live plan; it abandons every pending step. */
    fun cancelLabel(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "Cancel plan"
        ResponseLanguage.ARABIC -> "إلغاء الخطة"
    }

    /** The one-line status the card shows as a badge, per [PlanStatus]. */
    fun statusLabel(status: PlanStatus, language: ResponseLanguage): String = when (status) {
        PlanStatus.PENDING -> when (language) {
            ResponseLanguage.ENGLISH -> "Pending"
            ResponseLanguage.ARABIC -> "قيد الانتظار"
        }
        PlanStatus.RUNNING -> when (language) {
            ResponseLanguage.ENGLISH -> "Running"
            ResponseLanguage.ARABIC -> "جارٍ التنفيذ"
        }
        PlanStatus.WAITING_FOR_USER -> when (language) {
            ResponseLanguage.ENGLISH -> "Waiting for you"
            ResponseLanguage.ARABIC -> "بانتظارك"
        }
        PlanStatus.COMPLETED -> when (language) {
            ResponseLanguage.ENGLISH -> "Completed"
            ResponseLanguage.ARABIC -> "مكتملة"
        }
        PlanStatus.FAILED -> when (language) {
            ResponseLanguage.ENGLISH -> "Failed"
            ResponseLanguage.ARABIC -> "فشلت"
        }
        PlanStatus.CANCELLED -> when (language) {
            ResponseLanguage.ENGLISH -> "Cancelled"
            ResponseLanguage.ARABIC -> "أُلغيت"
        }
    }

    /** The small per-step lifecycle word, per [StepPhase]. */
    fun phaseLabel(phase: StepPhase, language: ResponseLanguage): String = when (phase) {
        StepPhase.PENDING -> when (language) {
            ResponseLanguage.ENGLISH -> "Pending"
            ResponseLanguage.ARABIC -> "قيد الانتظار"
        }
        StepPhase.AWAITING_GRANT -> when (language) {
            ResponseLanguage.ENGLISH -> "Needs approval"
            ResponseLanguage.ARABIC -> "بحاجة إلى موافقة"
        }
        StepPhase.DISPATCHED -> when (language) {
            ResponseLanguage.ENGLISH -> "Running"
            ResponseLanguage.ARABIC -> "جارٍ التنفيذ"
        }
        StepPhase.SETTLED -> when (language) {
            ResponseLanguage.ENGLISH -> "Done"
            ResponseLanguage.ARABIC -> "تم"
        }
        StepPhase.ABANDONED -> when (language) {
            ResponseLanguage.ENGLISH -> "Skipped"
            ResponseLanguage.ARABIC -> "تُخطّيت"
        }
    }

    /**
     * The plain explanation the ticket requires when a hard cap is exceeded —
     * at most 12 steps, 6 Agent Turns or 2 re-plans. It names the cap that was
     * hit and never blames the user or exposes an internal count.
     */
    fun capExceeded(cap: String, language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH ->
            "That plan is bigger than I can safely run ($cap), so I didn't start it."
        ResponseLanguage.ARABIC ->
            "هذه الخطة أكبر مما أستطيع تنفيذه بأمان ($cap)، لذا لم أبدأها."
    }

    /**
     * The honest sentence spoken when a step opens another application but the
     * microphone is live (spec § Voice interaction, ADR 0003): a dictation must
     * not have another app switched in over it, so the plan parks at
     * [WaitingReason.AWAITING_FOREGROUND] and says it is waiting for the
     * foreground. It is neither a failure nor a silent skip — nothing was
     * dispatched, and the sentence says so without blaming the user.
     */
    fun awaitingForeground(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH ->
            "That step opens another app, so I'm waiting until you're done speaking before I run it."
        ResponseLanguage.ARABIC ->
            "هذه الخطوة تفتح تطبيقًا آخر، لذا سأنتظر حتى تنتهي من الحديث قبل أن أنفّذها."
    }

    // ---- internals ---------------------------------------------------------

    /** The count-noun, kept simple and honest in both languages. */
    private fun stepsWord(total: Int, language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> if (total == 1) "step" else "steps"
        ResponseLanguage.ARABIC -> if (total == 1) "خطوة" else "خطوات"
    }

    private fun noArguments(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "no arguments"
        ResponseLanguage.ARABIC -> "بلا وسائط"
    }

    private fun bucketLabel(bucket: ReportBucket, language: ResponseLanguage): String =
        when (bucket) {
            ReportBucket.CONFIRMED -> when (language) {
                ResponseLanguage.ENGLISH -> "confirmed"
                ResponseLanguage.ARABIC -> "مؤكدة"
            }
            ReportBucket.REPORTED_DONE -> when (language) {
                ResponseLanguage.ENGLISH -> "reported done"
                ResponseLanguage.ARABIC -> "أُفيد بإنجازها"
            }
            ReportBucket.OPENED_UNVERIFIABLE -> when (language) {
                ResponseLanguage.ENGLISH -> "opened but unverifiable"
                ResponseLanguage.ARABIC -> "فُتحت لكن لا يمكن التحقق"
            }
            ReportBucket.PREPARED -> when (language) {
                ResponseLanguage.ENGLISH -> "prepared"
                ResponseLanguage.ARABIC -> "مُجهّزة"
            }
            ReportBucket.FAILED -> when (language) {
                ResponseLanguage.ENGLISH -> "failed"
                ResponseLanguage.ARABIC -> "فشلت"
            }
            ReportBucket.UNKNOWN -> when (language) {
                ResponseLanguage.ENGLISH -> "unknown"
                ResponseLanguage.ARABIC -> "غير معروفة"
            }
            ReportBucket.NOT_ATTEMPTED -> when (language) {
                ResponseLanguage.ENGLISH -> "not attempted"
                ResponseLanguage.ARABIC -> "لم تُحاول"
            }
        }

    /**
     * The report's outcome buckets, in the fixed order the count line names them.
     * A step with no recorded outcome counts as not attempted, so an unsettled
     * step is never reported as though it had run.
     */
    private enum class ReportBucket {
        CONFIRMED,
        REPORTED_DONE,
        OPENED_UNVERIFIABLE,
        PREPARED,
        FAILED,
        UNKNOWN,
        NOT_ATTEMPTED,
        ;

        fun matches(outcome: StepOutcome?): Boolean = when (this) {
            CONFIRMED -> outcome == StepOutcome.VERIFIED
            REPORTED_DONE -> outcome == StepOutcome.COMPLETED
            OPENED_UNVERIFIABLE -> outcome == StepOutcome.LAUNCHED || outcome == StepOutcome.UNVERIFIABLE
            PREPARED -> outcome == StepOutcome.PREPARED
            FAILED -> outcome == StepOutcome.FAILED
            UNKNOWN -> outcome == StepOutcome.UNKNOWN
            NOT_ATTEMPTED -> outcome == StepOutcome.SKIPPED || outcome == null
        }
    }

    /** Renders one argument value: a string verbatim, a list joined, else its JSON. */
    private fun render(element: JsonElement): String = when (element) {
        is JsonPrimitive -> element.contentOrNull ?: element.toString()
        is JsonArray -> element.joinToString(", ") { render(it) }
        is JsonObject -> element.toString()
    }
}
