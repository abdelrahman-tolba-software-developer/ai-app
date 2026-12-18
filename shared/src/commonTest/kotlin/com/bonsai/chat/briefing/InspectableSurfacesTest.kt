package com.bonsai.chat.briefing

import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.memory.MemoryCategory
import com.bonsai.chat.agent.memory.MemoryItem
import com.bonsai.chat.agent.memory.MemoryProvenance
import com.bonsai.chat.agent.plan.Plan
import com.bonsai.chat.agent.plan.PlanStatus
import com.bonsai.chat.agent.plan.PlanStep
import com.bonsai.chat.agent.plan.StepPhase
import com.bonsai.chat.agent.plan.WaitingReason
import com.bonsai.chat.agent.schedule.Schedule
import com.bonsai.chat.agent.schedule.ScheduleMode
import com.bonsai.chat.agent.schedule.ScheduleState
import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.WhatsAppOpenChatTool
import com.bonsai.chat.models.BonsaiModelId
import com.bonsai.chat.speech.VoiceMode
import com.bonsai.chat.speech.VoicePackState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Ticket 29: the inspectable agent surfaces.
 *
 * Tests the pure builders — the briefing aggregator and the action-log grouping —
 * without Compose. The UI surfaces themselves are compile-verified only (this repo
 * has no Compose UI or screenshot test framework).
 */
class InspectableSurfacesTest {

    private val active = BonsaiModelId.BONSAI_4B

    private fun input(
        plans: List<Plan> = emptyList(),
        schedules: List<Schedule> = emptyList(),
        memoryTasks: List<MemoryItem> = emptyList(),
    ) = BriefingInput(
        downloads = emptyMap(),
        activeModel = active,
        hasHfToken = true,
        voiceMode = VoiceMode.OS,
        voicePack = VoicePackState.NotDownloaded,
        conversations = emptyList(),
        openConversationId = null,
        isGenerating = false,
        plans = plans,
        schedules = schedules,
        memoryTasks = memoryTasks,
    )

    // ---- Briefing: plan rows ------------------------------------------------

    @Test
    fun aWaitingPlanProducesANeedsYouRowWithAResolveAction() {
        val plan = Plan(
            id = "p1",
            objective = "Call Ahmed and send the address",
            steps = listOf(
                PlanStep(id = "s1", toolName = "phone.dial", phase = StepPhase.SETTLED, outcome = StepOutcome.UNVERIFIABLE),
                PlanStep(id = "s2", toolName = "whatsapp.open_chat", phase = StepPhase.AWAITING_GRANT),
            ),
            waitingReason = WaitingReason.AWAITING_CONFIRMATION,
        )

        assertEquals(PlanStatus.WAITING_FOR_USER, plan.status)

        val briefing = buildBriefing(input(plans = listOf(plan)))
        val row = briefing.needsYou.single { it.id == "plan-p1" }

        assertEquals(BriefingAction.RESOLVE_DECISION, row.action)
        assertEquals("Resolve", row.actionLabel)
        assertEquals("p1", row.planId)
        assertTrue(row.title.contains("Call Ahmed"))
        assertTrue(row.detail.contains("approval"))
    }

    @Test
    fun aRunningPlanProducesAWorkingOnRow() {
        val plan = Plan(
            id = "p2",
            objective = "Navigate to the office",
            steps = listOf(
                PlanStep(id = "s1", toolName = "maps.navigate", phase = StepPhase.DISPATCHED),
                PlanStep(id = "s2", toolName = "phone.dial", phase = StepPhase.PENDING),
            ),
        )

        assertEquals(PlanStatus.RUNNING, plan.status)

        val briefing = buildBriefing(input(plans = listOf(plan)))
        val row = briefing.workingOn.single { it.id == "plan-p2" }

        assertEquals(BriefingAction.OPEN_PLAN, row.action)
        assertEquals("View", row.actionLabel)
        assertTrue(row.detail.contains("0 of 2"))
    }

