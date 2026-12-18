package com.bonsai.chat.agent.voice

import com.bonsai.chat.agent.grants.ConfirmationDecision
import com.bonsai.chat.agent.grants.GrantLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The spoken approval resolver, asserted as the two properties ADR 0005 makes
 * load-bearing:
 *
 *  - **determinism** — a phrase resolves to the same decision every time, an
 *    unlisted phrase resolves to nothing (never a default), and folding makes a
 *    diacritic, a tatweel, an alef variant, capitalisation, edge punctuation or
 *    a typographic apostrophe irrelevant to the match; and
 *  - **one-to-one English/Arabic parity** — the two language tables are the same
 *    length, carry the same decision at the same index, and never collapse into
 *    one another, so a form can never exist in one language only.
 *
 * This mirrors [com.bonsai.chat.agent.grants.GrantPhrasesParityTest] and
 * `MemoryIntentTable`'s parity test rather than inventing a new shape.
 */
class VoiceApprovalResolverTest {

    private val resolver = VoiceApprovalResolver()

    // ---- determinism ------------------------------------------------------

    @Test
    fun everyListedPhraseResolvesToItsOwnDecision() {
        VoiceApprovalTable.forms.forEach { form ->
            assertEquals(
                form.decision,
                resolver.resolve(form.phrase),
                "the table's own phrase '${form.phrase}' must resolve to ${form.decision}",
            )
        }
    }

    @Test
    fun resolvingIsRepeatable() {
        repeat(3) {
            assertEquals(ConfirmationDecision.APPROVE_ONCE, resolver.resolve("yes"))
            assertEquals(ConfirmationDecision.APPROVE_ONCE, resolver.resolve("نعم"))
            assertEquals(ConfirmationDecision.DENY, resolver.resolve("no"))
            assertEquals(ConfirmationDecision.DENY, resolver.resolve("لا"))
        }
    }

    @Test
    fun anUnlistedPhraseIsNotADefaultDecision() {
        // A null is never a yes: an unmatched phrase leaves the card pending.
        assertNull(resolver.resolve("maybe later"))
        assertNull(resolver.resolve("yes please send it to Sam"))
        assertNull(resolver.resolve("send a message"))
        assertNull(resolver.resolve(""))
        assertNull(resolver.resolve("   "))
    }

    @Test
    fun foldingMakesSpellingVariantsMatchTheSameDecision() {
        // Case, edge punctuation and quotes on the English side.
        assertEquals(ConfirmationDecision.APPROVE_ONCE, resolver.resolve("YES"))
        assertEquals(ConfirmationDecision.APPROVE_ONCE, resolver.resolve("Yes!"))
        assertEquals(ConfirmationDecision.APPROVE_ONCE, resolver.resolve("\"go ahead\""))
        assertEquals(ConfirmationDecision.APPROVE_ONCE, resolver.resolve("  do it.  "))
        // The typographic apostrophe folds to the plain one, so "don’t" denies.
        assertEquals(ConfirmationDecision.DENY, resolver.resolve("don\u2019t"))
        assertEquals(ConfirmationDecision.DENY, resolver.resolve("cancel?"))
    }

    @Test
    fun arabicDiacriticsAndTatweelDoNotDesyncTheMatch() {
        // "دائماً" carries a shadda-style fatha and a tanween; the folded form
        // must still approve standing, and a tatweel must not break "نعم".
        assertEquals(ConfirmationDecision.APPROVE_ALWAYS, resolver.resolve("دائماً"))
        assertEquals(ConfirmationDecision.APPROVE_ALWAYS, resolver.resolve("دائمًا"))
        assertEquals(ConfirmationDecision.APPROVE_ONCE, resolver.resolve("نـعـم"))
        assertEquals(ConfirmationDecision.DENY, resolver.resolve("لا تفعل"))
    }

    @Test
    fun anInternalApostropheIsKeptSoDontStillDenies() {
        assertEquals(ConfirmationDecision.DENY, resolver.resolve("don't"))
        // but the bare "don" is not a listed approval word
        assertNull(resolver.resolve("don"))
    }

    // ---- one-to-one parity ------------------------------------------------

    @Test
    fun theTwoLanguageTablesAreTheSameLength() {
        assertEquals(
            VoiceApprovalTable.formsFor(GrantLanguage.ENGLISH).size,
            VoiceApprovalTable.formsFor(GrantLanguage.ARABIC).size,
            "every English form has exactly one Arabic counterpart",
        )
    }

    @Test
    fun eachIndexCarriesTheSameDecisionInBothLanguages() {
        val english = VoiceApprovalTable.formsFor(GrantLanguage.ENGLISH)
        val arabic = VoiceApprovalTable.formsFor(GrantLanguage.ARABIC)
        assertEquals(english.size, arabic.size)
        english.forEachIndexed { index, form ->
            assertEquals(
                form.decision,
                arabic[index].decision,
                "index $index ('${form.phrase}' / '${arabic[index].phrase}') must express the same decision",
            )
        }
    }

    @Test
    fun everyDecisionIsRepresentedInBothLanguages() {
        ConfirmationDecision.entries.forEach { decision ->
            val english = VoiceApprovalTable.formsFor(GrantLanguage.ENGLISH).count { it.decision == decision }
            val arabic = VoiceApprovalTable.formsFor(GrantLanguage.ARABIC).count { it.decision == decision }
            assertTrue(english > 0, "$decision has no English phrase")
            assertTrue(arabic > 0, "$decision has no Arabic phrase")
            assertEquals(english, arabic, "$decision must have the same count of phrases in both languages")
        }
    }

    @Test
    fun theLanguagesNeverCollapseIntoOneAnother() {
        val english = VoiceApprovalTable.formsFor(GrantLanguage.ENGLISH)
        val arabic = VoiceApprovalTable.formsFor(GrantLanguage.ARABIC)
        english.forEach { form ->
            assertFalse(form.phrase.hasArabic(), "English form '${form.phrase}' carries Arabic script")
        }
        arabic.forEach { form ->
            assertTrue(form.phrase.hasArabic(), "Arabic form '${form.phrase}' carries no Arabic script")
        }
        // The two scripts never collide on a folded form, so a transcript is
        // never ambiguous between the languages.
        val foldedEnglish = english.map { it.folded }.toSet()
        val foldedArabic = arabic.map { it.folded }.toSet()
        assertTrue(foldedEnglish.intersect(foldedArabic).isEmpty(), "a folded form exists in both languages")
    }

    @Test
    fun idsAreUniqueSoAParityTestCanPairEachForm() {
        val ids = VoiceApprovalTable.forms.map { it.id }
        assertEquals(ids.size, ids.toSet().size, "a duplicate id would make a form unpairable")
        ids.forEach { assertNotNull(it) }
    }

    private fun String.hasArabic(): Boolean = any { it.code in ARABIC_RANGE }

    private companion object {
        val ARABIC_RANGE = 0x0600..0x06FF
    }
}
