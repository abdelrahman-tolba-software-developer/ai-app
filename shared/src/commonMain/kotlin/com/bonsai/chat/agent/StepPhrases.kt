package com.bonsai.chat.agent

import com.bonsai.chat.agent.memory.MemoryText
import com.bonsai.chat.agent.tools.AppOpenTool
import com.bonsai.chat.agent.tools.CalendarCreateTool
import com.bonsai.chat.agent.tools.CalendarDeleteTool
import com.bonsai.chat.agent.tools.CalendarListTool
import com.bonsai.chat.agent.tools.CalendarUpdateTool
import com.bonsai.chat.agent.tools.ContactsLookupTool
import com.bonsai.chat.agent.tools.EmailComposeTool
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.MapsNavigateTool
import com.bonsai.chat.agent.tools.MapsSearchTool
import com.bonsai.chat.agent.tools.PhoneDialTool
import com.bonsai.chat.agent.tools.SmsComposeTool
import com.bonsai.chat.agent.tools.WhatsAppOpenChatTool
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage

/**
 * The language a user-facing sentence is written in, decided by the script the
 * user wrote in.
 *
 * This is the same decision the memory layer already makes with
 * [MemoryText.looksArabic]: a refusal is never language-specific, so an
 * instruction written in Arabic is answered in Arabic exactly as one written in
 * English is answered in English. [ENGLISH] is the default for anything that is
 * not Arabic script, which keeps every existing English sentence unchanged.
 */
enum class ResponseLanguage { ENGLISH, ARABIC }

/**
 * The language to answer [history] in: Arabic when the most recent user message
 * contains Arabic script, English otherwise. Only the user's own words decide —
 * never an assistant sentence and never a system prompt.
 */
fun responseLanguageOf(history: List<EngineMessage>): ResponseLanguage {
    val lastUser = history.lastOrNull { it.role == ChatRole.USER }?.content.orEmpty()
    return if (MemoryText.looksArabic(lastUser)) ResponseLanguage.ARABIC else ResponseLanguage.ENGLISH
}

/**
 * The user-facing sentence for one settled step.
 *
 * A pure function of the tool name, the outcome, the failure kind and the
 * language — never written by the model, and never preceded by a summarising
 * turn. That is what removes the hallucination surface for side-effect claims:
 * the model cannot say a message was sent, because the model does not write the
 * sentence.
 *
 * The invariant this function must keep, asserted by test over every outcome
 * [settle] can produce for a tool that declares itself unverifiable: no output
 * may claim the effect completed. The construction is [settle] — an
 * unverifiable tool can only settle `UNVERIFIABLE`, `LAUNCHED` or `FAILED`, and
 * none of those sentences asserts a completed effect. The completion sentences
 * below exist only for outcomes an unverifiable tool can never reach.
 *
 * [language] defaults to [ResponseLanguage.ENGLISH] so every existing English
 * sentence is byte-identical; the Arabic column carries the same meaning and
 * the same honesty, never a completion claim the English one does not make.
 */