    @Test
    fun aPendingPlanProducesAWorkingOnRowWithResume() {
        val plan = Plan(
            id = "p3",
            objective = "Look up the restaurant",
            steps = listOf(
                PlanStep(id = "s1", toolName = "maps.search", phase = StepPhase.PENDING),
            ),
        )

        assertEquals(PlanStatus.PENDING, plan.status)

        val briefing = buildBriefing(input(plans = listOf(plan)))
        val row = briefing.workingOn.single { it.id == "plan-p3" }

        assertEquals(BriefingAction.RESUME_PLAN, row.action)
        assertEquals("Resume", row.actionLabel)
    }

    @Test
    fun aCompletedPlanDoesNotSurfaceOnTheBriefing() {
        val plan = Plan(
            id = "p4",
            objective = "Done thing",
            steps = listOf(
                PlanStep(id = "s1", toolName = "maps.search", phase = StepPhase.SETTLED, outcome = StepOutcome.UNVERIFIABLE),
            ),
        )

        assertEquals(PlanStatus.COMPLETED, plan.status)

        val briefing = buildBriefing(input(plans = listOf(plan)))
        assertTrue(briefing.needsYou.none { it.id == "plan-p4" })
        assertTrue(briefing.workingOn.none { it.id == "plan-p4" })
    }

    @Test
    fun anUnknownDecisionPlanSurfacesUnderNeedsYou() {
        val plan = Plan(
            id = "p5",
            objective = "Send the message",
            steps = listOf(
                PlanStep(id = "s1", toolName = "whatsapp.open_chat", phase = StepPhase.SETTLED, outcome = StepOutcome.UNKNOWN),
            ),
            waitingReason = WaitingReason.AWAITING_UNKNOWN_DECISION,
        )

        val briefing = buildBriefing(input(plans = listOf(plan)))
        val row = briefing.needsYou.single { it.id == "plan-p5" }

        assertEquals(BriefingAction.RESOLVE_DECISION, row.action)
        assertTrue(row.detail.contains("interrupted"))
    }

    // ---- Briefing: memory task rows -----------------------------------------

    @Test
    fun aTaskMemoryItemSurfacesUnderComingUp() {
        val task = MemoryItem(
            id = "m1",
            text = "Buy groceries on Monday",
            categories = listOf(MemoryCategory.TASKS),
            provenance = MemoryProvenance.USER_EXPLICIT,
            importance = 3,
            createdAtMs = 1000,
        )

        val briefing = buildBriefing(input(memoryTasks = listOf(task)))
        val row = briefing.scheduled.single { it.id == "task-m1" }

        assertEquals("Buy groceries on Monday", row.title)
        assertEquals("Stored task", row.detail)
        assertEquals(BriefingAction.NONE, row.action)
    }

    @Test
    fun aNonTaskMemoryItemDoesNotSurface() {
        val contact = MemoryItem(
            id = "m2",
            text = "Ahmed's number is 01234",
            categories = listOf(MemoryCategory.CONTACTS),
            provenance = MemoryProvenance.USER_EXPLICIT,
            importance = 3,
            createdAtMs = 1000,
        )

        // The caller filters to TASKS before passing, but the builder also checks.
        val briefing = buildBriefing(input(memoryTasks = listOf(contact)))
        assertTrue(briefing.scheduled.none { it.id == "task-m2" })
    }

    // ---- Briefing: gate off produces no agent rows --------------------------

    @Test
    fun withTheGateOffNoPlanScheduleOrMemoryRowIsProduced() {
        // The gate is enforced by the caller passing empty lists. This test
        // verifies that an empty-list input produces no agent rows — which is
        // what the BriefingScreen does when settings.agentEnabled is false.
        val briefing = buildBriefing(
            input(plans = emptyList(), schedules = emptyList(), memoryTasks = emptyList()),
        )

        assertTrue(briefing.needsYou.none { it.id.startsWith("plan-") })
        assertTrue(briefing.workingOn.none { it.id.startsWith("plan-") })
        assertTrue(briefing.scheduled.none { it.id.startsWith("sched-") })
        assertTrue(briefing.scheduled.none { it.id.startsWith("task-") })
    }

    @Test
    fun scheduleRowsAppearOnlyWhenSchedulesArePassed() {
        val schedule = Schedule(
            id = "sch1",
            title = "Stand-up meeting",
            mode = ScheduleMode.REMINDER,
            nextFireAtMs = 1_700_000_000_000,
            state = ScheduleState.ACTIVE,
        )

        val withSchedules = buildBriefing(input(schedules = listOf(schedule)))
        assertTrue(withSchedules.scheduled.any { it.id == "sched-sch1" })

        val without = buildBriefing(input(schedules = emptyList()))
        assertTrue(without.scheduled.none { it.id == "sched-sch1" })
    }

