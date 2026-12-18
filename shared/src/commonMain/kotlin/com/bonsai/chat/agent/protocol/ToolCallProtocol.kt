package com.bonsai.chat.agent.protocol

import com.bonsai.chat.engine.TurnParams
import com.bonsai.chat.thinking.ReasoningLevel

/**
 * The two sentinels that frame one Tool Call.
 *
 * Chosen so they cannot collide with prose, with JSON syntax or with the
 * model's own chat-template markers, and built from parts so the literals never
 * look like markup in source.
 */
object ToolCallFrame {
    const val OPENER: String = "<<TOOL" + ">>"
    const val CLOSER: String = "<<END" + ">>"
}

/**
 * The fixed parameters of an Agent Turn.
 *
 * An Agent Turn does **not** inherit from the Reasoning Level: a tool call is a
 * structured request, so sampling only invents arguments and a chain of thought
 * only spends tokens the parser would have to discard. Everything here is
 * greedy, Thinking Mode is off, and the token cap is the one the reliability
 * spike measured against (the longest observed turn was 240 tokens).
 *
 * The assistant prefix is the app's own **pre-closed** think block, not the
 * frame opener. That deviation from the spec's literal `assistantPrefix =
 * "<<TOOL>>\n"` is the measured decision recorded in
 * `docs/adr/0001-prompt-level-tool-call-protocol.md`: with the opener prefilled
 * the model cannot express "no tool needed" — every no-tool request on the 4B
 * and the 9B produced a valid bogus tool call — whereas with the pre-closed
 * think block the frame is still opened on every tool request and frame-on-no-tool
 * falls to zero. Do not "fix" this back to the opener.
 */
object AgentTurnParams {

    /** The token cap one Agent Turn may spend; the spike measured 240 as the longest turn. */
    const val MAX_TOKENS: Int = 384

    /**
     * The pre-closed think block the app already uses for Quick, reused here so
     * the model opens the frame itself and a request needing no tool can still
     * be answered in prose.
     */
    fun assistantPrefix(): String = ReasoningLevel.QUICK.assistantPrefix()

    /** `<<END>>` plus the template end-of-turn markers the Reasoning Level already uses. */
    fun stopTags(): List<String> = listOf(ToolCallFrame.CLOSER) + ReasoningLevel.QUICK.stopTags()

    /** The parameters every Agent Turn is run with. */
    fun params(): TurnParams = TurnParams(
        temperature = 0.0f,
        topP = 1.0f,
        topK = 1,
        minP = 0f,
        presencePenalty = 0f,
        repeatPenalty = 1.0f,
        repeatLastN = 64,
        maxTokens = MAX_TOKENS,
        stopTags = stopTags(),
        assistantPrefix = assistantPrefix(),
    )
}

/**
 * The system prompt of an Agent Turn is built by the Context Assembler
 * (`agent/context/ContextAssembler.kt`), the single prompt builder for both the
 * plain and agent paths (ticket 23). It renders the same order this protocol
 * fixes — role, frame contract, no-tool rule, tool catalogue, then the variable
 * agent blocks — inside a deterministic budget. The frame is described there,
 * never prefilled, which is what keeps "no tool needed" expressible.
 */
