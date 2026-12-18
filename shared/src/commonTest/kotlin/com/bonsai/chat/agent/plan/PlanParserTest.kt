package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.protocol.ToolCallFrame
import com.bonsai.chat.agent.testing.FakeTool
import com.bonsai.chat.agent.tools.ToolRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The whole-plan parse (ADR 0001): **one** planning turn emits the entire ordered
 * `steps` array inside the same frame the single-tool protocol uses, and every
 * tool name and argument shape is validated *before* the plan may be persisted,
 * so a plan that reaches disk is executable rather than merely well-formed.
 *
 * The load-bearing property these tests protect: a step whose tool the registry
 * does not hold, or whose arguments do not validate, fails the whole plan — it is
 * never dropped, reordered or partially honoured.
 */
class PlanParserTest {

    private val registry = ToolRegistry(
        listOf(
            FakeTool(name = "maps.search"),
            FakeTool(name = "contacts.lookup"),
            FakeTool(name = "message.send", args = listOf(FakeTool.arg("to"), FakeTool.arg("message"))),
        ),
    )

    @Test
    fun proseWithNoFrameIsNoPlanNotAnError() {
        val result = PlanParser.parse("Sure, I can help with that.", registry)
        assertIs<PlanParseResult.NoPlan>(result, "no frame means the model did not ask for a plan")
    }

    @Test
    fun aWellFormedTwoStepFrameBecomesAnOrderedExecutableStepList() {
        val raw = frame(
            """{"steps":[
               {"name":"maps.search","args":{"query":"coffee"}},
               {"name":"contacts.lookup","args":{},"optional":true}
            ]}""",
        )
        val planned = assertIs<PlanParseResult.Planned>(PlanParser.parse(raw, registry)).steps

        assertEquals(2, planned.size, "both steps survive, in order")
        assertEquals("maps.search", planned[0].toolName)
        assertEquals("contacts.lookup", planned[1].toolName)
        assertEquals(false, planned[0].optional, "optional defaults to false")
        assertEquals(true, planned[1].optional, "an explicit optional flag is honoured")
    }

    @Test
    fun anEmptyFrameIsAnError() {
        val result = PlanParser.parse("${ToolCallFrame.OPENER}\n   \n${ToolCallFrame.CLOSER}", registry)
        assertEquals(PlanErrorKind.EMPTY_FRAME, assertIs<PlanParseResult.PlanError>(result).kind)
    }

    @Test
    fun malformedJsonIsAnError() {
        val result = PlanParser.parse(frame("""{"steps":[ {"name": } ]}"""), registry)
        assertEquals(PlanErrorKind.MALFORMED_JSON, assertIs<PlanParseResult.PlanError>(result).kind)
    }

    @Test
    fun aPayloadThatIsNotAStepsObjectIsTheWrongShape() {
        // A single-tool frame must never be mistaken for a plan.
        val result = PlanParser.parse(frame("""{"name":"maps.search","args":{}}"""), registry)
        assertEquals(PlanErrorKind.WRONG_SHAPE, assertIs<PlanParseResult.PlanError>(result).kind)
    }

    @Test
    fun anEmptyStepsArrayIsNoSteps() {
        val result = PlanParser.parse(frame("""{"steps":[]}"""), registry)
        assertEquals(PlanErrorKind.NO_STEPS, assertIs<PlanParseResult.PlanError>(result).kind)
    }

    @Test
    fun moreThanTheHardCapOfStepsIsRejectedAndNotTruncated() {
        val steps = (1..(Plan.MAX_STEPS + 1)).joinToString(",") {
            """{"name":"maps.search","args":{}}"""
        }
        val result = PlanParser.parse(frame("""{"steps":[$steps]}"""), registry)
        assertEquals(
            PlanErrorKind.TOO_MANY_STEPS,
            assertIs<PlanParseResult.PlanError>(result).kind,
            "the ${Plan.MAX_STEPS}-step cap is enforced at parse, never by silently dropping steps",
        )
    }

    @Test
    fun exactlyTheCapOfStepsIsAccepted() {
        val steps = (1..Plan.MAX_STEPS).joinToString(",") {
            """{"name":"maps.search","args":{}}"""
        }
        val planned = assertIs<PlanParseResult.Planned>(PlanParser.parse(frame("""{"steps":[$steps]}"""), registry))
        assertEquals(Plan.MAX_STEPS, planned.steps.size)
    }

    @Test
    fun anUnknownToolFailsTheWholePlan() {
        val raw = frame(
            """{"steps":[
               {"name":"maps.search","args":{}},
               {"name":"whatsapp.open_chat","args":{}}
            ]}""",
        )
        val error = assertIs<PlanParseResult.PlanError>(PlanParser.parse(raw, registry))
        assertEquals(PlanErrorKind.UNKNOWN_TOOL, error.kind)
        assertTrue(error.detail.contains("whatsapp.open_chat"), "the detail names the offending tool")
    }

    @Test
    fun aMissingRequiredArgumentFailsTheWholePlan() {
        // message.send declares two required args; the step supplies neither.
        val raw = frame(
            """{"steps":[
               {"name":"maps.search","args":{}},
               {"name":"message.send","args":{}}
            ]}""",
        )
        assertEquals(
            PlanErrorKind.INVALID_ARGUMENT,
            assertIs<PlanParseResult.PlanError>(PlanParser.parse(raw, registry)).kind,
        )
    }

    private fun frame(payload: String): String =
        "${ToolCallFrame.OPENER}\n$payload\n${ToolCallFrame.CLOSER}"
}