    // ---- Action log: grouping and honesty -----------------------------------

    @Test
    fun actionLogGroupsSettledStepsByDay() {
        val day1 = 1_700_000_000_000L // some epoch ms
        val day2 = day1 + 86_400_000L // next day

        val plan = Plan(
            id = "p1",
            objective = "Two things",
            steps = listOf(
                PlanStep(id = "s1", toolName = "maps.search", phase = StepPhase.SETTLED, outcome = StepOutcome.UNVERIFIABLE),
                PlanStep(id = "s2", toolName = "phone.dial", phase = StepPhase.SETTLED, outcome = StepOutcome.LAUNCHED),
            ),
            updatedAtMs = day1,
        )
        val plan2 = Plan(
            id = "p2",
            objective = "Another thing",
            steps = listOf(
                PlanStep(id = "s3", toolName = "calendar.create", phase = StepPhase.SETTLED, outcome = StepOutcome.VERIFIED),
            ),
            updatedAtMs = day2,
        )

        val log = buildActionLog(listOf(plan, plan2))

        assertEquals(2, log.size)
        // Newest day first.
        assertTrue(log[0].dayStartMs > log[1].dayStartMs)
        assertEquals(1, log[0].entries.size)
        assertEquals(2, log[1].entries.size)
    }

    @Test
    fun actionLogExcludesUnsettledSteps() {
        val plan = Plan(
            id = "p1",
            objective = "Mixed",
            steps = listOf(
                PlanStep(id = "s1", toolName = "maps.search", phase = StepPhase.SETTLED, outcome = StepOutcome.UNVERIFIABLE),
                PlanStep(id = "s2", toolName = "phone.dial", phase = StepPhase.PENDING),
                PlanStep(id = "s3", toolName = "whatsapp.open_chat", phase = StepPhase.DISPATCHED),
                PlanStep(id = "s4", toolName = "calendar.list", phase = StepPhase.ABANDONED, outcome = StepOutcome.SKIPPED),
            ),
            updatedAtMs = 1_700_000_000_000L,
        )

        val log = buildActionLog(listOf(plan))
        val entries = log.flatMap { it.entries }

        // Only the SETTLED step appears; ABANDONED is not SETTLED.
        assertEquals(1, entries.size)
        assertEquals("s1", entries[0].stepId)
    }

    @Test
    fun actionLogNeverRendersAnUnverifiedHandOffAsCompleted() {
        val completionClaims = listOf(
            "sent", "delivered", "done", "completed", "complete",
            "successfully", "confirmed", "finished", "it's there", "it worked",
        )

        val plan = Plan(
            id = "p1",
            objective = "Send a message",
            steps = listOf(
                PlanStep(
                    id = "s1",
                    toolName = WhatsAppOpenChatTool.NAME,
                    phase = StepPhase.SETTLED,
                    outcome = StepOutcome.UNVERIFIABLE,
                ),
                PlanStep(
                    id = "s2",
                    toolName = WhatsAppOpenChatTool.NAME,
                    phase = StepPhase.SETTLED,
                    outcome = StepOutcome.LAUNCHED,
                ),
                PlanStep(
                    id = "s3",
                    toolName = WhatsAppOpenChatTool.NAME,
                    phase = StepPhase.SETTLED,
                    outcome = StepOutcome.UNKNOWN,
                ),
            ),
            updatedAtMs = 1_700_000_000_000L,
        )

        val log = buildActionLog(listOf(plan))
        val entries = log.flatMap { it.entries }

        assertEquals(3, entries.size)

        // The unverified hand-offs — LAUNCHED and UNVERIFIABLE — may not carry
        // any completion claim at all. These are exactly the outcomes settle()
        // can reach for a tool nothing can read back, so this is the honesty
        // invariant the ticket asks the log to keep.
        val handOffs = entries.filter {
            it.outcome == StepOutcome.LAUNCHED || it.outcome == StepOutcome.UNVERIFIABLE
        }
        assertEquals(2, handOffs.size)
        for (entry in handOffs) {
            for (claim in completionClaims) {
                assertFalse(
                    entry.sentence.contains(claim, ignoreCase = true),
                    "outcome=${entry.outcome} claims '$claim': ${entry.sentence}",
                )
            }
        }

        // UNKNOWN is an interrupted state, not a hand-off claimed complete. Its
        // honest sentence names the uncertainty outright and hands the decision
        // back to the user; the word "done" appears only inside that question
        // ("whether to treat it as done"), never as an assertion. Assert the
        // uncertainty is stated and that no unambiguous completion claim leaks.
        val unknown = entries.single { it.outcome == StepOutcome.UNKNOWN }
        assertTrue(
            unknown.sentence.contains("I don't know whether it took effect", ignoreCase = true),
            "UNKNOWN must state its uncertainty: ${unknown.sentence}",
        )
        for (claim in listOf("it worked", "successfully", "delivered", "sent", "confirmed", "it's there", "finished")) {
            assertFalse(
                unknown.sentence.contains(claim, ignoreCase = true),
                "UNKNOWN claims '$claim': ${unknown.sentence}",
            )
        }
    }

