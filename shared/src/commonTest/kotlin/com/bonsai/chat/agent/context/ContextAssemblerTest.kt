package com.bonsai.chat.agent.context

import com.bonsai.chat.agent.protocol.ToolCallFrame
import com.bonsai.chat.agent.testing.FakeTool
import com.bonsai.chat.agent.tools.SideEffect
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Context Assembler as the single prompt builder (ticket 23, ADR 0004).
 *
 * The load-bearing assertion is the first one: with the assistant off — no RAG
 * augmentation, no agent blocks — the assembled plain prompt is **byte-identical**
 * to the pre-agent inline assembly it replaced. Everything else proves the budget
 * can never reach the context ceiling and that the agent prompt keeps the stable
 * prefix order the KV cache depends on.
 */
class ContextAssemblerTest {

    /** The exact system prompt the pre-agent inline assembly produced. */
    private val legacyPlainSystem = "You are Bonsai, a helpful on-device assistant."

    private fun user(text: String) = EngineMessage(ChatRole.USER, text)
    private fun assistant(text: String) = EngineMessage(ChatRole.ASSISTANT, text)

    // ── pass-through: the off-state prompt is byte-identical ───────────────

    @Test
    fun offStatePlainPromptIsByteIdenticalToThePreAgentInlineAssembly() {
        val assembler = ContextAssembler(ContextAssembler.DEFAULT_CONTEXT_WINDOW)
        val history = listOf(user("hello"), assistant("hi there"))

        val assembled = assembler.assemblePlain(history = history)

        // The system message text is exactly the legacy literal — no catalogue,
        // no frame instruction, no agent block, nothing appended.
        assertEquals(legacyPlainSystem, assembled.systemPrompt)

        // The whole message list is the legacy shape: one SYSTEM message carrying
        // the plain prompt, then the conversation unchanged. EngineMessage is a
        // data class, so this is a byte-for-byte structural equality.
        val legacyMessages = listOf(EngineMessage(ChatRole.SYSTEM, legacyPlainSystem)) + history
        assertEquals(legacyMessages, assembled.messages)

        assertFalse(assembled.evicted, "a short conversation is passed through, never evicted")
        assertFalse(assembled.contextTooSmall, "the plain path never reports context-too-small")
    }

    @Test
    fun offStatePlainPromptCarriesNoAgentSurfaceAtAll() {
        val assembler = ContextAssembler(ContextAssembler.DEFAULT_CONTEXT_WINDOW)

        val assembled = assembler.assemblePlain(history = listOf(user("call Ahmed")))

        assertFalse(assembled.systemPrompt.contains(ToolCallFrame.OPENER), "no frame instruction while off")
        assertFalse(assembled.systemPrompt.contains("TOOLS"), "no tool catalogue while off")
        assertFalse(assembled.systemPrompt.contains("If no tool is needed"), "no no-tool rule while off")
    }

    @Test
    fun augmentationAndAgentBlocksAppendAfterTheRoleLineInOrder() {
        val assembler = ContextAssembler(ContextAssembler.DEFAULT_CONTEXT_WINDOW)

        val assembled = assembler.assemblePlain(
            history = listOf(user("q")),
            augmentationBlock = "CONTEXT BLOCK",
            extraBlocks = listOf("MEMORY BLOCK", "PLAN STATE BLOCK"),
        )

        val role = assembled.systemPrompt.indexOf(legacyPlainSystem)
        val ctx = assembled.systemPrompt.indexOf("CONTEXT BLOCK")
        val mem = assembled.systemPrompt.indexOf("MEMORY BLOCK")
        val plan = assembled.systemPrompt.indexOf("PLAN STATE BLOCK")
        assertEquals(0, role, "the role line stays first")
        assertTrue(role < ctx && ctx < mem && mem < plan, "blocks keep registration order after the role line")
    }

    @Test
    fun blankAugmentationAndBlankBlocksAreNotAppended() {
        val assembler = ContextAssembler(ContextAssembler.DEFAULT_CONTEXT_WINDOW)

        val assembled = assembler.assemblePlain(
            history = listOf(user("q")),
            augmentationBlock = "   ",
            extraBlocks = listOf("", "  "),
        )

        assertEquals(legacyPlainSystem, assembled.systemPrompt, "blank blocks leave the prompt untouched")
    }

    // ── budget enforcement: the ceiling is unreachable ──────────────────────

    @Test
    fun anOverBudgetPlainHistoryIsEvictedNotSentWhole() {
        val assembler = ContextAssembler(contextWindow = 2048)
        val history = buildList {
            add(user("first question that must survive eviction"))
            repeat(40) { i ->
                add(user("message $i " + "x".repeat(200)))
                add(assistant("reply $i " + "y".repeat(200)))
            }
        }

        val assembled = assembler.assemblePlain(history = history, levelMaxTokens = 256)

        assertTrue(assembled.evicted, "an over-budget history is evicted")
        assertTrue(
            assembled.messages.size < history.size + 1,
            "eviction dropped messages rather than sending the whole history",
        )
        assertEquals(ChatRole.SYSTEM, assembled.messages.first().role, "the system message stays first")
        assertEquals(
            history.first(),
            assembled.messages[1],
            "the first user message is kept",
        )
    }

