package com.bonsai.chat.agent.memory

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The two inspector-side store operations this ticket adds — an in-place [MemoryStore.edit]
 * and a single-file [MemoryStore.exportJson] — plus the guarantee the inspector's
 * Delete button rests on: a delete is a tombstone and a tombstone is recoverable.
 *
 * Everything is asserted against the real [FakeFileSystem], so "one file, at this
 * path" and "nothing was erased" mean it on disk, not in a field.
 */
class MemoryStoreEditExportTest {

    // ---- export ----------------------------------------------------------

    @Test
    fun exportWritesOneJsonFileAndReportsItsPath() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
        store.save(request("my name is Layla", MemoryCategory.USER_PROFILE))

        val result = store.exportJson()

        assertTrue(result is MemoryExportResult.Exported, "expected a successful export, got $result")
        val exported = result as MemoryExportResult.Exported
        assertEquals(2, exported.count, "both live facts are in the file")
        assertEquals(store.exportFile(), exported.path, "the reported path is where the file landed")
        assertTrue(fs.exists(exported.path), "the file is really on disk")

        val parsed = readExport(fs, exported.path)
        assertEquals(2, parsed.size)
        assertEquals(setOf("my manager is Ahmed", "my name is Layla"), parsed.map { it.text }.toSet())

        // One export file, directly under agent/ (not inside agent/memory/, where
        // it would be parsed one-file-per-item on the next launch), and no torn
        // temp file left behind by the atomic rename.
        val agentFiles = fs.list("$ROOT/agent".toPath()).map { it.name }
        assertTrue(MemoryStore.EXPORT_FILE_NAME in agentFiles, "the single export file sits under agent/")
        assertFalse(agentFiles.any { it.endsWith(".tmp") }, "no torn temp file is left behind")
    }

    @Test
    fun exportExcludesTombstonesButKeepsSupersededFacts() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
        store.save(request("my manager is Sara", MemoryCategory.CONTACTS)) // supersedes Ahmed
        val forgotten = store.save(request("I prefer window seats", MemoryCategory.USER_PROFILE))
            as MemorySaveResult.Created
        store.tombstone(forgotten.item.id)

        val exported = store.exportJson() as MemoryExportResult.Exported

        assertEquals(2, exported.count, "the superseded fact is the user's data; the forgotten one is not exported")
        val texts = readExport(fs, exported.path).map { it.text }.toSet()
        assertTrue("my manager is Ahmed" in texts, "a superseded fact is still exported")
        assertTrue("my manager is Sara" in texts)
        assertFalse("I prefer window seats" in texts, "a tombstone is never exported")
    }

    @Test
    fun theExportFileIsNotReadBackAsAnItemOnTheNextLaunch() {
        val fs = FakeFileSystem()
        val first = MemoryStore(fs, ROOT) { 1_000L }
        first.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
        first.exportJson()

        // The export sits one level above agent/memory/, so a rebuild that parses
        // one file per item never sees it and never quarantines it as corrupt.
        val second = MemoryStore(fs, ROOT) { 2_000L }

        assertEquals(1, second.live().size, "the export did not become a phantom item")
        assertTrue(second.quarantined().isEmpty(), "the export was not mistaken for a corrupt item")
    }

    // ---- edit ------------------------------------------------------------

    @Test
    fun anEditRewritesInPlaceAndPreservesProvenanceAndCreation() {
        val fs = FakeFileSystem()
        var now = 1_000L
        val store = MemoryStore(fs, ROOT) { now }
        val created = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created

        now = 5_000L
        val result = store.edit(
            id = created.item.id,
            text = "my manager is Sara",
            categories = listOf(MemoryCategory.USER_PROFILE),
            importance = 5,
        )

        assertTrue(result is MemoryEditResult.Edited, "expected an edit, got $result")
        val edited = (result as MemoryEditResult.Edited).item
        assertEquals(created.item.id, edited.id, "the same item, not a supersede chain")
        assertEquals("my manager is Sara", edited.text)
        assertEquals(listOf(MemoryCategory.USER_PROFILE), edited.categories)
        assertEquals(5, edited.importance)
        assertEquals(created.item.provenance, edited.provenance, "provenance is preserved")
        assertEquals(created.item.createdAtMs, edited.createdAtMs, "the creation date is preserved")
        assertEquals(5_000L, edited.lastConfirmedAtMs, "the confirmation stamp is refreshed for recency")
        assertEquals(1, store.all().size, "no second version was created")
        assertEquals(1, filesIn(fs).size, "the same single file, rewritten")
    }

    @Test
    fun anEditSurvivesTheStoreBeingBuiltAgain() {
        val fs = FakeFileSystem()
        val first = MemoryStore(fs, ROOT) { 1_000L }
        val created = first.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created
        first.edit(created.item.id, "my manager is Sara", listOf(MemoryCategory.CONTACTS), 4)

        val second = MemoryStore(fs, ROOT) { 2_000L }
        val reloaded = second.find(created.item.id)

        assertNotNull(reloaded)
        assertEquals("my manager is Sara", reloaded.text)
        assertEquals(4, reloaded.importance)
    }

    @Test
    fun anEditRefusesASecretShapedText() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        val created = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created

        val result = store.edit(created.item.id, "my key is sk-abcdefgh12345678", listOf(MemoryCategory.CONTEXT), 3)

        assertEquals(MemoryEditResult.RefusedSecret, result, "the inspector cannot slip a credential past the parser")
        assertEquals("my manager is Ahmed", store.find(created.item.id)?.text, "the item is untouched")
    }

    @Test
    fun editingAnUnknownIdChangesNothing() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))

        assertEquals(MemoryEditResult.NotFound, store.edit("m_nope", "x", listOf(MemoryCategory.CONTEXT), 3))
        assertEquals(1, store.all().size)
    }

    @Test
    fun anEditClampsImportanceAndCoercesAnEmptyCategoryList() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        val created = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created

        val edited = (store.edit(created.item.id, "my manager is Sara", emptyList(), 99)
            as MemoryEditResult.Edited).item

        assertEquals(MemoryItem.MAX_IMPORTANCE, edited.importance, "importance is clamped into range")
        assertEquals(listOf(MemoryCategory.CONTEXT), edited.categories, "an empty category list falls back to CONTEXT")
    }

    // ---- an inspector delete is recoverable ------------------------------

    @Test
    fun anInspectorDeleteIsATombstoneAndIsRecoverable() {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        val created = store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
            as MemorySaveResult.Created

        // Delete in the inspector is store.tombstone: out of retrieval, on disk.
        store.tombstone(created.item.id)
        assertEquals(emptyList(), store.live(), "a deleted fact leaves retrieval")
        assertTrue(fs.exists(store.fileFor(created.item.id)), "nothing was erased")

        // Restore in the inspector is store.restore: back, unchanged.
        val restored = store.restore(created.item.id) as MemoryForgetResult.Restored
        assertEquals(created.item.text, restored.item.text)
        assertEquals(listOf(created.item.id), store.live().map { it.id }, "the delete is fully recoverable")
        assertEquals(1, filesIn(fs).size, "still exactly one file — delete never removed it")
    }

    // ---- helpers --------------------------------------------------------

    private fun request(
        text: String,
        category: MemoryCategory,
        provenance: MemoryProvenance = MemoryProvenance.USER_EXPLICIT,
        importance: Int = MemoryItem.DEFAULT_IMPORTANCE,
    ) = MemorySaveRequest(text, category, provenance, importance)

    private val json = Json { ignoreUnknownKeys = true }

    private fun readExport(fs: FileSystem, path: Path): List<MemoryItem> =
        json.decodeFromString(ListSerializer(MemoryItem.serializer()), fs.read(path) { readUtf8() })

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
