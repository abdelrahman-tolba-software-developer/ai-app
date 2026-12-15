package com.bonsai.chat.download

import com.bonsai.chat.models.ModelCatalog
import kotlinx.serialization.json.Json
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DownloadStateTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun stateRoundTripsThroughJson() {
        val state = DownloadState(
            url = "https://huggingface.co/prism-ml/Ternary-Bonsai-2-4B-gguf/resolve/main/Ternary-Bonsai-2-4B-Q2_0.gguf",
            etag = "W/\"abc123\"",
            doneBytes = 123_456_789L,
            totalBytes = 1_210_000_000L,
            sha256 = "deadbeef",
            completedAtMs = 1_700_000_000_000L,
        )
        val encoded = json.encodeToString(DownloadState.serializer(), state)
        val decoded = json.decodeFromString(DownloadState.serializer(), encoded)
        assertEquals(state, decoded)
    }

    @Test
    fun unknownKeysAreToleratedForwardCompat() {
        val decoded = json.decodeFromString(
            DownloadState.serializer(),
            """{"url":"u","etag":"e","doneBytes":5,"totalBytes":9,"futureField":42}""",
        )
        assertEquals(5L, decoded.doneBytes)
    }

    @Test
    fun preflightAddsHeadroom() {
        // plan: weights + ~0.6x for KV/mmap
        val file = ModelCatalog.default().stockFile
        val required = requiredBytesFor(file)
        assertEquals((file.sizeBytes * 1.6).toLong(), required)
        assertTrue(required > file.sizeBytes)
    }

    @Test
    fun unknownSizeSkipsPreflight() {
        // a repo that publishes no size => preflight must not block the
        // download (the HEAD response is the authority instead)
        val unknown = com.bonsai.chat.models.ModelFile("some-file.gguf", sizeBytes = 0L)
        assertEquals(0L, requiredBytesFor(unknown))
        val known = ModelCatalog.byId(com.bonsai.chat.models.BonsaiModelId.BONSAI_9B).stockFile
        assertTrue(requiredBytesFor(known) > 0L, "verified sizes must preflight")
    }

    @Test
    fun hfResolveUrlShape() {
        val model = ModelCatalog.default()
        val url = hfResolveUrl(model, model.stockFile)
        assertEquals(
            "https://huggingface.co/prism-ml/Ternary-Bonsai-2-4B-gguf/resolve/main/Ternary-Bonsai-2-4B-Q2_0.gguf",
            url,
        )
    }

    @Test
    fun folderNameIsLowerCaseId() {
        val model = ModelCatalog.default()
        assertEquals("bonsai_4b", model.folderName)
        // layout per plan: <root>/<folder>/<file>
        val path = "/root".toPath() / model.folderName / model.stockFile.fileName
        assertTrue(path.toString().endsWith("bonsai_4b/Ternary-Bonsai-2-4B-Q2_0.gguf"))
    }
}
