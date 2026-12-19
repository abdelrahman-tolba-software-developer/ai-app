package com.bonsai.chat.agent.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One Tool Call: the JSON object the model emits to request one invocation. */
data class ToolCall(val name: String, val args: JsonObject)

/** Why a payload was refused. Every one of these is a protocol error, never a crash. */
enum class ProtocolErrorKind {
    /** The frame was opened but carried no object. */
    EMPTY_FRAME,
    /** The payload is not JSON at all. */
    MALFORMED_JSON,
    /** More than one top-level object: rejected, never partially honoured. */
    MULTIPLE_OBJECTS,
    /** Valid JSON that is not a `{name, args}` object. */
    WRONG_SHAPE,
    /** The name is not one the registry holds. */
    UNKNOWN_TOOL,
    /** A declared argument is missing or has the wrong type. */
    INVALID_ARGUMENT,
}

/** What the strict parse made of one Agent Turn's output. */
sealed interface ToolCallParseResult {

    /** A well-formed Tool Call. The only result that may lead to a dispatch. */
    data class Parsed(val call: ToolCall) : ToolCallParseResult

    /**
     * No frame was opened at all, so the model asked for no tool and answered
     * in prose. This is a legitimate outcome, not an error — and it is exactly
     * what the pre-closed think prefix exists to make expressible.
     */
    data object NoToolCall : ToolCallParseResult

    /** The output cannot be used. Nothing is ever dispatched from it. */
    data class ProtocolError(val kind: ProtocolErrorKind, val detail: String) : ToolCallParseResult
}

/**
 * The parser: a deterministic ladder that either decodes exactly one Tool Call
 * or refuses. It never guesses and never partially honours a payload.
 *
 * Two entry points share the same decode and the same two load-bearing
 * properties:
 *  - a payload carrying more than one top-level object is **rejected**, never
 *    partially honoured;
 *  - no output ever reaches a tool unless it decoded into `{name, args}`.
 *
 * [parseStrict] is the strict rung on its own: decode the whole payload or
 * refuse it. [parse] is the full ladder the recovery ticket adds — trim, strip
 * an optional markdown code fence, strict-decode the whole payload, and only
 * then fall back to a brace-counted span extraction that rescues a single valid
 * object wrapped in prose or followed by trailing commentary. Span extraction
 * runs *after* the multi-object rejection, so it can never be the thing that
 * picks one object out of two.
 */
object ToolCallParser {

    private val json = Json { ignoreUnknownKeys = false }

    /**
     * Parses one Agent Turn's raw output strictly: decode the whole payload, or
     * refuse it. No fence stripping and no span extraction — that is [parse].
     *
     * A missing opener means no tool was requested. A frame whose closer is
     * already gone is still readable: the engine trims a stop tag from the
     * accumulated text, so everything after the opener is the payload. That is
     * frame termination, not a rescue — the payload still has to decode
     * strictly.
     */
    fun parseStrict(raw: String): ToolCallParseResult {
        val payload = framePayload(raw) ?: return ToolCallParseResult.NoToolCall
        if (payload.isEmpty()) return emptyFrame()

        val topLevelObjects = countTopLevelObjects(payload)
        if (topLevelObjects > 1) return multipleObjects(topLevelObjects)

        return decodeCall(payload)
    }

    /**
     * The full recovery ladder over one Agent Turn's raw output.
     *
     *  1. no opener → [ToolCallParseResult.NoToolCall] (the model answered in
     *     prose, which the pre-closed think prefix exists to make expressible);
     *  2. trim, strip an optional markdown code fence, refuse an empty frame;
     *  3. refuse more than one top-level object — never partially honoured;
     *  4. strict-decode the whole payload; success ends the ladder;
     *  5. otherwise extract the first balanced `{ … }` span — a brace counter
     *     that respects string literals and backslash escapes, ignoring
     *     anything after the first balanced span — and decode that. This is
     *     what rescues a valid call wrapped in a sentence or followed by
     *     trailing commentary.
     *
     * When even the span does not decode, the **strict** error is returned so
     * the caller's single repair turn carries the specific reason.
     */
    fun parse(raw: String): ToolCallParseResult {
        val rawPayload = framePayload(raw) ?: run {
            val text = stripCodeFence(raw.trim())
            when {
                text.startsWith("<tool_call>") && text.endsWith("</tool_call>") ->
                    text.removePrefix("<tool_call>").removeSuffix("</tool_call>")
                text.startsWith("{") && text.contains("\"name\"") && text.contains("\"args\"") -> text
                else -> return ToolCallParseResult.NoToolCall
            }
        }
        val payload = stripCodeFence(rawPayload).trim()
        if (payload.isEmpty()) return emptyFrame()

        val topLevelObjects = countTopLevelObjects(payload)
        if (topLevelObjects > 1) return multipleObjects(topLevelObjects)

        val strict = decodeCall(payload)
        if (strict !is ToolCallParseResult.ProtocolError) return strict

        // Span extraction: rescue one balanced object surrounded by prose. It
        // runs only after the multi-object rejection above, and only decodes a
        // span that differs from the whole payload — otherwise it would just
        // repeat the strict failure.
        val span = firstBalancedSpan(payload)
        if (span != null && span != payload) {
            val rescued = decodeCall(span)
            if (rescued !is ToolCallParseResult.ProtocolError) return rescued
        }
        return strict
    }

