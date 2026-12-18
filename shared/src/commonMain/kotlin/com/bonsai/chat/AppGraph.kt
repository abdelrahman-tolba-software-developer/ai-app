package com.bonsai.chat

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.memory.MemorySaveHook
import com.bonsai.chat.agent.memory.MemoryStore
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
import com.bonsai.chat.speech.PhononTtsEngine
import com.bonsai.chat.speech.SpeechController
import com.bonsai.chat.speech.VoiceMode
import com.bonsai.chat.speech.VoicePackStore
import com.bonsai.chat.speech.VoiceRouter
import com.bonsai.chat.speech.VoiceSession
import com.bonsai.chat.speech.platformPhonon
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

    /** Hands-free loop behind the full-screen voice overlay. */
    lateinit var voice: VoiceSession
        private set

    /** The optional Phonon checkpoint on disk. */
    lateinit var voicePack: VoicePackStore
        private set

    /**
     * The assistant switch and the single decision point for the agent surface.
     * Reads settings live, so a switch flipped in Settings applies to the next
     * turn. Later agent tickets register their prompt blocks, pre-turn hooks and
     * wrapped entry points on this object rather than reading the flag directly.
     */
    lateinit var agentGate: AgentGate
        private set

    /**
     * Memory Item persistence. Reached only through [MemorySaveHook], which is
     * registered on [agentGate] — so with the assistant off no memory file is
     * ever written, and turning it off again leaves what is stored untouched.
     */
    lateinit var memoryStore: MemoryStore
        private set

    /** The pre-turn hook that turns an explicit "remember that…" into a Memory Item. */
    lateinit var memoryHook: MemorySaveHook
        private set

    private lateinit var naturalTts: PhononTtsEngine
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
        // The agent gate is constructed before anything that could reach the
        // agent surface, so every later ticket has exactly one place to hook in.
        agentGate = AgentGate { settingsStore.load() }
        memoryStore = MemoryStore(fs, root)
        // provider client is created lazily per platform; Noop until the
        // user enables web search (avoids an idle HTTP engine)
        searchProvider = if (settingsStore.load().webSearchEnabled) {
            DuckDuckGoProvider()
        } else {
            NoopSearchProvider
        }

        val rag = RagAugmentor(searchProvider)
        val phonon = platformPhonon()
        voicePack = VoicePackStore(fs, root, downloader, scope) { phonon.unavailableReason() }
        naturalTts = PhononTtsEngine(phonon, { voicePack.dir.toString() }, scope)
        // Late-bound: the router reports fallbacks through the controller it
        // is handed to, so the notice lands where the user is looking.
        var fallbackNotice: (String) -> Unit = {}
        val tts = VoiceRouter(
            os = platformTts(),
            natural = naturalTts,
            useNatural = { settings().voice == VoiceMode.NATURAL && voicePack.isReady() },
            onFallback = { fallbackNotice(it) },
        )
        speech = SpeechController(tts, platformStt(), scope).apply {
            autoSpeak = settingsStore.load().autoSpeakReplies
        }
        fallbackNotice = { speech.postNotice(it) }
        lateinit var session: VoiceSession
        chat = ChatViewModel(
            engine = engine,
            chatRepo = chatRepo,
            settingsStore = settingsStore,
            rag = rag,
            scope = scope,
            ensureModelLoaded = { ensureModelLoaded() },
            // A new turn or a Stop press must not talk over the model.
            onAudioInterrupt = { if (!session.isOpen) speech.stopSpeaking() },
            // voice mode reads its own replies; auto-speak covers typed turns
            onAnswerReady = { if (!session.isOpen) speech.speakReply(it) },
            onTurnFinished = {
                session.onTurnEnded(it)
                // honour a memory warning (or a model switch) that had to wait
                onTurnSettled()
            },
            agentGate = agentGate,
        )
        // The memory hook is registered on the gate, which is the only way it
        // runs: an off-state turn reaches no parser and writes no file.
        memoryHook = MemorySaveHook(
            store = memoryStore,
            gate = agentGate,
            onNotice = { chat.postAgentNotice(it) },
        )
        agentGate.registerPreTurnHook(memoryHook)
        session = VoiceSession(
            speech = speech,
            send = { text ->
                if (activeModelReady()) {
                    chat.send(text)
                    true
                } else {
                    speech.postNotice("Download a model first — voice needs it to answer.")
                    false
                }
            },
            stopGeneration = { chat.stopGeneration() },
        )
        voice = session

        downloadRepo.reconcile(
            com.bonsai.chat.platform.deviceRamGb(),
            settingsStore.load().forceAllowedModelIds.toSet(),
        )

        // memory pressure: drop the warm model; it reloads lazily on next turn.
        // The natural voice goes first — it is the cheaper one to reload.
        // A turn already in flight is left alone: evicting underneath it ends
        // the reply with "no model loaded" instead of an answer.
        onMemoryPressure {
            naturalTts.trimMemory()
            if (!engineIdle()) {
                pendingEviction = true
            } else {
                evictEngine()
            }
        }
    }

    /** The id of the model currently warm in the engine, null when unloaded. */
    private var loadedModelId: String? = null

    /** A memory warning that arrived mid-turn; evict as soon as the turn ends. */
    private var pendingEviction = false

    /** True when no turn is streaming and voice mode is not holding the engine. */
    private fun engineIdle(): Boolean {
        if (!initialized) return true
        return !chat.state.value.isGenerating && !voice.isOpen
    }

    /** Drop the warm weights, forgetting which model they were. */
    private fun evictEngine() {
        pendingEviction = false
        if (loadedModelId == null && !engine.isLoaded) return
        engine.cancel()
        loadedModelId = null
        scope.launch { runCatching { engine.unload() } }
    }

    /** Run the eviction a memory warning asked for once the turn is over. */
    fun onTurnSettled() {
        if (pendingEviction && engineIdle()) evictEngine()
    }

    fun settings(): AppSettings = settingsStore.load()

    /**
     * Cut voice output and close the microphone when the app leaves the
     * foreground. Called from MainActivity.onStop and the iOS
     * didEnterBackgroundNotification, because neither a reply still being read
     * nor an open mic belongs to a screen the user has left.
     */
    fun releaseSpeech() {
        if (!initialized) return
        voice.close()
        speech.release()
        naturalTts.trimMemory()
    }

    fun updateSettings(next: AppSettings) {
        val prev = settingsStore.load()
        settingsStore.save(next)
        // The downloader reads the token per request, so saving it here is what
        // makes the next Retry of a gated model succeed without relaunching.
        downloader.authToken = next.hfToken
        // Turning auto-speak off must also silence a reply already playing,
        // or the switch looks like it did nothing until the text finishes.
        if (!next.autoSpeakReplies && speech.isSpeaking.value) speech.stopSpeaking()
        speech.autoSpeak = next.autoSpeakReplies
        // Switching model has to drop the warm weights straight away: a turn
        // started before the next lazy load would otherwise answer with the
        // model the user just switched away from.
        if (next.activeModelId != prev.activeModelId) {
            if (engineIdle()) evictEngine() else pendingEviction = true
        }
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

    /** True when the user has turned the assistant on. Off until they do. */
    fun agentEnabled(): Boolean = agentGate.isEnabled

    /**
     * The assistant switch. It writes one boolean and nothing else: no service
     * is constructed, no model is preloaded, no permission is requested, and no
     * stored plan, memory item, receipt, grant or schedule is touched — they
     * stay on disk and become reachable again when the switch goes back on.
     * The gate reads settings live, so the change applies to the next turn.
     */
    fun setAgentEnabled(enabled: Boolean) {
        val current = settings()
        if (current.agentEnabled == enabled) return
        updateSettings(current.copy(agentEnabled = enabled))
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
        if (engine.isLoaded && loadedModelId == model.id.name) return
        // A different model is warm: its weights are the wrong ones, so drop
        // them first. Loading over the top would keep answering with the old model.
        if (engine.isLoaded) {
            engine.cancel()
            loadedModelId = null
            runCatching { engine.unload() }
        }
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
        loadedModelId = model.id.name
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
