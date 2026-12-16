package com.bonsai.chat.download

import com.bonsai.chat.models.BonsaiModelId
import com.bonsai.chat.models.ModelCatalog
import com.bonsai.chat.ui.common.displayPercent
import com.bonsai.chat.ui.common.displayPercentLabel
import com.bonsai.chat.ui.common.progressFraction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A paused download must still tell the user how far it got after the app is
 * killed and relaunched. [ModelDownloader] already persists `doneBytes` /
 * `totalBytes` for resume, so [DownloadRepository.reconcile] replays them as a
 * progress tick rather than leaving the card on "0%".
 */
class RestoredProgressTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val fs = FakeFileSystem()
    private val downloader = ModelDownloader(fs = fs, rootDir = "/models")
    private val repo = DownloadRepository(downloader, CoroutineScope(Dispatchers.Unconfined))

    /** Only the .part file's *existence* drives PAUSED; the sizes live in the state. */
    private fun seedPartial(id: BonsaiModelId, doneBytes: Long, totalBytes: Long) {
        val model = ModelCatalog.byId(id)
        val dir = downloader.dirFor(model)
        val part = dir / "${downloader.fileFor(model).fileName}.part"
        fs.createDirectories(dir)
        fs.write(part) { write(byteArrayOf(0)) }
        val state = DownloadState(
            url = "https://example.invalid/f.gguf",
            doneBytes = doneBytes,
            totalBytes = totalBytes,
        )
        fs.write(dir / "download.state.json") {
            writeUtf8(json.encodeToString(DownloadState.serializer(), state))
        }
    }

    @Test
    fun restoredPartialKeepsItsPercentage() {
        seedPartial(BonsaiModelId.BONSAI_2B, doneBytes = 100_000_000L, totalBytes = 400_000_000L)
        repo.reconcile(deviceRamGb = 4)

        val state = repo.states.value.getValue(BonsaiModelId.BONSAI_2B)
        assertEquals(ModelStatus.PAUSED, state.status)
        val event = assertNotNull(state.event)
        assertEquals(25, displayPercent(state.status, event))
        assertEquals("25%", displayPercentLabel(state.status, event))
        assertEquals(0.25f, progressFraction(event)!!)
    }

    @Test
    fun stateWithoutATotalStaysSilentRatherThanZero() {
        seedPartial(BonsaiModelId.BONSAI_2B, doneBytes = 10L, totalBytes = 0L)
        repo.reconcile(deviceRamGb = 4)

        val state = repo.states.value.getValue(BonsaiModelId.BONSAI_2B)
        assertEquals(ModelStatus.PAUSED, state.status)
        // No honest denominator: leave the event null so the UI says "Paused"
        // instead of inventing a percentage.
        assertNull(state.event)
    }

    @Test
    fun neverStartedModelCarriesNoEvent() {
        repo.reconcile(deviceRamGb = 4)
        assertNull(repo.states.value.getValue(BonsaiModelId.BONSAI_2B).event)
    }

    @Test
    fun readyModelIsNotMistakenForAPartial() {
        val model = ModelCatalog.byId(BonsaiModelId.BONSAI_2B)
        val dir = downloader.dirFor(model)
        fs.createDirectories(dir)
        fs.write(dir / model.stockFile.fileName) { write(byteArrayOf(1)) }
        repo.reconcile(deviceRamGb = 4)

        val state = repo.states.value.getValue(BonsaiModelId.BONSAI_2B)
        assertEquals(ModelStatus.READY, state.status)
        // A model verified on disk never saw a tick this session, so the percent
        // comes from its status — displayPercent is what both screens now call.
        assertNull(state.event)
        assertEquals(100, displayPercent(state.status, state.event))
        assertEquals("100%", displayPercentLabel(state.status, state.event))
    }

    @Test
    fun folderLayoutMatchesTheDownloaderContract() {
        // readState() is keyed off dirFor(model); if that ever drifts the restored
        // percentage silently disappears, so pin the path here.
        assertEquals("/models/bonsai_4b".toPath(), downloader.dirFor(ModelCatalog.byId(BonsaiModelId.BONSAI_4B)))
    }
}
