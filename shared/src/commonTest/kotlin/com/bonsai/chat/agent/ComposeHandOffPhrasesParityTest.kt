package com.bonsai.chat.agent

import com.bonsai.chat.agent.grants.GrantLanguage
import com.bonsai.chat.agent.grants.GrantPhrases
import com.bonsai.chat.agent.tools.AppOpenTool
import com.bonsai.chat.agent.tools.EmailComposeTool
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.SmsComposeTool
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The English/Arabic parity and honesty table for the three compose hand-offs.
 *
 * These tools hand a draft to another application and can never see what
 * happened next, so every sentence they can produce must say a draft was
 * prepared and must not say anything went out. The sentences are the pure
 * [stepSentence] / [stepChipLabel] / [stepChipDetail] functions rather than
 * model output, so walking them over every tool, every outcome and every
 * failure kind covers the whole surface a user can be shown.
 *
 * A hand-off that fell through to the generic wording would still be honest but
 * would name "the other app" instead of Messages or Mail — so the labels and the
 * load-bearing sentences are pinned here, not just their parity.
 */
class ComposeHandOffPhrasesParityTest {

    private data class Row(val key: String, val english: String, val arabic: String)

    private val toolNames = listOf(
        AppOpenTool.NAME,
        SmsComposeTool.NAME,
        EmailComposeTool.NAME,
    )

    /** The outcomes [settle] can produce for a tool that declares itself unverifiable. */
    private val reachableOutcomes = listOf(
        StepOutcome.PREPARED,
        StepOutcome.LAUNCHED,
        StepOutcome.UNVERIFIABLE,
        StepOutcome.UNKNOWN,
        StepOutcome.SKIPPED,
        StepOutcome.FAILED,
    )

    @Test
    fun everyComposeSentenceIsPresentInBothLanguagesAndTheyNeverCollapseIntoOne() {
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
    fun noReachableSentenceClaimsAnythingWasSentOrDelivered() {
        // The invariant, stated as a scan rather than as a literal: whatever the
        // outcome, a compose hand-off never claims the draft left the app.
        reachableOutcomes.forEach { outcome ->
            (FailureKind.entries + listOf(null)).forEach { failure ->
                toolNames.forEach { name ->
                    listOf(ResponseLanguage.ENGLISH, ResponseLanguage.ARABIC).forEach { language ->
                        val text = stepSentence(name, outcome, failure, language) + " " +
                            stepChipDetail(name, outcome, failure, language)
                        assertFalse(text.claimsDelivery(), "$name/$outcome/$failure/$language claims delivery -> $text")
                    }
                }
            }
        }
    }

    @Test
    fun everyChipLabelIsBilingualAndNamesItsOwnHandOff() {
        toolNames.forEach { name ->
            val english = stepChipLabel(name, ResponseLanguage.ENGLISH)
            val arabic = stepChipLabel(name, ResponseLanguage.ARABIC)
            assertNotEquals(english, arabic, "$name: the chip label collapsed into one language")
            assertTrue(arabic.hasArabic(), "$name: the Arabic chip label carries no Arabic script -> $arabic")
            assertFalse(english.hasArabic(), "$name: the English chip label carries Arabic script -> $english")
            assertNotEquals("Assistant action", english, "$name: fell back to the generic English label")
            assertNotEquals("إجراء المساعد", arabic, "$name: fell back to the generic Arabic label")
        }
        val englishLabels = toolNames.map { stepChipLabel(it, ResponseLanguage.ENGLISH) }
        assertEqualsDistinct(englishLabels, "each compose hand-off has its own English label")
        assertEqualsDistinct(toolNames.map { stepChipLabel(it, ResponseLanguage.ARABIC) }, "and its own Arabic label")
    }

    @Test
    fun theChipDetailNamesTheApplicationTheDraftLandsIn() {
        // "the other app" would be the tell that a hand-off has no wording of its
        // own; each of these must name where the user should go look.
        assertTrue(
            stepChipDetail(SmsComposeTool.NAME, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ENGLISH)
                .contains("Messages"),
        )
        assertTrue(
            stepChipDetail(EmailComposeTool.NAME, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ENGLISH)
                .contains("Mail"),
        )
        assertTrue(
            stepChipDetail(SmsComposeTool.NAME, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ARABIC)
                .contains("الرسائل"),
        )
        toolNames.forEach { name ->
            assertFalse(
                stepSentence(name, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ENGLISH)
                    .contains("the other app"),
                "$name: still using the generic wording",
            )
        }
    }

    @Test
    fun theLoadBearingUnverifiableSentencesArePinnedToTheirExactLiterals() {
        assertEqualsLiteral(
            "I opened Messages with your draft ready to review. " +
                "I can't tell what happened next — please check Messages.",
            stepSentence(SmsComposeTool.NAME, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ENGLISH),
        )
        assertEqualsLiteral(
            "I opened Mail with your email ready to review. " +
                "I can't tell what happened next — please check Mail.",
            stepSentence(EmailComposeTool.NAME, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ENGLISH),
        )
        assertEqualsLiteral(
            "I opened the app you asked for. I can't tell what happened next — please check the app you asked for.",
            stepSentence(AppOpenTool.NAME, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ENGLISH),
        )
        assertTrue(
            stepSentence(EmailComposeTool.NAME, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ARABIC)
                .contains("لا أستطيع معرفة ما حدث بعد ذلك"),
            "the Arabic mail sentence carries the same 'I can't tell what happened next'",
        )
    }

    @Test
    fun theResolvedFieldLabelsAreTranslatedForTheComposeArguments() {
        // The card must read "Subject"/"الموضوع", not the argument's identifier.
        listOf("app", "recipient", "message", "to", "subject", "body").forEach { arg ->
            val english = GrantPhrases.fieldLabel(arg, GrantLanguage.ENGLISH)
            val arabic = GrantPhrases.fieldLabel(arg, GrantLanguage.ARABIC)
            assertNotEquals(arg, english, "$arg: English label fell back to the raw argument name")
            assertNotEquals(arg, arabic, "$arg: Arabic label fell back to the raw argument name")
            assertTrue(arabic.hasArabic(), "$arg: Arabic label carries no Arabic script -> $arabic")
            assertFalse(english.hasArabic(), "$arg: English label carries Arabic script -> $english")
        }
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

    /**
     * True when a sentence states that the message reached its recipient. The
     * unverifiable hand-off sentences legitimately mention the applications and
     * the draft, so only a completion claim fails the scan.
     */
    private fun String.claimsDelivery(): Boolean {
        val lower = lowercase()
        val englishClaims = listOf(" i sent ", " sent it", " was sent", " delivered", " i mailed ", " i texted ")
        val arabicClaims = listOf("أرسلت", "أُرسلت", "تم إرسال", "وصلت", "تسليم")
        return englishClaims.any { lower.contains(it) } || arabicClaims.any { contains(it) }
    }

    private fun assertEqualsLiteral(expected: String, actual: String) {
        assertTrue(expected == actual, "expected <$expected> but was <$actual>")
    }

    private fun assertEqualsDistinct(values: List<String>, message: String) {
        assertTrue(values.distinct().size == values.size, "$message (was $values)")
    }

    private fun String.hasArabic(): Boolean = any { it in '\u0600'..'\u06FF' }
}