fun stepSentence(
    toolName: String,
    outcome: StepOutcome,
    failure: FailureKind?,
    language: ResponseLanguage = ResponseLanguage.ENGLISH,
): String {
    val wording = wording(toolName, language)
    return when (outcome) {
        StepOutcome.PREPARED -> when (language) {
            ResponseLanguage.ENGLISH ->
                "I got everything ready for ${wording.app}, but nothing left this app."
            ResponseLanguage.ARABIC ->
                "جهّزت كل شيء لـ${wording.app}، لكن لم يخرج أي شيء من هذا التطبيق."
        }

        StepOutcome.LAUNCHED, StepOutcome.UNVERIFIABLE -> when (language) {
            ResponseLanguage.ENGLISH ->
                "${wording.opened} I can't tell what happened next — please check ${wording.app}."
            ResponseLanguage.ARABIC ->
                "${wording.opened} لا أستطيع معرفة ما حدث بعد ذلك — يرجى التحقق من ${wording.app}."
        }

        StepOutcome.COMPLETED -> when (language) {
            ResponseLanguage.ENGLISH ->
                "${wording.app} reported that it worked; I couldn't re-read it to confirm."
            ResponseLanguage.ARABIC ->
                "أفاد ${wording.app} أن العملية نجحت؛ لم أتمكن من إعادة قراءتها للتأكد."
        }

        StepOutcome.VERIFIED -> when (language) {
            ResponseLanguage.ENGLISH ->
                "I did that in ${wording.app} and re-read it to confirm it's there."
            ResponseLanguage.ARABIC ->
                "فعلت ذلك في ${wording.app} وأعدت قراءته للتأكد من وجوده."
        }

        StepOutcome.UNKNOWN -> when (language) {
            ResponseLanguage.ENGLISH ->
                "The app was interrupted while that was happening, so I don't know whether it took " +
                    "effect. Tell me whether to treat it as done, run it again, or drop it."
            ResponseLanguage.ARABIC ->
                "توقف التطبيق أثناء حدوث ذلك، لذا لا أعرف ما إذا كان قد تم تنفيذه. " +
                    "أخبرني هل أعتبره منجزًا، أم أعيد تنفيذه، أم أتجاهله."
        }

        StepOutcome.SKIPPED -> when (language) {
            ResponseLanguage.ENGLISH -> "I didn't do that one."
            ResponseLanguage.ARABIC -> "لم أنفّذ هذه الخطوة."
        }

        StepOutcome.FAILED -> failureSentence(wording, failure, language)
    }
}

/**
 * The plain-words question asked when an argument is still missing after the
 * single repair turn.
 *
 * This is the clarification the spec parks for: the assistant asks the user for
 * the value in their own language, and the model never supplies it. The English
 * form names the argument in the tool's own words ([argumentPrompt], a declared
 * argument description); the Arabic form asks in plain words without embedding
 * an English fragment, so the question is wholly in the language the user wrote
 * in. Neither form guesses or supplies a value.
 */
fun clarificationSentence(
    argumentPrompt: String,
    language: ResponseLanguage = ResponseLanguage.ENGLISH,
): String = when (language) {
    ResponseLanguage.ENGLISH -> {
        val detail = argumentPrompt.trim().trimEnd('.', '،', ' ').lowercase()
        "I can do that, but I still need one detail before I continue: $detail. " +
            "Tell me and I'll pick it up — I won't guess it."
    }
    ResponseLanguage.ARABIC ->
        "يمكنني تنفيذ ذلك، لكنني أحتاج إلى تفصيل واحد آخر قبل أن أتابع. " +
            "أخبرني به وسأكمل — لن أخمّن شيئًا."
}

/**
 * The answer when the model produced nothing usable to work from, so no tool was
 * parsed and nothing dispatched.
 *
 * It belongs in the phrase file rather than inline at the call site for the same
 * reason every other sentence here does: the turn's refusal language is decided
 * from the user's own words, so an Arabic conversation must not be answered in
 * English. Both forms say the same thing and no more — no action was attempted —
 * because the assistant has no evidence of any effect.
 */
fun generationFailureSentence(language: ResponseLanguage = ResponseLanguage.ENGLISH): String =
    when (language) {
        ResponseLanguage.ENGLISH ->
            "The assistant could not generate an action. No further action was attempted."
        ResponseLanguage.ARABIC ->
            "لم يتمكن المساعد من توليد أي إجراء، لذا لم أحاول تنفيذ أي شيء."
    }

/** How one tool is named in a sentence: the application, and what opening it means. */
private data class ToolWording(val app: String, val opened: String)

/**
 * The chip label for a step in the turn's step strip: what the assistant tried,
 * never what it achieved.
 *
 * Pure, like [stepSentence], and for the same reason — the model never writes
 * either. The label names the tool and nothing else; what is actually known
 * about the effect belongs in [stepChipDetail] and in the answer.
 */
