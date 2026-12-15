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
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    var searchProvider: SearchProvider = NoopSearchProvider
        private set

    private var initialized = false

    fun init() {
        if (initialized) return
        initialized = true

        settingsStore = SettingsStore(fs, root)
        downloader = ModelDownloader(fs, root)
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
        chat = ChatViewModel(
            engine = engine,
            chatRepo = chatRepo,
            settingsStore = settingsStore,
            rag = rag,
            scope = scope,
            ensureModelLoaded = { ensureModelLoaded() },
        )

        downloadRepo.reconcile(com.bonsai.chat.platform.deviceRamGb())

        // memory pressure: drop the warm model; it reloads lazily on next turn
        onMemoryPressure {
            engine.cancel()
            scope.launch { runCatching { engine.unload() } }
        }
    }

    fun settings(): AppSettings = settingsStore.load()

    fun updateSettings(next: AppSettings) = settingsStore.save(next)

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
