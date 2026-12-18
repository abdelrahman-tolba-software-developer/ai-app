package com.bonsai.chat.agent.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The forget half of the deterministic Memory Command parser, asserted as
 * behaviour.
 *
 * The centre of this file is [rows]: a one-to-one parity table in which every
 * English forget instruction is paired with the Arabic instruction that must
 * behave identically — same intent, same number of terms, same language of the
 * answer. The table is paired by hand rather than generated, because a
 * generated table would only prove the two lists were built the same way.
 */
class MemoryForgetParserTest {

    private val parser = MemoryCommandParser()

    // ---- the one-to-one parity table --------------------------------------

    /** One forget form in both languages. [id] names the row in every failure message. */
    private data class ForgetParityRow(
        val id: String,
        val english: String,
        val arabic: String,
        val expectedTerms: Int = 1,
    )

    private val rows = listOf(
        ForgetParityRow(
            id = "forget.forget",
            english = "Forget what I told you about my manager",
            arabic = "انسَ ما أخبرتك عن مديري",
        ),
        ForgetParityRow(
            id = "forget.forget.said",
            english = "forget what I said about my address",
            arabic = "انسى ما قلت لك عن عنواني",
        ),
        ForgetParityRow(
            id = "forget.forget.bare",
            english = "forget my office",
            arabic = "انس مكتبي",
        ),
        ForgetParityRow(
            id = "forget.delete",
            english = "Delete the memory about my address",
            arabic = "احذف الذاكرة عن عنواني",
        ),
        ForgetParityRow(
            id = "forget.stop_remembering",
            english = "Stop remembering my office",
            arabic = "توقف عن تذكر مكتبي",
        ),
        ForgetParityRow(
            id = "forget.two.terms",
            english = "Forget my manager and my office",
            arabic = "انس مديري ومكتبي",
            expectedTerms = 2,
        ),
    )

    @Test
    fun everyEnglishForgetInstructionHasAnArabicCounterpartThatBehavesIdentically() {
        for (row in rows) {
            val english = forget(row.english, row.id)
            val arabic = forget(row.arabic, row.id)

            assertEquals(
                MemoryLanguage.ENGLISH,
                english.language,
                "${row.id}: English message detected as Arabic",
            )
            assertEquals(
                MemoryLanguage.ARABIC,
                arabic.language,
                "${row.id}: Arabic message detected as English",
            )

            assertEquals(row.expectedTerms, english.terms.size, "${row.id}: English term count")
            assertEquals(
                english.terms.size,
                arabic.terms.size,
                "${row.id}: term counts must match across languages",
            )
            assertTrue(english.query.isNotBlank(), "${row.id}: the query is the user's own words")
            assertTrue(arabic.query.isNotBlank(), "${row.id}: the query is the user's own words")
        }
    }

    @Test
    fun theIntentTableCarriesTheSameForgetFormsInTheSameOrderInBothLanguages() {
        val english = MemoryIntentTable.formsFor(MemoryLanguage.ENGLISH)
            .filter { it.intent == MemoryIntent.FORGET }
        val arabic = MemoryIntentTable.formsFor(MemoryLanguage.ARABIC)
            .filter { it.intent == MemoryIntent.FORGET }

        assertTrue(english.isNotEmpty(), "the forget intent must have forms")
        assertEquals(
            english.size,
            arabic.size,
            "a forget form may never exist in one language only",
        )
        english.indices.forEach { index ->
            assertEquals(
                english[index].id,
                arabic[index].id,
                "forget form #$index must be the same form in both languages",
            )
            assertEquals(MemoryLanguage.ENGLISH, english[index].language)
            assertEquals(MemoryLanguage.ARABIC, arabic[index].language)
        }
    }

    @Test
    fun oneForgetInstructionAboutTwoThingsIsTwoTerms() {
        val english = forget("Forget my manager and my office", "two.terms")
        assertEquals(listOf("my manager", "my office"), english.terms)

        val arabic = forget("انس مديري ومكتبي", "two.terms")
        assertEquals(2, arabic.terms.size)
        assertEquals("مديري", arabic.terms.first())
    }

    // ---- Arabic normalisation ---------------------------------------------

    @Test
    fun everyArabicSpellingVariantOfOneForgetInstructionResolvesToTheSameTerms() {
        val variants = listOf(
            "انس ما أخبرتك عن مديري",
            "اِنسَ ما أخبرتك عن مُدِيرِي",
            "انس، ما أخبرتك عن مديري",
            "انس ما اخبرتك عن مديري",
            "انسي ما أخبرتك عن مديري",
        )

        val baseline = forget(variants.first(), "normalisation")
        val baselineQuery = MemoryText.dedupKey(baseline.query)
        val baselineTerms = baseline.terms.map(MemoryText::dedupKey)

        variants.forEach { variant ->
            val parsed = forget(variant, "normalisation")
            assertEquals(baselineQuery, MemoryText.dedupKey(parsed.query), "$variant: same query")
            assertEquals(baselineTerms, parsed.terms.map(MemoryText::dedupKey), "$variant: same terms")
        }
    }

