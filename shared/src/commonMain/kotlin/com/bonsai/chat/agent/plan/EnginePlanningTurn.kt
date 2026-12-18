package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.context.ContextAssembler
import com.bonsai.chat.agent.protocol.AgentTurnParams
import com.bonsai.chat.agent.protocol.ToolCallFrame
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.engine.GenEvent
import com.bonsai.chat.engine.LlmEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/**
 * The production [PlanningTurn]: one greedy inference call that asks the model
 * for the **whole** ordered step list at once, inside the same
 * `<<TOOL>> … <<END>>` frame the single-tool protocol uses (ADR 0001).
 *
 * It reuses the machinery the single-tool turn already relies on rather than
 * reinventing it:
 *
 *  - the prompt is assembled through [ContextAssembler.assembleAgent], so the
 *    tool catalogue, the plan state block and the deterministic budget all apply
 *    exactly as they do for a single-tool turn, and an oversized prompt fails as
 *    `CONTEXT_TOO_SMALL` instead of reaching the engine's hard ceiling;
 *  - generation runs with [AgentTurnParams.params] — greedy, Thinking off, the
 *    384-token cap and the pre-closed think prefix — the same fixed parameters
 *    ADR 0001 pins, so a plan is decoded under the conditions the reliability
 *    spike measured;
 *  - a wall-clock bound means a wedged native generation yields "no plan" rather
 *    than holding the turn forever.
 *
 * The plan *shape* instruction is appended as a final user message (the chat role
 * set has no TOOL role), because the assembler's frame contract describes the
 * single-tool object; this tells the model that a request needing more than one
 * tool, or one that changes something outside the app, is answered with a single
 * `{"steps":[…]}` object instead. It is a model instruction, so it is English —
 * every user-facing sentence lives in [PlanPhrases] and is bilingual.
 *
 * There is deliberately **no** summarising call here or anywhere in the plan
 * engine: this returns the model's planning output and nothing narrates the
 * result afterwards — the report is generated from records by [PlanPhrases].
 */
class EnginePlanningTurn(
    private val engine: LlmEngine,
    private val contextAssembler: ContextAssembler,
    private val registry: ToolRegistry,
    /** The rendered plan state block, so a re-plan reasons about what happened. */
    private val planState: () -> String? = { null },
) : PlanningTurn {

    override suspend fun plan(
        objective: String,
        history: List<EngineMessage>,
        repair: String?,
    ): String? {
        // The engine was released underneath the turn (memory pressure): report
        // "no plan" rather than pretend a decision was made.
        if (!engine.isLoaded) return null

        val userText = history.lastOrNull { it.role == ChatRole.USER }?.content ?: objective
        val assembled = contextAssembler.assembleAgent(
            history = history,
            registry = registry,
            userText = userText,
            planStateBlock = planState(),
        )
        if (assembled.contextTooSmall) return null

        val instruction = if (repair == null) PLAN_INSTRUCTION else "$PLAN_INSTRUCTION\n$repair"
        val prompt = assembled.messages + EngineMessage(ChatRole.USER, instruction)
        return collect(prompt)
    }

    /** One bounded inference call, collected into the raw text the parser sees. */
    private suspend fun collect(prompt: List<EngineMessage>): String? {
        val out = StringBuilder()
        var engineFailed = false
        return try {
            withTimeout(PLANNING_WALL_CLOCK_MS) {
                engine.streamTurn(prompt, AgentTurnParams.params()).collect { event ->
                    when (event) {
                        is GenEvent.Chunk -> out.append(event.text)
                        is GenEvent.Error -> engineFailed = true
                        GenEvent.Done -> Unit
                    }
                }
            }
            if (engineFailed) null else out.toString()
        } catch (_: TimeoutCancellationException) {
            null
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
    }

    private companion object {
        /**
         * The whole-plan instruction. Describes the shape ADR 0001 fixes and
         * keeps the "answer in prose when no plan is needed" escape clause, so a
         * single-tool or plain request does not become a bogus one-step plan.
         */
        val PLAN_INSTRUCTION: String = buildString {
            append("If this request needs more than one tool, or a tool that changes something ")
            append("outside this app, plan the whole thing at once. Reply with exactly one object ")
            append("inside the frame, listing every step in the order it must run:\n")
            append(ToolCallFrame.OPENER).append('\n')
            append("{\"steps\":[{\"name\":\"<tool name>\",\"args\":{...},\"optional\":false}]}\n")
            append(ToolCallFrame.CLOSER).append('\n')
            append("Use only tools listed under TOOLS and supply every required argument with its ")
            append("real value. Mark a step \"optional\":true only if the plan may continue without ")
            append("it. If one tool or plain text is enough, do not emit a plan — answer normally.")
        }

        /**
         * A wall-clock bound on the planning call, generous against the
         * 384-token cap; expiry means "no plan", never a guess.
         */
        const val PLANNING_WALL_CLOCK_MS = 30_000L
    }
}
