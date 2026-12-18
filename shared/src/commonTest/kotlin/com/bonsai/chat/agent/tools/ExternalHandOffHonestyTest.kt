package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.settle
import com.bonsai.chat.agent.stepChipDetail
import com.bonsai.chat.agent.stepSentence
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The honesty invariant for the three unverifiable external hand-offs
 * (tickets 11–13): no reachable sentence, in either language, claims a
 * completed effect.
 *
 * The invariant is a property of [settle] plus the wording, not of the wording
 * alone: [settle] decides which outcomes a `verifiable = false` external tool
 * can reach, and this file asserts first that `COMPLETED` and `VERIFIED` are
 * never among them, then that none of the reachable sentences claims the effect
 * happened.
 *
 * `UNKNOWN` is handled on its own: its canonical sentence asks the user what to
 * do ("treat it as done, run it again, or drop it"), which is a question rather
 * than a claim, so scanning it with the completion-word list would be wrong. The
 * test asserts it stays a question instead.
 */
class ExternalHandOffHonestyTest {

    private val tools: List<Tool> = listOf(PhoneDialTool(), WhatsAppOpenChatTool(), MapsNavigateTool())

    private val okResult = ToolResult(ok = true, payload = JsonObject(emptyMap()), summary = "ok")

    /** Words that would turn a hand-off into a claim of a completed effect. */
    private val englishClaims = listOf(
        "sent",
        "delivered",
        "placed the call",
        "call was placed",
        "started navigation",
        "completed",
        "complete",
        "successfully",
        "confirmed",
        "finished",
        "it's there",
        "it worked",
        "went through",
    )

    /** The same claims in Arabic: a send, a completion, a placed call, a started route. */
    private val arabicClaims = listOf(
        "أرسل",
        "إرسال",
        "اكتمل",
        "بنجاح",
        "تمت المكالمة",
        "تم وضع المكالمة",
        "بدأت الملاحة",
    )

    /** The outcomes a dispatched unverifiable external step can actually be shown as. */
    private val reachableOutcomes = listOf(
        StepOutcome.PREPARED,
        StepOutcome.LAUNCHED,
        StepOutcome.UNVERIFIABLE,
        StepOutcome.SKIPPED,
        StepOutcome.FAILED,
    )

    @Test
    fun settleNeverUpgradesAnUnverifiableExternalToolToCompletedOrVerified() {
        tools.forEach { tool ->
            val ok = settle(tool, okResult)
            assertEquals(StepOutcome.UNVERIFIABLE, ok.outcome, "${tool.name} settles UNVERIFIABLE on success")
            assertTrue(ok.launched, "${tool.name} is a hand-off nothing after which was observed")

            FailureKind.entries.forEach { kind ->
                val failed = settle(tool, ToolResult(false, JsonObject(emptyMap()), "no", kind))
                assertEquals(StepOutcome.FAILED, failed.outcome)
                assertEquals(kind, failed.failure)
            }
        }
    }

    @Test
    fun noReachableEnglishSentenceForAnyHandOffClaimsACompletedEffect() {
        tools.forEach { tool ->
            reachableOutcomes.forEach { outcome ->
                val failures =
                    if (outcome == StepOutcome.FAILED) FailureKind.entries + listOf(null) else listOf(null)
                failures.forEach { failure ->
                    val sentence = stepSentence(tool.name, outcome, failure, ResponseLanguage.ENGLISH)
                    englishClaims.forEach { claim ->
                        assertFalse(
                            sentence.contains(claim, ignoreCase = true),
                            "${tool.name} outcome=$outcome failure=$failure claims '$claim': $sentence",
                        )
                    }
                    val detail = stepChipDetail(tool.name, outcome, failure, ResponseLanguage.ENGLISH)
                    englishClaims.forEach { claim ->
                        assertFalse(
                            detail.contains(claim, ignoreCase = true),
                            "${tool.name} chip outcome=$outcome failure=$failure claims '$claim': $detail",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun noReachableArabicSentenceForAnyHandOffClaimsACompletedEffect() {
        tools.forEach { tool ->
            reachableOutcomes.forEach { outcome ->
                val failures =
                    if (outcome == StepOutcome.FAILED) FailureKind.entries + listOf(null) else listOf(null)
                failures.forEach { failure ->
                    val sentence = stepSentence(tool.name, outcome, failure, ResponseLanguage.ARABIC)
                    arabicClaims.forEach { claim ->
                        assertFalse(
                            sentence.contains(claim),
                            "${tool.name} outcome=$outcome failure=$failure claims '$claim': $sentence",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun theWhatsAppSentenceNeverSaysSentInEitherLanguage() {
        // The word "sent" must never appear for this tool, in any outcome.
        StepOutcome.entries.filter { it != StepOutcome.COMPLETED && it != StepOutcome.VERIFIED }
            .forEach { outcome ->
                val failures =
                    if (outcome == StepOutcome.FAILED) FailureKind.entries + listOf(null) else listOf(null)
                failures.forEach { failure ->
                    val english = stepSentence(
                        WhatsAppOpenChatTool.NAME,
                        outcome,
                        failure,
                        ResponseLanguage.ENGLISH,
                    )
                    assertFalse(english.contains("sent", ignoreCase = true), "whatsapp EN says 'sent': $english")
                    val arabic = stepSentence(
                        WhatsAppOpenChatTool.NAME,
                        outcome,
                        failure,
                        ResponseLanguage.ARABIC,
                    )
                    assertFalse(arabic.contains("أرسل"), "whatsapp AR says 'sent': $arabic")
                    assertFalse(arabic.contains("إرسال"), "whatsapp AR says 'sending': $arabic")
                }
            }
    }

    @Test
    fun theUnverifiableHandOffSentencesSayTheyCannotTellWhatHappenedNext() {
        tools.forEach { tool ->
            val english = stepSentence(tool.name, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ENGLISH)
            assertTrue(english.contains("can't tell what happened next"), english)
            assertTrue(english.contains("opened", ignoreCase = true), english)
            val arabic = stepSentence(tool.name, StepOutcome.UNVERIFIABLE, null, ResponseLanguage.ARABIC)
            assertTrue(arabic.contains("لا أستطيع معرفة ما حدث بعد ذلك"), arabic)
        }
    }

    @Test
    fun anUnknownStepAsksTheUserRatherThanClaimingAnEffect() {
        tools.forEach { tool ->
            val english = stepSentence(tool.name, StepOutcome.UNKNOWN, null, ResponseLanguage.ENGLISH)
            assertTrue(english.contains("don't know whether it took effect"), english)
            assertTrue(english.contains("run it again"), "it offers to re-run rather than asserting done: $english")
        }
    }
}
