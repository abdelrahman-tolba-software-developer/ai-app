package com.bonsai.chat.agent

import com.bonsai.chat.settings.AppSettings

/**
 * One agent-side contribution to a prompt: the tool catalogue, the memory
 * block, the plan state block. The component that owns a block registers it
 * here; the gate decides whether it is rendered at all.
 */
interface AgentPromptBlock {
    /** Stable id, so a test can assert which blocks a prompt carried. */
    val id: String

    /** The block text for this turn, or null/blank when it has nothing to say. */
    suspend fun render(): String?
}

/**
 * Work the agent layer wants to do before a user turn reaches the model — the
 * plan and memory command parsers, and the routing of an actionable turn to
 * the orchestrator. Registered here so it is reached only through the gate.
 */
fun interface AgentPreTurnHook {
    suspend fun onUserTurn(userText: String)
}

/** What the gate did with an action it was handed. */
sealed interface AgentDecision<out T> {
    /** The gate is off: the action was never invoked, so nothing happened. */
    data object Off : AgentDecision<Nothing>

    /** The gate is on: the action ran and produced [value]. */
    data class Ran<out T>(val value: T) : AgentDecision<T>
}

/**
 * The single decision point for the whole agent surface.
 *
 * Every agent entry point asks this object first — the pre-turn hook in
 * `ChatViewModel`, the Context Assembler's prompt blocks, the Orchestrator
 * (create / resume / dispatch / report), the memory and plan command parsers,
 * the Schedule store and the platform schedulers, the notification-action
 * entry points and the briefing builder. There is deliberately no second
 * place that reads `AppSettings.agentEnabled`, so no path can bypass the
 * switch: an entry point that is not wrapped here does not exist yet.
 *
 * Off is not a degraded agent. While the switch is off the gate renders no
 * prompt block, runs no hook and invokes no wrapped action — a turn is
 * exactly the plain chat turn the app has today. The gate never writes to
 * disk and never deletes anything: turning the assistant off leaves every
 * stored plan, memory item, receipt, grant and schedule untouched, and they
 * become reachable again when it is turned back on.
 *
 * The flag is read from settings on every check rather than cached, so a
 * switch flipped mid-session takes effect on the next turn — and enabling it
 * requests no permission and preloads nothing.
 */
class AgentGate(private val readSettings: () -> AppSettings) {

    /** True only when the user has turned the assistant on. Read-only: act through [run]. */
    val isEnabled: Boolean get() = readSettings().agentEnabled

    private val promptBlocks = mutableListOf<AgentPromptBlock>()
    private val preTurnHooks = mutableListOf<AgentPreTurnHook>()

    /** Register a prompt block; it renders only while the gate is on. */
    fun registerPromptBlock(block: AgentPromptBlock) {
        promptBlocks += block
    }

    /** Register a pre-turn hook; it runs only while the gate is on. */
    fun registerPreTurnHook(hook: AgentPreTurnHook) {
        preTurnHooks += hook
    }

    /**
     * The agent blocks for this turn's prompt, in registration order. While the
     * gate is off this is empty and no block is even asked to render, which is
     * what keeps the tool catalogue, the memory block and the plan state block
     * out of an off-state prompt.
     *
     * [enabled] lets a caller that already read the switch once for this turn
     * thread the value in, so a single turn costs one settings read rather than
     * one per gate check. It defaults to a live read, so every other caller —
     * and a switch flipped mid-session — still takes effect on the next turn.
     */
    suspend fun promptBlocks(enabled: Boolean = isEnabled): List<String> {
        if (!enabled) return emptyList()
        return promptBlocks.mapNotNull { it.render()?.takeIf(String::isNotBlank) }
    }

    /**
     * Runs every registered pre-turn hook; a no-op while the gate is off.
     * [enabled] is the threaded switch value — see [promptBlocks].
     */
    suspend fun preTurn(userText: String, enabled: Boolean = isEnabled) {
        if (!enabled) return
        preTurnHooks.forEach { it.onUserTurn(userText) }
    }

    /**
     * Run [action] only when the gate is on. [id] names the entry point
     * ("orchestrator.create", "schedule.arm", "memory.write") so the single
     * decision is readable at the call site. Off returns [AgentDecision.Off]
     * without invoking anything. [enabled] is the threaded switch value — see
     * [promptBlocks].
     */
    fun <T> run(id: String, enabled: Boolean = isEnabled, action: () -> T): AgentDecision<T> =
        if (enabled) AgentDecision.Ran(action()) else AgentDecision.Off

    /**
     * [run] for a suspending entry point (dispatch, resume, read-back).
     * [enabled] is the threaded switch value — see [promptBlocks].
     */
    suspend fun <T> runSuspending(
        id: String,
        enabled: Boolean = isEnabled,
        action: suspend () -> T,
    ): AgentDecision<T> =
        if (enabled) AgentDecision.Ran(action()) else AgentDecision.Off

    companion object {
        /**
         * The one honest line an off-state turn carries. It is shown to the
         * user, never rendered into a prompt and never stored: an off turn is
         * answered by the plain chat path, and this only says the assistant
         * exists and where to turn it on.
         */
        const val OFF_NOTICE: String =
            "The assistant is off, so this is plain chat. Turn it on in Settings → Assistant " +
                "to add tools, memory, plans and reminders."
    }
}
