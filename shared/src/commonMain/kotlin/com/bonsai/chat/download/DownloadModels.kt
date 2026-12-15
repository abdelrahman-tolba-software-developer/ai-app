package com.bonsai.chat.download

import com.bonsai.chat.models.BonsaiModel
import com.bonsai.chat.models.ModelFile
import kotlinx.serialization.Serializable

/** Events surfaced by [ModelDownloader.download] to the UI layer. */
sealed interface DownloadEvent {
    data class Started(val totalBytes: Long) : DownloadEvent
    data class Progress(
        val bytesDone: Long,
        val totalBytes: Long,
        val bytesPerSec: Long,
        val etaSeconds: Long,
    ) : DownloadEvent

    data object Verifying : DownloadEvent
    data object Completed : DownloadEvent
    data class Failed(val reason: String, val retryable: Boolean) : DownloadEvent
}

/**
 * Persisted resume state for one file (download.state.json next to the
 * .part file). A resume is only honoured while the live ETag still matches
 * [etag]; otherwise the download restarts.
 */
@Serializable
data class DownloadState(
    val url: String,
    val etag: String = "",
    val doneBytes: Long = 0,
    val totalBytes: Long = 0,
    val sha256: String = "",
    val completedAtMs: Long = 0,
)

enum class ModelStatus {
    NOT_DOWNLOADED,
    DOWNLOADING,
    PAUSED,
    READY,
    CORRUPT,
    TOO_LARGE_FOR_DEVICE,
}

data class ModelState(
    val model: BonsaiModel,
    val status: ModelStatus = ModelStatus.NOT_DOWNLOADED,
    val event: DownloadEvent? = null,
)

/** Disk preflight: weights + ~0.6x headroom for KV/compute buffers. */
fun requiredBytesFor(file: ModelFile): Long =
    if (file.sizeBytes <= 0) 0L // unknown size: preflight skipped (verified via HEAD)
    else (file.sizeBytes * 1.6).toLong()

fun hfResolveUrl(model: BonsaiModel, file: ModelFile): String =
    "https://huggingface.co/${model.hfRepo}/resolve/main/${file.fileName}"
