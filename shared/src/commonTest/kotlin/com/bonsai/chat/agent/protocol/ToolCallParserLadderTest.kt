package com.bonsai.chat.agent.protocol

import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The full recovery ladder of [ToolCallParser.parse]: fence stripping, the
 * strict rung, and the span-extraction rescue — plus the two properties that
 * must survive the rescue: a payload carrying more than one top-level object is
 * rejected rather than partially honoured, and nothing that did not decode into
 * `{name, args}` ever becomes a Tool Call.
 *
 * The strict rung on its own is covered by [ToolCallParserTest]; this asserts
 * only what the recovery ticket adds.
 */
class ToolCallParserLadderTest {

    private fun framed(payload: String): String =
        "${ToolCallFrame.OPENER}\n$payload\n${ToolCallFrame.CLOSER}"

    @Test
    fun noFrameIsStillNoToolCall() {
        assertEquals(ToolCallParseResult.NoToolCall, ToolCallParser.parse("Coffee is a drink."))
        assertEquals(ToolCallParseResult.NoToolCall, ToolCallParser.parse(""))
    }

    @Test
    fun aWholeValidPayloadDecodesOnTheStrictRung() {
        val parsed = assertIs<ToolCallParseResult.Parsed>(
            ToolCallParser.parse(framed("""{"name":"maps.search","args":{"query":"coffee"}}""")),
        )
        assertEquals("maps.search", parsed.call.name)
        assertEquals("coffee", parsed.call.args["query"]?.jsonPrimitive?.content)
    }

    @Test
    fun spanExtractionRescuesAValidCallWrappedInProse() {
        val result = ToolCallParser.parse(
            framed("""Sure! Here you go: {"name":"maps.search","args":{"query":"coffee"}} — enjoy!"""),
        )

        val parsed = assertIs<ToolCallParseResult.Parsed>(result)
        assertEquals("maps.search", parsed.call.name)
        assertEquals("coffee", parsed.call.args["query"]?.jsonPrimitive?.content)
    }

    @Test
    fun spanExtractionIgnoresAnythingAfterTheFirstBalancedSpan() {
        val result = ToolCallParser.parse(
            framed("""{"name":"maps.search","args":{"query":"x"}} hope that helps, let me know"""),
        )

        val parsed = assertIs<ToolCallParseResult.Parsed>(result)
        assertEquals("x", parsed.call.args["query"]?.jsonPrimitive?.content)
    }

    @Test
    fun spanExtractionRespectsStringLiteralsAndBackslashEscapes() {
        // The `}` inside the query value must not end the span early, and the
        // escaped quote must not flip the in-string flag.
        val result = ToolCallParser.parse(
            framed("""here: {"name":"maps.search","args":{"query":"a } b \" c"}} trailing"""),
        )

        val parsed = assertIs<ToolCallParseResult.Parsed>(result)
        assertEquals("a } b \" c", parsed.call.args["query"]?.jsonPrimitive?.content)
    }

    @Test
    fun aWrappingMarkdownCodeFenceIsStripped() {
        val result = ToolCallParser.parse(
            "${ToolCallFrame.OPENER}\n```json\n" +
                """{"name":"maps.search","args":{"query":"coffee"}}""" +
                "\n```\n${ToolCallFrame.CLOSER}",
        )

        val parsed = assertIs<ToolCallParseResult.Parsed>(result)
        assertEquals("maps.search", parsed.call.name)
    }

    @Test
    fun aFenceWithoutALanguageTagIsStripped() {
        val result = ToolCallParser.parse(
            "${ToolCallFrame.OPENER}\n```\n" +
                """{"name":"maps.search","args":{"query":"coffee"}}""" +
                "\n```\n${ToolCallFrame.CLOSER}",
        )

        assertIs<ToolCallParseResult.Parsed>(result)
    }

    @Test
    fun twoTopLevelObjectsAreRejectedAndNeverPartiallyHonouredByTheRescue() {
        val result = ToolCallParser.parse(
            framed(
                """{"name":"maps.search","args":{"query":"a"}} then """ +
                    """{"name":"dialer.call","args":{"to":"1"}}""",
            ),
        )

        val error = assertIs<ToolCallParseResult.ProtocolError>(result)
        assertEquals(ProtocolErrorKind.MULTIPLE_OBJECTS, error.kind)
        assertTrue(error.detail.contains("2"), error.detail)
    }

    @Test
    fun twoObjectsInsideACodeFenceAreStillRejected() {
        val result = ToolCallParser.parse(
            "${ToolCallFrame.OPENER}\n```json\n" +
                """{"name":"maps.search","args":{"query":"a"}}""" + "\n" +
                """{"name":"dialer.call","args":{"to":"1"}}""" +
                "\n```\n${ToolCallFrame.CLOSER}",
        )

        assertEquals(
            ProtocolErrorKind.MULTIPLE_OBJECTS,
            assertIs<ToolCallParseResult.ProtocolError>(result).kind,
        )
    }

    @Test
    fun aPayloadThatStaysMalformedAfterTheRescueIsRefusedWithTheStrictReason() {
        // Balanced braces but an invalid value: span extraction returns the same
        // text, so the strict error stands and nothing is dispatched from it.
        val result = ToolCallParser.parse(
            framed("""{"name": "maps.search", "args": {"query": }}"""),
        )

        assertEquals(
            ProtocolErrorKind.MALFORMED_JSON,
            assertIs<ToolCallParseResult.ProtocolError>(result).kind,
        )
    }

    @Test
    fun anEmptyFrameIsRefused() {
        assertEquals(
            ProtocolErrorKind.EMPTY_FRAME,
            assertIs<ToolCallParseResult.ProtocolError>(
                ToolCallParser.parse("${ToolCallFrame.OPENER}\n${ToolCallFrame.CLOSER}"),
            ).kind,
        )
    }

    @Test
    fun aFrameCarryingOnlyProseIsRefusedAndNotGuessedAt() {
        val result = ToolCallParser.parse(framed("I will open that for you now."))

        assertIs<ToolCallParseResult.ProtocolError>(result)
    }

    @Test
    fun theLadderIsDeterministic() {
        val raw = framed("""wrap {"name":"maps.search","args":{"query":"coffee"}} tail""")
        assertEquals(ToolCallParser.parse(raw), ToolCallParser.parse(raw))
    }

    @Test
    fun fenceStrippingLeavesAFenceInsideAStringValueAlone() {
        // Only a fence that wraps the whole payload is stripped.
        val kept = ToolCallParser.stripCodeFence("""{"name":"maps.search","args":{"q":"```"}}""")
        assertEquals("""{"name":"maps.search","args":{"q":"```"}}""", kept)
    }
}
