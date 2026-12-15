package com.bonsai.chat.download

import com.bonsai.chat.models.BonsaiModel
import com.bonsai.chat.models.BonsaiModelId
import com.bonsai.chat.models.ModelCatalog
import com.bonsai.chat.platform.storageInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Orchestrates per-model download jobs and exposes a stable snapshot of
 * download status to the UI. Pause == coroutine cancel (`.part` survives);
 * resume re-runs the same flow which picks up from persisted state.
 */
class DownloadRepository(
    private val downloader: ModelDownloader,
    private val scope: CoroutineScope,
) {
    private val _states = MutableStateFlow<Map<BonsaiModelId, ModelState>>(emptyMap())
    val states: StateFlow<Map<BonsaiModelId, ModelState>> = _states.asStateFlow()

    private val jobs = mutableMapOf<BonsaiModelId, Job>()

    /** Reconcile on-disk files with in-memory status at app start. */
    fun reconcile(deviceRamGb: Int) {
        val snapshot = mutableMapOf<BonsaiModelId, ModelState>()
        for (model in ModelCatalog.ALL) {
            val file = downloader.fileFor(model)
            val status = when {
                deviceRamGb < model.minRamGb -> ModelStatus.TOO_LARGE_FOR_DEVICE
                downloader.isDownloaded(model, file) -> ModelStatus.READY
                downloader.hasPartial(model, file) -> ModelStatus.PAUSED
                else -> ModelStatus.NOT_DOWNLOADED
            }
            snapshot[model.id] = ModelState(model, status)
        }
        _states.update { snapshot }
    }

    /**
     * Starts (or resumes) a model download. Returns false when the disk
     * preflight rejects it; [onPreflightBlocked] lets the UI explain why.
     */
    fun start(model: BonsaiModel, onPreflightBlocked: (String) -> Unit = {}): Boolean {
        if (jobs[model.id]?.isActive == true) return true
        val file = downloader.fileFor(model)
        val needed = requiredBytesFor(file)
        if (needed > 0) {
            val free = storageInfo().freeBytes
            if (free < needed) {
                onPreflightBlocked(
                    "Need ${(needed / BYTES_PER_MB).toInt()} MB free, only " +
                        "${(free / BYTES_PER_MB).toInt()} MB available",
                )
                return false
            }
        }
        setStatus(model.id, ModelStatus.DOWNLOADING)
        jobs[model.id] = scope.launch {
            try {
                downloader.download(model, file).collect { event ->
                    when (event) {
                        is DownloadEvent.Progress,
                        is DownloadEvent.Started,
                        -> _states.update { it.withEvent(model.id, event) }

                        DownloadEvent.Verifying ->
                            _states.update { it.withEvent(model.id, event) }

                        DownloadEvent.Completed ->
                            setStatus(model.id, ModelStatus.READY, event = DownloadEvent.Completed)

                        is DownloadEvent.Failed ->
                            _states.update {
                                it.replace(model.id, ModelState(model, ModelStatus.NOT_DOWNLOADED, event))
                            }
                    }
                }
            } catch (t: kotlinx.coroutines.CancellationException) {
                setStatus(model.id, ModelStatus.PAUSED)
                throw t
            }
        }
        return true
    }

    /** Cooperative pause: cancel the job; `.part` file remains for resume. */
    fun pause(modelId: BonsaiModelId) {
        jobs[modelId]?.cancel()
        jobs.remove(modelId)
        ModelCatalog.byId(modelId).let { setStatus(it.id, ModelStatus.PAUSED) }
    }

    /** Delete partial data and reset to not-downloaded. */
    fun discard(model: BonsaiModel) {
        jobs[model.id]?.cancel()
        jobs.remove(model.id)
        downloader.discard(model, downloader.fileFor(model))
        setStatus(model.id, ModelStatus.NOT_DOWNLOADED)
    }

    fun deleteDownloaded(model: BonsaiModel) {
        jobs[model.id]?.cancel()
        jobs.remove(model.id)
        downloader.deleteDownloaded(model, downloader.fileFor(model))
        setStatus(model.id, ModelStatus.NOT_DOWNLOADED)
    }

    private fun setStatus(
        id: BonsaiModelId,
        status: ModelStatus,
        event: DownloadEvent? = null,
    ) {
        _states.update { m ->
            val model = ModelCatalog.byId(id)
            m.replace(id, ModelState(model, status, event ?: m[id]?.event))
        }
    }

    private fun Map<BonsaiModelId, ModelState>.withEvent(
        id: BonsaiModelId,
        event: DownloadEvent,
    ): Map<BonsaiModelId, ModelState> {
        val current = this[id] ?: return this
        return replace(id, current.copy(event = event))
    }

    private fun <K, V> Map<K, V>.replace(key: K, value: V): Map<K, V> =
        this + mapOf(key to value)

    companion object {
        private const val BYTES_PER_MB = 1_000_000L
    }
}
