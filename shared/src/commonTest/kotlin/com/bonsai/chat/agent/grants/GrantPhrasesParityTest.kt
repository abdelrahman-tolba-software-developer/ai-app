package com.bonsai.chat.agent.grants

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The one-to-one English/Arabic parity table for every sentence the confirmation
 * card, its denial outcome and the permissions screen produce.
 *
 * The assistant acts on other people's data, so the sentence that asks "may I?"
 * and the sentence that says "you declined, so I didn't" must read the same in
 * both languages the app speaks. This file pins that:
 *
 *  - every phrase resolves in both [GrantLanguage.ENGLISH] and
 *    [GrantLanguage.ARABIC], and neither side is blank;
 *  - the two sides never collapse into one string (a silent fallback to English
 *    would otherwise pass every functional test);
 *  - the Arabic side actually contains Arabic script and the English side does
 *    not, so a swapped or untranslated row fails here;
 *  - the handful of load-bearing sentences are pinned to their exact literals.
 *
 * Every row is one phrase produced by one [GrantPhrases] function, so the table
 * stays one-to-one with the source.
 */
class GrantPhrasesParityTest {

    private data class Row(val key: String, val english: String, val arabic: String)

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
        assertEquals("Approve once", GrantPhrases.approveOnce(GrantLanguage.ENGLISH))
        assertEquals("وافق مرة واحدة", GrantPhrases.approveOnce(GrantLanguage.ARABIC))
        assertEquals("Approve always", GrantPhrases.approveAlways(GrantLanguage.ENGLISH))
        assertEquals("وافق دائمًا", GrantPhrases.approveAlways(GrantLanguage.ARABIC))
        assertEquals("Deny", GrantPhrases.deny(GrantLanguage.ENGLISH))
        assertEquals("ارفض", GrantPhrases.deny(GrantLanguage.ARABIC))
        assertEquals("You declined that, so I didn't do it.", GrantPhrases.deniedSentence(GrantLanguage.ENGLISH))
        assertEquals("لقد رفضت ذلك، لذلك لم أفعله.", GrantPhrases.deniedSentence(GrantLanguage.ARABIC))
    }

    @Test
    fun aTurnWrittenInArabicIsAnsweredInArabic() {
        assertEquals(GrantLanguage.ARABIC, GrantPhrases.languageOfText("ابحث عن مقهى"))
        assertEquals(GrantLanguage.ENGLISH, GrantPhrases.languageOfText("find a coffee shop"))
    }

    // ---- the table --------------------------------------------------------

    private fun parityTable(): List<Row> = buildList {
        // The confirmation card.
        add(bilingual("cardHeading") { GrantPhrases.cardHeading(it) })
        add(bilingual("cardExplainer") { GrantPhrases.cardExplainer(it) })
        add(bilingual("approveOnce") { GrantPhrases.approveOnce(it) })
        add(bilingual("approveAlways") { GrantPhrases.approveAlways(it) })
        add(bilingual("deny") { GrantPhrases.deny(it) })
        add(bilingual("standingFootnote") { GrantPhrases.standingFootnote(it) })
        add(bilingual("actionLabel") { GrantPhrases.actionLabel(it) })
        add(bilingual("needsApproval") { GrantPhrases.needsApproval(it) })
        add(bilingual("briefingAwaitingTitle") { GrantPhrases.briefingAwaitingTitle(it) })
        add(bilingual("briefingReviewLabel") { GrantPhrases.briefingReviewLabel(it) })

        // The denial outcome.
        add(bilingual("deniedSentence") { GrantPhrases.deniedSentence(it) })
        add(bilingual("deniedDetail") { GrantPhrases.deniedDetail(it) })

        // The permissions screen.
        add(bilingual("permissionsTitle") { GrantPhrases.permissionsTitle(it) })
        add(bilingual("permissionsSubtitle") { GrantPhrases.permissionsSubtitle(it) })
        add(bilingual("noGrants") { GrantPhrases.noGrants(it) })
        add(bilingual("inForceHeader") { GrantPhrases.inForceHeader(it) })
        add(bilingual("noLongerActiveHeader") { GrantPhrases.noLongerActiveHeader(it) })
        add(bilingual("nothingInForce") { GrantPhrases.nothingInForce(it) })
        add(bilingual("revoke") { GrantPhrases.revoke(it) })
        add(bilingual("revokedNotice") { GrantPhrases.revokedNotice(it) })
        add(bilingual("needsAttention") { GrantPhrases.needsAttention(it) })
        add(bilingual("scopeAny") { GrantPhrases.scopeAny(it) })

        // Enum-parameterised labels: one row per entry, so a new entry that
        // forgets its Arabic breaks here.
        GrantMode.entries.forEach { mode ->
            add(bilingual("modeLabel.$mode") { GrantPhrases.modeLabel(mode, it) })
        }
        GrantSource.entries.forEach { source ->
            add(bilingual("sourceLabel.$source") { GrantPhrases.sourceLabel(source, it) })
        }
        GrantScopeKind.entries.forEach { kind ->
            add(bilingual("scopeKindLabel.$kind") { GrantPhrases.scopeKindLabel(kind, it) })
        }

        // The canonical resolved-field labels the ADR names.
        CANONICAL_ARGS.forEach { arg ->
            add(bilingual("fieldLabel.$arg") { GrantPhrases.fieldLabel(arg, it) })
        }

        // Lifecycle words, one row per state a Grant can be in.
        val revoked = grant(GrantMode.STANDING, revokedAtMs = 1L)
        add(bilingual("status.revoked") { GrantPhrases.statusLabel(revoked, it, NOW) })
        val consumed = grant(GrantMode.ONCE, consumedAtMs = 1L)
        add(bilingual("status.consumed") { GrantPhrases.statusLabel(consumed, it, NOW) })
        val expired = grant(GrantMode.STANDING, expiresAtMs = NOW - DAY_MS)
        add(bilingual("status.expired") { GrantPhrases.statusLabel(expired, it, NOW) })
        val onceUnused = grant(GrantMode.ONCE)
        add(bilingual("status.onceUnused") { GrantPhrases.statusLabel(onceUnused, it, NOW) })
        val standingActive = grant(GrantMode.STANDING, expiresAtMs = NOW + 30 * DAY_MS)
        add(bilingual("status.active") { GrantPhrases.statusLabel(standingActive, it, NOW) })

        // The expiry line: a once Grant has none, an expired one says so, a live
        // standing one counts its days down.
        add(bilingual("expiry.once") { GrantPhrases.expiryLabel(onceUnused, it, NOW) })
        add(bilingual("expiry.expired") { GrantPhrases.expiryLabel(expired, it, NOW) })
        add(bilingual("expiry.thirtyDays") { GrantPhrases.expiryLabel(standingActive, it, NOW) })
    }

    private fun bilingual(key: String, phrase: (GrantLanguage) -> String): Row =
        Row(key, phrase(GrantLanguage.ENGLISH), phrase(GrantLanguage.ARABIC))

    private fun grant(
        mode: GrantMode,
        expiresAtMs: Long? = null,
        revokedAtMs: Long? = null,
        consumedAtMs: Long? = null,
    ): Grant = Grant(
        id = "g_test",
        toolName = "phone.dial",
        mode = mode,
        source = GrantSource.USER_TURN,
        createdAtMs = NOW,
        expiresAtMs = expiresAtMs,
        revokedAtMs = revokedAtMs,
        consumedAtMs = consumedAtMs,
    )

    private fun String.hasArabic(): Boolean = any { it.code in ARABIC_RANGE }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val DAY_MS = 24L * 60 * 60 * 1000
        val ARABIC_RANGE = 0x0600..0x06FF

        /** One argument name per canonical label group in [GrantPhrases.fieldLabel]. */
        val CANONICAL_ARGS = listOf(
            "to", "number", "message", "destination", "query", "title", "start", "end", "notes",
            "recipient", "subject", "body", "app",
        )
    }
}
