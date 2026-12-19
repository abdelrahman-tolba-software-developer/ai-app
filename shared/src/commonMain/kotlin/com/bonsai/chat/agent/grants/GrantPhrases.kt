package com.bonsai.chat.agent.grants

import com.bonsai.chat.agent.memory.MemoryText
import kotlin.math.ceil

/**
 * Every user-facing sentence the confirmation card, its denial outcome and the
 * permissions screen produce, in English and Arabic at parity.
 *
 * The parity is the point of this file: the assistant acts on other people's
 * data, so the sentence that asks "may I?" and the sentence that says "you
 * declined, so I didn't" must read the same in both languages the app speaks.
 * Each function is a pure lookup on [GrantLanguage]; none interpolates a value
 * the caller cannot see, and `GrantPhrasesParityTest` holds the one-to-one table
 * that pins every string below to its two literals.
 *
 * These are new sentences, so they are bilingual by construction. They do not
 * replace the landed `agent/StepPhrases.kt`, which stays as it is.
 */
internal object GrantPhrases {

    /** The language a turn was written in, and therefore the language of its card. */
    fun languageOfText(text: String): GrantLanguage =
        if (MemoryText.looksArabic(text)) GrantLanguage.ARABIC else GrantLanguage.ENGLISH

    // ---- the confirmation card -------------------------------------------

    fun cardHeading(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "Confirm before I act"
        GrantLanguage.ARABIC -> "أكّد قبل أن أتصرف"
    }

    fun cardExplainer(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH ->
            "This changes something outside the app. Check the details below — nothing happens " +
                "until you approve."
        GrantLanguage.ARABIC ->
            "هذا يغيّر شيئًا خارج التطبيق. تحقّق من التفاصيل أدناه — لن يحدث شيء قبل موافقتك."
    }

    fun approveOnce(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "Approve once"
        GrantLanguage.ARABIC -> "وافق مرة واحدة"
    }

    fun approveAlways(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "Approve always"
        GrantLanguage.ARABIC -> "وافق دائمًا"
    }

    fun deny(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "Deny"
        GrantLanguage.ARABIC -> "ارفض"
    }

    /** What "Approve always" actually commits to, so standing is never a surprise. */
    fun standingFootnote(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH ->
            "\"Approve always\" keeps this allowed for ${Grant.STANDING_DEFAULT_TTL_MS.days()} days. " +
                "You can revoke it any time in Settings."
        GrantLanguage.ARABIC ->
            "«وافق دائمًا» يُبقي هذا مسموحًا لمدة ${Grant.STANDING_DEFAULT_TTL_MS.days()} يومًا. " +
                "يمكنك سحبه في أي وقت من الإعدادات."
    }

    /** The technical tool id, shown small so a user can tell two actions apart. */
    fun actionLabel(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "Action"
        GrantLanguage.ARABIC -> "الإجراء"
    }

    /**
     * The badge that marks the card as a gate the user must answer, so it never
     * reads as an ordinary message bubble. Pure display copy in both languages.
     */
    fun needsApproval(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "Needs approval"
        GrantLanguage.ARABIC -> "بحاجة إلى موافقة"
    }

    // ---- the briefing row for a pending confirmation ----------------------

    /**
     * The briefing "Needs you" title while a confirmation card is waiting in the
     * chat, so leaving the tab does not hide an action that still needs a decision.
     */
    fun briefingAwaitingTitle(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "An action is waiting for your approval"
        GrantLanguage.ARABIC -> "إجراء بانتظار موافقتك"
    }

    /** The verb-phrase affordance that returns the user to the waiting card. */
    fun briefingReviewLabel(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "Review"
        GrantLanguage.ARABIC -> "راجع"
    }

    // ---- the denial outcome ----------------------------------------------

    /** The answer bubble when the user denies: outcome SKIPPED, reason USER_DENIED. */
    fun deniedSentence(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "You declined that, so I didn't do it."
        GrantLanguage.ARABIC -> "لقد رفضت ذلك، لذلك لم أفعله."
    }

    /** The step-chip detail for a denied step. */
    fun deniedDetail(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "You declined — nothing was sent or opened."
        GrantLanguage.ARABIC -> "لقد رفضت — لم يُرسل أو يُفتح أي شيء."
    }