    /**
     * The trimmed payload between the frame opener and its closer, or null when
     * no opener was emitted at all. A closer the engine already trimmed is
     * fine: everything after the opener is the payload.
     */
    private fun framePayload(raw: String): String? {
        val text = raw.trim()
        val openerAt = text.indexOf(ToolCallFrame.OPENER)
        if (openerAt < 0) return null
        val afterOpener = text.substring(openerAt + ToolCallFrame.OPENER.length)
        val closerAt = afterOpener.indexOf(ToolCallFrame.CLOSER)
        return (if (closerAt >= 0) afterOpener.substring(0, closerAt) else afterOpener).trim()
    }

    /**
     * Strips one wrapping markdown code fence. Models emit ```` ```json …``` ````
     * despite instructions; the fence is decoration around the payload, never
     * part of it. Only a fence that wraps the whole trimmed payload is removed,
     * so a fence inside a string value is left alone.
     */
    internal fun stripCodeFence(payload: String): String {
        val text = payload.trim()
        if (!text.startsWith("```")) return text
        val afterOpen = text.removePrefix("```")
        // drop an optional language tag on the opening fence line
        val body = afterOpen.substringAfter('\n', afterOpen)
        val fenced = if (body.trimEnd().endsWith("```")) {
            body.trimEnd().removeSuffix("```")
        } else {
            body
        }
        return fenced.trim()
    }

    private fun emptyFrame() = ToolCallParseResult.ProtocolError(
        ProtocolErrorKind.EMPTY_FRAME,
        "the frame carried no JSON object",
    )

    private fun multipleObjects(count: Int) = ToolCallParseResult.ProtocolError(
        ProtocolErrorKind.MULTIPLE_OBJECTS,
        "the payload carries $count top-level objects; exactly one is allowed",
    )

    /**
     * Decodes one payload into `{name, args}` or returns the specific reason it
     * is not a Tool Call. Shared by every rung, so a span is held to exactly
     * the same shape as the whole payload.
     */
    private fun decodeCall(payload: String): ToolCallParseResult {
        val element = runCatching { json.parseToJsonElement(payload) }.getOrNull()
            ?: return ToolCallParseResult.ProtocolError(
                ProtocolErrorKind.MALFORMED_JSON,
                "the payload is not valid JSON",
            )

        val obj = element as? JsonObject
            ?: return ToolCallParseResult.ProtocolError(
                ProtocolErrorKind.WRONG_SHAPE,
                "the payload is not a JSON object",
            )

        val unknownKeys = obj.keys - KEYS
        if (unknownKeys.isNotEmpty()) {
            return ToolCallParseResult.ProtocolError(
                ProtocolErrorKind.WRONG_SHAPE,
                "a tool call has exactly the keys name and args; unexpected: ${unknownKeys.joinToString()}",
            )
        }

        val name = (obj["name"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?: return ToolCallParseResult.ProtocolError(
                ProtocolErrorKind.WRONG_SHAPE,
                "the name key must be a string",
            )
        val args = obj["args"] as? JsonObject
            ?: return ToolCallParseResult.ProtocolError(
                ProtocolErrorKind.WRONG_SHAPE,
                "the args key must be an object",
            )
        if (name.isBlank()) {
            return ToolCallParseResult.ProtocolError(
                ProtocolErrorKind.WRONG_SHAPE,
                "the name key must not be blank",
            )
        }

        return ToolCallParseResult.Parsed(ToolCall(name, args))
    }

    /**
     * The first balanced `{ … }` span in [text], or null when there is none.
     *
     * The same brace counter as [countTopLevelObjects] — it respects string
     * literals and backslash escapes — but it returns the span rather than the
     * count, and stops at the first balanced object, ignoring anything after
     * it. Extraction never picks between two objects: the multi-object
     * rejection in [parse] has already refused that case before this runs.
     */
    private fun firstBalancedSpan(text: String): String? {
        var depth = 0
        var inString = false
        var escaped = false
        var start = -1
        for (i in text.indices) {
            val c = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}' -> if (depth > 0) {
                    depth--
                    if (depth == 0 && start >= 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }

    /**
     * How many top-level objects the payload carries.
     *
     * A brace counter that respects string literals and backslash escapes, so a
     * brace inside an argument value is not mistaken for structure. It counts;
     * it never extracts — a second object is a reason to refuse, not a reason
     * to pick one.
     */
    private fun countTopLevelObjects(text: String): Int {
        var depth = 0
        var inString = false
        var escaped = false
        var count = 0
        for (c in text) {
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) count++
                    depth++
                }
                '}' -> if (depth > 0) depth--
            }
        }
        return count
    }

    private val KEYS = setOf("name", "args")
}
