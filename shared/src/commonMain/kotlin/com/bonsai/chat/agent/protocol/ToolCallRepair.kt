package com.bonsai.chat.agent.protocol

import com.bonsai.chat.agent.tools.ArgType

/**
 * The single repair turn's instruction, built deterministically from the
 * failure it is repairing.
 *
 * ADR 0001 allows **exactly one** repair turn per Agent Turn and only for a
 * structural parse or a validation error. Each builder therefore carries the
 * three things the spec fixes: the payload the model actually emitted, verbatim;
 * the parser's or validator's specific reason; and the instruction to emit only
 * the corrected object. Nothing here is model-written and nothing here invents
 * a value — a repair turn asks the model to fix the shape of what it already
 * said, never to supply an argument the user did not give.
 *
 * The text is a `USER`-role message appended after the conversation history,
 * because the chat role set has no TOOL role. It is written in English on
 * purpose: it is protocol scaffolding for the model, not a sentence the user
 * reads. The user-facing refusal stays in the language the user wrote in.
 */
object ToolCallRepair {

    private const val ONLY_CORRECTED =
        "Reply with only the corrected tool call inside the frame, and nothing else."

    /** A payload that did not decode or had the wrong shape. */
    fun structural(payload: String, detail: String): String = buildString {
        append("Your last reply could not be used as a tool call.\n")
        append("You wrote:\n").append(payload.trim()).append("\n\n")
        append("Problem: ").append(detail.trim()).append('\n')
        append("A tool call is exactly one JSON object with the keys \"name\" and \"args\", ")
            .append("framed by ").append(ToolCallFrame.OPENER).append(" and ")
            .append(ToolCallFrame.CLOSER).append(".\n")
        append(ONLY_CORRECTED)
    }

    /** A well-formed call that named a tool the registry does not hold. */
    fun unknownTool(payload: String, name: String, validNames: List<String>): String = buildString {
        append("Your last reply named a tool that does not exist.\n")
        append("You wrote:\n").append(payload.trim()).append("\n\n")
        append("Problem: there is no tool called \"").append(name).append("\".\n")
        append("The valid tool names are: ").append(validNames.joinToString(", ")).append(".\n")
        append("If none of them fits, write no frame at all and answer in plain text.\n")
        append(ONLY_CORRECTED)
    }

    /** A well-formed call whose arguments did not validate against the tool's shape. */
    fun invalidArgument(
        payload: String,
        toolName: String,
        key: String,
        expected: ArgType,
        detail: String,
    ): String = buildString {
        append("Your last tool call had an argument problem.\n")
        append("You wrote:\n").append(payload.trim()).append("\n\n")
        append("Problem: ").append(detail.trim()).append('\n')
        append("The tool \"").append(toolName).append("\" needs the argument \"")
            .append(key).append("\" as ").append(expected.name.lowercase()).append(".\n")
        append("Use only a value the user already gave you; do not invent one.\n")
        append(ONLY_CORRECTED)
    }
}