    @Test
    fun theTermsAreTheUsersOwnWordsNotTheFoldedForm() {
        val parsed = forget("اِنسَ ما أخبرتك عن مُدِيرِي", "own.words")
        assertEquals(
            "مُدِيرِي",
            parsed.query,
            "folding is for matching only; what the answer quotes back is what the user wrote",
        )
    }

    // ---- forget never stores ----------------------------------------------

    @Test
    fun aForgetInstructionNeverCarriesAFactToStore() {
        rows.forEach { row ->
            listOf(row.english, row.arabic).forEach { message ->
                assertTrue(
                    parser.parse(message) is MemoryParseResult.Forget,
                    "\"$message\" must resolve to a forget and to nothing else",
                )
            }
        }
    }

    @Test
    fun aSaveInstructionIsStillASaveAndNeverAForget() {
        val saves = listOf(
            "Don't forget that I prefer WhatsApp",
            "لا تنسَ أنني أفضّل واتساب",
            "Remember that my manager is Ahmed",
            "تذكر أن مديري هو أحمد",
        )
        saves.forEach { message ->
            assertTrue(
                parser.parse(message) is MemoryParseResult.Save,
                "\"$message\" must stay a save",
            )
        }
    }

    @Test
    fun aSentenceThatMerelyMentionsForgettingIsNotAMemoryCommand() {
        val notCommands = listOf(
            "I will forget about it tomorrow",
            "what did I tell you about my manager",
            "please do not delete my memories",
            "سأنسى ذلك غدا",
            "ماذا أخبرتك عن مديري",
        )
        notCommands.forEach { message ->
            assertEquals(
                MemoryParseResult.NotACommand,
                parser.parse(message),
                "\"$message\" must not be a Memory Command",
            )
        }
    }

    // ---- refusals, in the language the user wrote in -----------------------

    private data class ForgetRefusalRow(
        val id: String,
        val english: String,
        val arabic: String,
    )

    private val refusalRows = listOf(
        ForgetRefusalRow("unresolved.verb", "forget", "انس"),
        ForgetRefusalRow("unresolved.vague", "forget about it", "انس هذا"),
        ForgetRefusalRow("unresolved.everything", "forget everything", "انس كل شيء"),
        ForgetRefusalRow("unresolved.noun", "delete the memory", "احذف الذاكرة"),
    )

    @Test
    fun aForgetThatNamesNothingIsRefusedInBothLanguagesAndRemovesNothing() {
        refusalRows.forEach { row ->
            val english = refused(row.english, row.id)
            val arabic = refused(row.arabic, row.id)

            assertEquals(RefusalReason.UNRESOLVED_FORGET, english.reason, "${row.id}: English reason")
            assertEquals(RefusalReason.UNRESOLVED_FORGET, arabic.reason, "${row.id}: Arabic reason")

            assertEquals(MemoryLanguage.ENGLISH, english.language, "${row.id}: English refusal language")
            assertEquals(MemoryLanguage.ARABIC, arabic.language, "${row.id}: Arabic refusal language")

            assertFalse(
                MemoryText.looksArabic(english.message),
                "${row.id}: an English refusal must be written in English",
            )
            assertTrue(
                MemoryText.looksArabic(arabic.message),
                "${row.id}: an Arabic refusal must be written in Arabic",
            )
        }
    }

    @Test
    fun aRefusedForgetCarriesNoTermsAtAll() {
        refusalRows.forEach { row ->
            listOf(row.english, row.arabic).forEach { message ->
                assertTrue(
                    parser.parse(message) is MemoryParseResult.Refused,
                    "\"$message\" must be refused rather than matched against everything",
                )
            }
        }
    }

    // ---- helpers ----------------------------------------------------------

    private fun forget(message: String, id: String): MemoryParseResult.Forget {
        val result = parser.parse(message)
        assertTrue(
            result is MemoryParseResult.Forget,
            "$id: \"$message\" must resolve to a forget, got $result",
        )
        return result as MemoryParseResult.Forget
    }

    private fun refused(message: String, id: String): MemoryParseResult.Refused {
        val result = parser.parse(message)
        assertTrue(
            result is MemoryParseResult.Refused,
            "$id: \"$message\" must be refused, got $result",
        )
        return result as MemoryParseResult.Refused
    }
}
