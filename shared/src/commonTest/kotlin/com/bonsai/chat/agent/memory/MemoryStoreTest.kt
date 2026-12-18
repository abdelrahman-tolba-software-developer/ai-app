package com.bonsai.chat.agent.memory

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
 * Memory Item persistence, asserted as behaviour rather than as wiring.
 *
 * The two properties this file exists to protect are the ones the spec singles
 * out and the conversation store does not have: writes are atomic, and reads
 * are served from an in-memory index that is built once rather than by
 * re-reading the directory.
 */
class MemoryStoreTest {

    // ---- layout and atomic writes -----------------------------------------

    @Test
    fun savingWritesOneJsonFileUnderAgentMemoryAndLeavesNoTempFileBehind() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }

        val result = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
        assertTrue(result is MemorySaveResult.Created, "the first save must create an item: $result")
        val item = (result as MemorySaveResult.Created).item

        val expected = "$ROOT/agent/memory/${item.id}.json"
        assertTrue(fs.exists(expected.toPath()), "the item must live at $expected")
        assertEquals(listOf("${item.id}.json"), filesIn(fs), "exactly one file, and no .tmp left behind")

        val body = fs.read(expected.toPath()) { readUtf8() }
        assertTrue(body.contains("my manager is Ahmed"), "the stored text is the fact itself")
        assertTrue(body.contains("CONTACTS"), "the category is persisted")
        assertTrue(body.contains("USER_EXPLICIT"), "provenance is persisted")
        assertTrue(body.contains("\"importance\": 3"), "importance is persisted")
    }

    @Test
    fun anItemCarriesProvenanceAndImportanceAndNoTombstone() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }

        val result = store.save(
            request(
                text = "my manager is Ahmed",
                category = MemoryCategory.CONTACTS,
                provenance = MemoryProvenance.USER_CORRECTION,
                importance = MemoryItem.MAX_IMPORTANCE,
            ),
        )
        val item = (result as MemorySaveResult.Created).item

        assertEquals(MemoryProvenance.USER_CORRECTION, item.provenance)
        assertEquals(MemoryItem.MAX_IMPORTANCE, item.importance)
        assertEquals(1_000L, item.createdAtMs)
        assertEquals(1_000L, item.lastConfirmedAtMs)
        assertNull(item.deletedAtMs, "this ticket never tombstones")
        assertNull(item.supersededById, "supersede belongs to a later ticket")
        assertNull(item.supersedesId, "supersede belongs to a later ticket")
    }

    @Test
    fun importanceIsClampedToTheDocumentedRange() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }

        val high = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS, importance = 99))
        assertEquals(MemoryItem.MAX_IMPORTANCE, (high as MemorySaveResult.Created).item.importance)

        val low = store.save(request("my office opens at nine", MemoryCategory.LOCATIONS, importance = -4))
        assertEquals(MemoryItem.MIN_IMPORTANCE, (low as MemorySaveResult.Created).item.importance)
    }

    // ---- the in-memory index ----------------------------------------------

    @Test
    fun readsAreServedFromTheInMemoryIndexRatherThanFromDisk() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        val created = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created

        // A file that appears on disk after construction is not picked up: the
        // index is built once, never re-read per call.
        fs.write("$ROOT/agent/memory/m_manual.json".toPath()) {
            writeUtf8(
                Json.encodeToString(
                    MemoryItem.serializer(),
                    MemoryItem(
                        id = "m_manual",
                        text = "written behind the index",
                        createdAtMs = 5L,
                        lastConfirmedAtMs = 5L,
                    ),
                ),
            )
        }
        assertNull(store.find("m_manual"), "the store must not re-list the directory on a read")

        // And an item whose file disappears underneath it is still served from
        // memory — which is exactly what proves the read never touched disk.
        fs.delete(store.fileFor(created.item.id))
        assertEquals(listOf(created.item.id), store.all().map { it.id })
    }

    @Test
    fun aSecondStoreOverTheSameDirectorySeesWhatTheFirstOneWrote() {
        val fs = FakeFileSystem()
        val first = MemoryStore(fs, ROOT) { 1_000L }
        val created = first.save(
            request("my manager is Ahmed", MemoryCategory.CONTACTS, importance = MemoryItem.MAX_IMPORTANCE),
        ) as MemorySaveResult.Created

        val second = MemoryStore(fs, ROOT) { 2_000L }
        assertEquals(
            created.item,
            second.all().single(),
            "an item must survive the store being built again (acceptance B)",
        )
    }

    // ---- duplicates --------------------------------------------------------

    @Test
    fun anExactNormalisedDuplicateRefreshesTheExistingItemInsteadOfAddingASecond() {
        val fs = FakeFileSystem()
        var now = 1_000L
        val store = MemoryStore(fs, ROOT) { now }

        val first = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created
        now = 5_000L
        val second = store.save(request("My Manager is Ahmed.", MemoryCategory.USER_PROFILE))

        assertTrue(second is MemorySaveResult.Merged, "a duplicate must merge, not add: $second")
        val merged = (second as MemorySaveResult.Merged).item

        assertEquals(first.item.id, merged.id, "the same fact keeps the same id")
        assertEquals(1, store.all().size, "one fact, one item")
        assertEquals(1, filesIn(fs).size, "and one file on disk")
        assertEquals(
            listOf(MemoryCategory.CONTACTS, MemoryCategory.USER_PROFILE),
            merged.categories,
            "a duplicate merges its category into the existing item",
        )
        assertEquals(1_000L, merged.createdAtMs, "creation time is not rewritten")
        assertEquals(5_000L, merged.lastConfirmedAtMs, "the confirmation time is refreshed")
    }

    @Test
    fun arabicSpellingVariantsAreOneFactAndNotTwo() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }

        store.save(request("مديري هو أحمد", MemoryCategory.CONTACTS))
        val second = store.save(request("مُدِيرِي هُوَ أَحْمَد", MemoryCategory.CONTACTS))

        assertTrue(second is MemorySaveResult.Merged, "diacritics must not split one fact in two: $second")
        assertEquals(1, store.all().size)
        assertEquals(1, filesIn(fs).size)
    }

    // ---- failure and corruption -------------------------------------------

    @Test
    fun aFileThatCannotBeParsedIsQuarantinedRatherThanDeleted() {
        val fs = FakeFileSystem()
        fs.createDirectories("$ROOT/agent/memory".toPath())
        fs.write("$ROOT/agent/memory/m_bad.json".toPath()) { writeUtf8("{ not json") }

        val store = MemoryStore(fs, ROOT) { 1_000L }

        assertTrue(store.all().isEmpty(), "an unparseable file must not become an item")
        assertEquals(listOf("m_bad.corrupt"), store.quarantined())
        assertTrue(fs.exists("$ROOT/agent/memory/m_bad.corrupt".toPath()), "quarantined, never deleted")
        assertFalse(fs.exists("$ROOT/agent/memory/m_bad.json".toPath()), "and moved out of the way")
    }

    @Test
    fun aWriteThatCannotLandIsReportedAndLeavesTheIndexHonest() {
        val fs = FakeFileSystem()
        fs.createDirectories(ROOT.toPath())
        // A regular file where the agent directory belongs: nothing beneath it
        // can be created, so the atomic write cannot land.
        fs.write("$ROOT/agent".toPath()) { writeUtf8("not a directory") }

        val store = MemoryStore(fs, ROOT) { 1_000L }
        val result = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))

        assertEquals(MemorySaveResult.NotPersisted, result)
        assertTrue(
            store.all().isEmpty(),
            "an item with no file behind it must never reach the index: it would vanish at next launch",
        )
    }

    // ---- helpers ----------------------------------------------------------

    private fun request(
        text: String,
        category: MemoryCategory,
        provenance: MemoryProvenance = MemoryProvenance.USER_EXPLICIT,
        importance: Int = MemoryItem.DEFAULT_IMPORTANCE,
    ) = MemorySaveRequest(text, category, provenance, importance)

    /** File names directly under the memory directory, sorted. */
    private fun filesIn(fs: FileSystem): List<String> {
        val dir = "$ROOT/agent/memory".toPath()
        if (!fs.exists(dir)) return emptyList()
        return fs.list(dir).map { it.name }.sorted()
    }

    private companion object {
        const val ROOT = "/models"
    }
}
