package com.bonsai.chat.agent.schedule

import okio.FileSystem
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Schedule persistence, asserted as behaviour rather than as wiring.
 *
 * The two properties this file exists to protect are the ones the spec singles
 * out and the conversation store does not have: writes are atomic, and reads are
 * served from an in-memory index built once rather than by re-reading the
 * directory.
 */
class ScheduleStoreTest {

    // ---- layout and atomic writes -----------------------------------------

    @Test
    fun savingWritesOneJsonFileUnderAgentSchedulesAndLeavesNoTempFileBehind() {
        val fs = FakeFileSystem()
        val store = ScheduleStore(fs, ROOT)

        assertTrue(store.save(schedule()), "the first save must land")

        val expected = "$ROOT/agent/schedules/s_1.json"
        assertTrue(fs.exists(expected.toPath()), "the Schedule must live at $expected")
        assertEquals(listOf("s_1.json"), filesIn(fs), "exactly one file, and no .tmp left behind")
    }

    @Test
    fun theStoredFileIsTheShapeTheSpecFixes() {
        val fs = FakeFileSystem()
        val store = ScheduleStore(fs, ROOT)
        store.save(schedule())

        val body = fs.read("$ROOT/agent/schedules/s_1.json".toPath()) { readUtf8() }

        assertTrue(body.contains("\"title\": \"call mom\""), "the title is persisted: $body")
        assertTrue(body.contains("REMINDER"), "the mode is persisted")
        assertTrue(body.contains("ONE_SHOT"), "the trigger kind is persisted")
        assertTrue(body.contains("\"atEpochMs\": 2000"), "the trigger instant is persisted")
        assertTrue(body.contains("\"nextFireAtMs\": 2000"), "the next fire time is persisted")
        assertTrue(body.contains("\"createdZoneId\": \"Africa/Cairo\""), "the captured zone is persisted")
        assertTrue(body.contains("\"armedTimingMode\": null"), "a never-armed Schedule stays distinguishable")
    }

    @Test
    fun savingTheSameIdReplacesTheFileRatherThanAddingASecond() {
        val fs = FakeFileSystem()
        val store = ScheduleStore(fs, ROOT)
        store.save(schedule())
        store.save(schedule().copy(armedTimingMode = TimingMode.INEXACT, title = "call dad"))

        assertEquals(listOf("s_1.json"), filesIn(fs))
        assertEquals("call dad", store.find("s_1")?.title)
        assertEquals(TimingMode.INEXACT, store.find("s_1")?.armedTimingMode)
    }

    @Test
    fun aNeverArmedScheduleStaysDistinguishableFromAnInexactlyArmedOne() {
        val fs = FakeFileSystem()
        val store = ScheduleStore(fs, ROOT)
        store.save(schedule(id = "s_never"))
        store.save(schedule(id = "s_armed", armedTimingMode = TimingMode.INEXACT))

        val second = ScheduleStore(fs, ROOT)
        assertNull(second.find("s_never")?.armedTimingMode)
        assertEquals(TimingMode.INEXACT, second.find("s_armed")?.armedTimingMode)
    }

    // ---- the in-memory index ----------------------------------------------

    @Test
    fun readsAreServedFromTheInMemoryIndexRatherThanFromDisk() {
        val fs = FakeFileSystem()
        val store = ScheduleStore(fs, ROOT)
        store.save(schedule())

        // A file that appears on disk after construction is not picked up: the
        // index is built once and never re-read per call.
        fs.write("$ROOT/agent/schedules/s_manual.json".toPath()) {
            writeUtf8("""{"id":"s_manual","title":"written behind the index"}""")
        }
        assertNull(store.find("s_manual"), "the store must not re-list the directory on a read")

        // And a Schedule whose file disappears underneath it is still served from
        // memory — which is what proves the read never touched disk.
        fs.delete(store.fileFor("s_1"))
        assertEquals(listOf("s_1"), store.all().map { it.id })
    }

