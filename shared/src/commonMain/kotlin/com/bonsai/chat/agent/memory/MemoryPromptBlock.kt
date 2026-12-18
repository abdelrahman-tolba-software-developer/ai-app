package com.bonsai.chat.agent.memory

import com.bonsai.chat.agent.AgentPreTurnHook
import com.bonsai.chat.agent.AgentPromptBlock
import com.bonsai.chat.agent.context.ContextBudget

/**
 * The memory block: the facts the assistant carries into a turn, rendered from
 * [MemoryStore.live] through [MemoryRetrieval] and never from chat.
 *
 * It is registered on [AgentGate] like every other agent prompt block, so with
 * the assistant off it is not asked to render at all — the gate returns an empty
 * block list, and nothing about the user reaches the prompt. When it does render
 * the Agent Turn routes it to the Context Assembler's `memoryBlock` seam (its
 * text starts with [HEADER], not the plan block's sentinel), so it is sized and
 * evicted by the same deterministic ladder as the catalogue and the plan state
 * block: capped at [ContextBudget.MEMORY_CAP], shrunk toward
 * [ContextBudget.MEMORY_FLOOR] before history is touched, and never able to push
 * a prompt through the context ceiling.
 *
 * The class is also an [AgentPreTurnHook]: the gate runs [onUserTurn] with the
 * turn's text before it asks for [render], so retrieval ranks against what the
 * user actually just said. That is what lets a later turn such as "message my
 * manager" pull the stored manager and preference items into the block, so a
 * phone action can resolve without a contact search by name.
 *
 * Nothing here is model-written. The chrome — the sentinel header and the one
 * instruction line — is English, matching the assembler's protocol header and
 * the plan state block, because it is agent prompt content rather than a
 * user-facing sentence; the item lines are the user's own stored text, verbatim,
 * in whichever language they saved it.
 */
class MemoryPromptBlock(
    private val store: MemoryStore,
    /**
     * The memory block's share of the Context Budget the render is packed to.
     * Defaults to the assembler's cap; the assembler shrinks further under
     * pressure, so this is the ceiling the block aims at, not a guarantee it is
     * sent whole.
     */
    private val tokenBudget: Int = ContextBudget.MEMORY_CAP,
) : AgentPromptBlock, AgentPreTurnHook {

    override val id: String = ID

    /**
     * The text of the turn being assembled, captured by the pre-turn pass. The
     * gate runs [onUserTurn] then [render] on the same turn, so this is written
     * and read in sequence rather than across threads.
     */
    private var turnText: String = ""

    /** Records the turn's text so [render] ranks against it. Runs before render. */
    override suspend fun onUserTurn(userText: String) {
        turnText = userText
    }

    override suspend fun render(): String? {
        val live = store.live()
        if (live.isEmpty()) return null
        // An empty query still yields the always-included profile baseline, so
        // the highest-importance facts about the user are in every on-state turn.
        val ranked = MemoryRetrieval.rank(turnText, live)
        if (ranked.isEmpty()) return null

        val preamble = HEADER + "\n" + INSTRUCTION
        var used = ContextBudget.estimateTokens(preamble)
        val lines = mutableListOf<String>()
        for (item in ranked) {
            val line = "- " + item.text
            // +1 for the newline the joined block adds, matching the assembler's
            // own line-boundary shrink so the two agree on what fits.
            val cost = ContextBudget.estimateTokens(line) + 1
            if (used + cost > tokenBudget && lines.isNotEmpty()) break
            lines += line
            used += cost
        }
        if (lines.isEmpty()) return null
        return (preamble + "\n" + lines.joinToString("\n")).trimEnd()
    }

    companion object {
        /** Stable id, so a test can assert which blocks a prompt carried. */
        const val ID: String = "memory"

        /**
         * The sentinel header every rendered block starts with. It is not the
         * plan block's `PLAN STATE`, which is what routes this block to the
         * assembler's memory seam rather than its plan-state seam.
         */
        const val HEADER: String = "MEMORY"

        /**
         * The one instruction line. It tells the model to use the facts only
         * when relevant and never to invent one, which is the honesty contract
         * the rest of the agent layer holds: what is not stored is not claimed.
         */
        const val INSTRUCTION: String =
            "What you already know about the user, which they asked you to remember. " +
                "Use a fact only when it is relevant, and never state a detail that is not listed here."
    }
}
