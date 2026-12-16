package com.bonsai.chat.download

import com.bonsai.chat.models.BonsaiModelId
import com.bonsai.chat.settings.AppSettings
import com.bonsai.chat.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The RAM gate in [DownloadRepository.reconcile] is a display-only policy:
 * `start()` never checks RAM, so an acknowledged ("forced") oversized model must
 * reconcile to its real on-disk state instead of reverting to
 * TOO_LARGE_FOR_DEVICE on the next launch.
 */
class ForceDownloadTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun newRepo(): DownloadRepository = DownloadRepository(
        downloader = ModelDownloader(fs = FakeFileSystem(), rootDir = "/models"),
        scope = CoroutineScope(Dispatchers.Unconfined),
    )

    private fun statusOf(repo: DownloadRepository, id: BonsaiModelId): ModelStatus =
        repo.states.value.getValue(id).status

    @Test
    fun oversizedModelIsGatedByDefault() {
        val repo = newRepo()
        repo.reconcile(deviceRamGb = 4)
        assertEquals(ModelStatus.TOO_LARGE_FOR_DEVICE, statusOf(repo, BonsaiModelId.BONSAI_9B))
    }

    @Test
    fun forceAllowedSkipsTheRamGate() {
        val repo = newRepo()
        repo.reconcile(4, setOf(BonsaiModelId.BONSAI_9B.name))
        assertEquals(ModelStatus.NOT_DOWNLOADED, statusOf(repo, BonsaiModelId.BONSAI_9B))
        // acknowledging one model must not lift the gate for the others
        assertEquals(ModelStatus.TOO_LARGE_FOR_DEVICE, statusOf(repo, BonsaiModelId.BONSAI_25_27B))
        assertEquals(ModelStatus.TOO_LARGE_FOR_DEVICE, statusOf(repo, BonsaiModelId.BONSAI_4B))
    }

    @Test
    fun inSpecModelIsNeverGated() {
        // minRamGb 4 against 4 GB must not trip: an earlier integer-truncation bug
        // on iOS reported 3 GB here and hid the 2B entirely.
        val repo = newRepo()
        repo.reconcile(deviceRamGb = 4)
        assertEquals(ModelStatus.NOT_DOWNLOADED, statusOf(repo, BonsaiModelId.BONSAI_2B))
    }

    @Test
    fun legacySettingsJsonStillDecodes() {
        // settings.json written before forceAllowedModelIds existed
        val s = json.decodeFromString(
            AppSettings.serializer(),
            """{"activeModelId":"BONSAI_9B","showLargeModels":true}""",
        )
        assertEquals(emptyList(), s.forceAllowedModelIds)
        assertFalse(s.allowsOversized(BonsaiModelId.BONSAI_9B))
    }

    @Test
    fun allowListRoundTripsThroughJson() {
        val s = AppSettings(forceAllowedModelIds = listOf(BonsaiModelId.BONSAI_9B.name))
        assertTrue(s.allowsOversized(BonsaiModelId.BONSAI_9B))
        val encoded = json.encodeToString(AppSettings.serializer(), s)
        assertEquals(s, json.decodeFromString(AppSettings.serializer(), encoded))
    }

    @Test
    fun settingsWrittenBeforeTheTokenStillLoad() {
        val s = json.decodeFromString(
            AppSettings.serializer(),
            """{"activeModelId":"BONSAI_9B","showLargeModels":true}""",
        )
        assertEquals("", s.hfToken)
        assertNull(s.hfAuthToken)
    }

    @Test
    fun tokenSurvivesAStoreRoundTripAndIsTrimmed() {
        val store = SettingsStore(FakeFileSystem(), "/models")
        assertNull(store.load().hfAuthToken)
        // Users paste tokens with stray whitespace; a trailing space silently
        // 401s, so the accessor trims.
        store.save(AppSettings(hfToken = "  hf_secret1234  "))
        assertEquals("hf_secret1234", store.load().hfAuthToken)
    }

    @Test
    fun whitespaceOnlyTokenCountsAsUnset() {
        assertNull(AppSettings(hfToken = "   ").hfAuthToken)
    }
}
