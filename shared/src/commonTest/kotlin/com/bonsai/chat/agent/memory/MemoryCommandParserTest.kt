package com.bonsai.chat.agent.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The deterministic Memory Command parser, asserted as behaviour.
 *
 * The centre of this file is [rows]: a one-to-one parity table in which every
 * English instruction is paired with the Arabic instruction that must behave
 * identically — same intent, same number of facts, same category, same
 * importance, same provenance, same refusal. Parity is therefore a property the
 * suite checks row by row, not a claim in a comment.
 */
class MemoryCommandParserTest {

    private val parser = MemoryCommandParser()

    // ---- the one-to-one parity table --------------------------------------

    /**
     * One intent form in both languages. [id] names the row in every failure
     * message, so a broken pair says which pair broke.
     */
    private data class ParityRow(
        val id: String,
        val english: String,
        val arabic: String,
        val expectedCategory: MemoryCategory,
        val expectedFacts: Int = 1,
        val expectedImportance: Int = MemoryItem.DEFAULT_IMPORTANCE,
        val expectedProvenance: MemoryProvenance = MemoryProvenance.USER_EXPLICIT,
    )

    private val rows = listOf(
        ParityRow(
            id = "save.remember",
            english = "Remember that my manager is Ahmed",
            arabic = "تذكر أن مديري هو أحمد",
            expectedCategory = MemoryCategory.CONTACTS,
        ),
        ParityRow(
            id = "save.save",
            english = "Save this address 12 Main Street Cairo",
            arabic = "احفظ هذا العنوان ١٢ شارع الجمهورية القاهرة",
            expectedCategory = MemoryCategory.LOCATIONS,
        ),
        ParityRow(
            id = "save.dont_forget",
            english = "Don't forget that I prefer WhatsApp",
            arabic = "لا تنسَ أنني أفضّل واتساب",
            expectedCategory = MemoryCategory.USER_PROFILE,
        ),
        ParityRow(
            id = "save.note",
            english = "Note that the office opens at nine",
            arabic = "سجّل أن المكتب يفتح في التاسعة",
            expectedCategory = MemoryCategory.LOCATIONS,
        ),
        ParityRow(
            id = "save.keep_in_mind",
            english = "Keep in mind that I need to renew my passport",
            arabic = "ضع في اعتبارك أنني أحتاج إلى تجديد جواز سفري",
            expectedCategory = MemoryCategory.TASKS,
        ),
        ParityRow(
            id = "politeness.prefix",
            english = "Please remember that my wife is Sara",
            arabic = "لو سمحت تذكر أن زوجتي هي سارة",
            expectedCategory = MemoryCategory.CONTACTS,
        ),
        ParityRow(
            id = "politeness.stacked",
            english = "Hey, could you please remember that my manager is Ahmed",
            arabic = "يا ممكن تذكر أن مديري هو أحمد",
            expectedCategory = MemoryCategory.CONTACTS,
        ),
        ParityRow(
            id = "two.facts.in.one.instruction",
            english = "Remember that my manager is Ahmed and I prefer contacting him through WhatsApp",
            arabic = "تذكر أن مديري هو أحمد وأفضل التواصل معه عبر واتساب",
            expectedCategory = MemoryCategory.CONTACTS,
            expectedFacts = 2,
        ),
        ParityRow(
            id = "absoluteness.raises.importance",
            english = "Remember that I always take the metro",
            arabic = "تذكر أنني دائما أركب المترو",
            expectedCategory = MemoryCategory.USER_PROFILE,
            expectedImportance = MemoryItem.MAX_IMPORTANCE,
        ),
        ParityRow(
            id = "correction.changes.provenance",
            english = "Remember that actually my manager is Sara",
            arabic = "تذكر أن في الواقع مديري هو سارة",
            expectedCategory = MemoryCategory.CONTACTS,
            expectedProvenance = MemoryProvenance.USER_CORRECTION,
        ),
        ParityRow(
            id = "precedence.person.beats.location",
            english = "Remember that my manager Ahmed works at the Cairo office",
            arabic = "تذكر أن مديري أحمد يعمل في مكتب القاهرة",
            expectedCategory = MemoryCategory.CONTACTS,
        ),
    )

