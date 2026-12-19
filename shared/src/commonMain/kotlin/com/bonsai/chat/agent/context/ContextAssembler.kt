package com.bonsai.chat.agent.context

import com.bonsai.chat.agent.calendar.IsoDateTime
import com.bonsai.chat.agent.protocol.ToolCallFrame
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage

/**
 * The single prompt builder for both the plain chat turn and the Agent Turn.
 *
 * ## Pass-through mode (gate off)
 *
 * Reproduces today's plain prompt byte-for-byte: the system message is
 * `"You are Bonsai, a helpful on-device assistant."` followed by any RAG
 * augmentation block, and history is the conversation's messages unchanged.
 * No tool catalogue, memory block or plan state block is allocated, rendered
 * or accounted for (ADR 0004 § Gate).
 *
 * ## Agent mode (gate on)
 *
 * Builds the Agent Turn system prompt in the fixed order that keeps the stable
 * prefix stable for KV-cache reuse:
 *
 * 1. **Role** — "You are Bonsai, a helpful on-device assistant."
 * 2. **Frame contract** — the exact output frame description
 * 3. **No-tool rule** — "If no tool is needed, answer normally…"
 * 4. **Discretion rule** — search only when needed, never leak private data
 * 5. **Current time** — the one line that changes every turn, so it sits after
 *    everything reusable and before everything the model acts on
 * 6. **Tool catalogue** — budget-truncated by relevance
 * 7. **Variable blocks** — memory block, plan state block, RAG augmentation
 *
 * All blocks are capped against the loaded context window with a held-back
 * safety margin. When the total exceeds the budget, eviction is deterministic:
 * catalogue truncation → memory shrink → plan-state shrink → history eviction.
 *
 * ## Halve-and-retry
 *
 * When the engine reports "prompt longer than context window" the caller may
 * invoke [assembleAgent] again with [budgetScale] = 0.5. If the halved attempt
 * also fails, the turn fails with CONTEXT_TOO_SMALL. This class does not call
 * the engine; the caller owns the retry decision.
 *
 * ## What this class never does
 *
 * - Model-based summarisation
 * - Change the Agent Turn's prefix, decoding parameters or repair bound
 * - Render any agent block while the gate is off
 */
