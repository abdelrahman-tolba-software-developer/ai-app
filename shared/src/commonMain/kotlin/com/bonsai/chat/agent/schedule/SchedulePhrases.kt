package com.bonsai.chat.agent.schedule

import com.bonsai.chat.agent.platform.NotificationAction

/**
 * Every user-facing sentence the schedule layer produces, in both languages.
 *
 * The tolerance is the point of this file. A reminder armed without the
 * exact-alarm permission is armed inexactly, and every surface that shows it —
 * the assistant's creation sentence, the Schedule row, the confirmation card —
 * says so in the same words. No sentence in here can claim minute-exact firing
 * unless the armed mode is [TimingMode.EXACT], which only happens when the
 * platform reports the user already granted the permission themselves.
 *
 * The exact-mode sentence is deliberately platform-neutral: iOS is exact by
 * system design, so it must not claim an Android permission as its reason.
 */
internal object SchedulePhrases {

    /**
     * The tolerance the platform's inexact trigger is disclosed with.
     *
     * Fifteen minutes is what the spec fixes for Android's allow-while-idle
     * window; it is stated to the user rather than measured, because an inexact
     * trigger has no exact lateness to report.
     */
    const val TOLERANCE_MINUTES: Int = 15

    /** What an inexact reminder honestly promises. */
    fun tolerance(language: ScheduleLanguage): String = when (language) {
        ScheduleLanguage.ENGLISH -> "It may fire up to about $TOLERANCE_MINUTES minutes late."
        ScheduleLanguage.ARABIC -> "قد يعمل متأخرًا بنحو $TOLERANCE_MINUTES دقيقة."
    }

    /** What an exactly armed reminder honestly promises. */
    fun exact(language: ScheduleLanguage): String = when (language) {
        ScheduleLanguage.ENGLISH -> "Exact timing is in effect."
        ScheduleLanguage.ARABIC -> "التوقيت الدقيق سارٍ."
    }

    /** The one sentence for the mode a trigger was actually armed with. */
    fun timing(mode: TimingMode, language: ScheduleLanguage): String = when (mode) {
        TimingMode.INEXACT -> tolerance(language)
        TimingMode.EXACT -> exact(language)
    }

    /**
     * Said for a Schedule that has never been armed — it exists on disk but no
     * trigger is pending, so it promises no timing at all rather than borrowing
     * the tolerance sentence it has not earned.
     */
    fun unarmed(language: ScheduleLanguage): String = when (language) {
        ScheduleLanguage.ENGLISH -> "Not armed yet."
        ScheduleLanguage.ARABIC -> "لم يُضبط بعد."
    }

    private fun timingOrUnarmed(mode: TimingMode?, language: ScheduleLanguage): String =
        if (mode == null) unarmed(language) else timing(mode, language)

    /** What the assistant says in the turn that created the reminder. */
    fun creationSentence(
        language: ScheduleLanguage,
        title: String,
        timeLabel: String,
        mode: TimingMode,
    ): String = when (language) {
        ScheduleLanguage.ENGLISH ->
            "Reminder set for $timeLabel: $title. ${timing(mode, language)}"
        ScheduleLanguage.ARABIC ->
            "تم ضبط تذكير في $timeLabel: $title. ${timing(mode, language)}"
    }

    /** One row of the schedules list. */
    fun scheduleRow(
        language: ScheduleLanguage,
        title: String,
        timeLabel: String,
        mode: TimingMode?,
    ): String = when (language) {
        ScheduleLanguage.ENGLISH -> "$timeLabel · $title · ${timingOrUnarmed(mode, language)}"
        ScheduleLanguage.ARABIC -> "$timeLabel · $title · ${timingOrUnarmed(mode, language)}"
    }

    /** The confirmation card shown straight after a reminder is created. */
    fun confirmationCard(
        language: ScheduleLanguage,
        title: String,
        timeLabel: String,
        mode: TimingMode?,
    ): String = when (language) {
        ScheduleLanguage.ENGLISH ->
            "Reminder\nWhen: $timeLabel\nWhat: $title\nTiming: ${timingOrUnarmed(mode, language)}"
        ScheduleLanguage.ARABIC ->
            "تذكير\nمتى: $timeLabel\nماذا: $title\nالتوقيت: ${timingOrUnarmed(mode, language)}"
    }

    /** The body of the notification a fired reminder posts. */
    fun reminderBody(): String = "Reminder · تذكير"

    /**
     * The body of the notification posted when a Schedule was missed.
     *
     * A missed occurrence is surfaced exactly once with Run now and Dismiss.
     * The body says plainly that the reminder was missed, not that it is late.
     */
    fun missedBody(): String =
        "This reminder was missed. · هذا التذكير تم تفويته."

    /**
     * The body of the notification posted when a Schedule is snoozed.
     *
     * [minutes] is the snooze duration, so the user knows when it will fire again.
     */
    fun snoozedBody(minutes: Int): String =
        "Snoozed for $minutes minutes. · تم التأجيل لمدة $minutes دقيقة."

