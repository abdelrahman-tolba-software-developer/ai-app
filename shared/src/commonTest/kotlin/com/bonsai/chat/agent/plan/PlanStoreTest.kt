package com.bonsai.chat.agent.plan

import com.bonsai.chat.agent.StepOutcome
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Plan persistence (ADR 0002), asserted as behaviour rather than as wiring, and
 * matching the idiom `MemoryStoreTest` and `ScheduleStoreTest` already pin:
 * writes are atomic and leave no temp file behind, reads are served from an
 * in-memory index built once, an unparseable file is quarantined rather than
 * deleted, and a file written by an older, narrower shape still decodes because
 * every field this ticket added is defaulted.
 */
class PlanStoreTest {

    @Test
    fun savingWritesOneJsonFileUnderAgentPlansAndLeavesNoTempFileBehind() {
        val fs = FakeFileSystem()
        val store = PlanStore(fs, ROOT)
        val plan = Plan(id = "p_1", objective = "two things", steps = listOf(step("s0")))

        assertTrue(store.save(plan), "the write must land")

        val expected = "$ROOT/agent/plans/p_1.json"
        assertTrue(fs.exists(expected.toPath()), "the plan must live at $expected")
        assertEquals(listOf("p_1.json"), filesIn(fs), "exactly one file, and no .tmp left behind")
    }

    @Test
    fun readsAreServedFromTheInMemoryIndexRatherThanFromDisk() {
        val fs = FakeFileSystem()
        val store = PlanStore(fs, ROOT)
        val plan = Plan(id = "p_1", objective = "two things", steps = listOf(step("s0")))
        store.save(plan)

        // A file that appears on disk after construction is not picked up: the
        // index is built once, never re-read per call.
        fs.write("$ROOT/agent/plans/p_late.json".toPath()) {
            writeUtf8(Json.encodeToString(Plan.serializer(), Plan(id = "p_late", objective = "late")))
        }
        assertNull(store.find("p_late"), "the store must not re-list the directory on a read")

        // And a plan whose file disappears underneath it is still served from
        // memory — which is exactly what proves the read never touched disk.
        fs.delete(store.fileFor("p_1"))
        assertEquals(listOf("p_1"), store.all().map { it.id })
    }

    @Test
    fun aSecondStoreOverTheSameDirectorySeesWhatTheFirstOneWrote() {
        val fs = FakeFileSystem()
        val first = PlanStore(fs, ROOT)
        val plan = Plan(
            id = "p_1",
            objective = "two things",
            steps = listOf(step("s0", StepPhase.SETTLED, StepOutcome.LAUNCHED)),
            createdAtMs = 5L,
        )
        first.save(plan)

        val second = PlanStore(fs, ROOT)
        assertEquals(plan, second.find("p_1"), "a plan must survive the store being built again")
        assertEquals(PlanStatus.COMPLETED, second.find("p_1")!!.status, "status is recomputed from the records")
    }

    @Test
    fun aFileWrittenByAnOlderNarrowerShapeStillDecodes() {
        // A plan file from before this ticket added resultSummary, idempotencyKey,
        // rePlanCount and agentTurnCount: every one of those is defaulted, so the
        // narrower shape decodes and reads back with the defaults.
        val fs = FakeFileSystem()
        fs.createDirectories("$ROOT/agent/plans".toPath())
        fs.write("$ROOT/agent/plans/p_legacy.json".toPath()) {
            writeUtf8(
                """
                {
                  "id": "p_legacy",
                  "objective": "an older plan",
                  "steps": [
                    {"id": "s0", "toolName": "maps.search"}
                  ],
                  "createdAtMs": 1,
                  "updatedAtMs": 1
                }
                """.trimIndent(),
            )
        }

        val store = PlanStore(fs, ROOT)
        val plan = store.find("p_legacy")

        assertTrue(plan != null, "a narrower shape must still decode, not quarantine")
        assertEquals(1, plan!!.steps.size)
        assertNull(plan.steps[0].resultSummary, "a field this ticket added defaults to null")
        assertNull(plan.steps[0].idempotencyKey, "the ticket-17 receipt seam defaults to null")
        assertEquals(StepPhase.PENDING, plan.steps[0].phase, "phase defaults to pending")
        assertEquals(0, plan.rePlanCount, "the re-plan seam defaults to zero")
        assertTrue(store.quarantined().isEmpty(), "a legacy file is decoded, never quarantined")
    }

    @Test
    fun aFileThatCannotBeParsedIsQuarantinedRatherThanDeleted() {
        val fs = FakeFileSystem()
        fs.createDirectories("$ROOT/agent/plans".toPath())
        fs.write("$ROOT/agent/plans/p_bad.json".toPath()) { writeUtf8("{ not json") }

        val store = PlanStore(fs, ROOT)

        assertTrue(store.all().isEmpty(), "an unparseable file must not become a plan")
        assertEquals(listOf("p_bad.corrupt"), store.quarantined())
        assertTrue(fs.exists("$ROOT/agent/plans/p_bad.corrupt".toPath()), "quarantined, never deleted")
        assertFalse(fs.exists("$ROOT/agent/plans/p_bad.json".toPath()), "and moved out of the way")
    }

    @Test
    fun aWriteThatCannotLandIsReportedAndLeavesTheIndexHonest() {
        val fs = FakeFileSystem()
        fs.createDirectories(ROOT.toPath())
        // A regular file where the agent directory belongs: nothing beneath it can
        // be created, so the atomic write cannot land.
        fs.write("$ROOT/agent".toPath()) { writeUtf8("not a directory") }

        val store = PlanStore(fs, ROOT)
        val saved = store.save(Plan(id = "p_1", objective = "two things"))

        assertFalse(saved, "a write that cannot land is reported, never swallowed")
        assertTrue(store.all().isEmpty(), "a plan with no file behind it must never reach the index")
    }

    // ---- helpers ----------------------------------------------------------

    private fun step(
        id: String,
        phase: StepPhase = StepPhase.PENDING,
        outcome: StepOutcome? = null,
    ) = PlanStep(id = id, toolName = "maps.search", phase = phase, outcome = outcome)

    private fun filesIn(fs: FileSystem): List<String> {
        val dir = "$ROOT/agent/plans".toPath()
        if (!fs.exists(dir)) return emptyList()
        return fs.list(dir).map { it.name }.sorted()
    }

    private companion object {
        const val ROOT = "/models"
    }
}
