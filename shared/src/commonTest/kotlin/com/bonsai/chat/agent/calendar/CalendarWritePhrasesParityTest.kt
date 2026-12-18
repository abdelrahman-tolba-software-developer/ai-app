package com.bonsai.chat.agent.calendar

import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.stepChipLabel
import com.bonsai.chat.agent.stepSentence
import com.bonsai.chat.agent.tools.CalendarCreateTool
import com.bonsai.chat.agent.tools.CalendarDeleteTool
import com.bonsai.chat.agent.tools.CalendarUpdateTool
import com.bonsai.chat.agent.tools.FailureKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The one-to-one English/Arabic parity table for every sentence the three
 * calendar **write** tools produce, in the shape [CalendarPhrasesParityTest]
 * established for the read: both sides present, never collapsed into one string,
 * the Arabic side in Arabic script and the English side not.
 *
 * The second half pins the honesty rule ticket 14 and 15 turn on: no sentence for
 * an outcome short of VERIFIED may claim the write was confirmed. The VERIFIED
 * sentence is the only one that says the effect was re-read and matched; the
 * COMPLETED sentence says the calendar reported the write but it could not be
 * re-read; and every FAILED sentence is a refusal. That split must hold in Arabic
 * exactly as in English — a completion claim in one language and not the other
 * would be a lie to half the users.
 */
class CalendarWritePhrasesParityTest {

    private data class Row(val key: String, val english: String, val arabic: String)

    private val tools = listOf(CalendarCreateTool.NAME, CalendarUpdateTool.NAME, CalendarDeleteTool.NAME)

    @Test
    fun everyWritePhraseIsPresentInBothLanguagesAndTheyNeverCollapseIntoOne() {
        val table = parityTable()
        assertTrue(table.isNotEmpty(), "the table must cover the write phrases")
        table.forEach { row ->
            assertTrue(row.english.isNotBlank(), "${row.key}: English side is blank")
            assertTrue(row.arabic.isNotBlank(), "${row.key}: Arabic side is blank")
            assertNotEquals(row.english, row.arabic, "${row.key}: the two languages collapsed into one string")
            assertTrue(row.arabic.hasArabic(), "${row.key}: Arabic side carries no Arabic script -> ${row.arabic}")
            assertFalse(row.english.hasArabic(), "${row.key}: English side carries Arabic script -> ${row.english}")
        }
    }

    @Test
    fun theChipLabelsAreBilingualAndDistinctPerOperation() {
        assertEquals("Calendar create", stepChipLabel(CalendarCreateTool.NAME, ResponseLanguage.ENGLISH))
        assertEquals("Calendar update", stepChipLabel(CalendarUpdateTool.NAME, ResponseLanguage.ENGLISH))
        assertEquals("Calendar delete", stepChipLabel(CalendarDeleteTool.NAME, ResponseLanguage.ENGLISH))
        assertTrue(stepChipLabel(CalendarCreateTool.NAME, ResponseLanguage.ARABIC).hasArabic())
        assertTrue(stepChipLabel(CalendarUpdateTool.NAME, ResponseLanguage.ARABIC).hasArabic())
        assertTrue(stepChipLabel(CalendarDeleteTool.NAME, ResponseLanguage.ARABIC).hasArabic())
    }

    @Test
    fun onlyTheVerifiedOutcomeClaimsAConfirmingReadBackInEitherLanguage() {
        tools.forEach { name ->
            val verifiedEn = stepSentence(name, StepOutcome.VERIFIED, null, ResponseLanguage.ENGLISH)
            val completedEn = stepSentence(name, StepOutcome.COMPLETED, null, ResponseLanguage.ENGLISH)
            val verifiedAr = stepSentence(name, StepOutcome.VERIFIED, null, ResponseLanguage.ARABIC)
            val completedAr = stepSentence(name, StepOutcome.COMPLETED, null, ResponseLanguage.ARABIC)

            // The verified sentence is the only one that says it was re-read and matched.
            assertTrue(verifiedEn.contains("re-read it to confirm"), verifiedEn)
            assertTrue(verifiedAr.contains("للتأكد من وجوده"), verifiedAr)

            // The completed sentence admits the write could not be re-read, and
            // never borrows the verified claim — in either language.
            assertNotEquals(verifiedEn, completedEn, "$name: COMPLETED must not read as VERIFIED")
            assertNotEquals(verifiedAr, completedAr, "$name: COMPLETED must not read as VERIFIED in Arabic")
            assertTrue(completedEn.contains("couldn't re-read it to confirm"), completedEn)
            assertFalse(completedEn.contains("confirm it's there"), completedEn)
            assertTrue(completedAr.contains("لم أتمكن من إعادة قراءتها"), completedAr)
            assertFalse(completedAr.contains("للتأكد من وجوده"), completedAr)
        }
    }

    @Test
    fun noFailureSentenceClaimsTheWriteWasConfirmed() {
        val failures = listOf(
            FailureKind.PLATFORM_ERROR,
            FailureKind.NO_MATCH,
            FailureKind.PERMISSION_DENIED,
            FailureKind.MISSING_ARGUMENT,
        )
        tools.forEach { name ->
            failures.forEach { kind ->
                val english = stepSentence(name, StepOutcome.FAILED, kind, ResponseLanguage.ENGLISH)
                val arabic = stepSentence(name, StepOutcome.FAILED, kind, ResponseLanguage.ARABIC)
                assertFalse(english.contains("re-read it to confirm"), "$name/$kind: a failure never claims verification")
                assertFalse(arabic.contains("للتأكد من وجوده"), "$name/$kind: a failure never claims verification in Arabic")
            }
        }
    }

    // ---- the table ----------------------------------------------------------

    private fun parityTable(): List<Row> = buildList {
        tools.forEach { name ->
            add(bilingual("$name/chipLabel") { stepChipLabel(name, it) })
            add(bilingual("$name/verified") { stepSentence(name, StepOutcome.VERIFIED, null, it) })
            add(bilingual("$name/completed") { stepSentence(name, StepOutcome.COMPLETED, null, it) })
            add(bilingual("$name/failedPlatform") { stepSentence(name, StepOutcome.FAILED, FailureKind.PLATFORM_ERROR, it) })
            add(bilingual("$name/failedNoMatch") { stepSentence(name, StepOutcome.FAILED, FailureKind.NO_MATCH, it) })
            add(bilingual("$name/failedPermission") {
                stepSentence(name, StepOutcome.FAILED, FailureKind.PERMISSION_DENIED, it)
            })
            add(bilingual("$name/failedMissingArg") {
                stepSentence(name, StepOutcome.FAILED, FailureKind.MISSING_ARGUMENT, it)
            })
        }
    }

    private fun bilingual(key: String, phrase: (ResponseLanguage) -> String): Row =
        Row(key, phrase(ResponseLanguage.ENGLISH), phrase(ResponseLanguage.ARABIC))

    private fun String.hasArabic(): Boolean = any { it in '\u0600'..'\u06FF' }
}