fun stepChipLabel(toolName: String, language: ResponseLanguage = ResponseLanguage.ENGLISH): String =
    when (toolName) {
        MapsSearchTool.NAME -> if (language == ResponseLanguage.ARABIC) "بحث في الخرائط" else "Maps search"
        ContactsLookupTool.NAME ->
            if (language == ResponseLanguage.ARABIC) "بحث في جهات الاتصال" else "Contact lookup"
        CalendarListTool.NAME ->
            if (language == ResponseLanguage.ARABIC) "قراءة التقويم" else "Calendar read"
        CalendarCreateTool.NAME ->
            if (language == ResponseLanguage.ARABIC) "إنشاء حدث في التقويم" else "Calendar create"
        CalendarUpdateTool.NAME ->
            if (language == ResponseLanguage.ARABIC) "تحديث حدث في التقويم" else "Calendar update"
        CalendarDeleteTool.NAME ->
            if (language == ResponseLanguage.ARABIC) "حذف حدث من التقويم" else "Calendar delete"
        PhoneDialTool.NAME ->
            if (language == ResponseLanguage.ARABIC) "اتصال هاتفي" else "Phone dial"
        WhatsAppOpenChatTool.NAME ->
            if (language == ResponseLanguage.ARABIC) "تسليم إلى واتساب" else "WhatsApp hand-off"
        MapsNavigateTool.NAME ->
            if (language == ResponseLanguage.ARABIC) "الملاحة في الخرائط" else "Maps navigation"
        AppOpenTool.NAME -> if (language == ResponseLanguage.ARABIC) "فتح تطبيق" else "Open app"
        SmsComposeTool.NAME -> if (language == ResponseLanguage.ARABIC) "مسودة رسالة" else "Message draft"
        EmailComposeTool.NAME -> if (language == ResponseLanguage.ARABIC) "مسودة بريد إلكتروني" else "Email draft"
        else -> if (language == ResponseLanguage.ARABIC) "إجراء المساعد" else "Assistant action"
    }

/**
 * The expanded row of a step chip: one short line about what is known.
 *
 * A hand-off that nothing can read back says so. A failure says the tool did
 * not run. Neither line may ever imply the effect completed.
 */
fun stepChipDetail(
    toolName: String,
    outcome: StepOutcome,
    failure: FailureKind?,
    language: ResponseLanguage = ResponseLanguage.ENGLISH,
): String = when (outcome) {
    StepOutcome.LAUNCHED, StepOutcome.UNVERIFIABLE -> when (language) {
        ResponseLanguage.ENGLISH ->
            "Handed off to ${wording(toolName, language).app}; nothing after that can be read back."
        ResponseLanguage.ARABIC ->
            // "التحويل" (handed across) rather than "التسليم", which is the word
            // a courier status uses for "delivered" — the one claim this line may
            // never make.
            "تم التحويل إلى ${wording(toolName, language).app}؛ لا يمكن قراءة أي شيء بعد ذلك."
    }

    StepOutcome.FAILED -> failureSentence(wording(toolName, language), failure, language)

    else -> stepSentence(toolName, outcome, failure, language)
}

/**
 * The wording per tool, per language.
 *
 * Only tools that exist are named here; anything else falls back to a generic
 * phrasing that still never claims an effect. Adding a tool later adds one
 * entry per language, and the honest phrasing is the default rather than
 * something each new tool has to remember to opt into.
 */
