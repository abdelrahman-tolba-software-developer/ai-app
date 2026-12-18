package com.bonsai.chat.agent.contacts

import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.platform.ContactCandidate
import com.bonsai.chat.agent.stepChipLabel
import com.bonsai.chat.agent.tools.ContactsLookupTool
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.MapsSearchTool
import com.bonsai.chat.agent.tools.ToolResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The one-to-one English/Arabic parity table for every sentence the contacts
 * surface produces, in the shape the grant phrases' parity test established:
 * both sides present, never collapsed into one string, the Arabic side in
 * Arabic script and the English side not.
 *
 * The second half pins the honest-reporting rules to the result shapes: a
 * denial says the permission is the reason and never "no such contact", a
 * no-match names the query, an ambiguous result asks the numbered question
 * and carries the language-neutral pick, and anything not contacts-shaped
 * falls back to the generic step phrases.
 */
class ContactsPhrasesParityTest {

    private data class Row(val key: String, val english: String, val arabic: String)

    private val options = listOf(
        ContactPickOption(1, "c1", "Sara Khan"),
        ContactPickOption(2, "c2", "Sara Mahmoud"),
    )

    @Test
    fun everyPhraseIsPresentInBothLanguagesAndTheyNeverCollapseIntoOne() {
        val table = parityTable()
        assertTrue(table.isNotEmpty(), "the table must cover the phrases")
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
        assertEquals(
            "I couldn't find anyone called \"Sara\" in your contacts.",
            ContactsPhrases.noMatch("Sara", ResponseLanguage.ENGLISH),
        )
        assertEquals(
            "لم أجد أحدًا باسم «Sara» في جهات اتصالك.",
            ContactsPhrases.noMatch("Sara", ResponseLanguage.ARABIC),
        )
        assertTrue(
            ContactsPhrases.permissionDenied(ResponseLanguage.ENGLISH).contains("permission"),
            "the denial names its reason",
        )
        assertTrue(
            ContactsPhrases.permissionDenied(ResponseLanguage.ENGLISH).contains("Settings"),
            "and points at where the user can change it",
        )
        assertFalse(
            ContactsPhrases.permissionDenied(ResponseLanguage.ENGLISH).contains("couldn't find"),
            "a denial never says 'no such contact'",
        )
        assertFalse(
            ContactsPhrases.permissionDenied(ResponseLanguage.ARABIC).contains("لم أجد"),
            "a denial never says 'no such contact', in Arabic either",
        )
    }

    @Test
    fun theChipLabelIsBilingual() {
        assertEquals("Contact lookup", stepChipLabel(ContactsLookupTool.NAME, ResponseLanguage.ENGLISH))
        assertEquals("بحث في جهات الاتصال", stepChipLabel(ContactsLookupTool.NAME, ResponseLanguage.ARABIC))
        // The Maps chip is untouched by the contacts addition.
        assertEquals("Maps search", stepChipLabel(MapsSearchTool.NAME, ResponseLanguage.ENGLISH))
    }

    // ---- forResult: the honest-reporting rules on the result shapes --------

    private val sara = ContactCandidate("c1", "Sara Khan", listOf("+15550101"))

    @Test
    fun aResolvedResultNamesTheContactItRead() {
        val result = ToolResult(
            ok = true,
            payload = ContactPickCodec.resolvedPayload("Sara", sara),
            summary = "resolved",
        )

        val sentence = ContactsPhrases.forResult(ContactsLookupTool.NAME, result, ResponseLanguage.ENGLISH)

        assertEquals("I found Sara Khan in your contacts.", sentence?.answer)
        assertNull(sentence?.pick, "a resolution parks no question")
        val arabic = ContactsPhrases.forResult(ContactsLookupTool.NAME, result, ResponseLanguage.ARABIC)
        assertTrue(arabic?.answer?.contains("Sara Khan") == true, "the name is carried, not translated")
    }

