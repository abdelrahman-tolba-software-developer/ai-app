package com.bonsai.chat.agent.protocol

import com.bonsai.chat.agent.calendar.IsoDateTime
import com.bonsai.chat.agent.tools.ArgType
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolArg
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What validating a Tool Call's arguments against a tool's declared shape produced. */
sealed interface ToolArgsResult {

    /**
     * The arguments are usable. [args] is the declared subset — keys the tool
     * never declared are dropped rather than passed through, and [droppedKeys]
     * records them so the drop is never silent.
     */
    data class Ok(val args: JsonObject, val droppedKeys: List<String>) : ToolArgsResult

    /** A required key is missing or a value has the wrong type. Nothing is dispatched. */
    data class Invalid(val key: String, val expected: ArgType, val detail: String) : ToolArgsResult
}

/**
 * Validates arguments against the shape a tool declared.
 *
 * The model never supplies a value the tool did not declare: an unknown key is
 * dropped and recorded, and a missing required key or a mistyped value is an
 * error the caller reports rather than repairs. This slice refuses; the single
 * repair turn and the clarification flow that follow it belong to the recovery
 * ticket, and until they land a payload that does not validate is never
 * dispatched.
 */
object ToolArgsValidator {

    fun validate(tool: Tool, args: JsonObject): ToolArgsResult {
        val declared = tool.args.associateBy { it.name }
        val dropped = args.keys.filterNot { it in declared }.sorted()

        val kept = LinkedHashMap<String, JsonElement>()
        for (arg in tool.args) {
            val supplied = args[arg.name]
            // Any declared `*_epoch_ms` argument accepts an ISO-8601 string, which
            // is what a small model can actually write: it keys off the argument's
            // declared name rather than off which tool declared it, so a future
            // tool cannot silently lose the conversion. An unparseable string is
            // left as it is, so the type error below names the real problem.
            val value = if (arg.name.endsWith("_epoch_ms") &&
                supplied is JsonPrimitive && supplied.isString
            ) {
                IsoDateTime.parseToEpochMs(supplied.content)
                    ?.let(::JsonPrimitive) ?: supplied
            } else supplied
            if (value == null) {
                if (arg.required) {
                    return ToolArgsResult.Invalid(
                        key = arg.name,
                        expected = arg.type,
                        detail = "the required argument '${arg.name}' is missing",
                    )
                }
                continue
            }
            if (!matches(arg, value)) {
                return ToolArgsResult.Invalid(
                    key = arg.name,
                    expected = arg.type,
                    detail = "the argument '${arg.name}' must be ${arg.type.name.lowercase()}",
                )
            }
            kept[arg.name] = value
        }

        return ToolArgsResult.Ok(JsonObject(kept), dropped)
    }

    private fun matches(arg: ToolArg, value: JsonElement): Boolean = when (arg.type) {
        ArgType.STRING -> value is JsonPrimitive && value.isString
        ArgType.NUMBER -> value is JsonPrimitive && !value.isString &&
            value.content.toDoubleOrNull() != null
        ArgType.BOOLEAN -> value is JsonPrimitive && !value.isString &&
            (value.content == "true" || value.content == "false")
        ArgType.STRING_LIST -> value is JsonArray &&
            value.all { it is JsonPrimitive && it.isString }
    }
}