class ContextAssembler(
    /**
     * The context window the model was loaded with (8192 at ≥ 8 GB RAM, else
     * 4096). Read from [com.bonsai.chat.engine.ModelConfig.contextTokens].
     */
    private val contextWindow: Int,
    private val timeBlock: () -> String = { IsoDateTime.currentTimePromptBlock() },
) {

    /**
     * Assembles the plain chat prompt.
     *
     * With the gate off ([extraBlocks] empty, [augmentationBlock] null) the
     * system prompt is byte-identical to the pre-agent inline assembly:
     * `"You are Bonsai, a helpful on-device assistant."` and nothing else.
     * History is passed through unchanged when it fits the budget.
     *
     * Budget enforcement is applied: the generation reserve for [levelMaxTokens]
     * is held back, and history is evicted when it would exceed the remaining
     * budget. This is the safety net that keeps the engine's hard failure
     * unreachable — a conversation that would have overrun now evicts instead.
     *
     * [extraBlocks] carries the agent prompt blocks (memory, plan state) that
     * the gate rendered for a fall-through turn. Empty when the gate is off.
     */
    fun assemblePlain(
        history: List<EngineMessage>,
        augmentationBlock: String? = null,
        extraBlocks: List<String> = emptyList(),
        levelMaxTokens: Int = DEFAULT_PLAIN_MAX_TOKENS,
    ): AssembledPrompt {
        val system = buildString {
            append(ROLE_LINE)
            augmentationBlock?.let {
                if (it.isNotBlank()) {
                    append("\n\n").append(it)
                }
            }
            extraBlocks.forEach {
                if (it.isNotBlank()) {
                    append("\n\n").append(it)
                }
            }
        }

        // Budget enforcement: hold back the generation reserve and safety margin.
        val budget = ContextBudget.promptBudget(contextWindow, levelMaxTokens)
        val systemTokens = ContextBudget.estimateTokens(system) +
            ContextBudget.PER_MESSAGE_OVERHEAD
        val historyBudget = (budget - systemTokens).coerceAtLeast(0)

        val evictedHistory = HistoryEviction.evict(history, historyBudget)
        val wasEvicted = evictedHistory.size != history.size

        val messages = buildList {
            add(EngineMessage(ChatRole.SYSTEM, system))
            addAll(evictedHistory)
        }

        val totalTokens = systemTokens + ContextBudget.estimateMessagesTokens(
            evictedHistory.map { MessageContent(it.content) },
        )

        return AssembledPrompt(
            messages = messages,
            systemPrompt = system,
            estimatedTokens = totalTokens,
            evicted = wasEvicted,
            contextTooSmall = false,
        )
    }

    /**
     * Assembles the Agent Turn prompt within a deterministic budget.
     *
     * [budgetScale] is 1.0 normally and 0.5 on the halve-and-retry path.
     * [registry] provides the tool catalogue.
     * [userText] is the latest user message, used for catalogue BM25 ranking.
     * [memoryBlock] is the rendered memory block, or null/blank when there is
     * nothing to say.
     * [planStateBlock] is the rendered plan state block (seam for the future
     * plan engine — pass null until it exists).
     * [augmentationBlock] is the RAG search context block, or null.
     * [hasStandingGrant] is consulted for catalogue ranking priority.
     *
     * Returns an [AssembledPrompt] whose [AssembledPrompt.contextTooSmall] is
     * true when even the fixed blocks exceed the budget after shrinking — the
     * caller must not send this prompt to the engine.
     */
    fun assembleAgent(
        history: List<EngineMessage>,
        registry: ToolRegistry,
        userText: String,
        memoryBlock: String? = null,
        planStateBlock: String? = null,
        augmentationBlock: String? = null,
        budgetScale: Double = 1.0,
        hasStandingGrant: (Tool) -> Boolean = { false },
    ): AssembledPrompt {
        val generationReserve = ContextBudget.AGENT_GENERATION_RESERVE
        val rawBudget = ContextBudget.promptBudget(contextWindow, generationReserve)
        val budget = (rawBudget * budgetScale).toInt()

        val hasCatalogue = registry.size > 0
        val hasMemory = !memoryBlock.isNullOrBlank()
        val hasPlan = !planStateBlock.isNullOrBlank()

        var allocation = ContextBudget.allocate(
            budget = budget,
            agentEnabled = true,
            hasCatalogue = hasCatalogue,
            hasMemory = hasMemory,
            hasPlanState = hasPlan,
        )

        // Compute the actual sizes of the blocks we will render, then shrink
        // the allocation if the actual content is smaller (saves budget for
        // history).
        val systemHeader = renderAgentHeader() + "\n\n" + timeBlock()
        val systemTokens = ContextBudget.estimateTokens(systemHeader)
        // The system header is fixed; if it exceeds its cap that is a
        // programming error but we honour the real size.
        allocation = allocation.copy(systemHeader = maxOf(systemTokens, allocation.systemHeader))

        // Render the catalogue within its allocation.
        val catalogue = if (hasCatalogue) {
            CatalogueTruncation.renderTruncated(
                registry = registry,
                userText = userText,
                budgetTokens = allocation.catalogue,
                hasStandingGrant = hasStandingGrant,
            )
        } else ""
        val catalogueTokens = ContextBudget.estimateTokens(catalogue)

        // Shrink memory and plan blocks to their allocations.
        val memory = shrinkBlock(memoryBlock, allocation.memory)
        val memoryTokens = ContextBudget.estimateTokens(memory.orEmpty())
        val plan = shrinkBlock(planStateBlock, allocation.planState)
        val planTokens = ContextBudget.estimateTokens(plan.orEmpty())

        // Recompute allocation with actual block sizes.
        val fixedUsed = systemTokens + catalogueTokens + memoryTokens + planTokens
        val historyBudget = (budget - fixedUsed).coerceAtLeast(0)

        // If the fixed blocks alone exceed the budget, try shrinking.
        if (fixedUsed > budget) {
            val shrunk = ContextBudget.shrinkToFit(
                ContextBudget.Allocation(
                    systemHeader = systemTokens,
                    catalogue = catalogueTokens,
                    memory = memoryTokens,
                    planState = planTokens,
                    history = 0,
                ),
                budget,
            )
            if (shrunk == null) {
                // Even the floors exceed the budget — CONTEXT_TOO_SMALL.
                return AssembledPrompt(
                    messages = emptyList(),
                    systemPrompt = "",
                    estimatedTokens = fixedUsed,
                    evicted = true,
                    contextTooSmall = true,
                )
            }
            // Re-render with the shrunk allocations.
            val shrunkCatalogue = if (hasCatalogue) {
                CatalogueTruncation.renderTruncated(
                    registry = registry,
                    userText = userText,
                    budgetTokens = shrunk.catalogue,
                    hasStandingGrant = hasStandingGrant,
                )
            } else ""
            val shrunkMemory = shrinkBlock(memoryBlock, shrunk.memory)
            val shrunkPlan = shrinkBlock(planStateBlock, shrunk.planState)
            return buildAgentPrompt(
                systemHeader = systemHeader,
                catalogue = shrunkCatalogue,
                memoryBlock = shrunkMemory,
                planStateBlock = shrunkPlan,
                augmentationBlock = augmentationBlock,
                history = history,
                historyBudget = shrunk.history,
            )
        }

        return buildAgentPrompt(
            systemHeader = systemHeader,
            catalogue = catalogue,
            memoryBlock = memory,
            planStateBlock = plan,
            augmentationBlock = augmentationBlock,
            history = history,
            historyBudget = historyBudget,
        )
    }

    // ── internal ─────────────────────────────────────────────────────────

    private fun buildAgentPrompt(
        systemHeader: String,
        catalogue: String,
        memoryBlock: String?,
        planStateBlock: String?,
        augmentationBlock: String?,
        history: List<EngineMessage>,
        historyBudget: Int,
    ): AssembledPrompt {
        // Build the full system prompt in the fixed order.
        val system = buildString {
            append(systemHeader)
            if (catalogue.isNotBlank()) {
                append("\n\n").append("TOOLS\n").append(catalogue)
            }
            // Variable blocks come last for KV-cache stability.
            memoryBlock?.let { if (it.isNotBlank()) append("\n\n").append(it) }
            planStateBlock?.let { if (it.isNotBlank()) append("\n\n").append(it) }
            augmentationBlock?.let { if (it.isNotBlank()) append("\n\n").append(it) }
        }

        // Evict history to fit its budget.
        val evictedHistory = HistoryEviction.evict(history, historyBudget)
        val wasEvicted = evictedHistory.size != history.size ||
            evictedHistory.indices.any { i ->
                i < history.size && evictedHistory[i] != history[i]
            }

        val messages = buildList {
            add(EngineMessage(ChatRole.SYSTEM, system))
            addAll(evictedHistory)
        }

        val totalTokens = ContextBudget.estimateTokens(system) +
            ContextBudget.estimateMessagesTokens(
                evictedHistory.map { MessageContent(it.content) },
            )

        return AssembledPrompt(
            messages = messages,
            systemPrompt = system,
            estimatedTokens = totalTokens,
            evicted = wasEvicted,
            contextTooSmall = false,
        )
    }

    /**
     * Renders the stable prefix of the Agent Turn system prompt: role, frame
     * contract, no-tool rule. This is the part that never varies between turns
     * and therefore stays in the KV cache.
     *
     * Ordering per the ticket requirements and ADR 0001:
     * 1. Role line
     * 2. Frame contract (how to emit a tool call)
     * 3. No-tool rule (answer normally when no tool is needed)
     * 4. Discretion rule (understand first, search only when needed, protect
     *    private data, ask when unsure, explain plainly without narrating reasoning)
     */
    private fun renderAgentHeader(): String = buildString {
        append(ROLE_LINE)
        append("\n\n")
        append(FRAME_CONTRACT)
        append("\n")
        append(NO_TOOL_RULE)
        append("\n")
        append(DISCRETION_RULE)
    }

    /**
     * Shrinks a text block to fit within [maxTokens] by truncating at a line
     * boundary. Never cuts mid-line.
     */
    private fun shrinkBlock(text: String?, maxTokens: Int): String? {
        if (text.isNullOrBlank()) return null
        if (maxTokens <= 0) return null
        val currentTokens = ContextBudget.estimateTokens(text)
        if (currentTokens <= maxTokens) return text

        // Truncate at line boundaries.
        val lines = text.lines()
        val kept = mutableListOf<String>()
        var used = 0
        for (line in lines) {
            val lineTokens = ContextBudget.estimateTokens(line) + 1
            if (used + lineTokens > maxTokens && kept.isNotEmpty()) break
            kept += line
            used += lineTokens
        }
        return kept.joinToString("\n")
    }

    companion object {
        /**
         * The conservative context window used when a caller constructs an
         * assembler without one — the low-RAM rung (below 8 GB). The production
         * composition root ([com.bonsai.chat.AppGraph]) always passes the real
         * loaded window (8192 at ≥ 8 GB, else 4096); this default only backs
         * callers and tests that do not know the device, and picks the smaller
         * window so a budget computed from it can never overrun a real one.
         */
        const val DEFAULT_CONTEXT_WINDOW: Int = 4096

        /**
         * Default generation reserve for a plain chat turn when the caller does
         * not supply the level's maxTokens. Matches STANDARD level's total
         * budget (thinking + answer = 1024 + 1024 = 2048).
         */
        const val DEFAULT_PLAIN_MAX_TOKENS: Int = 2048

        /**
         * The role line. Identical in both the plain and agent paths — it is
         * the first thing in the prompt and stays in the KV cache across turns.
         */
        const val ROLE_LINE = "You are Bonsai, a helpful on-device assistant."

        /**
         * The frame contract: describes the tool-call output format without
         * prefilling it. The spike measured 0% false frames on 4B/9B with this
         * approach versus 100% with a prefilled opener.
         */
        val FRAME_CONTRACT: String = buildString {
            append("To use a tool, reply with exactly one JSON object on one line, framed like this:\n")
            append(ToolCallFrame.OPENER).append('\n')
            append("{\"name\":\"<tool name>\",\"args\":{...}}\n")
            append(ToolCallFrame.CLOSER).append('\n')
            append("Write that frame and nothing else when a tool is needed. ")
            append("For a contact name, first use contacts.lookup and wait for its result; never guess numbers or emails. ")
            append("Messaging and email tools prepare drafts for the user to send, not delivery. ")
            append("Example: <<TOOL>>\\n{\"name\":\"app.open\",\"args\":{\"app\":\"whatsapp\"}}\\n<<END>>")
        }

        /**
         * The no-tool rule. Strong enough that the model answers normally
         * instead of emitting a bogus frame. Placed after the frame contract
         * so the model reads the format first, then the escape clause.
         */
        const val NO_TOOL_RULE: String =
            "If no tool is needed, answer normally in plain text and write no frame at all."

        /**
         * The discretion rule: how the assistant decides *whether* to reach for a
         * tool rather than how to emit the frame. Placed right after the no-tool
         * rule so the escape clause ("answer normally") is immediately followed by
         * when it should, and when a search is safe. It is fixed prose, so it stays
         * in the stable KV-cache prefix alongside the frame contract.
         *
         * Encodes the five behaviours the user asked for: understand intent first,
         * call a tool only when the answer genuinely needs one (never search on
         * reflex), ask rather than guess when a needed detail is missing, keep
         * private data out of external searches and other apps unless the user
         * volunteered it, and explain actions in plain language without narrating
         * internal reasoning.
         */
        const val DISCRETION_RULE: String =
            "First work out what the user actually wants. Use a tool only when the " +
                "answer genuinely needs one; if you already know it or can answer from " +
                "this conversation, reply in plain text instead of searching. When the " +
                "request is ambiguous or a needed detail is missing, ask one short " +
                "clarifying question rather than guessing. Never send private details " +
                "— contacts, message contents, or anything the user did not volunteer " +
                "for this purpose — to an external search or another app unless the " +
                "user clearly asked you to. Tell the user plainly what you are doing " +
                "and what you found; do not narrate your internal reasoning."

        /**
         * The error string the native bridge returns when the prompt reaches
         * the context window. Callers compare against this to trigger the
         * halve-and-retry path.
         */
        const val CONTEXT_OVERFLOW_ERROR = "prompt longer than context window"
    }
}

/**
 * The output of one assembly: the messages to hand to the engine, plus
 * metadata the caller uses for retry and reporting decisions.
 */
data class AssembledPrompt(
    /** The complete message list including the system message. Ready for the engine. */
    val messages: List<EngineMessage>,
    /** The rendered system prompt text, for tests that assert on its content. */
    val systemPrompt: String,
    /** Total estimated tokens of the assembled prompt. */
    val estimatedTokens: Int,
    /** True when history eviction dropped at least one message. */
    val evicted: Boolean,
    /**
     * True when even the fixed blocks exceed the budget after shrinking. The
     * caller must NOT send [messages] to the engine and must fail with
     * CONTEXT_TOO_SMALL.
     */
    val contextTooSmall: Boolean,
)