private fun wording(toolName: String, language: ResponseLanguage): ToolWording =
    when (toolName) {
        MapsSearchTool.NAME -> when (language) {
            ResponseLanguage.ENGLISH -> ToolWording(
                app = "the Maps app",
                opened = "I opened the place in Maps with that search.",
            )
            ResponseLanguage.ARABIC -> ToolWording(
                app = "تطبيق الخرائط",
                opened = "فتحت المكان في الخرائط باستخدام هذا البحث.",
            )
        }

        MapsNavigateTool.NAME -> when (language) {
            ResponseLanguage.ENGLISH -> ToolWording(
                app = "the Maps app",
                opened = "I opened a route to that destination in Maps.",
            )
            ResponseLanguage.ARABIC -> ToolWording(
                app = "تطبيق الخرائط",
                opened = "فتحت مسارًا إلى تلك الوجهة في الخرائط.",
            )
        }

        PhoneDialTool.NAME -> when (language) {
            ResponseLanguage.ENGLISH -> ToolWording(
                app = "the Phone app",
                opened = "I opened the dialler with that number ready.",
            )
            ResponseLanguage.ARABIC -> ToolWording(
                app = "تطبيق الهاتف",
                opened = "فتحت لوحة الاتصال بهذا الرقم جاهزًا.",
            )
        }

        // WhatsApp is prepare-and-hand-off only: the wording says the chat was
        // opened with the message ready to review, and never that a message was
        // sent. The Arabic side carries the same honesty — no send claim in
        // either language, in any outcome.
        WhatsAppOpenChatTool.NAME -> when (language) {
            ResponseLanguage.ENGLISH -> ToolWording(
                app = "WhatsApp",
                opened = "I opened the WhatsApp chat with your message ready to review.",
            )
            ResponseLanguage.ARABIC -> ToolWording(
                app = "واتساب",
                opened = "فتحت محادثة واتساب ورسالتك جاهزة للمراجعة.",
            )
        }

        // The three compose hand-offs name the application they opened and say
        // the draft is ready to review — never that anything went out. `opened`
        // is the sentence the user sees for `UNVERIFIABLE` and `LAUNCHED`, the
        // only successes these tools can settle, so each one states a draft
        // prepared in the app and leaves the sending to the user.
        SmsComposeTool.NAME -> when (language) {
            ResponseLanguage.ENGLISH -> ToolWording(
                app = "Messages",
                opened = "I opened Messages with your draft ready to review.",
            )
            ResponseLanguage.ARABIC -> ToolWording(
                app = "تطبيق الرسائل",
                opened = "فتحت تطبيق الرسائل ومسودتك جاهزة للمراجعة.",
            )
        }

        EmailComposeTool.NAME -> when (language) {
            ResponseLanguage.ENGLISH -> ToolWording(
                app = "Mail",
                opened = "I opened Mail with your email ready to review.",
            )
            ResponseLanguage.ARABIC -> ToolWording(
                app = "تطبيق البريد",
                opened = "فتحت تطبيق البريد وبريدك جاهز للمراجعة.",
            )
        }

        AppOpenTool.NAME -> when (language) {
            ResponseLanguage.ENGLISH -> ToolWording(
                app = "the app you asked for",
                opened = "I opened the app you asked for.",
            )
            ResponseLanguage.ARABIC -> ToolWording(
                app = "التطبيق الذي طلبته",
                opened = "فتحت التطبيق الذي طلبته.",
            )
        }

        // The three calendar writes share one naming: the effect lands in the
        // user's own calendar, so the VERIFIED and COMPLETED sentences read as
        // "I did that in your calendar and re-read it to confirm" versus "your
        // calendar reported that it worked; I couldn't re-read it to confirm" —
        // the honest split the write tools' read-back drives. `opened` is only
        // reached if a write somehow settles LAUNCHED (no read-back attempted),
        // which these tools never do; it still claims nothing was confirmed.
        CalendarCreateTool.NAME, CalendarUpdateTool.NAME, CalendarDeleteTool.NAME -> when (language) {
            ResponseLanguage.ENGLISH -> ToolWording(
                app = "your calendar",
                opened = "I asked your calendar to make that change.",
            )
            ResponseLanguage.ARABIC -> ToolWording(
                app = "تقويمك",
                opened = "طلبت من تقويمك إجراء هذا التغيير.",
            )
        }

        else -> when (language) {
            ResponseLanguage.ENGLISH -> ToolWording(
                app = "the other app",
                opened = "I opened that in the other app.",
            )
            ResponseLanguage.ARABIC -> ToolWording(
                app = "التطبيق الآخر",
                opened = "فتحت ذلك في التطبيق الآخر.",
            )
        }
    }

/**
 * One sentence per failure kind, written for the user and never an exception
 * string. The Arabic column carries the same meaning and the same honesty as
 * the English one: a refusal in one language is a refusal in the other.
 */
