package com.bonsai.chat.agent.protocol

import com.bonsai.chat.agent.context.ContextAssembler
import com.bonsai.chat.agent.testing.FakeTool
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The strict rung of the parser, asserted as behaviour: what it accepts, what
 * it refuses, and the two properties everything downstream depends on — a
 * payload carrying more than one object is rejected rather than partially
 * honoured, and nothing that did not decode into `{name, args}` ever becomes a
 * Tool Call.
 */
class ToolCallParserTest {

    @Test
    fun outputWithNoFrameIsNoToolCallAndNotAnError() {
        assertEquals(ToolCallParseResult.NoToolCall, ToolCallParser.parseStrict("Coffee is a drink."))
        assertEquals(ToolCallParseResult.NoToolCall, ToolCallParser.parseStrict(""))
        assertEquals(
            ToolCallParseResult.NoToolCall,
            ToolCallParser.parseStrict("Here is a map, but no tool is needed."),
        )
    }

    @Test
    fun aWellFormedFrameBecomesExactlyOneToolCall() {
        val result = ToolCallParser.parseStrict(
            "${ToolCallFrame.OPENER}\n{\"name\":\"maps.search\",\"args\":{\"query\":\"coffee\"}}\n" +
                ToolCallFrame.CLOSER,
        )

        val parsed = assertIs<ToolCallParseResult.Parsed>(result)
        assertEquals("maps.search", parsed.call.name)
        assertEquals("coffee", parsed.call.args["query"]?.jsonPrimitive?.content)
    }

    @Test
    fun aFrameWhoseCloserTheEngineTrimmedIsStillReadable() {
        // The engine trims a stop tag from the accumulated text, so the closer
        // may legitimately be gone; the payload still has to decode strictly.
        val result = ToolCallParser.parseStrict(
            "${ToolCallFrame.OPENER}\n{\"name\":\"maps.search\",\"args\":{\"query\":\"coffee\"}}",
        )

        val parsed = assertIs<ToolCallParseResult.Parsed>(result)
        assertEquals("maps.search", parsed.call.name)
    }

    @Test
    fun proseBeforeTheFrameIsIgnoredBecauseTheFrameIsWhatIsParsed() {
        val result = ToolCallParser.parseStrict(
            "Sure, opening that.\n${ToolCallFrame.OPENER}\n" +
                "{\"name\":\"maps.search\",\"args\":{\"query\":\"coffee\"}}\n${ToolCallFrame.CLOSER}",
        )

        assertIs<ToolCallParseResult.Parsed>(result)
    }

    @Test
    fun anEmptyFrameIsRefused() {
        val result = ToolCallParser.parseStrict("${ToolCallFrame.OPENER}\n${ToolCallFrame.CLOSER}")

        assertEquals(ProtocolErrorKind.EMPTY_FRAME, assertIs<ToolCallParseResult.ProtocolError>(result).kind)
    }

    @Test
    fun aPayloadThatIsNotJsonIsRefused() {
        val result = ToolCallParser.parseStrict(
            "${ToolCallFrame.OPENER}\n{\"name\": \"maps.search\", \"args\": {\"query\": }}\n" +
                ToolCallFrame.CLOSER,
        )

        assertEquals(
            ProtocolErrorKind.MALFORMED_JSON,
            assertIs<ToolCallParseResult.ProtocolError>(result).kind,
        )
    }

    @Test
    fun moreThanOneTopLevelObjectIsRejectedRatherThanPartiallyHonoured() {
        val result = ToolCallParser.parseStrict(
            "${ToolCallFrame.OPENER}\n" +
                "{\"name\":\"maps.search\",\"args\":{\"query\":\"coffee\"}}\n" +
                "{\"name\":\"dialer.call\",\"args\":{\"to\":\"123\"}}\n" +
                ToolCallFrame.CLOSER,
        )

        val error = assertIs<ToolCallParseResult.ProtocolError>(result)
        assertEquals(ProtocolErrorKind.MULTIPLE_OBJECTS, error.kind)
        assertTrue(error.detail.contains("2"), error.detail)
    }

    @Test
    fun aBraceInsideAnArgumentValueIsNotMistakenForStructure() {
        val result = ToolCallParser.parseStrict(
            "${ToolCallFrame.OPENER}\n" +
                "{\"name\":\"maps.search\",\"args\":{\"query\":\"a { b } c\"}}\n" +
                ToolCallFrame.CLOSER,
        )

        val parsed = assertIs<ToolCallParseResult.Parsed>(result)
        assertEquals("a { b } c", parsed.call.args["query"]?.jsonPrimitive?.content)
    }

    @Test
    fun validJsonThatIsNotAToolCallShapeIsRefused() {
        val payloads = listOf(
            "[\"maps.search\"]",
            "{\"name\":\"maps.search\"}",
            "{\"args\":{\"query\":\"coffee\"}}",
            "{\"name\":42,\"args\":{}}",
            "{\"name\":\"\",\"args\":{}}",
            "{\"name\":\"maps.search\",\"args\":\"coffee\"}",
            "{\"name\":\"maps.search\",\"args\":{},\"extra\":true}",
        )

        payloads.forEach { payload ->
            val result = ToolCallParser.parseStrict("${ToolCallFrame.OPENER}\n$payload\n${ToolCallFrame.CLOSER}")
            val error = assertIs<ToolCallParseResult.ProtocolError>(result, "expected '$payload' to be refused")
            assertEquals(ProtocolErrorKind.WRONG_SHAPE, error.kind, payload)
        }
    }

