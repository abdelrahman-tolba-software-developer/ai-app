package com.bonsai.chat

import com.bonsai.chat.chat.ChatRepository
import com.bonsai.chat.chat.ChatViewModel
import com.bonsai.chat.download.DownloadRepository
import com.bonsai.chat.download.ModelDownloader
import com.bonsai.chat.engine.LlmEngine
import com.bonsai.chat.engine.LlamaLlmEngine
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.models.BonsaiModel
import com.bonsai.chat.models.ModelCatalog
import com.bonsai.chat.platform.isNetworkUnmetered
import com.bonsai.chat.platform.modelRootDir
import com.bonsai.chat.platform.onMemoryPressure
import com.bonsai.chat.search.DuckDuckGoProvider
import com.bonsai.chat.search.NoopSearchProvider
import com.bonsai.chat.search.RagAugmentor
import com.bonsai.chat.search.SearchProvider
import com.bonsai.chat.settings.AppSettings
import com.bonsai.chat.settings.SettingsStore
import com.bonsai.chat.speech.SpeechController
import com.bonsai.chat.speech.platformStt
import com.bonsai.chat.speech.platformTts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okio.FileSystem
import okio.Path.Companion.toPath

/**
 * Hand-wired dependency graph (plan: no DI framework). Initialize once per
 * platform entry point, then observe [AppGraph] state from the UI.
 */
object AppGraph {

    private val fs: FileSystem = FileSystem.SYSTEM
    private val root: String get() = modelRootDir()

    lateinit var settingsStore: SettingsStore
        private set
    lateinit var downloader: ModelDownloader
        private set
    lateinit var downloadRepo: DownloadRepository
        private set
    lateinit var chatRepo: ChatRepository
        private set
    lateinit var engine: LlmEngine
        private set
    lateinit var chat: ChatViewModel
        private set

    /** OS speech engines and the rules for using them together. */
    lateinit var speech: SpeechController
        private set
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    var searchProvider: SearchProvider = NoopSearchProvider
        private set

    private var initialized = false

    fun init() {
        if (initialized) return
        initialized = true

        settingsStore = SettingsStore(fs, root)
        downloader = ModelDownloader(fs, root)
        downloader.authToken = settingsStore.load().hfToken
        downloadRepo = DownloadRepository(downloader, scope)
        chatRepo = ChatRepository(fs, root)
        engine = LlamaLlmEngine()
        // provider client is created lazily per platform; Noop until the
        // user enables web search (avoids an idle HTTP engine)
        searchProvider = if (settingsStore.load().webSearchEnabled) {
            DuckDuckGoProvider()
        } else {
            NoopSearchProvider
        }

        val rag = RagAugmentor(searchProvider)
        speech = SpeechController(platformTts(), platformStt(), scope).apply {
            autoSpeak = settingsStore.load().autoSpeakReplies
        }
        chat = ChatViewModel(
            engine = engine,
            chatRepo = chatRepo,
            settingsStore = settingsStore,
            rag = rag,
            scope = scope,
            ensureModelLoaded = { ensureModelLoaded() },
            // A new turn or a Stop press must not talk over the model.
            onAudioInterrupt = { speech.stopSpeaking() },
            onAnswerReady = { speech.speakReply(it) },
        )

        downloadRepo.reconcile(
            com.bonsai.chat.platform.deviceRamGb(),
            settingsStore.load().forceAllowedModelIds.toSet(),
        )

        // memory pressure: drop the warm model; it reloads lazily on next turn
        onMemoryPressure {
            engine.cancel()
            scope.launch { runCatching { engine.unload() } }
        }
    }

    fun settings(): AppSettings = settingsStore.load()

    /**
     * Cut voice output and close the microphone when the app leaves the
     * foreground. Called from MainActivity.onStop and the iOS
     * didEnterBackgroundNotification, because neither a reply still being read
     * nor an open mic belongs to a screen the user has left.
     */
    fun releaseSpeech() {
        if (initialized) speech.release()
    }

    fun updateSettings(next: AppSettings) {
        settingsStore.save(next)
        // The downloader reads the token per request, so saving it here is what
        // makes the next Retry of a gated model succeed without relaunching.
        downloader.authToken = next.hfToken
        // Turning auto-speak off must also silence a reply already playing,
        // or the switch looks like it did nothing until the text finishes.
        if (!next.autoSpeakReplies && speech.isSpeaking.value) speech.stopSpeaking()
        speech.autoSpeak = next.autoSpeakReplies
    }

    /**
     * Record the user's acknowledgement that [model] is oversized for this
     * device, then refresh the reconciled statuses so the picker stops gating
     * it. Pair with `downloadRepo.start(model)` from a Force download button.
     */
    fun allowOversized(model: BonsaiModel) {
        val s = settings()
        if (!s.allowsOversized(model.id)) {
            updateSettings(
                s.copy(forceAllowedModelIds = (s.forceAllowedModelIds + model.id.name).distinct()),
            )
        }
        downloadRepo.reconcile(
            com.bonsai.chat.platform.deviceRamGb(),
            settings().forceAllowedModelIds.toSet(),
        )
    }

    /** Global web-search switch (requirement #3). */
    fun setSearchEnabled(enabled: Boolean) {
        if (enabled && searchProvider !is DuckDuckGoProvider) {
            searchProvider = DuckDuckGoProvider()
        } else if (!enabled) {
            searchProvider = NoopSearchProvider
        }
        chat.updateRag(RagAugmentor(searchProvider))
        updateSettings(settings().copy(webSearchEnabled = enabled))
    }

    /** True when the active model weights exist on disk. */
    fun activeModelReady(): Boolean {
        val model = activeModel()
        return downloader.isDownloaded(model, downloader.fileFor(model))
    }

    fun activeModel(): BonsaiModel = ModelCatalog.byId(settings().activeModel)

    /**
     * Lazily load the active model into memory before the first turn
     * (keeps the app usable if the user backgrounds it mid-generation).
     */
    suspend fun ensureModelLoaded(model: BonsaiModel = activeModel()) {
        if (engine.isLoaded) return
        val file = downloader.fileFor(model)
        val path = downloader.downloadedPath(model, file)
        if (!fs.exists(path.toPath())) {
            throw IllegalStateException("model ${model.displayName} is not downloaded")
        }
        val config = ModelConfig(
            contextTokens = if (com.bonsai.chat.platform.deviceRamGb() >= 8) 8192 else 4096,
            gpuLayers = platformGpuLayers(),
            flashAttention = true,
            quantizedKvCache = platformQuantizedKv(),
        )
        engine.loadModel(path, config)
    }

    /** First launch: auto-start the recommended download on an unmetered net. */
    fun firstLaunchAutoStart(): Boolean {
        val s = settings()
        if (s.firstLaunchDone) return false
        val recommended = ModelCatalog.recommendedFor(com.bonsai.chat.platform.deviceRamGb())
        // auto-start download unless metered network (plan: warn + confirm)
        return if (isNetworkUnmetered()) {
            downloadRepo.start(recommended)
            updateSettings(s.copy(firstLaunchDone = true))
            true
        } else {
            false
        }
    }
}

/** iOS Metal offloads every layer; Android stock build runs CPU. */
internal expect fun platformGpuLayers(): Int

/** q8_0 KV is safe on Metal; keep f16 on Android CPU until the fork lands. */
internal expect fun platformQuantizedKv(): Boolean
