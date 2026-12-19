package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.memory.MemoryText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The parity table `PlanIntentTable`'s own documentation promises.
 *
 * The plan command feature is built as one intent table declared twice — English
 * and Arabic — rather than an English matcher with an Arabic patch. That design
 * only holds if the two lists stay shape-identical: the same ids, in the same
 * precedence order, for the same intents, capturing the same groups. A form added
 * to one language only, or reordered in one list, silently makes a command work
 * in English and fall through in Arabic — and no behavioural test of a single
 * message would notice. These tests are the guard on the table itself.
 */
class PlanCommandParityTest {

    @Test
    fun everyEnglishFormHasAnArabicCounterpartWithTheSameIdAndIntent() {
        val english = PlanIntentTable.formsFor(PlanLanguage.ENGLISH)
        val arabic = PlanIntentTable.formsFor(PlanLanguage.ARABIC)

        assertEquals(
            english.size,
            arabic.size,
            "the two languages declare a different number of forms: " +
                "en=${english.map { it.id }} ar=${arabic.map { it.id }}",
        )
        english.zip(arabic).forEach { (en, ar) ->
            assertEquals(en.id, ar.id, "a form is out of order between the two lists")
            assertEquals(en.intent, ar.intent, "${en.id} resolves to a different intent per language")
        }
    }

    @Test
    fun everyFormIdIsDeclaredOncePerLanguage() {
        for (language in PlanLanguage.entries) {
            val ids = PlanIntentTable.formsFor(language).map { it.id }
            assertEquals(ids.size, ids.distinct().size, "$language declares a duplicate form id: $ids")
        }
    }

    @Test
    fun theLooseDisambiguationFormIsLastInBothLanguages() {
        // Precedence is declaration order: a real command must always win over the
        // catch-all, so the catch-all must be the final entry in each list.
        for (language in PlanLanguage.entries) {
            val forms = PlanIntentTable.formsFor(language)
            assertEquals(
                PlanIntent.DISAMBIGUATE,
                forms.last().intent,
                "$language puts a form after the catch-all, which can then never match",
            )
            assertEquals(
                1,
                forms.count { it.intent == PlanIntent.DISAMBIGUATE },
                "$language must declare exactly one catch-all form, and it must be last",
            )
        }
    }

    @Test
    fun eachFormCapturesTheSameGroupsInBothLanguages() {
        val english = PlanIntentTable.formsFor(PlanLanguage.ENGLISH)
        val arabic = PlanIntentTable.formsFor(PlanLanguage.ARABIC)

        english.zip(arabic).forEach { (en, ar) ->
            val enGroups = captureGroups(en.match.pattern)
            val arGroups = captureGroups(ar.match.pattern)
            assertEquals(enGroups, arGroups, "${en.id} captures $enGroups groups in English but $arGroups in Arabic")
        }
    }

    @Test
    fun noFormKeepsACharacterThatFoldingWouldRemove() {
        // The table is built from folded sources, so a diacritic, tatweel or
        // alef variant typed by the user can never desync a pattern. A pattern
        // that is not already folded means that guarantee was broken at build time.
        for (form in PlanIntentTable.forms) {
            val pattern = form.match.pattern
            assertEquals(
                MemoryText.fold(pattern),
                pattern,
                "${form.id} was declared with characters the fold would strip, so it can never match a folded message",
            )
        }
    }

    @Test
    fun everyOrdinalWordIsDeclaredInBothLanguagesWithTheSameValue() {
        val english = PlanIntentTable.ordinals.filter { it.language == PlanLanguage.ENGLISH }
        val arabic = PlanIntentTable.ordinals.filter { it.language == PlanLanguage.ARABIC }

        assertEquals(english.size, arabic.size, "the ordinal word lists differ in length")
        english.zip(arabic).forEach { (en, ar) ->
            assertEquals(en.id, ar.id, "an ordinal is out of order between the languages")
            assertEquals(en.value, ar.value, "${en.id} means ${en.value} in English but ${ar.value} in Arabic")
        }
    }

    @Test
    fun anOrdinalWordReadsBackItsNumberInEitherLanguage() {
        // A clarification parked in one language may be answered in the other, so
        // both word sets must resolve through the same table lookup.
        val english = PlanIntentTable.ordinals
            .filter { it.language == PlanLanguage.ENGLISH }
            .filterNot { it.text.all { c -> c.isDigit() } }
        assertTrue(english.isNotEmpty(), "the table declares no English ordinal words at all")
        for (word in english) {
            assertEquals(word.value, PlanIntentTable.ordinalOf(word.text), "${word.text} must read as ${word.value}")
        }

        val arabic = PlanIntentTable.ordinals.filter { it.language == PlanLanguage.ARABIC }
        for (word in arabic) {
            assertEquals(word.value, PlanIntentTable.ordinalOf(word.text), "${word.text} must read as ${word.value}")
        }
    }

    @Test
    fun bothDigitSetsReadAsTheSamePosition() {
        assertEquals(2, PlanIntentTable.ordinalOf("step 2"), "an ASCII digit resolves")
        assertEquals(2, PlanIntentTable.ordinalOf("خطوة ٢"), "an Arabic-Indic digit resolves to the same position")
        assertEquals(12, PlanIntentTable.ordinalOf("١٢"), "a multi-digit Arabic-Indic run resolves")
    }

    @Test
    fun aSpanNamingNoPositionYieldsNoOrdinal() {
        // A name must stay a reference, never be guessed into a position.
        assertEquals(null, PlanIntentTable.ordinalOf("ahmed mansour"), "a person's name is not a position")
        assertEquals(null, PlanIntentTable.ordinalOf("the maps one"), "a free reference is not a position")
    }

    /**
     * The number of capturing groups in [pattern]. Every non-capturing group in the
     * table is written `(?:`, so an opening parenthesis not followed by `?` is a
     * capture — the assumption this parity check is built on.
     */
    private fun captureGroups(pattern: String): Int =
        Regex("\\((?!\\?)").findAll(pattern).toList().size
}
