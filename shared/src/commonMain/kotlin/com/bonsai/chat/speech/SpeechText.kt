package com.bonsai.chat.speech

/**
 * Turning a model reply into something a synthesiser can say out loud.
 *
 * Two separate jobs, both cheap to get wrong:
 *  - [plainSpeechText] strips the markdown the model emits for *reading* —
 *    fences, emphasis, bullets, link targets — which a voice renders as noise
 *    ("backtick backtick backtick def main").
 *  - [speechChunks] slices what's left into sayable pieces. Android's
 *    `TextToSpeech` silently truncates past ~4k characters, and one long
 *    utterance means the stop button waits out the whole paragraph. Sentence
 *    boundaries also give the OS voices their natural pauses.
 */

/** Fenced blocks, including an unterminated one at end of reply. */
private val codeFence = Regex("```[\\s\\S]*?(?:```|$)")

/** `inline code` keeps its content and loses the ticks. */
private val inlineCode = Regex("`+([^`\n]+)`+")

/** [label](url) -> label. The URL is for eyes, not ears. */
private val markdownLink = Regex("\\[([^\\]]+)]\\([^)]*\\)")

/** Bare URLs, dropped rather than spelled out. */
private val bareUrl = Regex("\\s?https?://\\S+")

/** ATX headings, blockquotes, bullets: the marker goes, the words stay. */
private val blockMarker = Regex("(?m)^\\s{0,3}(#{1,6}|>|[-*+])\\s+")

/** Table separator rows (|---|:--:|) carry no speech at all. */
private val tableDivider = Regex("(?m)^\\s*\\|?[\\s:|-]*-[\\s:|-]*\\|?\\s*$")

/** **bold**, __italics__, ~~strike~~. */
private val emphasis = Regex("[*_~]{1,3}(\\S(?:.*?\\S)?)[*_~]{1,3}")

/** Pipe table delimiters become a comma so columns do not run together. */
private val tablePipe = Regex("\\s*\\|\\s*")

/**
 * A sentence end: terminator followed by whitespace or the end of the text, so
 * "v1.2" and "e.g. this" stay glued to what they belong to.
 */
private val sentenceEnd = Regex("(?<=[.!?\\u2026])[\"')\\]]*(?=(?:\\s|$))")

/** Long-sentence fallbacks, most preferred first. */
private val softBreaks = listOf(Regex(",\\s"), Regex(";\\s"), Regex("\\s"))

/**
 * Markdown -> prose. Collapses all whitespace, since newlines mean nothing to a
 * voice and multiple spaces only make chunk accounting harder.
 */
fun plainSpeechText(raw: String): String {
    if (raw.isBlank()) return ""
    val stripped = raw
        .replace(codeFence, " ")
        .replace(tableDivider, " ")
        .replace(markdownLink, "$1")
        .replace(bareUrl, " ")
        .replace(inlineCode, "$1")
        .replace(blockMarker, "")
        .replace(emphasis, "$1")
        .replace(tablePipe, ", ")
        .replace(Regex("\\s+"), " ")
        .trim()
    // A lone em-dash or colon at a cut point reads as a stutter.
    return stripped
        .replace(Regex("\\s*[:;—–-]\\s*$"), "")
        // Table rows leave stacked or edge commas: | a || b | -> ", a, , b,"
        .replace(Regex("(?:\\s*,\\s*){2,}"), ", ")
        .replace(Regex("^\\s*,\\s*"), "")
        .replace(Regex("\\s*,\\s*$"), "")
        .trim()
}

/**
 * Split into sayable pieces, each at most [maxChars] where the text allows it.
 * Returns nothing for blank or code-only input, so callers can skip silently
 * rather than playing a beat of silence.
 */
fun speechChunks(raw: String, maxChars: Int = 220): List<String> {
    val text = plainSpeechText(raw)
    if (text.isEmpty()) return emptyList()

    val out = mutableListOf<String>()
    val buffer = StringBuilder()
    for (sentence in text.split(sentenceEnd).map(String::trim).filter(String::isNotEmpty)) {
        if (sentence.length > maxChars) {
            flush(buffer, out)
            out += splitLongSentence(sentence, maxChars)
            continue
        }
        // +1 for the space that will join them
        if (buffer.isNotEmpty() && buffer.length + sentence.length + 1 > maxChars) {
            flush(buffer, out)
        }
        if (buffer.isNotEmpty()) buffer.append(' ')
        buffer.append(sentence)
    }
    flush(buffer, out)
    return out
}

private fun flush(buffer: StringBuilder, into: MutableList<String>) {
    if (buffer.isNotBlank()) into += buffer.toString().trim()
    buffer.setLength(0)
}

/** Prefer commas, then semicolons, then words; hard-cut only one long word. */
private fun splitLongSentence(sentence: String, maxChars: Int): List<String> {
    val out = mutableListOf<String>()
    var rest = sentence
    while (rest.length > maxChars) {
        val window = rest.substring(0, maxChars)
        val cut = softBreaks
            .asSequence()
            .mapNotNull { match -> match.findAll(window).lastOrNull()?.range?.last }
            .firstOrNull()
            ?: window.lastIndexOf(' ').takeIf { it > maxChars / 3 }
            ?: maxChars
        if (cut <= 0) break
        // A slice of pure punctuation carries nothing to say; drop it.
        val piece = rest.substring(0, cut).trim()
        if (piece.any(Char::isLetterOrDigit)) out += piece
        rest = rest.substring(cut).trim()
        if (rest.isEmpty()) break
    }
    if (rest.isNotEmpty()) out += rest
    return out.filter(String::isNotEmpty)
}