    @Test
    fun assembledPlainPromptStaysWithinTheLoadedBudget() {
        val window = 2048
        val assembler = ContextAssembler(contextWindow = window)
        val history = (1..60).map { user("turn $it " + "z".repeat(120)) }

        val levelMaxTokens = 256
        val assembled = assembler.assemblePlain(history = history, levelMaxTokens = levelMaxTokens)
        val budget = ContextBudget.promptBudget(window, levelMaxTokens)

        assertTrue(
            assembled.estimatedTokens <= budget,
            "estimated ${assembled.estimatedTokens} must fit budget $budget",
        )
    }

    // ── agent mode: stable prefix order and the frame contract ────────────

    @Test
    fun agentPromptOrdersRoleFrameRuleCatalogueThenVariableBlocks() {
        val assembler = ContextAssembler(ContextAssembler.DEFAULT_CONTEXT_WINDOW)

        val assembled = assembler.assembleAgent(
            history = listOf(user("find coffee near me")),
            registry = ToolRegistry(listOf(readOnlyTool("maps.search", "query"))),
            userText = "find coffee near me",
            memoryBlock = "MEMORY BLOCK",
            planStateBlock = "PLAN STATE BLOCK",
        )

        val p = assembled.systemPrompt
        val role = p.indexOf(ContextAssembler.ROLE_LINE)
        val frame = p.indexOf("To use a tool")
        val rule = p.indexOf("If no tool is needed")
        val catalogue = p.indexOf("maps.search(query:string)")
        val memory = p.indexOf("MEMORY BLOCK")
        val plan = p.indexOf("PLAN STATE BLOCK")

        assertEquals(0, role, "the role line is the stable prefix start")
        assertTrue(role < frame, "the frame contract follows the role")
        assertTrue(frame < rule, "the no-tool rule follows the frame contract")
        assertTrue(rule < catalogue, "the catalogue follows the no-tool rule")
        assertTrue(catalogue < memory, "variable blocks come after the catalogue")
        assertTrue(memory < plan, "memory precedes plan state")
    }

    @Test
    fun agentPromptDescribesTheFrameAndNeverPrefillsIt() {
        val assembler = ContextAssembler(ContextAssembler.DEFAULT_CONTEXT_WINDOW)

        val assembled = assembler.assembleAgent(
            history = listOf(user("find coffee")),
            registry = ToolRegistry(listOf(readOnlyTool("maps.search", "query"))),
            userText = "find coffee",
        )

        val p = assembled.systemPrompt
        assertTrue(p.contains(ToolCallFrame.OPENER), "the opener is described")
        assertTrue(p.contains(ToolCallFrame.CLOSER), "the closer is described")
        assertTrue(p.contains("If no tool is needed"), "the no-tool rule keeps prose expressible")
        assertFalse(assembled.contextTooSmall)
    }

    @Test
    fun agentPromptWithNoCatalogueRendersNoToolsSection() {
        val assembler = ContextAssembler(ContextAssembler.DEFAULT_CONTEXT_WINDOW)

        val assembled = assembler.assembleAgent(
            history = listOf(user("hi")),
            registry = ToolRegistry(emptyList()),
            userText = "hi",
        )

        assertFalse(assembled.systemPrompt.contains("TOOLS"), "no catalogue, no TOOLS section")
        assertFalse(assembled.contextTooSmall)
    }

    // ── time awareness: the model is told when now is ────────────────────────

    @Test
    fun theAgentPromptCarriesTheTimeBlockAfterTheStableRulesAndBeforeTheCatalogue() {
        val assembler = ContextAssembler(
            contextWindow = ContextAssembler.DEFAULT_CONTEXT_WINDOW,
            timeBlock = { "CURRENT TIME\n2026-12-19T14:30:00+02:00 (Saturday, epoch_ms=1797683400000)" },
        )

        val assembled = assembler.assembleAgent(
            history = listOf(user("remind me at four")),
            registry = ToolRegistry(listOf(readOnlyTool("maps.search", "query"))),
            userText = "remind me at four",
        )

        val p = assembled.systemPrompt
        val discretion = p.indexOf(ContextAssembler.DISCRETION_RULE)
        val time = p.indexOf("CURRENT TIME")
        val epoch = p.indexOf("epoch_ms=1797683400000")
        val catalogue = p.indexOf("maps.search(query:string)")

        assertTrue(time >= 0, "the prompt names the current time at all: $p")
        assertTrue(epoch > time, "it stamps the instant in milliseconds, not only in prose")
        assertTrue(discretion in 0 until time, "the time comes after the rules that never change")
        assertTrue(time < catalogue, "and before the catalogue, so the reusable prefix stays reusable")
    }