    // ---- resolved-field labels -------------------------------------------

    /**
     * The bilingual label for a resolved argument.
     *
     * The canonical fields the ADR names — recipient, number, message text,
     * destination, event title and start — get a translated label; anything else
     * falls back to the argument's own name, which is a technical identifier
     * rather than a sentence and so carries no language of its own.
     */
    fun fieldLabel(argName: String, language: GrantLanguage): String {
        val key = argName.lowercase()
        val english = when (key) {
            "to", "recipient", "contact", "who" -> "Recipient"
            "number", "phone", "phone_number", "tel" -> "Number"
            "message", "text", "body", "content" -> "Message"
            "subject" -> "Subject"
            "app" -> "App"
            "destination", "place", "address", "where" -> "Destination"
            "query", "search" -> "Search"
            "title", "name", "event", "summary" -> "Title"
            "start", "when", "time", "date", "starts_at" -> "Start"
            "end", "ends_at" -> "End"
            "notes", "note", "description" -> "Notes"
            else -> null
        }
        if (english == null) return argName
        val arabic = when (key) {
            "to", "recipient", "contact", "who" -> "المستلم"
            "number", "phone", "phone_number", "tel" -> "الرقم"
            "message", "text", "body", "content" -> "الرسالة"
            "subject" -> "الموضوع"
            "app" -> "التطبيق"
            "destination", "place", "address", "where" -> "الوجهة"
            "query", "search" -> "البحث"
            "title", "name", "event", "summary" -> "العنوان"
            "start", "when", "time", "date", "starts_at" -> "البداية"
            "end", "ends_at" -> "النهاية"
            "notes", "note", "description" -> "ملاحظات"
            else -> argName
        }
        return if (language == GrantLanguage.ARABIC) arabic else english
    }

    // ---- the permissions screen ------------------------------------------

    fun permissionsTitle(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "Assistant permissions"
        GrantLanguage.ARABIC -> "أذونات المساعد"
    }

    fun permissionsSubtitle(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH ->
            "Every approval the assistant holds. Standing approvals expire on their own and can be " +
                "revoked here — revoking takes effect at once."
        GrantLanguage.ARABIC ->
            "كل الموافقات التي يحملها المساعد. الموافقات الدائمة تنتهي من تلقاء نفسها ويمكن سحبها " +
                "هنا — ويسري السحب فورًا."
    }

    fun noGrants(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH ->
            "You haven't approved anything yet. The assistant asks before each visible action."
        GrantLanguage.ARABIC ->
            "لم توافق على أي شيء بعد. يسألك المساعد قبل كل إجراء ظاهر."
    }

    /** Group header for approvals still held right now (standing-live or once-unused). */
    fun inForceHeader(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "In force now"
        GrantLanguage.ARABIC -> "سارية الآن"
    }

    /** Group header for approvals that were revoked, used once or have expired. */
    fun noLongerActiveHeader(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "No longer active"
        GrantLanguage.ARABIC -> "لم تعد سارية"
    }

    /**
     * The empty state when history exists but nothing is in force right now — so
     * the user is never left guessing whether an old approval still covers them.
     */
    fun nothingInForce(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH ->
            "Nothing is approved right now. The assistant asks again before each visible action."
        GrantLanguage.ARABIC ->
            "لا شيء موافَق عليه حاليًا. يسألك المساعد من جديد قبل كل إجراء ظاهر."
    }

    fun revoke(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "Revoke"
        GrantLanguage.ARABIC -> "اسحب"
    }

    fun revokedNotice(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "Approval revoked. It no longer covers anything."
        GrantLanguage.ARABIC -> "تم سحب الموافقة. لم تعد تغطّي أي شيء."
    }

    fun needsAttention(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH ->
            "The approvals file could not be read, so it was set aside. Nothing is approved."
        GrantLanguage.ARABIC ->
            "تعذّرت قراءة ملف الموافقات، لذا تم تنحيته. لا شيء موافَق عليه."
    }

