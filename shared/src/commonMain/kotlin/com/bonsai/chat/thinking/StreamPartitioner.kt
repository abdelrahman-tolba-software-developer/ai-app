package com.bonsai.chat.thinking

/**
 * Splits a raw assistant token stream into a reasoning trace and the final
 * answer (requirement #4).
 *
 * The model closes its thinking section with a special marker (the open
 * marker is prefilled into the prompt). Text before the
 * first completed delimiter is thinking; text after it is the answer. The
 * parser is a pure function of the accumulated buffer, recomputed per chunk
 * — chunk sizes are ~tens of bytes against a few KB of text, so the linear
 * rescans are negligible and the logic stays obviously correct.
 */
class StreamPartitioner(
    /** When false (Quick level), everything is the answer. */
    private val thinkingEnabled: Boolean,
    /** Strip the open marker the fallback prompt asks for. */
    private val stripOpenTag: Boolean = true,
) {
    data class Delta(val thinking: String, val answer: String)

    private val sb = StringBuilder()
    private var lastThinking = ""
    private var lastAnswer = ""

    private val delimiters: List<String> = listOf(
        CotTags.THINK_CLOSE,
        CotTags.IM_END,
        CotTags.TURN_END,
        CotTags.EOT_ID,
        "\n\nuser",
        "\n\nassistant",
    )

    /** Index where the answer text starts, or -1 while still thinking. */
    private var answerStart: Int = -1

    /** Index where the delimiter that ended thinking starts (never leaked). */
    private var delimiterStart: Int = -1

    fun push(chunk: String): Delta {
        sb.append(chunk)
        if (thinkingEnabled && answerStart < 0) {
            val (idx, len) = firstDelimiter()
            if (idx >= 0) {
                delimiterStart = idx
                answerStart = idx + len
            }
        }
        val t = currentThinking()
        val a = currentAnswer()
        val delta = Delta(
            thinking = if (t.startsWith(lastThinking)) t.substring(lastThinking.length) else t,
            answer = if (a.startsWith(lastAnswer)) a.substring(lastAnswer.length) else a,
        )
        lastThinking = t
        lastAnswer = a
        return delta
    }

    private fun firstDelimiter(): Pair<Int, Int> {
        var bestIdx = -1
        var bestLen = 0
        for (d in delimiters) {
            val idx = sb.indexOf(d)
            if (idx >= 0 && (bestIdx < 0 || idx < bestIdx)) {
                bestIdx = idx
                bestLen = d.length
            }
        }
        return bestIdx to bestLen
    }

    fun currentThinking(): String {
        if (!thinkingEnabled) return ""
        // once the delimiter is complete we cut exactly at it; while thinking
        // is still streaming, hide a partial delimiter fragment
        val raw = if (delimiterStart >= 0) {
            sb.substring(0, delimiterStart)
        } else {
            sb.substring(0, hidePartialDelimiter(sb.length))
        }
        return stripOpen(raw).trimEnd()
    }

    /**
     * When a delimiter is only partially streamed at the tail of the thinking
     * section, cut the visible thinking before that fragment so the UI never
     * flashes `<|end` mid-token.
     */
    private fun hidePartialDelimiter(until: Int): Int {
        val tail = sb.substring(0, until)
        for (d in delimiters) {
            for (len in 1 until d.length) {
                if (tail.endsWith(d.substring(0, len))) return until - len
            }
        }
        return until
    }

    fun currentAnswer(): String {
        if (!thinkingEnabled) return trimAnswer(sb.toString())
        if (answerStart < 0) return ""
        return trimAnswer(sb.substring(answerStart))
    }

    private fun trimAnswer(s: String): String {
        // cut at the next delimiter if one appears inside the answer zone
        var end = s.length
        for (d in delimiters) {
            val i = s.indexOf(d)
            if (i in 0 until end) end = i
        }
        return s.substring(0, end)
    }

    // the template prefills the open marker, but the model may still repeat it
    private fun stripOpen(s: String): String =
        if (stripOpenTag) s.trimStart().removePrefix(CotTags.THINK_OPEN).trimStart() else s

    /** Final (thinking, answer) pair, fully trimmed. */
    fun finish(): Pair<String, String> =
        currentThinking().trim() to trimAnswer(
            if (thinkingEnabled) {
                if (answerStart >= 0) sb.substring(answerStart) else ""
            } else {
                sb.toString()
            },
        ).trim()

    companion object {
        /** Trim a completed turn's raw text into (thinking, answer). */
        fun split(raw: String, thinkingEnabled: Boolean): Pair<String, String> {
            val p = StreamPartitioner(thinkingEnabled)
            p.push(raw)
            return p.finish()
        }
    }
}
