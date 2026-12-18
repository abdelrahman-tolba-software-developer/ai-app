package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.StepOutcome
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The one-to-one English/Arabic parity table for every user-facing sentence the
 * plan engine produces (ticket 16).
 *
 * The plan card, its report and its count line act on the user's own multi-app
 * workflow, so every sentence must read the same in both languages the app
 * speaks. This file pins that:
 *
 *  - every phrase resolves in both [ResponseLanguage.ENGLISH] and
 *    [ResponseLanguage.ARABIC], and neither side is blank;
 *  - the two sides never collapse into one string (a silent fallback to English
 *    would otherwise pass every functional test);
 *  - the Arabic side actually carries Arabic script and the English side does
 *    not, so a swapped or untranslated row fails here;
 *  - enum-parameterised labels get one row per entry, so a new [PlanStatus] or
 *    [StepPhase] that forgets its Arabic breaks here rather than shipping.
 *
 * Only *translatable* sentences are rows. [PlanPhrases.stepArgsLine] over a
 * non-empty argument object renders the user's own `key: value` data, which is
 * the same in both languages by design, so only its empty-argument sentence is
 * pinned here.
 */
class PlanPhrasesParityTest {

    private data class Row(val key: String, val english: String, val arabic: String)

    @Test
    fun everySentenceIsPresentInBothLanguagesAndTheyNeverCollapseIntoOne() {
        val table = parityTable()
        assertTrue(table.isNotEmpty(), "the table must cover the plan sentences")
        table.forEach { row ->
            assertTrue(row.english.isNotBlank(), "${row.key}: English side is blank")
            assertTrue(row.arabic.isNotBlank(), "${row.key}: Arabic side is blank")
            assertNotEquals(row.english, row.arabic, "${row.key}: the two languages collapsed into one string")
            assertTrue(row.arabic.hasArabic(), "${row.key}: Arabic side carries no Arabic script -> ${row.arabic}")
            assertFalse(row.english.hasArabic(), "${row.key}: English side carries Arabic script -> ${row.english}")
        }
    }

    @Test
    fun theLoadBearingSentencesArePinnedToTheirExactLiterals() {
        assertEquals("Your plan", PlanPhrases.cardHeading(ResponseLanguage.ENGLISH))
        assertEquals("خطتك", PlanPhrases.cardHeading(ResponseLanguage.ARABIC))
        assertEquals("Cancel plan", PlanPhrases.cancelLabel(ResponseLanguage.ENGLISH))
        assertEquals("إلغاء الخطة", PlanPhrases.cancelLabel(ResponseLanguage.ARABIC))
        assertEquals("What happened", PlanPhrases.reportHeader(ResponseLanguage.ENGLISH))
        assertEquals("ما الذي حدث", PlanPhrases.reportHeader(ResponseLanguage.ARABIC))
        assertEquals("Completed", PlanPhrases.statusLabel(PlanStatus.COMPLETED, ResponseLanguage.ENGLISH))
        assertEquals("مكتملة", PlanPhrases.statusLabel(PlanStatus.COMPLETED, ResponseLanguage.ARABIC))
    }

    @Test
    fun theReportCountLineNamesOnlyNonZeroBucketsInBothLanguages() {
        val steps = listOf(
            step(StepOutcome.VERIFIED),
            step(StepOutcome.LAUNCHED),
            step(StepOutcome.SKIPPED),
        )
        val english = PlanPhrases.countLine(steps, ResponseLanguage.ENGLISH)
        val arabic = PlanPhrases.countLine(steps, ResponseLanguage.ARABIC)
        assertTrue(english.startsWith("3 steps:"), "the count line leads with the total: $english")
        assertTrue(english.contains("1 confirmed"), "the verified bucket is named: $english")
        assertTrue(english.contains("1 opened but unverifiable"), "a hand-off is never called confirmed: $english")
        assertTrue(english.contains("1 not attempted"), "an unsettled step is reported as not attempted: $english")
        assertTrue(arabic.hasArabic(), "the Arabic count line carries Arabic script: $arabic")
        assertNotEquals(english, arabic)
    }

    // ---- the table --------------------------------------------------------

    private fun parityTable(): List<Row> = buildList {
        // The plan card chrome.
        add(bilingual("cardHeading") { PlanPhrases.cardHeading(it) })
        add(bilingual("stepsHeader") { PlanPhrases.stepsHeader(it) })
        add(bilingual("reportHeader") { PlanPhrases.reportHeader(it) })
        add(bilingual("cancelLabel") { PlanPhrases.cancelLabel(it) })

        // The cap explanation.
        add(bilingual("capExceeded") { PlanPhrases.capExceeded("at most 12 steps", it) })

        // One row per status, so a new PlanStatus that forgets Arabic breaks here.
        PlanStatus.entries.forEach { status ->
            add(bilingual("statusLabel.$status") { PlanPhrases.statusLabel(status, it) })
        }

        // One row per phase.
        StepPhase.entries.forEach { phase ->
            add(bilingual("phaseLabel.$phase") { PlanPhrases.phaseLabel(phase, it) })
        }

        // One row per report bucket, via a single-step count line so the line
        // names exactly that bucket.
        add(countRow("bucket.confirmed", StepOutcome.VERIFIED))
        add(countRow("bucket.reportedDone", StepOutcome.COMPLETED))
        add(countRow("bucket.openedUnverifiable.launched", StepOutcome.LAUNCHED))
        add(countRow("bucket.openedUnverifiable.unverifiable", StepOutcome.UNVERIFIABLE))
        add(countRow("bucket.prepared", StepOutcome.PREPARED))
        add(countRow("bucket.failed", StepOutcome.FAILED))
        add(countRow("bucket.unknown", StepOutcome.UNKNOWN))
        add(countRow("bucket.notAttempted.skipped", StepOutcome.SKIPPED))
        // A step with no recorded outcome at all still counts as not attempted.
        add(
            Row(
                "bucket.notAttempted.null",
                PlanPhrases.countLine(listOf(PlanStep(id = "s", toolName = "fake.tool")), ResponseLanguage.ENGLISH),
                PlanPhrases.countLine(listOf(PlanStep(id = "s", toolName = "fake.tool")), ResponseLanguage.ARABIC),
            ),
        )

        // The empty-argument sentence (the only translatable branch of stepArgsLine).
        add(bilingual("noArguments") { PlanPhrases.stepArgsLine(JsonObject(emptyMap()), it) })

        // The whole report over a small plan.
        val plan = Plan(
            id = "p_parity",
            objective = "two things",
            steps = listOf(step(StepOutcome.VERIFIED), step(StepOutcome.SKIPPED)),
        )
        add(bilingual("planReport") { PlanPhrases.planReport(plan, it) })
    }

    private fun bilingual(key: String, phrase: (ResponseLanguage) -> String): Row =
        Row(key, phrase(ResponseLanguage.ENGLISH), phrase(ResponseLanguage.ARABIC))

    private fun countRow(key: String, outcome: StepOutcome): Row =
        bilingual(key) { PlanPhrases.countLine(listOf(step(outcome)), it) }

    private fun step(outcome: StepOutcome?) = PlanStep(
        id = "s",
        toolName = "fake.tool",
        phase = if (outcome == null) StepPhase.PENDING else StepPhase.SETTLED,
        outcome = outcome,
    )

    private fun String.hasArabic(): Boolean = any { it.code in ARABIC_RANGE }

    private companion object {
        val ARABIC_RANGE = 0x0600..0x06FF
    }
}