    fun modeLabel(mode: GrantMode, language: GrantLanguage): String = when (mode) {
        GrantMode.ONCE -> when (language) {
            GrantLanguage.ENGLISH -> "Once"
            GrantLanguage.ARABIC -> "مرة واحدة"
        }
        GrantMode.STANDING -> when (language) {
            GrantLanguage.ENGLISH -> "Standing"
            GrantLanguage.ARABIC -> "دائم"
        }
    }

    fun sourceLabel(source: GrantSource, language: GrantLanguage): String = when (source) {
        GrantSource.USER_TURN -> when (language) {
            GrantLanguage.ENGLISH -> "Approved in a chat turn"
            GrantLanguage.ARABIC -> "موافَق عليه خلال محادثة"
        }
        GrantSource.USER_SETTINGS -> when (language) {
            GrantLanguage.ENGLISH -> "Approved in Settings"
            GrantLanguage.ARABIC -> "موافَق عليه في الإعدادات"
        }
        GrantSource.NOTIFICATION_ACTION -> when (language) {
            GrantLanguage.ENGLISH -> "Approved from a notification"
            GrantLanguage.ARABIC -> "موافَق عليه من إشعار"
        }
    }

    fun scopeAny(language: GrantLanguage): String = when (language) {
        GrantLanguage.ENGLISH -> "Any argument"
        GrantLanguage.ARABIC -> "أي وسيط"
    }

    fun scopeKindLabel(kind: GrantScopeKind, language: GrantLanguage): String = when (kind) {
        GrantScopeKind.CONTACT -> when (language) {
            GrantLanguage.ENGLISH -> "Contact"
            GrantLanguage.ARABIC -> "جهة اتصال"
        }
        GrantScopeKind.CALENDAR -> when (language) {
            GrantLanguage.ENGLISH -> "Calendar"
            GrantLanguage.ARABIC -> "التقويم"
        }
        GrantScopeKind.DESTINATION -> when (language) {
            GrantLanguage.ENGLISH -> "Destination"
            GrantLanguage.ARABIC -> "الوجهة"
        }
    }

    /**
     * The lifecycle word for one Grant row: whether it is still held, and if not,
     * why. One function so the row, the card and any report all say the same
     * thing about the same Grant.
     */
    fun statusLabel(grant: Grant, language: GrantLanguage, now: Long): String = when {
        grant.isRevoked -> when (language) {
            GrantLanguage.ENGLISH -> "Revoked"
            GrantLanguage.ARABIC -> "مسحوب"
        }
        grant.isConsumed -> when (language) {
            GrantLanguage.ENGLISH -> "Used once"
            GrantLanguage.ARABIC -> "استُخدم مرة واحدة"
        }
        grant.isExpired(now) -> when (language) {
            GrantLanguage.ENGLISH -> "Expired"
            GrantLanguage.ARABIC -> "منتهي"
        }
        grant.mode == GrantMode.ONCE -> when (language) {
            GrantLanguage.ENGLISH -> "Not used yet"
            GrantLanguage.ARABIC -> "لم يُستخدم بعد"
        }
        else -> when (language) {
            GrantLanguage.ENGLISH -> "Active"
            GrantLanguage.ARABIC -> "ساري"
        }
    }

    /** The expiry line for a standing Grant; a once Grant has none to show. */
    fun expiryLabel(grant: Grant, language: GrantLanguage, now: Long): String {
        val expiresAt = grant.expiresAtMs
        if (expiresAt == null) {
            return when (language) {
                GrantLanguage.ENGLISH -> "Single action — no expiry"
                GrantLanguage.ARABIC -> "إجراء واحد — بلا انتهاء"
            }
        }
        if (now >= expiresAt) {
            return when (language) {
                GrantLanguage.ENGLISH -> "Expired"
                GrantLanguage.ARABIC -> "منتهي"
            }
        }
        val days = (expiresAt - now).days().coerceAtLeast(1L)
        return when (language) {
            GrantLanguage.ENGLISH -> "Expires in $days day${if (days == 1L) "" else "s"}"
            GrantLanguage.ARABIC -> "تنتهي خلال $days يوم"
        }
    }

    /** Whole days, rounded up so a Grant with any time left is never shown as 0. */
    private fun Long.days(): Long = ceil(this / 86_400_000.0).toLong()
}