    @Test
    fun anAmbiguousResultAsksTheNumberedQuestionAndCarriesThePick() {
        val result = ToolResult(
            ok = false,
            payload = ContactPickCodec.pickPayload(
                "Sara",
                listOf(sara, ContactCandidate("c2", "Sara Mahmoud")),
            ),
            summary = "2 matched",
            failure = FailureKind.AMBIGUOUS,
        )

        val sentence = ContactsPhrases.forResult(ContactsLookupTool.NAME, result, ResponseLanguage.ENGLISH)

        assertTrue(sentence?.answer?.contains("1. Sara Khan") == true, sentence?.answer)
        assertTrue(sentence?.answer?.contains("2. Sara Mahmoud") == true, sentence?.answer)
        assertTrue(sentence?.answer?.contains("haven't picked one") == true, "it claims no choice")
        assertEquals(ContactPickList("Sara", options), sentence?.pick)
    }

    @Test
    fun aNoMatchResultNamesTheQueryAndSaysNobodyWasFound() {
        val result = ToolResult(
            ok = false,
            payload = ContactPickCodec.failurePayload("Sara"),
            summary = "nobody matched",
            failure = FailureKind.NO_MATCH,
        )

        val sentence = ContactsPhrases.forResult(ContactsLookupTool.NAME, result, ResponseLanguage.ENGLISH)

        assertEquals("I couldn't find anyone called \"Sara\" in your contacts.", sentence?.answer)
        assertNull(sentence?.pick)
    }

    @Test
    fun aDeniedPermissionSaysSoPlainly() {
        val result = ToolResult(
            ok = false,
            payload = ContactPickCodec.failurePayload("Sara"),
            summary = "denied",
            failure = FailureKind.PERMISSION_DENIED,
        )

        val sentence = ContactsPhrases.forResult(ContactsLookupTool.NAME, result, ResponseLanguage.ENGLISH)

        assertEquals(ContactsPhrases.permissionDenied(ResponseLanguage.ENGLISH), sentence?.answer)
        assertFalse(sentence?.answer?.contains("Sara") == true, "it never dresses up as a no-match for Sara")
    }

    @Test
    fun anythingNotContactsShapedFallsBackToTheGenericPhrases() {
        val platformError = ToolResult(
            ok = false,
            payload = ContactPickCodec.failurePayload("Sara"),
            summary = "provider died",
            failure = FailureKind.PLATFORM_ERROR,
        )
        assertNull(
            ContactsPhrases.forResult(ContactsLookupTool.NAME, platformError, ResponseLanguage.ENGLISH),
            "an unknown failure kind keeps the generic honest sentence",
        )
        val resolved = ToolResult(
            ok = true,
            payload = ContactPickCodec.resolvedPayload("coffee", sara),
            summary = "hand-off",
        )
        assertNull(
            ContactsPhrases.forResult(MapsSearchTool.NAME, resolved, ResponseLanguage.ENGLISH),
            "another tool's result is never answered with a contacts sentence",
        )
    }

    // ---- the table ----------------------------------------------------------

    private fun parityTable(): List<Row> = buildList {
        add(bilingual("resolved") { ContactsPhrases.resolved("Sara Khan", it) })
        add(bilingual("resolvedDetail") { ContactsPhrases.resolvedDetail(it) })
        add(bilingual("candidatesQuestion") { ContactsPhrases.candidatesQuestion("Sara", options, it) })
        add(bilingual("candidatesDetail") { ContactsPhrases.candidatesDetail(2, it) })
        add(bilingual("noMatch") { ContactsPhrases.noMatch("Sara", it) })
        add(bilingual("noMatchDetail") { ContactsPhrases.noMatchDetail(it) })
        add(bilingual("permissionDenied") { ContactsPhrases.permissionDenied(it) })
        add(bilingual("permissionDeniedDetail") { ContactsPhrases.permissionDeniedDetail(it) })
        add(bilingual("pickResolvedNotice") { ContactsPhrases.pickResolvedNotice("Sara Khan", it) })
        add(bilingual("pickUnresolvedNotice") { ContactsPhrases.pickUnresolvedNotice(it) })
        add(
            Row(
                key = "chipLabel",
                english = stepChipLabel(ContactsLookupTool.NAME, ResponseLanguage.ENGLISH),
                arabic = stepChipLabel(ContactsLookupTool.NAME, ResponseLanguage.ARABIC),
            ),
        )
    }

    private fun bilingual(key: String, phrase: (ResponseLanguage) -> String): Row =
        Row(key, phrase(ResponseLanguage.ENGLISH), phrase(ResponseLanguage.ARABIC))

    private fun String.hasArabic(): Boolean = any { it in '\u0600'..'\u06FF' }
}
