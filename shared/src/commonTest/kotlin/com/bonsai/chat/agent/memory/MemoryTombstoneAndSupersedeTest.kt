package com.bonsai.chat.agent.memory

import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The two rules that make a forget and a correction safe: nothing is erased,
 * and a correction replaces rather than duplicates.
 *
 * Every assertion here is about what is on disk and what retrieval may see.
 * `MemoryStore.live()` is the seam retrieval reads, so "excluded from retrieval"
 * is asserted as "absent from `live()`" while the file is still there.
 */
class MemoryTombstoneAndSupersedeTest {

    // ---- a forget tombstones, it never erases ------------------------------

    @Test
    fun aForgetRecordsTheDeletionTimeAndLeavesTheFileExactlyWhereItWas() {
        val fs = FakeFileSystem()
        var now = 1_000L
        val store = MemoryStore(fs, ROOT) { now }
        val created = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created

        now = 2_000L
        val result = store.tombstone(created.item.id)

        assertTrue(result is MemoryForgetResult.Tombstoned, "expected a tombstone, got $result")
        val item = (result as MemoryForgetResult.Tombstoned).item
        assertEquals(2_000L, item.deletedAtMs, "the deletion time is recorded")
        assertEquals(created.item.text, item.text, "the fact itself is untouched")

        assertTrue(fs.exists(store.fileFor(item.id)), "the file is still on disk")
        assertEquals(1, filesIn(fs).size, "nothing was deleted")
        assertEquals(emptyList(), store.live(), "and it is out of retrieval")
        assertEquals(listOf(item.id), store.tombstoned().map { it.id })
    }

    @Test
    fun aTombstonedItemIsRestorableAndComesBackUnchanged() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        val created = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created
        store.tombstone(created.item.id)

        val result = store.restore(created.item.id)

