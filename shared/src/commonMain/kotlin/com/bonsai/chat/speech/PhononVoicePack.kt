package com.bonsai.chat.speech

import com.bonsai.chat.download.DownloadEvent
import com.bonsai.chat.download.ModelDownloader
import com.bonsai.chat.models.ModelFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * Phonon 31m (gradium/phonon-31m-en, Apache-2.0), the optional "natural
 * voice". Pinned to one Hugging Face commit so the hashes below stay true.
 *
 * Only the CPU checkpoint files the runtime reads are fetched (upstream
 * ptts-ffi README §2): config, tokenizer, q8 weights, default voice — about
 * 65 MB on disk rather than the repo's 230 MB. The weights hash is the LFS oid;
 * the two small JSON files were hashed at this revision.
 */
object PhononVoicePack {
    const val REPO = "gradium/phonon-31m-en"
    const val REVISION = "0a1604157a6c659480e779361a61f809451d0d49"
    const val FOLDER = "voices/phonon-31m-en"
    const val LANG = "en"

    val FILES: List<ModelFile> = listOf(
        ModelFile("config.json", 4_634L, "b5d0f88353638370d94035b7d73d7d6577c0554d78f8d7ecfd40490aae39ae85"),
        ModelFile("tokenizer.json", 277_967L, "691a00068fa7b989f2f3e5ae5daa2d1a5bb319f2d5360deafcfb19a8bb6e7936"),
        ModelFile("default-voice.safetensors", 256_136L, "dc537478eaadc1a5257fcda2e3501ab81e14c111a5d95a5838f350db2afd0f1a"),
        ModelFile("model.q8.gguf", 64_512_352L, "a7d9aad2cd6dc66473f24a08bc6d2939030ef4d751ef82349361fbef3272dbae"),
    )

    val totalBytes: Long = FILES.sumOf { it.sizeBytes }

    fun url(file: ModelFile): String = "https://huggingface.co/$REPO/resolve/$REVISION/${file.fileName}"
}

/** Lifecycle of the natural-voice checkpoint on disk. */
sealed interface VoicePackState {
    /** This build has no Phonon runtime for the platform; nothing to download. */
    data class Unsupported(val reason: String) : VoicePackState
    data object NotDownloaded : VoicePackState
    data class Downloading(val bytesDone: Long, val totalBytes: Long) : VoicePackState
    data object Ready : VoicePackState
    data class Failed(val reason: String) : VoicePackState
}

/**
 * Downloads and tracks the Phonon checkpoint through the same resumable,
 * SHA-256-verified [ModelDownloader] the GGUF models use. Files are fetched
 * one after another because they share a folder (and its resume state).
 */
class VoicePackStore(
    private val fs: FileSystem,
    rootDir: String,
    private val downloader: ModelDownloader,
    private val scope: CoroutineScope,
    /** Null when the runtime is present; otherwise why the pack is pointless. */
    private val unsupportedReason: () -> String?,
) {
    val dir: Path = rootDir.toPath() / PhononVoicePack.FOLDER

    private val _state = MutableStateFlow<VoicePackState>(VoicePackState.NotDownloaded)
    val state: StateFlow<VoicePackState> = _state.asStateFlow()

    private var job: Job? = null

    init {
        refresh()
    }

    fun isReady(): Boolean = PhononVoicePack.FILES.all { fs.exists(dir / it.fileName) }

    fun refresh() {
        if (job?.isActive == true) return
        _state.value = unsupportedReason()?.let { VoicePackState.Unsupported(it) }
            ?: if (isReady()) VoicePackState.Ready else VoicePackState.NotDownloaded
    }

    fun download() {
        if (job?.isActive == true || _state.value is VoicePackState.Unsupported) return
        job = scope.launch {
            var doneBefore = 0L
            for (file in PhononVoicePack.FILES) {
                if (fs.exists(dir / file.fileName)) {
                    doneBefore += file.sizeBytes
                    continue
                }
                var failed: String? = null
                downloader.downloadTo(PhononVoicePack.url(file), dir, file).collect { event ->
                    when (event) {
                        is DownloadEvent.Started -> publish(doneBefore)
                        is DownloadEvent.Progress -> publish(doneBefore + event.bytesDone)
                        DownloadEvent.Verifying, DownloadEvent.Completed -> publish(doneBefore + file.sizeBytes)
                        is DownloadEvent.Failed -> failed = event.reason
                    }
                }
                failed?.let {
                    _state.value = VoicePackState.Failed(it)
                    return@launch
                }
                doneBefore += file.sizeBytes
            }
            _state.value = if (isReady()) VoicePackState.Ready else VoicePackState.Failed("download incomplete")
        }
    }

    /** Pause: the current file's `.part` survives for the next [download]. */
    fun cancel() {
        job?.cancel()
        job = null
        refresh()
    }

    fun delete() {
        cancel()
        runCatching { fs.deleteRecursively(dir) }
        refresh()
    }

    private fun publish(done: Long) {
        _state.update { VoicePackState.Downloading(done, PhononVoicePack.totalBytes) }
    }
}
