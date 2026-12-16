package com.bonsai.chat.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The markdown-to-prose and chunking rules. What matters here is what a voice
 * would otherwise read out loud ("backtick", a URL, a table's pipes), and that no
 * chunk exceeds the caller's limit — Android truncates long utterances.
 */
class SpeechTextTest {

    // ---- plainSpeechText ----------------------------------------------------

    @Test
    fun fencedCodeDisappearsEntirely() {
        val text = plainSpeechText("Here is the function:\n```kotlin\nfun main() { println(1) }\n```\nIt prints one.")
        assertEquals("Here is the function: It prints one.", text)
    }

    @Test
    fun unterminatedFenceIsStillDropped() {
        // replies get cut off mid-code-block all the time; the now-dangling
        // colon is trimmed too, so the voice does not stop on nothing
        assertEquals("Starting now", plainSpeechText("Starting now:\n```python\nfor i in range"))
    }

    @Test
    fun inlineCodeKeepsWordsLosesTicks() {
        assertEquals("call toString on it", plainSpeechText("call `toString` on it"))
    }

    @Test
    fun linkKeepsLabelDropsTarget() {
        assertEquals("see the docs for details", plainSpeechText("see [the docs](https://example.com/a/b) for details"))
    }

    @Test
    fun bareUrlIsNotSpelledOut() {
        // the pattern eats the space before the URL, so the sentence closes up
        assertEquals("more at later", plainSpeechText("more at https://example.com/long/path later"))
    }

    @Test
    fun headingsAndBulletsLoseMarkers() {
        val text = plainSpeechText("## Setup\n- first step\n* second step\n> quoted")
        assertEquals("Setup first step second step quoted", text)
    }

    @Test
    fun emphasisMarkersAreRemoved() {
        assertEquals("very important note", plainSpeechText("**very** __important__ ~~note~~"))
    }

    @Test
    fun tableSeparatorRowIsSilentAndPipesBecomeCommas() {
        val text = plainSpeechText("| Model | Size |\n|---|---|\n| 2B | 500 MB |")
        assertEquals("Model, Size, 2B, 500 MB", text)
    }

    @Test
    fun trailingColonOrDashIsTrimmed() {
        assertEquals("The answer is", plainSpeechText("The answer is:"))
        assertEquals("Nearly there", plainSpeechText("Nearly there —"))
    }

    @Test
    fun blankAndCodeOnlyYieldNothing() {
        assertEquals("", plainSpeechText(""))
        assertEquals("", plainSpeechText("   \n  "))
        assertEquals("", plainSpeechText("```\ncode only\n```"))
    }

    // ---- speechChunks -------------------------------------------------------

    @Test
    fun shortReplyIsASingleChunk() {
        assertEquals(listOf("One sentence. Two sentences."), speechChunks("One sentence. Two sentences."))
    }

    @Test
    fun versionNumbersAreNotSentenceEnds() {
        assertEquals(listOf("See v1.2 for details."), speechChunks("See v1.2 for details."))
    }

    @Test
    fun everyChunkStaysUnderTheLimit() {
        val reply = (1..40).joinToString(" ") { "Sentence number $it explains something useful about the model." }
        val chunks = speechChunks(reply, maxChars = 120)
        assertTrue(chunks.size > 1, "expected the reply to split")
        chunks.forEach { assertTrue(it.length <= 120, "chunk over limit: ${it.length} -> $it") }
    }

    @Test
    fun chunkingPreservesEveryWord() {
        val reply = "Alpha beta. Gamma delta; epsilon. Zeta eta."
        val joined = speechChunks(reply, maxChars = 14).joinToString(" ")
        assertEquals(plainSpeechText(reply).split(" ").sorted(), joined.split(" ").sorted())
    }

    @Test
    fun oneLongWordIsHardCutRatherThanDropped() {
        val word = "supercalifragilisticexpialidocious"
        val chunks = speechChunks(word, maxChars = 10)
        assertTrue(chunks.isNotEmpty())
        assertEquals(word.replace(" ", ""), chunks.joinToString("").replace(" ", ""))
    }

    @Test
    fun noChunkIsPurePunctuation() {
        val reply = "Yes. " + "well, ".repeat(30) + "no."
        speechChunks(reply, maxChars = 40).forEach { chunk ->
            assertTrue(chunk.any(Char::isLetterOrDigit), "punctuation-only chunk: '$chunk'")
        }
    }

    @Test
    fun codeOnlyReplyProducesNoChunks() {
        assertEquals(emptyList(), speechChunks("```\nfun x() = 1\n```"))
    }
}
