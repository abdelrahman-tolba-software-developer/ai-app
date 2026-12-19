package com.bonsai.chat.agent.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The deterministic Plan Command parser (ticket 19): what a typed message means,
 * decided by anchored patterns over folded text and by nothing else.
 *
 * These are behavioural tests — each one sends a message the way a user types it
 * and asserts the intent, the answer language, and the position or reference read
 * out of the tail. The properties that matter are that every declared phrase of
 * every intent resolves in **both** languages, that the answer language follows the
 * script of the message, that diacritics and either digit set never desync a
 * match, and that an ordinary sentence is not quietly promoted to a command.
 */
class PlanCommandParserTest {

    private val parser = PlanCommandParser()

    @Test
    fun aLiteralCommandResolvesRatherThanThrowing() {
        // Regression: a form that declares no capture group has no group 1, and
        // asking for one throws rather than returning null. Every literal command —
        // continue, status, outcome, cancel, in both languages — took that path, and
        // nothing above the parser catches it, so typing "continue" ended the turn
        // with an IndexOutOfBoundsException instead of resuming the plan.
        val command = assertIs<PlanCommandParseResult.Command>(parser.parse("continue"))
        assertEquals(PlanIntent.CONTINUE, command.intent)
        for (message in listOf("continue", "status", "what happened", "cancel", "تابع", "الحالة", "ألغِ")) {
            assertIs<PlanCommandParseResult.Command>(parser.parse(message), "$message must not throw")
        }
    }

    // ── continue ────────────────────────────────────────────────────────────

    @Test
    fun everyEnglishContinuePhraseMeansContinue() {
        for (message in listOf("continue", "carry on", "resume", "keep going")) {
            val command = assertIs<PlanCommandParseResult.Command>(parser.parse(message), message)
            assertEquals(PlanIntent.CONTINUE, command.intent, "$message is a resume request")
            assertEquals(PlanLanguage.ENGLISH, command.language, "$message was typed in English")
            assertNull(command.ordinal, "$message names no position")
        }
    }

    @Test
    fun everyArabicContinuePhraseMeansContinueInArabic() {
        for (message in listOf("تابع", "أكمل", "كمّل", "واصل")) {
            val command = assertIs<PlanCommandParseResult.Command>(parser.parse(message), message)
            assertEquals(PlanIntent.CONTINUE, command.intent, "$message is a resume request")
            assertEquals(PlanLanguage.ARABIC, command.language, "$message was typed in Arabic, so it is answered in Arabic")
        }
    }

    // ── status, outcome, cancel ─────────────────────────────────────────────

    @Test
    fun everyEnglishStatusPhraseMeansStatus() {
        for (message in listOf("status", "what's left", "what steps are left", "what are you doing")) {
            assertEquals(PlanIntent.STATUS, parser.parse(message).intent(), "$message asks for the remaining steps")
        }
    }

    @Test
    fun everyArabicStatusPhraseMeansStatus() {
        for (message in listOf("الحالة", "ما المتبقي", "ما الخطوات المتبقية", "ماذا تفعل")) {
            assertEquals(PlanIntent.STATUS, parser.parse(message).intent(), "$message asks for the remaining steps")
        }
    }

    @Test
    fun everyOutcomePhraseMeansOutcomeInItsOwnLanguage() {
        for (message in listOf("what happened", "did it work", "did you send the message")) {
            val command = assertIs<PlanCommandParseResult.Command>(parser.parse(message), message)
            assertEquals(PlanIntent.OUTCOME, command.intent, "$message asks what already happened")
            assertEquals(PlanLanguage.ENGLISH, command.language, message)
        }
        for (message in listOf("ماذا حدث", "هل نجحت", "هل أرسلت الرسالة")) {
            val command = assertIs<PlanCommandParseResult.Command>(parser.parse(message), message)
            assertEquals(PlanIntent.OUTCOME, command.intent, "$message asks what already happened")
            assertEquals(PlanLanguage.ARABIC, command.language, message)
        }
    }

    @Test
    fun everyEnglishCancelPhraseMeansCancel() {
        for (message in listOf("cancel", "stop the rest", "cancel the remaining steps")) {
            assertEquals(PlanIntent.CANCEL, parser.parse(message).intent(), "$message stops the plan")
        }
    }

    @Test
    fun everyArabicCancelPhraseMeansCancel() {
        for (message in listOf("ألغِ", "أوقف الباقي", "ألغِ الخطوات المتبقية")) {
            assertEquals(PlanIntent.CANCEL, parser.parse(message).intent(), "$message stops the plan")
        }
    }

    // ── skip: position versus free reference ────────────────────────────────

    @Test
    fun skipReadsAPositionFromEitherDigitSet() {
        val ascii = assertIs<PlanCommandParseResult.Command>(parser.parse("skip step 2"))
        assertEquals(PlanIntent.SKIP, ascii.intent)
        assertEquals(2, ascii.ordinal, "an ASCII digit is read as the position")

        val arabicIndic = assertIs<PlanCommandParseResult.Command>(parser.parse("تخطَّ ٢"))
        assertEquals(PlanIntent.SKIP, arabicIndic.intent)
        assertEquals(PlanLanguage.ARABIC, arabicIndic.language)
        assertEquals(2, arabicIndic.ordinal, "an Arabic-Indic digit means the same position")
        assertEquals(
            "٢",
            arabicIndic.reference,
            "the reference keeps what the user typed rather than the folded form",
        )
    }

