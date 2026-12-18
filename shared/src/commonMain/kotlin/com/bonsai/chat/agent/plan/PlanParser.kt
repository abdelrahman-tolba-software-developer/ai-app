package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.protocol.ToolArgsResult
import com.bonsai.chat.agent.protocol.ToolArgsValidator
import com.bonsai.chat.agent.protocol.ToolCallFrame
import com.bonsai.chat.agent.protocol.ToolCallParser
import com.bonsai.chat.agent.tools.ToolRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** One validated step the planning turn asked for, before it becomes a [PlanStep]. */
data class PlannedStep(
    val toolName: String,
    val args: JsonObject,
    val optional: Boolean,
)

/** Why a planning turn's output could not become a plan. Every case is a value, never a crash. */
enum class PlanErrorKind {
    /** The frame was opened but carried no object. */
    EMPTY_FRAME,
    /** The payload is not JSON at all. */
    MALFORMED_JSON,
    /** Valid JSON that is not a `{ "steps": [...] }` object. */
    WRONG_SHAPE,
    /** A well-formed plan object with an empty `steps` array. */
    NO_STEPS,
    /** More than [Plan.MAX_STEPS] steps: the hard cap (ticket 16, ADR 0001). */
    TOO_MANY_STEPS,
    /** A step named a tool the registry does not hold. */
    UNKNOWN_TOOL,
    /** A step's arguments are missing a required key or carry a wrong type. */
    INVALID_ARGUMENT,
}

/** What the whole-plan parse made of one planning turn's output. */
sealed interface PlanParseResult {

    /** A fully validated, executable step list — the only result that may be persisted. */
    data class Planned(val steps: List<PlannedStep>) : PlanParseResult

    /**
     * No frame was opened, so the model did not ask for a plan and answered in
     * prose. Legitimate, not an error: the turn falls through to the ordinary
     * single-tool / plain-chat path.
     */
    data object NoPlan : PlanParseResult

    /** The output cannot become a plan. Nothing is persisted and nothing is dispatched. */
    data class PlanError(val kind: PlanErrorKind, val detail: String) : PlanParseResult
}

/**
 * Parses and validates the whole-plan object one planning turn emits.
 *
 * ADR 0001 fixes the shape: **one whole-plan turn** in which the model emits the
 * entire ordered `steps` array at once, inside the same `<<TOOL>> … <<END>>`
 * frame the single-tool protocol uses, as one object
 * `{"steps":[{"name":…,"args":{…},"optional":…}, …]}`. This parser is the
 * plan-shaped sibling of [ToolCallParser]: it reuses the frame sentinels and the
 * code-fence stripping, but decodes a `steps` array rather than a single
 * `{name, args}` object, so the two never confuse one shape for the other.
 *
 * The load-bearing property, per ticket 16: **every tool name and argument shape
 * is validated before the plan is persisted, so a plan that reaches disk is
 * executable.** A step whose tool the registry does not hold, or whose arguments
 * do not validate against that tool's declared shape, fails the whole plan —
 * it is never dropped, reordered or partially honoured. The hard cap of
 * [Plan.MAX_STEPS] steps is enforced here too.
 */
object PlanParser {

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(raw: String, registry: ToolRegistry): PlanParseResult {
        val payload = framePayload(raw) ?: return PlanParseResult.NoPlan
        val trimmed = ToolCallParser.stripCodeFence(payload).trim()
        if (trimmed.isEmpty()) return error(PlanErrorKind.EMPTY_FRAME, "the frame carried no JSON object")

        val element = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()
            ?: return error(PlanErrorKind.MALFORMED_JSON, "the plan payload is not valid JSON")

        val obj = element as? JsonObject
            ?: return error(PlanErrorKind.WRONG_SHAPE, "the plan payload is not a JSON object")

        val stepsElement = obj["steps"]
            ?: return error(PlanErrorKind.WRONG_SHAPE, "the plan object has no 'steps' array")
        val stepsArray = stepsElement as? JsonArray
            ?: return error(PlanErrorKind.WRONG_SHAPE, "the 'steps' key must be an array")

        if (stepsArray.isEmpty()) return error(PlanErrorKind.NO_STEPS, "the plan carried no steps")
        if (stepsArray.size > Plan.MAX_STEPS) {
            return error(
                PlanErrorKind.TOO_MANY_STEPS,
                "the plan carried ${stepsArray.size} steps; at most ${Plan.MAX_STEPS} are allowed",
            )
        }

        val planned = ArrayList<PlannedStep>(stepsArray.size)
        for ((index, stepElement) in stepsArray.withIndex()) {
            val stepObj = stepElement as? JsonObject
                ?: return error(PlanErrorKind.WRONG_SHAPE, "step ${index + 1} is not a JSON object")

            val name = (stepObj["name"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                ?: return error(PlanErrorKind.WRONG_SHAPE, "step ${index + 1} has no string 'name'")
            if (name.isBlank()) {
                return error(PlanErrorKind.WRONG_SHAPE, "step ${index + 1} has a blank 'name'")
            }

            val rawArgs = when (val a = stepObj["args"]) {
                null -> JsonObject(emptyMap())
                is JsonObject -> a
                else -> return error(PlanErrorKind.WRONG_SHAPE, "step ${index + 1} 'args' must be an object")
            }

            val optional = (stepObj["optional"] as? JsonPrimitive)?.booleanOrNull ?: false

            // Validate against the registry and the tool's declared shape, so a
            // plan that reaches disk is executable rather than merely well-formed.
            val tool = registry.find(name)
                ?: return error(PlanErrorKind.UNKNOWN_TOOL, "step ${index + 1} named an unknown tool '$name'")

            val args = when (val validated = ToolArgsValidator.validate(tool, rawArgs)) {
                is ToolArgsResult.Invalid -> return error(
                    PlanErrorKind.INVALID_ARGUMENT,
                    "step ${index + 1} ('$name') ${validated.detail}",
                )
                is ToolArgsResult.Ok -> validated.args
            }

            planned += PlannedStep(toolName = name, args = args, optional = optional)
        }

        return PlanParseResult.Planned(planned)
    }

    /**
     * The trimmed payload between the frame opener and its closer, or null when
     * no opener was emitted. Mirrors [ToolCallParser]'s frame handling: a closer
     * the engine already trimmed is fine, because everything after the opener is
     * the payload.
     */
    private fun framePayload(raw: String): String? {
        val text = raw.trim()
        val openerAt = text.indexOf(ToolCallFrame.OPENER)
        if (openerAt < 0) return null
        val afterOpener = text.substring(openerAt + ToolCallFrame.OPENER.length)
        val closerAt = afterOpener.indexOf(ToolCallFrame.CLOSER)
        return (if (closerAt >= 0) afterOpener.substring(0, closerAt) else afterOpener).trim()
    }

    private fun error(kind: PlanErrorKind, detail: String) = PlanParseResult.PlanError(kind, detail)
}