    @Test
    fun everyEnglishInstructionHasAnArabicCounterpartThatBehavesIdentically() {
        for (row in rows) {
            val english = save(row.english, row.id)
            val arabic = save(row.arabic, row.id)

            assertEquals(MemoryLanguage.ENGLISH, english.language, "${row.id}: English message detected as Arabic")
            assertEquals(MemoryLanguage.ARABIC, arabic.language, "${row.id}: Arabic message detected as English")

            assertEquals(row.expectedFacts, english.facts.size, "${row.id}: English fact count")
            assertEquals(english.facts.size, arabic.facts.size, "${row.id}: fact counts must match across languages")

            assertEquals(
                row.expectedCategory,
                english.facts.first().category,
                "${row.id}: English category",
            )
            assertEquals(
                english.facts.map { it.category },
                arabic.facts.map { it.category },
                "${row.id}: categories must match across languages",
            )

            assertEquals(row.expectedImportance, english.facts.first().importance, "${row.id}: English importance")
            assertEquals(
                english.facts.map { it.importance },
                arabic.facts.map { it.importance },
                "${row.id}: importance must match across languages",
            )

            assertEquals(row.expectedProvenance, english.facts.first().provenance, "${row.id}: English provenance")
            assertEquals(
                english.facts.map { it.provenance },
                arabic.facts.map { it.provenance },
                "${row.id}: provenance must match across languages",
            )
        }
    }

    @Test
    fun theTwoClausesOfOneInstructionAreTwoSeparateFacts() {
        val english = save(
            "Remember that my manager is Ahmed and I prefer contacting him through WhatsApp",
            "two.facts",
        )
        assertEquals(2, english.facts.size)
        assertEquals("my manager is Ahmed", english.facts[0].text)
        assertEquals("I prefer contacting him through WhatsApp", english.facts[1].text)
        assertEquals(MemoryCategory.CONTACTS, english.facts[0].category)
        assertEquals(MemoryCategory.USER_PROFILE, english.facts[1].category)

        val arabic = save("تذكر أن مديري هو أحمد وأفضل التواصل معه عبر واتساب", "two.facts")
        assertEquals(2, arabic.facts.size)
        assertEquals("مديري هو أحمد", arabic.facts[0].text)
        assertEquals(MemoryCategory.CONTACTS, arabic.facts[0].category)
        assertEquals(MemoryCategory.USER_PROFILE, arabic.facts[1].category)
    }

    // ---- the intent table itself ------------------------------------------

    @Test
    fun theIntentTableCarriesTheSameFormsInTheSameOrderInBothLanguages() {
        val english = MemoryIntentTable.formsFor(MemoryLanguage.ENGLISH)
        val arabic = MemoryIntentTable.formsFor(MemoryLanguage.ARABIC)

        assertEquals(english.size, arabic.size, "a form may never exist in one language only")
        assertTrue(english.isNotEmpty(), "the save intent must have forms")

        english.indices.forEach { index ->
            assertEquals(
                english[index].intent,
                arabic[index].intent,
                "form #$index must express the same intent in both languages",
            )
            assertEquals(MemoryLanguage.ENGLISH, english[index].language)
            assertEquals(MemoryLanguage.ARABIC, arabic[index].language)
        }

        assertEquals(
            MemoryIntentTable.forms.size,
            english.size + arabic.size,
            "the table exposes exactly the two language lists",
        )
    }

    @Test
    fun everyKeywordTableCoversTheSameGroundInBothLanguages() {
        MemoryCategories.allTables.forEach { table ->
            assertEquals(
                table.english.size,
                table.arabic.size,
                "a keyword table must have equal English and Arabic coverage",
            )
            assertTrue(table.english.isNotEmpty(), "a keyword table must not be empty")
            assertTrue(table.arabic.isNotEmpty(), "a keyword table must not be empty")
        }
    }

    // ---- Arabic normalisation ---------------------------------------------

    @Test
    fun arabicNormalisationFoldsEveryVariantTheSpecNames() {
        assertEquals("ا", MemoryText.fold("أ"), "alef with hamza above")
        assertEquals("ا", MemoryText.fold("إ"), "alef with hamza below")
        assertEquals("ا", MemoryText.fold("آ"), "alef with madda")
        assertEquals("ا", MemoryText.fold("ٱ"), "alef wasla")
        assertEquals("ه", MemoryText.fold("ة"), "teh marbuta")
        assertEquals("ي", MemoryText.fold("ى"), "alef maqsura")
        assertEquals("", MemoryText.fold("\u0640"), "tatweel is dropped")
        assertEquals("", MemoryText.fold("\u064B"), "diacritics are dropped")
        assertEquals("12", MemoryText.fold("١٢"), "Arabic-Indic digits")
        assertEquals("12", MemoryText.fold("۱۲"), "Extended Arabic-Indic digits")
    }

    @Test
    fun everyArabicSpellingVariantOfOneInstructionResolvesToTheSameFact() {
        val variants = listOf(
            "تذكر أن مديري هو أحمد",
            "تذكّر أن مديري هو أحمد",
            "تَذَكَّرْ أَنَّ مُدِيرِي هُوَ أَحْمَد",
            "تــذكر أن مديري هو أحمد",
            "تذكر ان مديري هو احمد",
            "تذكر، أن مديري هو أحمد",
        )

        val baseline = save(variants.first(), "normalisation")
        val key = MemoryText.dedupKey(baseline.facts.single().text)

        variants.forEach { variant ->
            val parsed = save(variant, "normalisation")
            assertEquals(1, parsed.facts.size, "$variant must resolve to one fact")
            assertEquals(
                MemoryCategory.CONTACTS,
                parsed.facts.single().category,
                "$variant must be filed the same way",
            )
            assertEquals(
                key,
                MemoryText.dedupKey(parsed.facts.single().text),
                "$variant must be the same fact as the baseline",
            )
        }
    }