    @Test
    fun skipReadsAPositionFromOrdinalWordsInEitherLanguage() {
        assertEquals(1, parser.parse("skip the first one").ordinal(), "an English ordinal word is a position")
        assertEquals(2, parser.parse("skip second").ordinal(), "and so is a bare one")
        assertEquals(
            2,
            parser.parse("تخطَّ الثاني").ordinal(),
            "an Arabic ordinal word is a position too, so a plan parked in English can be answered in Arabic",
        )
    }

    @Test
    fun skipKeepsANameAsAReferenceRatherThanGuessingAPosition() {
        val command = assertIs<PlanCommandParseResult.Command>(parser.parse("skip the maps one"))
        assertEquals(PlanIntent.SKIP, command.intent)
        assertNull(command.ordinal, "nothing in the tail names a position, so none is invented")
        assertEquals("the maps one", command.reference, "the user's own wording is handed to the resolver")
    }

    // ── folding: the same command however it is written ─────────────────────

    @Test
    fun diacriticsAndAlefVariantsResolveTheSameIntent() {
        // Fully vowelled and plain orthography must not split one intent in two.
        assertEquals(PlanIntent.CONTINUE, parser.parse("أَكْمِل").intent(), "short vowels are stripped before matching")
        assertEquals(PlanIntent.CONTINUE, parser.parse("اكمل").intent())
        assertEquals(PlanIntent.CANCEL, parser.parse("أَلغِ").intent(), "and so an alef variant")
        assertEquals(PlanIntent.CANCEL, parser.parse("الغ").intent())
    }

    @Test
    fun politenessIsStrippedBeforeMatching() {
        assertEquals(PlanIntent.CONTINUE, parser.parse("please continue").intent())
        assertEquals(PlanIntent.CONTINUE, parser.parse("can you resume").intent())
        assertEquals(PlanIntent.CANCEL, parser.parse("could you cancel").intent())
        assertEquals(PlanIntent.CONTINUE, parser.parse("من فضلك تابع").intent())
        assertEquals(PlanIntent.CONTINUE, parser.parse("لو سمحت أكمل").intent())
        assertEquals(PlanIntent.CANCEL, parser.parse("ممكن ألغِ").intent())
    }

    @Test
    fun aCommandTypedWithSentencePunctuationIsStillTheSameCommand() {
        // Phones end a sentence for you, so a full stop must never turn
        // "continue." into an answer to a parked clarification.
        val typed = listOf(
            "continue." to PlanIntent.CONTINUE,
            "continue!" to PlanIntent.CONTINUE,
            "continue?" to PlanIntent.CONTINUE,
            "resume." to PlanIntent.CONTINUE,
            "keep going." to PlanIntent.CONTINUE,
            "status." to PlanIntent.STATUS,
            "cancel!" to PlanIntent.CANCEL,
            "skip step 2." to PlanIntent.SKIP,
            "تابع." to PlanIntent.CONTINUE,
            "ألغِ؟" to PlanIntent.CANCEL,
            "ما المتبقي." to PlanIntent.STATUS,
        )
        for ((message, expected) in typed) {
            assertEquals(expected, parser.parse(message).intent(), "$message is a command, not a clarification answer")
        }
    }

    // ── what is deliberately not a command ──────────────────────────────────

    @Test
    fun anOrdinaryMessageIsOnlyAClarificationCandidateAndCarriesItsOwnWords() {
        val command = assertIs<PlanCommandParseResult.Command>(parser.parse("book me a table for two"))
        assertEquals(
            PlanIntent.DISAMBIGUATE,
            command.intent,
            "the catch-all form is the loosest and stays a candidate, never a command",
        )
        assertNull(command.ordinal, "an ordinary sentence names no position")
        assertEquals("book me a table for two", command.reference)
    }

    @Test
    fun aPolitenessOnlyMessageIsNotACommand() {
        val command = assertIs<PlanCommandParseResult.Command>(parser.parse("please"))
        assertEquals(
            PlanIntent.DISAMBIGUATE,
            command.intent,
            "a bare courtesy word carries no intent of its own",
        )
    }

    @Test
    fun blankAndEmptyMessagesAreNotCommands() {
        assertEquals(PlanCommandParseResult.NotACommand, parser.parse(""))
        assertEquals(PlanCommandParseResult.NotACommand, parser.parse("   "))
        assertEquals(PlanCommandParseResult.NotACommand, parser.parse("\n\t"))
    }

    @Test
    fun aMessageInArabicScriptIsAnsweredInArabicAndOneInLatinInEnglish() {
        // One Arabic character is enough to make the turn Arabic, which is what
        // decides the language of every sentence the router answers with.
        assertEquals(PlanLanguage.ARABIC, parser.parse("كمّل الخطوتة").language())
        assertEquals(PlanLanguage.ENGLISH, parser.parse("resume the step").language())
        assertTrue(
            PlanIntentTable.formsFor(PlanLanguage.ARABIC).isNotEmpty(),
            "the Arabic list must exist for the script decision to mean anything",
        )
    }

    // ── helpers --------------------------------------------------------------

    private fun PlanCommandParseResult.intent(): PlanIntent? =
        (this as? PlanCommandParseResult.Command)?.intent

    private fun PlanCommandParseResult.ordinal(): Int? =
        (this as? PlanCommandParseResult.Command)?.ordinal

    private fun PlanCommandParseResult.language(): PlanLanguage? =
        (this as? PlanCommandParseResult.Command)?.language
}