    /**
     * The body of the plain notification posted when a trigger arrives while
     * the assistant is off. It is bilingual because the receiver has no turn
     * and therefore no language to answer in.
     */
    fun assistantOffBody(): String =
        "The assistant is off, so nothing ran. · المساعد متوقف، لذلك لم يتم تشغيل أي شيء."

    /**
     * The sentence the notification-authorization row shows, in both languages.
     *
     * A reminder that cannot post a notification still fires as an in-app
     * banner, so the row says plainly what allowing notifications changes. It
     * is bilingual like every other sentence the schedule layer surfaces.
     */
    fun notificationsBody(authorized: Boolean): String =
        if (authorized) {
            "Notifications are on, so a reminder can appear outside the app. · " +
                "الإشعارات مفعّلة، لذلك يمكن أن يظهر التذكير خارج التطبيق."
        } else {
            "Notifications are off, so a reminder appears only inside the app. · " +
                "الإشعارات مغلقة، لذلك يظهر التذكير داخل التطبيق فقط."
        }

    /**
     * The label of a notification action command, in both languages.
     *
     * Both platforms render the same label from here, so the command a user taps
     * reads identically on Android and iOS and the parity table covers it.
     */
    fun actionLabel(action: NotificationAction): String = when (action) {
        NotificationAction.RUN_NOW -> "Run now · شغّل الآن"
        NotificationAction.SNOOZE_10 -> "Snooze 10 min · تأجيل ١٠ دقائق"
        NotificationAction.SNOOZE_60 -> "Snooze 1 hour · تأجيل ساعة"
        NotificationAction.DISMISS -> "Dismiss · تجاهل"
    }

    fun refusal(reason: ScheduleRefusalReason, language: ScheduleLanguage): String =
        when (reason) {
            ScheduleRefusalReason.MISSING_TIME -> when (language) {
                ScheduleLanguage.ENGLISH ->
                    "I could not find a time in that, so I armed nothing. " +
                        "Say it as \"remind me at 5pm to call mom\"."
                ScheduleLanguage.ARABIC ->
                    "لم أتمكن من العثور على وقت في ذلك، لذلك لم أضبط أي تذكير. " +
                        "اكتبها بصيغة «ذكرني الساعة ٥ مساء أن أتصل بأمي»."
            }
            ScheduleRefusalReason.AMBIGUOUS_TIME -> when (language) {
                ScheduleLanguage.ENGLISH ->
                    "That hour could be morning or evening, so I armed nothing. " +
                        "Add am or pm, or use a 24-hour time such as 17:00."
                ScheduleLanguage.ARABIC ->
                    "هذه الساعة قد تكون صباحًا أو مساءً، لذلك لم أضبط أي تذكير. " +
                        "أضف صباحا أو مساء، أو استخدم وقتًا بصيغة ٢٤ ساعة مثل 17:00."
            }
            ScheduleRefusalReason.INVALID_TIME -> when (language) {
                ScheduleLanguage.ENGLISH ->
                    "That is not a time on a 24-hour clock, so I armed nothing."
                ScheduleLanguage.ARABIC ->
                    "هذا ليس وقتًا على مدار ٢٤ ساعة، لذلك لم أضبط أي تذكير."
            }
            ScheduleRefusalReason.MISSING_TITLE -> when (language) {
                ScheduleLanguage.ENGLISH ->
                    "I found a time but nothing to remind you about, so I armed nothing."
                ScheduleLanguage.ARABIC ->
                    "وجدت وقتًا لكن لم أجد ما أذكّرك به، لذلك لم أضبط أي تذكير."
            }
            ScheduleRefusalReason.RECURRENCE_NOT_SUPPORTED -> when (language) {
                ScheduleLanguage.ENGLISH ->
                    "Repeating reminders are not available yet, so I armed nothing. " +
                        "Ask for a single date and time instead."
                ScheduleLanguage.ARABIC ->
                    "التذكيرات المتكررة غير متاحة بعد، لذلك لم أضبط أي تذكير. " +
                        "اطلب تاريخًا ووقتًا واحدين بدلًا من ذلك."
            }
            ScheduleRefusalReason.PAST_TIME -> when (language) {
                ScheduleLanguage.ENGLISH ->
                    "That time has already passed, so I armed nothing."
                ScheduleLanguage.ARABIC ->
                    "هذا الوقت قد مضى بالفعل، لذلك لم أضبط أي تذكير."
            }
        }

    /** Said when a reminder could not be written to disk. */
    fun notPersisted(language: ScheduleLanguage): String = when (language) {
        ScheduleLanguage.ENGLISH ->
            "I could not save that reminder, so nothing was armed."
        ScheduleLanguage.ARABIC ->
            "لم أتمكن من حفظ هذا التذكير، لذلك لم أضبط أي شيء."
    }

    /** Said when the platform refused to arm a saved reminder. */
    fun notArmed(language: ScheduleLanguage, title: String): String = when (language) {
        ScheduleLanguage.ENGLISH ->
            "I saved the reminder \"$title\" but this device would not arm it, so it will not fire."
        ScheduleLanguage.ARABIC ->
            "حفظت التذكير «$title» لكن هذا الجهاز لم يقبل ضبطه، لذلك لن يعمل."
    }
}