private fun failureSentence(
    wording: ToolWording,
    failure: FailureKind?,
    language: ResponseLanguage,
): String = when (failure) {
    FailureKind.APP_NOT_INSTALLED -> when (language) {
        ResponseLanguage.ENGLISH ->
            "${wording.app.replaceFirstChar { it.uppercase() }} isn't installed on this device, so I couldn't open it."
        ResponseLanguage.ARABIC ->
            "${wording.app} غير مثبّت على هذا الجهاز، لذا لم أتمكن من فتحه."
    }

    FailureKind.PERMISSION_DENIED -> when (language) {
        ResponseLanguage.ENGLISH ->
            "I don't have permission for that, so I didn't do it. You can change that in Settings."
        ResponseLanguage.ARABIC ->
            "ليس لدي إذن لذلك، لذا لم أنفّذه. يمكنك تغيير ذلك من الإعدادات."
    }

    FailureKind.NO_MATCH -> when (language) {
        ResponseLanguage.ENGLISH -> "I couldn't find anything matching that, so I didn't do anything."
        ResponseLanguage.ARABIC -> "لم أجد أي شيء مطابق، لذا لم أفعل شيئًا."
    }

    FailureKind.AMBIGUOUS -> when (language) {
        ResponseLanguage.ENGLISH -> "More than one thing matches that, so I didn't pick one."
        ResponseLanguage.ARABIC -> "أكثر من شيء يطابق ذلك، لذا لم أختر واحدًا."
    }

    FailureKind.MISSING_ARGUMENT -> when (language) {
        ResponseLanguage.ENGLISH -> "I need one more detail before I can do that."
        ResponseLanguage.ARABIC -> "أحتاج إلى تفصيل آخر قبل أن أتمكن من تنفيذ ذلك."
    }

    FailureKind.UNSUPPORTED_CAPABILITY -> when (language) {
        ResponseLanguage.ENGLISH -> "That isn't something I can do on this device."
        ResponseLanguage.ARABIC -> "هذا ليس شيئًا يمكنني القيام به على هذا الجهاز."
    }

    FailureKind.NETWORK_REQUIRED -> when (language) {
        ResponseLanguage.ENGLISH -> "That needs a connection, and there isn't one right now."
        ResponseLanguage.ARABIC -> "هذا يحتاج إلى اتصال، ولا يوجد اتصال الآن."
    }

    FailureKind.TIMEOUT -> when (language) {
        ResponseLanguage.ENGLISH -> "That took too long, so I stopped and nothing was opened."
        ResponseLanguage.ARABIC -> "استغرق ذلك وقتًا طويلًا، لذا توقفت ولم يُفتح أي شيء."
    }

    FailureKind.PLATFORM_ERROR -> when (language) {
        ResponseLanguage.ENGLISH -> "The system refused that request, so nothing was opened."
        ResponseLanguage.ARABIC -> "رفض النظام هذا الطلب، لذا لم يُفتح أي شيء."
    }

    FailureKind.USER_DENIED -> when (language) {
        ResponseLanguage.ENGLISH -> "You declined that one, so I didn't do it."
        ResponseLanguage.ARABIC -> "لقد رفضت ذلك، لذا لم أنفّذه."
    }

    FailureKind.MALFORMED_TOOL_CALL -> when (language) {
        ResponseLanguage.ENGLISH ->
            "I couldn't work out what to do with that request, so I didn't do anything."
        ResponseLanguage.ARABIC ->
            "لم أتمكن من فهم ما يجب فعله بهذا الطلب، لذا لم أفعل شيئًا."
    }

    FailureKind.MISSING_DEPENDENCY -> when (language) {
        ResponseLanguage.ENGLISH -> "Something that step needs isn't available on this device."
        ResponseLanguage.ARABIC -> "شيء تحتاجه هذه الخطوة غير متوفر على هذا الجهاز."
    }

    FailureKind.CONTEXT_TOO_SMALL -> when (language) {
        ResponseLanguage.ENGLISH -> "There wasn't enough room left in this conversation to work that out."
        ResponseLanguage.ARABIC -> "لم تبقَ مساحة كافية في هذه المحادثة لمعرفة ذلك."
    }

    FailureKind.MODEL_UNAVAILABLE -> when (language) {
        ResponseLanguage.ENGLISH -> "The model isn't available right now, so I didn't do anything."
        ResponseLanguage.ARABIC -> "النموذج غير متوفر الآن، لذا لم أفعل شيئًا."
    }

    null -> when (language) {
        ResponseLanguage.ENGLISH -> "That didn't work, so nothing was opened."
        ResponseLanguage.ARABIC -> "لم ينجح ذلك، لذا لم يُفتح أي شيء."
    }
}
