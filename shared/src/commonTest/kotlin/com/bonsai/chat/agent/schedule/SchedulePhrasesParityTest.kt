package com.bonsai.chat.agent.schedule

import com.bonsai.chat.agent.platform.NotificationAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The one-to-one English/Arabic parity table for every user-facing sentence and
 * command ticket 26 adds.
 *
 * Each row is a phrase the schedule layer surfaces, the fragment its English
 * half must contain and the fragment its Arabic half must contain. The test
 * asserts each phrase is exactly two "·"-separated halves, that the first half
 * is English-only and carries its fragment, and that the second half is Arabic
 * and carries its fragment — so no sentence can ship in one language only.
 */
class SchedulePhrasesParityTest {

    private class Row(
        val name: String,
        val phrase: String,
        val english: String,
        val arabic: String,
    )

    private val table = listOf(
        Row("reminder body", SchedulePhrases.reminderBody(), "Reminder", "تذكير"),
        Row("missed body", SchedulePhrases.missedBody(), "missed", "تم تفويته"),
        Row("snoozed body", SchedulePhrases.snoozedBody(10), "Snoozed for 10 minutes", "تم التأجيل لمدة"),
        Row("assistant off body", SchedulePhrases.assistantOffBody(), "assistant is off", "المساعد متوقف"),
        Row("notifications off body", SchedulePhrases.notificationsBody(false), "Notifications are off", "الإشعارات مغلقة"),
        Row("notifications on body", SchedulePhrases.notificationsBody(true), "Notifications are on", "يمكن أن يظهر"),
        Row("run now command", SchedulePhrases.actionLabel(NotificationAction.RUN_NOW), "Run now", "الآن"),
        Row("snooze 10 command", SchedulePhrases.actionLabel(NotificationAction.SNOOZE_10), "Snooze 10 min", "تأجيل"),
        Row("snooze 60 command", SchedulePhrases.actionLabel(NotificationAction.SNOOZE_60), "Snooze 1 hour", "ساعة"),
        Row("dismiss command", SchedulePhrases.actionLabel(NotificationAction.DISMISS), "Dismiss", "تجاهل"),
    )

    @Test
    fun everySentenceIsBilingualAtParity() {
        table.forEach { row ->
            val halves = row.phrase.split('·')
            assertEquals(2, halves.size, "${row.name} must be exactly two halves: ${row.phrase}")

            val english = halves[0].trim()
            val arabic = halves[1].trim()

            assertTrue(english.contains(row.english), "${row.name} English half: $english")
            assertTrue(!english.containsArabic(), "${row.name} English half must carry no Arabic: $english")

            assertTrue(arabic.contains(row.arabic), "${row.name} Arabic half: $arabic")
            assertTrue(arabic.containsArabic(), "${row.name} Arabic half must be Arabic: $arabic")
        }
    }

    @Test
    fun everyNotificationCommandHasExactlyOneBilingualLabel() {
        // One-to-one: each action enum entry maps to one label, and each label
        // is bilingual, so no command can reach a platform in one language only.
        val labels = NotificationAction.entries.map { SchedulePhrases.actionLabel(it) }
        assertEquals(NotificationAction.entries.size, labels.size)
        assertEquals(labels.size, labels.distinct().size, "each command has its own label")
        labels.forEach { label ->
            assertEquals(2, label.split('·').size, "each command label is bilingual: $label")
        }
    }

    private fun String.containsArabic(): Boolean = any { it in '\u0600'..'\u06FF' }
}
