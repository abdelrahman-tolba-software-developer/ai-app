package com.bonsai.chat.agent.contacts

import com.bonsai.chat.agent.platform.ContactCandidate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The pick parser and the payload codec, asserted as the deterministic
 * decisions they are.
 *
 * The properties the ticket cares about:
 *  - the records are language-neutral, so a pick parked from an English turn
 *    is answerable in Arabic and the other way round;
 *  - matching stays literal — [com.bonsai.chat.agent.memory.MemoryText.fold]
 *    normalises Arabic spelling variants and case but never transliterates, so
 *    a Latin reply never resolves an Arabic name and the question stays parked
 *    rather than choosing the wrong person;
 *  - an ordinal outside the list, or a name several options share, is
 *    Unresolved — nothing is chosen on the user's behalf;
 *  - a payload that does not decode is null, never an exception.
 */
class ContactPickParserTest {

    private val options = listOf(
        ContactPickOption(1, "c1", "Sara Khan"),
        ContactPickOption(2, "c2", "Sara Mahmoud"),
        ContactPickOption(3, "c3", "Ahmed Ali"),
    )

    private fun chosen(message: String, options: List<ContactPickOption> = this.options): ContactPickOption? =
        (ContactPickParser.parse(message, options) as? ContactPickResult.Chosen)?.option

    // ---- ordinals, in both scripts ----------------------------------------

    @Test
    fun anAsciiDigitPicksItsOption() {
        assertEquals("c2", chosen("2")?.contactId)
        assertEquals("c1", chosen("1")?.contactId)
    }

    @Test
    fun anArabicIndicDigitPicksTheSameOption() {
        // The records are language-neutral: an Arabic turn answers the same list.
        assertEquals("c2", chosen("٢")?.contactId)
        assertEquals("c3", chosen("٣")?.contactId)
    }

    @Test
    fun anEnglishOrdinalWordPicksWithOrWithoutFiller() {
        assertEquals("c2", chosen("second")?.contactId)
        assertEquals("c2", chosen("the second one")?.contactId)
        assertEquals("c1", chosen("the first")?.contactId)
        assertEquals("c3", chosen("third one please")?.contactId)
    }

    @Test
    fun anArabicOrdinalWordPicksWithOrWithoutTheArticle() {
        assertEquals("c2", chosen("الثاني")?.contactId)
        assertEquals("c2", chosen("ثاني")?.contactId)
        assertEquals("c1", chosen("الأول")?.contactId)
        assertEquals("c3", chosen("الخيار الثالث")?.contactId)
    }

    @Test
    fun anOrdinalOutsideTheListLeavesTheQuestionParked() {
        assertIs<ContactPickResult.Unresolved>(ContactPickParser.parse("7", options))
        assertIs<ContactPickResult.Unresolved>(ContactPickParser.parse("0", options))
    }

    @Test
    fun aSentenceThatMerelyContainsAnOrdinalIsNotAPick() {
        assertIs<ContactPickResult.NotAPick>(
            ContactPickParser.parse("call the second number tomorrow", options),
            "an ordinal answer must be an ordinal and nothing else",
        )
        assertIs<ContactPickResult.NotAPick>(ContactPickParser.parse("1 and 2", options))
    }

    // ---- names ------------------------------------------------------------

    @Test
    fun anExactNameRunThatMatchesOneOptionPicksIt() {
        assertEquals("c3", chosen("Ahmed Ali")?.contactId)
        assertEquals("c1", chosen("sara khan")?.contactId, "folded case, same person")
        assertEquals("c3", chosen("Ahmed")?.contactId, "one option alone carries that name")
    }

    @Test
    fun aNameSeveralOptionsShareLeavesTheQuestionParked() {
        assertIs<ContactPickResult.Unresolved>(ContactPickParser.parse("Sara", options))
    }

    @Test
    fun aTransliterationNeverResolvesAcrossScripts() {
        val arabic = listOf(
            ContactPickOption(1, "c1", "سارة خان"),
            ContactPickOption(2, "c2", "أحمد علي"),
        )
        // fold normalises alef variants and diacritics, but it never
        // transliterates: the Latin reply names nobody on the Arabic list.
        assertIs<ContactPickResult.NotAPick>(ContactPickParser.parse("Sara", arabic))
        // The Arabic spelling itself resolves, with normalisation.
        assertEquals("c1", chosen("سارة خان", arabic)?.contactId)
        assertEquals("c2", chosen("احمد علي", arabic)?.contactId, "أ folds to ا: same literal name")
    }

    @Test
    fun ordinaryTurnsAreNotPicks() {
        assertIs<ContactPickResult.NotAPick>(ContactPickParser.parse("what's the weather like?", options))
        assertIs<ContactPickResult.NotAPick>(
            ContactPickParser.parse("a", options),
            "a one-letter acknowledgement",
        )
        assertIs<ContactPickResult.NotAPick>(ContactPickParser.parse("", options))
        assertIs<ContactPickResult.NotAPick>(ContactPickParser.parse("2", emptyList()))
    }

    // ---- the codec ----------------------------------------------------------

    private val sara = ContactCandidate("c1", "Sara Khan", listOf("+15550101", "+15550102"), "12 Palm St")

    @Test
    fun aResolvedPayloadRoundTripsTheWholeRecord() {
        val payload = ContactPickCodec.resolvedPayload("Sara", sara)

        assertEquals(sara, ContactPickCodec.resolvedFrom(payload))
        assertEquals("Sara", ContactPickCodec.queryFrom(payload))
        assertNull(ContactPickCodec.pickListFrom(payload), "a resolved payload is not a pick list")
    }

    @Test
    fun aPickPayloadRoundTripsTheNumberedListInOrder() {
        val payload = ContactPickCodec.pickPayload("Sara", listOf(sara, ContactCandidate("c2", "Sara M")))

        val pick = ContactPickCodec.pickListFrom(payload)
        assertEquals("Sara", pick?.query)
        assertEquals(
            listOf(
                ContactPickOption(1, "c1", "Sara Khan"),
                ContactPickOption(2, "c2", "Sara M"),
            ),
            pick?.options,
        )
        assertNull(ContactPickCodec.resolvedFrom(payload), "a pick list is not a resolution")
    }

    @Test
    fun optionsAreOneBasedAndInProviderOrder() {
        val options = ContactPickCodec.optionsOf(listOf(sara, ContactCandidate("c2", "Sara M")))

        assertEquals(listOf(1, 2), options.map { it.ordinal })
        assertEquals(listOf("c1", "c2"), options.map { it.contactId })
    }

    @Test
    fun aPayloadThatDoesNotDecodeIsNullNeverAnException() {
        val junk = kotlinx.serialization.json.buildJsonObject {
            put("resolved", kotlinx.serialization.json.JsonPrimitive("not an object"))
        }

        assertNull(ContactPickCodec.resolvedFrom(junk))
        assertNull(ContactPickCodec.pickListFrom(junk))
        assertNull(ContactPickCodec.queryFrom(junk))
        assertTrue(ContactPickCodec.failurePayload("Sara").containsKey(ContactPickCodec.KEY_QUERY))
    }
}