        assertTrue(result is MemoryForgetResult.Restored, "expected a restore, got $result")
        val restored = (result as MemoryForgetResult.Restored).item
        assertNull(restored.deletedAtMs)
        assertEquals(created.item.text, restored.text)
        assertEquals(created.item.createdAtMs, restored.createdAtMs, "restoring rewrites nothing else")
        assertEquals(listOf(restored.id), store.live().map { it.id })
        assertEquals(emptyList(), store.tombstoned())
    }

    @Test
    fun tombstoningAnAlreadyTombstonedItemIsIdempotent() {
        val fs = FakeFileSystem()
        var now = 1_000L
        val store = MemoryStore(fs, ROOT) { now }
        val created = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created
        store.tombstone(created.item.id)

        now = 9_000L
        val again = store.tombstone(created.item.id) as MemoryForgetResult.Tombstoned

        assertEquals(1_000L, again.item.deletedAtMs, "the original deletion time is kept")
        assertEquals(1, filesIn(fs).size)
    }

    @Test
    fun tombstoningAnUnknownIdChangesNothing() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))

        assertEquals(MemoryForgetResult.NotFound, store.tombstone("m_nope"))
        assertEquals(1, store.live().size)
        assertEquals(1, filesIn(fs).size)
    }

    @Test
    fun aTombstoneSurvivesTheStoreBeingBuiltAgain() {
        val fs = FakeFileSystem()
        val first = MemoryStore(fs, ROOT) { 1_000L }
        val created = first.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created
        first.tombstone(created.item.id)

        val second = MemoryStore(fs, ROOT) { 2_000L }
        assertEquals(emptyList(), second.live(), "a tombstone is not resurrected by a restart")
        assertEquals(listOf(created.item.id), second.tombstoned().map { it.id })
        assertTrue(second.restore(created.item.id) is MemoryForgetResult.Restored)
    }

    // ---- the thirty-day window --------------------------------------------

    @Test
    fun aTombstoneYoungerThanThirtyDaysIsNeverPurged() {
        val fs = FakeFileSystem()
        var now = 1_000L
        val store = MemoryStore(fs, ROOT) { now }
        val created = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created
        store.tombstone(created.item.id)

        now = 1_000L + MemoryItem.TOMBSTONE_RETENTION_MS - 1
        assertEquals(emptyList(), store.purgeExpiredTombstones(), "one millisecond short of the window")
        assertTrue(fs.exists(store.fileFor(created.item.id)), "the file stays recoverable")
        assertEquals(listOf(created.item.id), store.tombstoned().map { it.id })
    }

    @Test
    fun aTombstoneOlderThanThirtyDaysIsPurgedAndOnlyThen() {
        val fs = FakeFileSystem()
        var now = 1_000L
        val store = MemoryStore(fs, ROOT) { now }
        val created = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created
        store.tombstone(created.item.id)

        now = 1_000L + MemoryItem.TOMBSTONE_RETENTION_MS
        assertEquals(listOf(created.item.id), store.purgeExpiredTombstones())
        assertFalse(fs.exists(store.fileFor(created.item.id)), "only now is the file removed")
        assertTrue(store.all().isEmpty(), "and only now does it leave the index")
    }

    @Test
    fun purgeNeverTouchesALiveOrASupersededItem() {
        val fs = FakeFileSystem()
        var now = 1_000L
        val store = MemoryStore(fs, ROOT) { now }
        val live = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created
        val superseded = store.save(request("my manager is Sara", MemoryCategory.CONTACTS))
            as MemorySaveResult.Superseded

        now = 1_000L + MemoryItem.TOMBSTONE_RETENTION_MS * 2
        assertEquals(emptyList(), store.purgeExpiredTombstones())
        assertEquals(2, filesIn(fs).size, "only a tombstone past the window is ever removed")
        assertNotNull(store.find(live.item.id))
        assertNotNull(store.find(superseded.replaced.id))
    }

    // ---- a changed predicate supersedes -----------------------------------

    @Test
    fun aChangedPredicateSupersedesTheOldItemAndExcludesItFromRetrieval() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        val old = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created

        val result = store.save(request("my manager is Sara", MemoryCategory.CONTACTS))

        assertTrue(result is MemorySaveResult.Superseded, "a correction must replace, not duplicate: $result")
        val superseded = result as MemorySaveResult.Superseded
        assertEquals(old.item.id, superseded.replaced.id, "the item that was replaced")
        assertEquals(superseded.item.id, superseded.replaced.supersededById, "the old item points at the new one")
        assertEquals(old.item.id, superseded.item.supersedesId, "the new item points at the old one")

        assertEquals(listOf(superseded.item.id), store.live().map { it.id }, "retrieval never returns both")
        assertEquals(listOf(old.item.id), store.superseded().map { it.id })
        assertEquals(2, filesIn(fs).size, "neither version was deleted")
        assertTrue(
            fs.read(store.fileFor(old.item.id)) { readUtf8() }.contains("Ahmed"),
            "the old version is still on disk, word for word",
        )
    }

    @Test
    fun aCorrectionMarkerInTheInstructionDoesNotBreakTheSubjectMatch() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))

        val result = store.save(request("actually my manager is Sara", MemoryCategory.CONTACTS))

        assertTrue(
            result is MemorySaveResult.Superseded,
            "\"actually\" is the wording of the instruction, not part of the subject: $result",
        )
        assertEquals(1, store.live().size)
    }

    @Test
    fun theArabicSubjectSupersedesExactlyAsTheEnglishOneDoes() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        val old = store.save(request("مديري هو أحمد", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created

        val result = store.save(request("مديري هو سارة", MemoryCategory.CONTACTS))

        assertTrue(result is MemorySaveResult.Superseded, "expected a supersede, got $result")
        assertEquals(old.item.id, (result as MemorySaveResult.Superseded).replaced.id)
        assertEquals(1, store.live().size)
        assertEquals(2, filesIn(fs).size)
    }

    @Test
    fun aChainOfCorrectionsLeavesExactlyOneLiveVersion() {
        val fs = FakeFileSystem()
        var now = 1_000L
        val store = MemoryStore(fs, ROOT) { now }
        val first = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created
        now = 2_000L
        val second = store.save(request("my manager is Sara", MemoryCategory.CONTACTS))
            as MemorySaveResult.Superseded
        now = 3_000L
        val third = store.save(request("my manager is Layla", MemoryCategory.CONTACTS))
            as MemorySaveResult.Superseded

        assertEquals(first.item.id, second.replaced.id)
        assertEquals(second.item.id, third.replaced.id)
        assertEquals(listOf(third.item.id), store.live().map { it.id })
        assertEquals(listOf(first.item.id, second.item.id), store.superseded().map { it.id })
        assertEquals(3, filesIn(fs).size, "the whole history stays on disk")
    }

    @Test
    fun anExactNormalisedMatchMergesInsteadOfSuperseding() {
        val fs = FakeFileSystem()
        var now = 1_000L
        val store = MemoryStore(fs, ROOT) { now }
        val first = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created

        now = 5_000L
        val second = store.save(request("My Manager is Ahmed.", MemoryCategory.USER_PROFILE))

        assertTrue(second is MemorySaveResult.Merged, "an exact match merges, it never supersedes: $second")
        assertEquals(first.item.id, (second as MemorySaveResult.Merged).item.id)
        assertEquals(1, store.all().size)
        assertEquals(1, filesIn(fs).size)
        assertTrue(store.superseded().isEmpty(), "nothing was replaced")
    }

    // ---- anything looser is left to the user -------------------------------

    @Test
    fun severalItemsSharingASubjectAreLeftToTheInspector() {
        val fs = FakeFileSystem()
        seed(
            fs,
            MemoryItem(id = "m_a", text = "my manager is Ahmed", createdAtMs = 1L, lastConfirmedAtMs = 1L),
            MemoryItem(id = "m_b", text = "my manager is Sara", createdAtMs = 2L, lastConfirmedAtMs = 2L),
        )
        val store = MemoryStore(fs, ROOT) { 3_000L }

        val result = store.save(request("my manager is Layla", MemoryCategory.CONTACTS))

        assertTrue(
            result is MemorySaveResult.Created,
            "with two candidates there is no way to tell which one was meant: $result",
        )
        assertEquals(3, store.live().size, "guessing would silently retire a fact the user wanted")
        assertTrue(store.superseded().isEmpty())
    }

    @Test
    fun aFactWithNoCopulaNeverSupersedesAnything() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        store.save(request("I prefer WhatsApp", MemoryCategory.USER_PROFILE))

        val result = store.save(request("I prefer Telegram", MemoryCategory.USER_PROFILE))

        assertTrue(result is MemorySaveResult.Created, "no copula, no subject, no supersede: $result")
        assertEquals(2, store.live().size)
        assertTrue(store.superseded().isEmpty())
    }

    // ---- helpers ----------------------------------------------------------

    private fun request(
        text: String,
        category: MemoryCategory,
        provenance: MemoryProvenance = MemoryProvenance.USER_EXPLICIT,
        importance: Int = MemoryItem.DEFAULT_IMPORTANCE,
    ) = MemorySaveRequest(text, category, provenance, importance)

    /** Writes item files straight to disk, so a store can be built over a known history. */
    private fun seed(fs: FileSystem, vararg items: MemoryItem) {
        val dir = "$ROOT/agent/memory".toPath()
        fs.createDirectories(dir)
        items.forEach { item ->
            fs.write(dir / "${item.id}.json") {
                writeUtf8(Json.encodeToString(MemoryItem.serializer(), item))
            }
        }
    }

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
