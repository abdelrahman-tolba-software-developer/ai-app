package com.bonsai.chat.agent

import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.MapsNavigateTool
import com.bonsai.chat.agent.tools.PhoneDialTool
import com.bonsai.chat.agent.tools.WhatsAppOpenChatTool
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The one-to-one English/Arabic parity table for every user-facing sentence the
 * three external hand-offs (tickets 11–13) can produce, in the shape the contacts
 * parity test established: both sides present, never collapsed into one string,
 * the Arabic side in Arabic script and the English side not.
 *
 * The sentences are produced by the pure [stepSentence] / [stepChipLabel] /
 * [stepChipDetail] functions, never by the model, so a table walked over every
 * tool, every outcome and every failure kind is the whole surface. A row that
 * fails means one language was left behind — a sentence shipped in English only,
 * or an Arabic sentence that fell back to a Latin literal.
 */
class ExternalHandOffPhrasesParityTest {

    private data class Row(val key: String, val english: String, val arabic: String)

    private val toolNames = listOf(
        PhoneDialTool.NAME,
        WhatsAppOpenChatTool.NAME,
        MapsNavigateTool.NAME,
    )

    @Test
    fun everyHandOffSentenceIsPresentInBothLanguagesAndTheyNeverCollapseIntoOne() {
        val table = parityTable()
        assertTrue(table.isNotEmpty(), "the table must cover the sentences")
        table.forEach { row ->
            assertTrue(row.english.isNotBlank(), "${row.key}: English side is blank")
            assertTrue(row.arabic.isNotBlank(), "${row.key}: Arabic side is blank")
            assertNotEquals(row.english, row.arabic, "${row.key}: the two languages collapsed into one string")
            assertTrue(row.arabic.hasArabic(), "${row.key}: Arabic side carries no Arabic script -> ${row.arabic}")
            assertFalse(row.english.hasArabic(), "${row.key}: English side carries Arabic script -> ${row.english}")
        }
    }

    @Test
    fun everyChipLabelIsBilingual() {
        toolNames.forEach { name ->
            val english = stepChipLabel(name, ResponseLanguage.ENGLISH)
            val arabic = stepChipLabel(name, ResponseLanguage.ARABIC)
            assertNotEquals(english, arabic, "$name: the chip label collapsed into one language")
            assertTrue(arabic.hasArabic(), "$name: the Arabic chip label carries no Arabic script -> $arabic")
            assertFalse(english.hasArabic(), "$name: the English chip label carries Arabic script -> $english")
        }
    }

    @Test
    fun theChipLabelsNameTheirOwnToolAndNotTheGenericFallback() {
        // A label that fell through to the generic branch would read the same for
        // all three, which would hide which hand-off the user is being told about.
        val englishLabels = toolNames.map { stepChipLabel(it, ResponseLanguage.ENGLISH) }
        assertEqualsSize(englishLabels.distinct().size, toolNames.size, "each tool has its own English label")
        assertFalse(englishLabels.contains("Assistant action"), "none falls back to the generic label")
        val arabicLabels = toolNames.map { stepChipLabel(it, ResponseLanguage.ARABIC) }
        assertEqualsSize(arabicLabels.distinct().size, toolNames.size, "each tool has its own Arabic label")
        assertFalse(arabicLabels.contains("إجراء المساعد"), "none falls back to the generic Arabic label")
    }

    @Test
    fun theLoadBearingOpenedSentencesArePinnedToTheirExactLiterals() {
        // The unverifiable hand-off sentence is the one a user actually sees, so
        // its exact wording in both languages is pinned rather than merely parity-
        // checked: it must say the app was opened and that what happened next is
        // unknown, in each language.
        assertEqualsLiteral(
            "I opened the dialler with that number ready. I can't tell what happened next — please check the Phone app.",
            stepSentence(PhoneDialTool.NAME, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ENGLISH),
        )
        assertEqualsLiteral(
            "I opened the WhatsApp chat with your message ready to review. " +
                "I can't tell what happened next — please check WhatsApp.",
            stepSentence(WhatsAppOpenChatTool.NAME, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ENGLISH),
        )
        assertEqualsLiteral(
            "I opened a route to that destination in Maps. I can't tell what happened next — please check the Maps app.",
            stepSentence(MapsNavigateTool.NAME, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ENGLISH),
        )
        assertTrue(
            stepSentence(PhoneDialTool.NAME, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ARABIC)
                .contains("لا أستطيع معرفة ما حدث بعد ذلك"),
            "the Arabic dial sentence carries the same 'I can't tell what happened next'",
        )
    }

    // ---- the table ----------------------------------------------------------

    private fun parityTable(): List<Row> = buildList {
        StepOutcome.entries.forEach { outcome ->
            val failures = if (outcome == StepOutcome.FAILED) FailureKind.entries + listOf(null) else listOf(null)
            failures.forEach { failure ->
                toolNames.forEach { name ->
                    add(
                        Row(
                            key = "sentence:$name:$outcome:$failure",
                            english = stepSentence(name, outcome, failure, ResponseLanguage.ENGLISH),
                            arabic = stepSentence(name, outcome, failure, ResponseLanguage.ARABIC),
                        ),
                    )
                    add(
                        Row(
                            key = "chipDetail:$name:$outcome:$failure",
                            english = stepChipDetail(name, outcome, failure, ResponseLanguage.ENGLISH),
                            arabic = stepChipDetail(name, outcome, failure, ResponseLanguage.ARABIC),
                        ),
                    )
                }
            }
        }
    }

    private fun assertEqualsLiteral(expected: String, actual: String) {
        assertTrue(expected == actual, "expected <$expected> but was <$actual>")
    }

    private fun assertEqualsSize(actual: Int, expected: Int, message: String) {
        assertTrue(actual == expected, "$message (expected $expected, was $actual)")
    }

    private fun String.hasArabic(): Boolean = any { it in '\u0600'..'\u06FF' }
}