    @Test
    fun aSecondStoreOverTheSameDirectorySeesWhatTheFirstOneWrote() {
        val fs = FakeFileSystem()
        val first = ScheduleStore(fs, ROOT)
        first.save(schedule())

        val second = ScheduleStore(fs, ROOT)
        assertEquals(
            first.all().single(),
            second.all().single(),
            "a Schedule must survive the store being built again",
        )
    }

    @Test
    fun activeListsOnlyTheSchedulesStillWaitingForATrigger() {
        val fs = FakeFileSystem()
        val store = ScheduleStore(fs, ROOT)
        store.save(schedule(id = "s_1"))
        store.save(schedule(id = "s_2").copy(state = ScheduleState.COMPLETED, nextFireAtMs = 0L))

        assertEquals(listOf("s_1"), store.active().map { it.id })
        assertEquals(2, store.all().size, "a completed Schedule is kept, not deleted")
    }

    @Test
    fun newIdNeverRepeatsWithinOneStore() {
        val fs = FakeFileSystem()
        val store = ScheduleStore(fs, ROOT)

        val ids = (1..5).map { store.newId(1_000L) }
        assertEquals(ids.size, ids.toSet().size, "identifiers must be unique: $ids")

        store.save(schedule(id = ids.first()))
        assertFalse(store.newId(1_000L) in ids, "a fresh id must not collide with a stored one")
    }

    // ---- failure and corruption -------------------------------------------

    @Test
    fun aFileThatCannotBeParsedIsQuarantinedRatherThanDeleted() {
        val fs = FakeFileSystem()
        fs.createDirectories("$ROOT/agent/schedules".toPath())
        fs.write("$ROOT/agent/schedules/s_bad.json".toPath()) { writeUtf8("{ not json") }

        val store = ScheduleStore(fs, ROOT)

        assertTrue(store.all().isEmpty(), "an unparseable file must not become a Schedule")
        assertEquals(listOf("s_bad.corrupt"), store.quarantined())
        assertTrue(fs.exists("$ROOT/agent/schedules/s_bad.corrupt".toPath()), "quarantined, never deleted")
        assertFalse(fs.exists("$ROOT/agent/schedules/s_bad.json".toPath()), "and moved out of the way")
    }

    @Test
    fun aWriteThatCannotLandIsReportedAndLeavesTheIndexHonest() {
        val fs = FakeFileSystem()
        fs.createDirectories(ROOT.toPath())
        // A regular file where the agent directory belongs: nothing beneath it
        // can be created, so the atomic write cannot land.
        fs.write("$ROOT/agent".toPath()) { writeUtf8("not a directory") }

        val store = ScheduleStore(fs, ROOT)
        assertFalse(store.save(schedule()), "the write must be reported as failed")
        assertTrue(
            store.all().isEmpty(),
            "a Schedule with no file behind it must never reach the index: it would vanish at next launch",
        )
    }

    // ---- helpers ----------------------------------------------------------

    private fun schedule(
        id: String = "s_1",
        armedTimingMode: TimingMode? = null,
    ) = Schedule(
        id = id,
        title = "call mom",
        mode = ScheduleMode.REMINDER,
        trigger = ScheduleTrigger(kind = TriggerKind.ONE_SHOT, atEpochMs = 2_000L),
        createdLocalDateTime = "2026-12-18T09:15",
        createdZoneId = "Africa/Cairo",
        nextFireAtMs = 2_000L,
        armedTimingMode = armedTimingMode,
        createdAtMs = 1_000L,
    )

    /** File names directly under the schedules directory, sorted. */
    private fun filesIn(fs: FileSystem): List<String> {
        val dir = "$ROOT/agent/schedules".toPath()
        if (!fs.exists(dir)) return emptyList()
        return fs.list(dir).map { it.name }.sorted()
    }

    private companion object {
        const val ROOT = "/models"
    }
}