    @Test
    fun thePlainPromptRendersNoTimeBlockBecauseItIsAnAgentSurface() {
        var renders = 0
        val assembler = ContextAssembler(
            contextWindow = ContextAssembler.DEFAULT_CONTEXT_WINDOW,
            timeBlock = { renders++; "CURRENT TIME" },
        )

        val assembled = assembler.assemblePlain(history = listOf(user("what time is it?")))

        assertEquals(0, renders, "the pass-through prompt is byte-identical, so it renders no agent block")
        assertFalse(assembled.systemPrompt.contains("CURRENT TIME"))
    }

    // ── discretion rule: understand, search only when needed, protect data ──

    @Test
    fun agentPromptCarriesTheDiscretionRuleBetweenTheRuleAndCatalogue() {
        val assembler = ContextAssembler(ContextAssembler.DEFAULT_CONTEXT_WINDOW)

        val assembled = assembler.assembleAgent(
            history = listOf(user("find coffee near me")),
            registry = ToolRegistry(listOf(readOnlyTool("maps.search", "query"))),
            userText = "find coffee near me",
        )

        val p = assembled.systemPrompt
        val rule = p.indexOf("If no tool is needed")
        val discretion = p.indexOf(ContextAssembler.DISCRETION_RULE)
        val catalogue = p.indexOf("maps.search(query:string)")

        assertTrue(discretion >= 0, "the discretion rule is in the agent prompt")
        assertTrue(rule < discretion, "the discretion rule follows the no-tool rule")
        assertTrue(discretion < catalogue, "the discretion rule stays in the stable prefix, before the catalogue")
        assertTrue(p.contains("Never send private details"), "it tells the model to keep private data out of searches")
        assertTrue(p.contains("ask one short"), "it tells the model to ask rather than guess")
        assertTrue(
            p.contains("reply in plain text instead of searching"),
            "it tells the model not to search on reflex",
        )
    }

    @Test
    fun offStatePlainPromptCarriesNoDiscretionSurface() {
        val assembler = ContextAssembler(ContextAssembler.DEFAULT_CONTEXT_WINDOW)

        val assembled = assembler.assemblePlain(history = listOf(user("call Ahmed")))

        assertFalse(
            assembled.systemPrompt.contains("Never send private details"),
            "the discretion rule is agent-only, never in the plain pass-through",
        )
        assertEquals(legacyPlainSystem, assembled.systemPrompt)
    }

    // ── CONTEXT_TOO_SMALL: fixed blocks alone exceed the budget ───────────

    @Test
    fun agentAssemblyFailsClosedWhenTheWindowCannotHoldTheFixedBlocks() {
        // A window smaller than the generation reserve leaves a zero prompt
        // budget, so even the untouchable header cannot fit: the assembler must
        // fail closed rather than hand an oversized prompt to the engine.
        val assembler = ContextAssembler(contextWindow = 96)

        val assembled = assembler.assembleAgent(
            history = listOf(user("find coffee")),
            registry = ToolRegistry(listOf(readOnlyTool("maps.search", "query"))),
            userText = "find coffee",
        )

        assertTrue(assembled.contextTooSmall, "a window that cannot hold the header fails closed")
        assertTrue(assembled.messages.isEmpty(), "nothing is sent to the engine")
    }

    @Test
    fun halvingTheBudgetStillAssemblesWhenThereIsRoom() {
        val assembler = ContextAssembler(contextWindow = 8192)

        val full = assembler.assembleAgent(
            history = listOf(user("find coffee")),
            registry = ToolRegistry(listOf(readOnlyTool("maps.search", "query"))),
            userText = "find coffee",
            budgetScale = 1.0,
        )
        val halved = assembler.assembleAgent(
            history = listOf(user("find coffee")),
            registry = ToolRegistry(listOf(readOnlyTool("maps.search", "query"))),
            userText = "find coffee",
            budgetScale = 0.5,
        )

        assertFalse(full.contextTooSmall)
        assertFalse(halved.contextTooSmall, "a large window still fits at half budget")
        assertTrue(
            halved.estimatedTokens <= full.estimatedTokens,
            "the halved attempt is no larger than the full one",
        )
    }

    // ── helpers ────────────────────────────────────────────────────────────

    /** A read-only tool so the catalogue ranks it in the priority tier. */
    private fun readOnlyTool(name: String, arg: String) = FakeTool(
        name = name,
        description = "a scripted read-only tool",
        args = listOf(FakeTool.arg(arg)),
        sideEffect = SideEffect.NONE,
    )
}