    @Test
    fun argsAreCarriedThroughAsJsonAndNeverInterpreted() {
        val result = ToolCallParser.parseStrict(
            "${ToolCallFrame.OPENER}\n" +
                "{\"name\":\"maps.search\",\"args\":{\"query\":\"coffee\",\"limit\":3}}\n" +
                ToolCallFrame.CLOSER,
        )

        val parsed = assertIs<ToolCallParseResult.Parsed>(result)
        // The parser does not validate against a tool: that is the validator's
        // job, and the registry's, so an undeclared key survives to be dropped.
        assertEquals(2, parsed.call.args.size)
        assertEquals("coffee", parsed.call.args["query"]?.jsonPrimitive?.content)
        assertTrue(parsed.call.args["limit"]?.jsonPrimitive?.content == "3")
    }

    @Test
    fun parsingIsDeterministic() {
        val raw = "${ToolCallFrame.OPENER}\n{\"name\":\"maps.search\",\"args\":{\"query\":\"coffee\"}}\n" +
            ToolCallFrame.CLOSER

        assertEquals(ToolCallParser.parseStrict(raw), ToolCallParser.parseStrict(raw))
    }

    @Test
    fun theFrameSentinelsAreTheOnesTheProtocolFixes() {
        assertEquals("<<TOOL>>", ToolCallFrame.OPENER)
        assertEquals("<<END>>", ToolCallFrame.CLOSER)
    }

    @Test
    fun anAgentTurnPromptDescribesTheFrameAndNeverPrefillsIt() {
        val prompt = agentPrompt(mapsTool())
        val params = AgentTurnParams.params()

        assertTrue(prompt.contains(ToolCallFrame.OPENER), "the frame is described")
        assertTrue(prompt.contains(ToolCallFrame.CLOSER), "both sentinels are described")
        assertTrue(prompt.contains("maps.search(query:string)"), "the catalogue is rendered")
        assertTrue(
            prompt.contains("If no tool is needed"),
            "the rule that keeps no-tool expressible is stated",
        )
        // ADR 0001: the prefix is the app's pre-closed think block, never the
        // opener — prefilling the opener made "no tool needed" unexpressible.
        assertTrue(params.assistantPrefix.contains("think"), params.assistantPrefix)
        assertTrue(params.assistantPrefix.trimEnd().endsWith(">"), params.assistantPrefix)
        assertTrue(
            !params.assistantPrefix.contains(ToolCallFrame.OPENER),
            "the frame is opened by the model, never prefilled",
        )
        assertTrue(ToolCallFrame.CLOSER in params.stopTags, "the closer stops generation")
    }

    @Test
    fun anAgentTurnIsGreedyAndDoesNotInheritTheReasoningLevel() {
        val params = AgentTurnParams.params()

        assertEquals(0.0f, params.temperature)
        assertEquals(1, params.topK)
        assertEquals(1.0f, params.topP)
        assertEquals(0f, params.minP)
        assertEquals(0f, params.presencePenalty)
        assertEquals(1.0f, params.repeatPenalty)
        assertEquals(64, params.repeatLastN)
        assertEquals(AgentTurnParams.MAX_TOKENS, params.maxTokens)
    }

    @Test
    fun extraBlocksFollowTheCatalogueInThePrompt() {
        val prompt = agentPrompt(
            tool = mapsTool(),
            memoryBlock = "MEMORY BLOCK",
            planStateBlock = "PLAN STATE BLOCK",
        )

        val catalogueAt = prompt.indexOf("maps.search(query:string)")
        val memoryAt = prompt.indexOf("MEMORY BLOCK")
        val planAt = prompt.indexOf("PLAN STATE BLOCK")
        assertTrue(catalogueAt in 1 until memoryAt, "the catalogue precedes the memory block")
        assertTrue(memoryAt < planAt, "blocks keep the order they were registered in")
    }

    @Test
    fun theParsedArgsObjectIsAJsonObject() {
        val parsed = assertIs<ToolCallParseResult.Parsed>(
            ToolCallParser.parseStrict(
                "${ToolCallFrame.OPENER}\n{\"name\":\"maps.search\",\"args\":{\"query\":\"x\"}}\n" +
                    ToolCallFrame.CLOSER,
            ),
        )

        assertEquals(1, parsed.call.args.jsonObject.size)
    }

    // ---- helpers ---------------------------------------------------------

    /**
     * Builds the Agent Turn system prompt through the single prompt builder
     * (ticket 23). The Context Assembler now owns the frame contract, no-tool
     * rule and catalogue ordering this test asserts; the standalone
     * `agentSystemPrompt` it replaced is gone.
     */
    private fun agentPrompt(
        tool: FakeTool,
        memoryBlock: String? = null,
        planStateBlock: String? = null,
    ): String = ContextAssembler(ContextAssembler.DEFAULT_CONTEXT_WINDOW).assembleAgent(
        history = listOf(EngineMessage(ChatRole.USER, "find coffee")),
        registry = ToolRegistry(listOf(tool)),
        userText = "find coffee",
        memoryBlock = memoryBlock,
        planStateBlock = planStateBlock,
    ).systemPrompt

    /** A read-only `maps.search(query:string)` tool for the catalogue assertions. */
    private fun mapsTool(): FakeTool = FakeTool(
        name = "maps.search",
        description = "search maps",
        args = listOf(FakeTool.arg("query")),
        sideEffect = com.bonsai.chat.agent.tools.SideEffect.NONE,
    )
}
