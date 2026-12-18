package com.bonsai.chat.agent.contacts

import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.tools.ContactsLookupTool
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.ToolResult

/**
 * The contacts-specific answer for one settled lookup.
 *
 * [answer] replaces the generic step sentence: a lookup that resolved says
 * whose record it read, a lookup that matched several people asks the numbered
 * question, and a lookup that found nobody says so in plain words. [chipDetail]
 * is the step chip's expanded row, and [pick] is non-null only on the ambiguous
 * case — it is the language-neutral record the turn parks with the pick hook.
 */
data class ContactsSentence(
    val answer: String,
    val chipDetail: String,
    val pick: ContactPickList? = null,
)

/**
 * Every user-facing sentence the contacts surface produces, in English and
 * Arabic at parity.
 *
 * Pure functions of the settled result and the language the user wrote in —
 * never model prose, and never a claim beyond what the read actually saw:
 * a resolved lookup names the contact it read, an ambiguous one chooses
 * nobody, a no-match says nobody was found, and a denied permission says the
 * permission is the reason, never "no such contact".
 */
object ContactsPhrases {

    /**
     * The sentence and chip detail for one contacts result, or null when the
     * result is not contacts-shaped — an unknown failure kind, for instance,
     * which keeps the generic honest sentence from the step-phrase layer.
     */
    fun forResult(toolName: String, result: ToolResult, language: ResponseLanguage): ContactsSentence? {
        if (toolName != ContactsLookupTool.NAME) return null
        if (result.ok) {
            val resolved = ContactPickCodec.resolvedFrom(result.payload) ?: return null
            return ContactsSentence(resolved(resolved.displayName, language), resolvedDetail(language))
        }
        return when (result.failure) {
            FailureKind.NO_MATCH -> {
                val query = ContactPickCodec.queryFrom(result.payload) ?: return null
                ContactsSentence(noMatch(query, language), noMatchDetail(language))
            }

            FailureKind.PERMISSION_DENIED ->
                ContactsSentence(permissionDenied(language), permissionDeniedDetail(language))

            FailureKind.AMBIGUOUS -> {
                val pick = ContactPickCodec.pickListFrom(result.payload) ?: return null
                ContactsSentence(
                    answer = candidatesQuestion(pick.query, pick.options, language),
                    chipDetail = candidatesDetail(pick.options.size, language),
                    pick = pick,
                )
            }

            else -> null
        }
    }

    /** One person was found; the sentence names exactly what the read saw. */
    fun resolved(displayName: String, language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "I found $displayName in your contacts."
        ResponseLanguage.ARABIC -> "وجدت $displayName في جهات اتصالك."
    }

    fun resolvedDetail(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "Read from your contacts; nothing was changed."
        ResponseLanguage.ARABIC -> "قراءة من جهات اتصالك؛ لم يتغير شيء."
    }

    /**
     * Several people matched. Nothing has been picked: the list is the
     * question, and the ordinals are language-neutral, so the answer may come
     * in the other language.
     */
    fun candidatesQuestion(
        query: String,
        options: List<ContactPickOption>,
        language: ResponseLanguage,
    ): String {
        val numbered = options.joinToString("\n") { "${it.ordinal}. ${it.displayName}" }
        return when (language) {
            ResponseLanguage.ENGLISH ->
                "I found ${options.size} contacts matching \"$query\", so I haven't picked one. " +
                    "Reply with a number or a name:\n$numbered"
            ResponseLanguage.ARABIC ->
                "وجدت ${options.size} جهات اتصال مطابقة لـ«$query»، لذا لم أختر واحدة. " +
                    "ردّ برقم أو باسم:\n$numbered"
        }
    }

    fun candidatesDetail(count: Int, language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "$count contacts matched; waiting for your pick."
        ResponseLanguage.ARABIC -> "$count جهات اتصال متطابقة؛ بانتظار اختيارك."
    }

    /** Nobody was found: saying so plainly is the whole point, never a guess. */
    fun noMatch(query: String, language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "I couldn't find anyone called \"$query\" in your contacts."
        ResponseLanguage.ARABIC -> "لم أجد أحدًا باسم «$query» في جهات اتصالك."
    }

    fun noMatchDetail(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "No contact matched that name."
        ResponseLanguage.ARABIC -> "لا توجد جهة اتصال مطابقة لهذا الاسم."
    }

    /**
     * A denied permission is the reason — never an empty list dressed up as
     * "no such contact".
     */
    fun permissionDenied(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH ->
            "I don't have permission to read your contacts, so I looked nobody up. " +
                "You can change that in Settings."
        ResponseLanguage.ARABIC ->
            "ليس لدي إذن لقراءة جهات اتصالك، لذا لم أبحث عن أحد. " +
                "يمكنك تغيير ذلك من الإعدادات."
    }

    fun permissionDeniedDetail(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH -> "Contacts permission denied; nothing was read."
        ResponseLanguage.ARABIC -> "إذن جهات الاتصال مرفوض؛ لم تتم قراءة شيء."
    }

    /** The parked question was answered: confirm the pick and claim nothing else. */
    fun pickResolvedNotice(displayName: String, language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH ->
            "That's $displayName. I've noted who you mean — nothing has been done with it yet."
        ResponseLanguage.ARABIC ->
            "هذا $displayName. لقد سجّلت من تقصد — لم يتم فعل أي شيء به بعد."
    }

    /** The reply looked like a choice but named nobody on the list. */
    fun pickUnresolvedNotice(language: ResponseLanguage): String = when (language) {
        ResponseLanguage.ENGLISH ->
            "That doesn't name one of the contacts on the list, so I haven't picked one. " +
                "Reply with one of the numbers or a name."
        ResponseLanguage.ARABIC ->
            "هذا لا يحدد أيًا من جهات الاتصال في القائمة، لذا لم أختر واحدة. " +
                "ردّ بأحد الأرقام أو باسم."
    }
}