    @Test
    fun actionLogShowsTheOutcomeThatWasActuallyRecorded() {
        val plan = Plan(
            id = "p1",
            objective = "Mixed outcomes",
            steps = listOf(
                PlanStep(id = "s1", toolName = "maps.search", phase = StepPhase.SETTLED, outcome = StepOutcome.UNVERIFIABLE),
                PlanStep(id = "s2", toolName = "calendar.create", phase = StepPhase.SETTLED, outcome = StepOutcome.VERIFIED),
                PlanStep(id = "s3", toolName = "phone.dial", phase = StepPhase.SETTLED, outcome = StepOutcome.FAILED, failure = FailureKind.APP_NOT_INSTALLED),
                PlanStep(id = "s4", toolName = "whatsapp.open_chat", phase = StepPhase.SETTLED, outcome = StepOutcome.UNKNOWN),
            ),
            updatedAtMs = 1_700_000_000_000L,
        )

        val log = buildActionLog(listOf(plan))
        val entries = log.flatMap { it.entries }

        assertEquals(4, entries.size)
        assertEquals(StepOutcome.UNVERIFIABLE, entries.first { it.stepId == "s1" }.outcome)
        assertEquals(StepOutcome.VERIFIED, entries.first { it.stepId == "s2" }.outcome)
        assertEquals(StepOutcome.FAILED, entries.first { it.stepId == "s3" }.outcome)
        assertEquals(StepOutcome.UNKNOWN, entries.first { it.stepId == "s4" }.outcome)
    }

    @Test
    fun actionLogIsEmptyWhenNoPlansExist() {
        val log = buildActionLog(emptyList())
        assertTrue(log.isEmpty())
    }

    @Test
    fun actionLogIsEmptyWhenNoStepSettled() {
        val plan = Plan(
            id = "p1",
            objective = "Nothing ran",
            steps = listOf(
                PlanStep(id = "s1", toolName = "maps.search", phase = StepPhase.PENDING),
            ),
            updatedAtMs = 1_700_000_000_000L,
        )

        val log = buildActionLog(listOf(plan))
        assertTrue(log.isEmpty())
    }

    // ---- Briefing summary counts plan rows ----------------------------------

    @Test
    fun summaryCountsPlanRowsInTheRightBuckets() {
        val waiting = Plan(
            id = "p1",
            objective = "Waiting plan",
            steps = listOf(PlanStep(id = "s1", toolName = "phone.dial", phase = StepPhase.AWAITING_GRANT)),
            waitingReason = WaitingReason.AWAITING_CONFIRMATION,
        )
        val running = Plan(
            id = "p2",
            objective = "Running plan",
            steps = listOf(PlanStep(id = "s2", toolName = "maps.search", phase = StepPhase.DISPATCHED)),
        )

        val briefing = buildBriefing(input(plans = listOf(waiting, running)))
        val summary = briefing.summary()

        assertTrue(summary.contains("1 thing needs you"), summary)
        assertTrue(summary.contains("1 in progress"), summary)
    }
}