    @Test
    fun tehMarbutaAndArabicIndicDigitsDoNotSplitOneFactIntoTwo() {
        val plain = save("تذكر أن زوجتي هي سارة", "teh.marbuta")
        val variant = save("تذكر أن زوجتي هي ساره", "teh.marbuta")
        assertEquals(
            MemoryText.dedupKey(plain.facts.single().text),
            MemoryText.dedupKey(variant.facts.single().text),
        )

        val indic = save("احفظ هذا العنوان ١٢ شارع الجمهورية القاهرة", "digits")
        val ascii = save("احفظ هذا العنوان 12 شارع الجمهورية القاهرة", "digits")
        assertEquals(
            MemoryText.dedupKey(indic.facts.single().text),
            MemoryText.dedupKey(ascii.facts.single().text),
        )
    }

    @Test
    fun theStoredTextIsTheUsersOwnWordsNotTheFoldedForm() {
        val tashkeel = save("تَذَكَّرْ أَنَّ مُدِيرِي هُوَ أَحْمَد", "own.words")
        assertEquals(
            "مُدِيرِي هُوَ أَحْمَد",
            tashkeel.facts.single().text,
            "folding is for matching only; what is stored is what the user wrote",
        )

        val digits = save("احفظ هذا العنوان ١٢ شارع الجمهورية القاهرة", "own.words")
        assertTrue(
            digits.facts.single().text.contains("١٢"),
            "Arabic-Indic digits must survive into the stored fact",
        )

        val english = save("Remember that my manager is Ahmed", "own.words")
        assertEquals("my manager is Ahmed", english.facts.single().text)
    }

    // ---- anything that is not an explicit instruction stores nothing -------

    @Test
    fun aMessageThatIsNotAnInstructionIsNotAMemoryCommand() {
        val notCommands = listOf(
            "Ahmed is my manager",
            "What do you remember about me?",
            "I will remember that tomorrow",
            "Tell me what you remember about my manager",
            "أحمد هو مديري",
            "ماذا تتذكر عني؟",
            "هل تتذكر أن مديري هو أحمد؟",
            "سأتذكر ذلك غدا",
            "",
            "   ",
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

    private data class RefusalRow(
        val id: String,
        val english: String,
        val arabic: String,
        val reason: RefusalReason,
    )

    private val refusalRows = listOf(
        RefusalRow("unresolved.that", "remember that", "تذكر أن", RefusalReason.UNRESOLVED),
        RefusalRow("unresolved.noun", "save this address", "احفظ هذا العنوان", RefusalReason.UNRESOLVED),
        RefusalRow(
            "secret.key",
            "remember that my API key is sk-abcdef1234567890abcdef",
            "تذكر أن رمز الدخول هو Bearer abcdefghijklmnop",
            RefusalReason.SECRET,
        ),
        RefusalRow(
            "secret.token",
            "remember that my token is ghp_ABCDEFGHIJKLMNOPQRSTUVWXYZ012345",
            "تذكر أن مفتاحي هو hf_ABCDEFGHIJKLMNOPQRSTUVWXYZ012345",
            RefusalReason.SECRET,
        ),
    )

    @Test
    fun anUnresolvableInstructionIsRefusedInBothLanguagesAndStoresNothing() {
        refusalRows.forEach { row ->
            val english = refused(row.english, row.id)
            val arabic = refused(row.arabic, row.id)

            assertEquals(row.reason, english.reason, "${row.id}: English refusal reason")
            assertEquals(row.reason, arabic.reason, "${row.id}: Arabic refusal reason")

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
    fun aRefusalNeverCarriesAFactToStore() {
        refusalRows.forEach { row ->
            listOf(row.english, row.arabic).forEach { message ->
                val result = parser.parse(message)
                assertTrue(
                    result is MemoryParseResult.Refused,
                    "\"$message\" must be refused rather than saved: $result",
                )
                val refusal = result as MemoryParseResult.Refused
                // A refused command carries no facts at all, so there is nothing
                // a caller could accidentally persist from it.
                assertEquals(row.reason, refusal.reason, "${row.id}: \"$message\"")
            }
        }
    }

    // ---- helpers ----------------------------------------------------------

    private fun save(message: String, id: String): MemoryParseResult.Save {
        val result = parser.parse(message)
        assertTrue(
            result is MemoryParseResult.Save,
            "$id: \"$message\" must resolve to a save, got $result",
        )
        return result as MemoryParseResult.Save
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
