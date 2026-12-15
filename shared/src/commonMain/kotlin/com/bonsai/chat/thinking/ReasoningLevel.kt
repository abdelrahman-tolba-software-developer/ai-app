package com.bonsai.chat.thinking

import com.bonsai.chat.engine.TurnParams
import kotlinx.serialization.Serializable

/**
 * Special delimiters used between the reasoning trace and the final answer.
 * Built from parts so the literals never look like markup tags in source.
 */
object CotTags {
    private const val LT = "<"
    private const val GT = ">"
    private const val PIPE = "|"

    /** Closes the chain-of-thought section (fallback prompt mode). */
    val THINK_CLOSE = PIPE.wrap("endthink")

    /** Template-native end-of-turn markers observed on stop. */
    val TURN_END = PIPE.wrap("end")
    val EOT_ID = PIPE.wrap("eot_id")

    /** Prompt token that opens the thinking section (fallback mode only). */
    val THINK_OPEN = PIPE.wrap("think")

    private fun String.wrap(inner: String): String =
        LT + this + inner + this + GT
}

/**
 * Multi-level reasoning depth (requirement #5). Each level maps to concrete
 * token budgets, a wall-clock cap and whether the chain-of-thought section
 * is produced. MTP knobs are no-ops until the PrismML fork build is enabled
 * (native/PIN.md).
 */
@Serializable
enum class ReasoningLevel(
    val thinkingEnabled: Boolean,
    val thinkingBudgetTokens: Int,
    val answerBudgetTokens: Int,
    val wallClockSeconds: Int,
    val mtpDraftNMax: Int,
) {
    /** No chain-of-thought: answer directly, lowest latency. */
    QUICK(thinkingEnabled = false, thinkingBudgetTokens = 0, answerBudgetTokens = 512, wallClockSeconds = 15, mtpDraftNMax = 0),

    /** Default: moderate thinking trace. */
    STANDARD(thinkingEnabled = true, thinkingBudgetTokens = 1024, answerBudgetTokens = 1024, wallClockSeconds = 45, mtpDraftNMax = 2),

    /** Long reasoning for harder questions. */
    EXTENDED(thinkingEnabled = true, thinkingBudgetTokens = 4096, answerBudgetTokens = 2048, wallClockSeconds = 120, mtpDraftNMax = 2),

    /** Maximum depth; guarded by a battery check at the call site. */
    DEEP(thinkingEnabled = true, thinkingBudgetTokens = 8192, answerBudgetTokens = 4096, wallClockSeconds = 300, mtpDraftNMax = 3);

    /** Reference Bonsai sampling (model card); Quick runs low-temp greedy-ish. */
    fun toTurnParams(): TurnParams = when (this) {
        QUICK -> TurnParams(
            temperature = 0.2f, topP = 0.9f, topK = 40, minP = 0f,
            presencePenalty = 0f, repeatPenalty = 1.0f, repeatLastN = 64,
            maxTokens = answerBudgetTokens, stopTags = stopTags(),
        )
        else -> TurnParams(
            temperature = 1.0f, topP = 0.95f, topK = 20, minP = 0f,
            presencePenalty = 1.0f, repeatPenalty = 1.0f, repeatLastN = 64,
            maxTokens = thinkingBudgetTokens + answerBudgetTokens,
            stopTags = stopTags(),
        )
    }

    fun stopTags(): List<String> = listOf(
        CotTags.THINK_CLOSE,
        CotTags.TURN_END,
        CotTags.EOT_ID,
        "\n\nuser",
        "\n\nassistant",
    )

    companion object {
        fun of(value: String): ReasoningLevel =
            entries.firstOrNull { it.name == value } ?: STANDARD
    }
}
