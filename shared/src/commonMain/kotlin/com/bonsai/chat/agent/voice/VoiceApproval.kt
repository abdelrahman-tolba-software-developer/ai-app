package com.bonsai.chat.agent.voice

import com.bonsai.chat.agent.grants.ConfirmationDecision
import com.bonsai.chat.agent.grants.GrantLanguage
import com.bonsai.chat.agent.memory.MemoryText

/**
 * The deterministic resolver for a **spoken** approval (ADR 0005, spec § Voice
 * interaction).
 *
 * A confirmation card can be answered by voice. The words that answer it are
 * matched here, by anchored equality against a fixed bilingual table, and by
 * nothing else: the model is never asked whether "نعم" or "go ahead" is an
 * approval, because a misheard "no" must never become a yes. That is why this is
 * a table lookup rather than an inference — there is no path from a spoken word
 * to a [ConfirmationDecision] that runs through the engine.
 *
 * The shape deliberately copies the memory layer's [MemoryIntentTable] idiom:
 * every form exists twice, once per language, in the same order and with the
 * same decision, so a form can never exist in one language only. Pattern sources
 * are written in natural orthography and folded with the same
 * [normaliseSpoken] the incoming transcript is folded with, so a diacritic, a
 * tatweel, an alef variant, an Arabic-Indic digit, capitalisation or a
 * typographic apostrophe in either the phrase or the transcript can never
 * desync them.
 */

/**
 * One anchored approval phrase in one language.
 *
 * [phrase] is the natural orthography a human reads ("go ahead", "دائماً");
 * [folded] is what a transcript is compared against, computed once here with the
 * very function the resolver runs on the spoken text.
 */
data class ApprovalForm(
    val decision: ConfirmationDecision,
    val language: GrantLanguage,
    /** Stable id, so a parity test can pair an English form with its Arabic twin. */
    val id: String,
    val phrase: String,
) {
    val folded: String = normaliseSpoken(phrase)
}

/**
 * The one approval table. Declaration order is identical in both languages and
 * each English form has exactly one Arabic counterpart carrying the same
 * [ConfirmationDecision], which is what "at parity" means and what
 * `VoiceApprovalResolverParityTest` pins one-to-one.
 *
 * The words are exactly the ones ADR 0005 fixes:
 *  - approve once — "yes", "approve", "go ahead", "do it" / "نعم", "موافق",
 *    "تفضل", "افعل";
 *  - approve standing — "always" / "دائماً";
 *  - deny — "no", "cancel", "don't" / "لا", "ألغِ", "لا تفعل".
 */
object VoiceApprovalTable {

    /** English forms, in precedence order. */
    private val englishForms: List<ApprovalForm> = listOf(
        ApprovalForm(ConfirmationDecision.APPROVE_ONCE, GrantLanguage.ENGLISH, "once.yes", "yes"),
        ApprovalForm(ConfirmationDecision.APPROVE_ONCE, GrantLanguage.ENGLISH, "once.approve", "approve"),
        ApprovalForm(ConfirmationDecision.APPROVE_ONCE, GrantLanguage.ENGLISH, "once.go_ahead", "go ahead"),
        ApprovalForm(ConfirmationDecision.APPROVE_ONCE, GrantLanguage.ENGLISH, "once.do_it", "do it"),
        ApprovalForm(ConfirmationDecision.APPROVE_ALWAYS, GrantLanguage.ENGLISH, "always.always", "always"),
        ApprovalForm(ConfirmationDecision.DENY, GrantLanguage.ENGLISH, "deny.no", "no"),
        ApprovalForm(ConfirmationDecision.DENY, GrantLanguage.ENGLISH, "deny.cancel", "cancel"),
        ApprovalForm(ConfirmationDecision.DENY, GrantLanguage.ENGLISH, "deny.dont", "don't"),
    )

    /**
     * Arabic forms, the same decisions in the same order as [englishForms]. Each
     * row is the counterpart of the English row at the same index: index 0..3
     * approve once, index 4 approves standing, index 5..7 deny.
     */
    private val arabicForms: List<ApprovalForm> = listOf(
        ApprovalForm(ConfirmationDecision.APPROVE_ONCE, GrantLanguage.ARABIC, "once.naam", "نعم"),
        ApprovalForm(ConfirmationDecision.APPROVE_ONCE, GrantLanguage.ARABIC, "once.muwafiq", "موافق"),
        ApprovalForm(ConfirmationDecision.APPROVE_ONCE, GrantLanguage.ARABIC, "once.tafaddal", "تفضل"),
        ApprovalForm(ConfirmationDecision.APPROVE_ONCE, GrantLanguage.ARABIC, "once.ifal", "افعل"),
        ApprovalForm(ConfirmationDecision.APPROVE_ALWAYS, GrantLanguage.ARABIC, "always.daiman", "دائماً"),
        ApprovalForm(ConfirmationDecision.DENY, GrantLanguage.ARABIC, "deny.la", "لا"),
        ApprovalForm(ConfirmationDecision.DENY, GrantLanguage.ARABIC, "deny.alghi", "ألغِ"),
        ApprovalForm(ConfirmationDecision.DENY, GrantLanguage.ARABIC, "deny.la_tafal", "لا تفعل"),
    )

    /** Every form of every decision, English first then Arabic. */
    val forms: List<ApprovalForm> = englishForms + arabicForms

    /** The forms of one language, in precedence order. */
    fun formsFor(language: GrantLanguage): List<ApprovalForm> =
        if (language == GrantLanguage.ENGLISH) englishForms else arabicForms
}

/**
 * Resolves one spoken transcript to the decision it expresses, or null when it
 * expresses none.
 *
 * A null is never a default: an unmatched phrase is not an approval, so a
 * transcript the table does not contain leaves the confirmation pending rather
 * than silently deciding it. That is the property the ADR calls out — no
 * inference stands between the spoken words and the decision, so a misheard
 * denial cannot become an approval and an unheard phrase cannot become one
 * either.
 */
class VoiceApprovalResolver {

    /**
     * The decision [spoken] expresses, in either language, or null. Both
     * languages are always tried because the two scripts never collide on a
     * folded form and a phrase can never exist in one language only.
     */
    fun resolve(spoken: String): ConfirmationDecision? {
        val normalised = normaliseSpoken(spoken)
        if (normalised.isEmpty()) return null
        for (form in VoiceApprovalTable.forms) {
            if (form.folded == normalised) return form.decision
        }
        return null
    }
}

/**
 * Edge punctuation and quotes a dictation may wrap around a one-word answer, so
 * "Yes!", "«نعم»" and "yes." all fold to the bare phrase. An internal
 * apostrophe ("don't") is kept — only the edges are trimmed.
 */
private val EDGE_PUNCTUATION = charArrayOf(
    ' ', '\t', '\n', '\r', '.', ',', '!', '?', '؟', '،', ':', ';',
    '"', '\'', '«', '»', '\u2018', '\u2019', '\u201C', '\u201D',
)

/**
 * Fold a spoken phrase and a table phrase through the *same* lens: [MemoryText.fold]
 * (lowercase, drop diacritics and tatweel, unify alef variants, fold Arabic-Indic
 * digits and typographic apostrophes), then collapse whitespace runs and trim edge
 * punctuation. Applying it identically to both sides is what guarantees a spelling
 * variant can never desync a phrase from a transcript.
 */
internal fun normaliseSpoken(raw: String): String =
    MemoryText.fold(raw)
        .replace(WHITESPACE_RUN, " ")
        .trim(*EDGE_PUNCTUATION)
        .trim()

private val WHITESPACE_RUN = Regex("\\s+")
