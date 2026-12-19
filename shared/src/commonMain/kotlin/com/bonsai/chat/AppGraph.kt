package com.bonsai.chat

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.AgentModelGate
import com.bonsai.chat.agent.AgentPromptBlock
import com.bonsai.chat.agent.AgentTurn
import com.bonsai.chat.agent.contacts.ContactPickHook
import com.bonsai.chat.agent.context.ContextAssembler
import com.bonsai.chat.agent.grants.ConfirmationController
import com.bonsai.chat.agent.grants.GrantStore
import com.bonsai.chat.agent.grants.StepAuthorizer
import com.bonsai.chat.agent.voice.VoiceApprovalResolver
import com.bonsai.chat.agent.voice.VoiceForegroundGuard
import com.bonsai.chat.agent.memory.MemoryForgetHook
import com.bonsai.chat.agent.memory.MemoryPromptBlock
import com.bonsai.chat.agent.memory.MemorySaveHook
import com.bonsai.chat.agent.memory.MemoryStore
import com.bonsai.chat.agent.plan.EnginePlanningTurn
import com.bonsai.chat.agent.plan.PlanCommandRouter
import com.bonsai.chat.agent.plan.PlanOrchestrator
import com.bonsai.chat.agent.plan.PlanRoutingHook
import com.bonsai.chat.agent.plan.PlanStateBlock
import com.bonsai.chat.agent.plan.PlanStore
import com.bonsai.chat.agent.plan.PlanStatus
import com.bonsai.chat.agent.plan.renderPlanState
import com.bonsai.chat.agent.receipts.ReceiptStore
import com.bonsai.chat.agent.platform.MonotonicClock
import com.bonsai.chat.agent.platform.NotificationAction
import com.bonsai.chat.agent.platform.platformIntegrations
import com.bonsai.chat.agent.platform.platformNotifier
import com.bonsai.chat.agent.platform.platformScheduler
import com.bonsai.chat.agent.schedule.NotificationActionEntry
import com.bonsai.chat.agent.schedule.ScheduleHook
import com.bonsai.chat.agent.schedule.ScheduleService
import com.bonsai.chat.agent.schedule.ScheduleStore
import com.bonsai.chat.agent.tools.AppOpenTool
import com.bonsai.chat.agent.tools.CalendarCreateTool
import com.bonsai.chat.agent.tools.CalendarDeleteTool
import com.bonsai.chat.agent.tools.CalendarListTool
import com.bonsai.chat.agent.tools.CalendarUpdateTool
import com.bonsai.chat.agent.tools.ContactsLookupTool
import com.bonsai.chat.agent.tools.EmailComposeTool
import com.bonsai.chat.agent.tools.MapsNavigateTool
import com.bonsai.chat.agent.tools.MapsSearchTool
import com.bonsai.chat.agent.tools.PhoneDialTool
import com.bonsai.chat.agent.tools.SmsComposeTool
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.agent.tools.WhatsAppOpenChatTool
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
import com.bonsai.chat.platform.currentTimeMillis
import com.bonsai.chat.platform.modelRootDir
import com.bonsai.chat.platform.onMemoryPressure
import com.bonsai.chat.search.DuckDuckGoProvider
import com.bonsai.chat.search.NoopSearchProvider
import com.bonsai.chat.search.RagAugmentor
import com.bonsai.chat.search.SearchProvider
import com.bonsai.chat.settings.AppSettings
import com.bonsai.chat.settings.SettingsStore
import com.bonsai.chat.speech.AgentVoiceBridge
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okio.FileSystem
import okio.Path.Companion.toPath
import kotlin.time.TimeSource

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

    /**
     * The deterministic resolver for a spoken approval or denial (ticket 30). A
     * table lookup over the ADR 0005 words in both languages — never the model —
     * so a misheard phrase can never become an approval.
     */
    lateinit var voiceApprovalResolver: VoiceApprovalResolver
        private set

    /**
     * The microphone-open dispatch guard (ticket 30, ADR 0003): no tool that
     * opens another application is dispatched while a dictation is live. Exposed
     * for the orchestrator's dispatch loop to wrap each step in; [micOpen] reads
     * the voice overlay and the raw mic so the window covers the gap between a
     * transcript being taken and its turn ending.
     */
    lateinit var voiceForegroundGuard: VoiceForegroundGuard
        private set

    /**
     * Speaks a pending confirmation and drives the answer back to
     * [confirmationController] by voice (ticket 30). Behind [agentGate], so with
     * the assistant off it voices nothing and resolves nothing.
     */
    lateinit var agentVoiceBridge: AgentVoiceBridge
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
     * The single prompt builder for both the plain chat turn and the Agent Turn
     * (ticket 23). Constructed with the device's context window so every prompt
     * is assembled within a deterministic budget that can never reach the
     * ceiling that makes the engine fail hard.
     */
    lateinit var contextAssembler: ContextAssembler
        private set

    /**
     * Memory Item persistence. Reached only through [memoryHook] and
     * [memoryForgetHook], which are registered on [agentGate] — so with the
     * assistant off no memory file is ever written, and turning it off again
     * leaves what is stored untouched. Built lazily: its `init` lists the agent
     * directory and parses every memory file, a cost deferred until the
     * assistant is actually on (see `init`).
     */
    val memoryStore: MemoryStore by lazy { MemoryStore(fs, root) }

    /** The pre-turn hook that turns an explicit "remember that…" into a Memory Item. */
    val memoryHook: MemorySaveHook by lazy {
        MemorySaveHook(
            store = memoryStore,
            gate = agentGate,
            onNotice = { chat.postAgentNotice(it) },
        )
    }

    /**
     * Schedule persistence. Reached only through [scheduleService], which wraps
     * every write and every call into the platform scheduler in the gate — so
     * with the assistant off no Schedule is created, armed or fired. Built
     * lazily: its `init` lists the agent directory and parses every schedule
     * file, a cost deferred until the assistant is actually on.
     */
    val scheduleStore: ScheduleStore by lazy { ScheduleStore(fs, root) }

    /** Creates, re-arms and fires reminders; the only path to a Schedule. */
    val scheduleService: ScheduleService by lazy {
        ScheduleService(
            store = scheduleStore,
            gate = agentGate,
            scheduler = platformScheduler(),
            notifier = platformNotifier(),
        )
    }

    /** The pre-turn hook that turns an explicit "remind me at…" into an armed reminder. */
    val scheduleHook: ScheduleHook by lazy {
        ScheduleHook(
            service = scheduleService,
            onNotice = { chat.postAgentNotice(it) },
        )
    }

    /**
     * The single entry point that delivers a notification action into the
     * shared layer on both platforms. Reached only from the foreground app, so
     * with the assistant off it resolves the identifier, shows the reminder and
     * resumes nothing.
     */
    val notificationActionEntry: NotificationActionEntry by lazy {
        NotificationActionEntry(
            service = scheduleService,
            gate = agentGate,
            store = scheduleStore,
            onNotice = { chat.postAgentNotice(it) },
        )
    }

    /**
     * The pre-turn hook that turns an explicit "forget …" into a tombstone, and
     * parks the turn when the instruction matches several items. Registered on
     * [agentGate] like every other agent entry point, so an off-state turn
     * forgets nothing.
     */
    val memoryForgetHook: MemoryForgetHook by lazy {
        MemoryForgetHook(
            store = memoryStore,
            gate = agentGate,
            onNotice = { chat.postAgentNotice(it) },
        )
    }

    /**
     * The memory prompt block: the facts the assistant carries into a turn,
     * rendered from [memoryStore] through retrieval and registered on
     * [agentGate] as both a pre-turn hook (to capture the turn's text) and a
     * prompt block (to render the memory seam). With the assistant off the gate
     * runs no hook and renders no block, so nothing about the user reaches the
     * prompt and [memoryStore] is never even indexed. Built lazily for the same
     * reason the hooks are: an off-state turn never forces it.
     */
    val memoryPromptBlock: MemoryPromptBlock by lazy { MemoryPromptBlock(store = memoryStore) }

    /**
     * The pre-turn hook that resolves a parked contacts disambiguation
     * (ticket 08). The Agent Turn parks the numbered list here when a lookup
     * matched several people; the next user turn answers it, by ordinal or by
     * name. Registered on [agentGate] like every other agent entry point, so
     * an off-state turn resolves nothing. The resolved pick lives on the
     * hook's `resolved` flow — the seam a later dial hand-off consumes.
     */
    val contactPickHook: ContactPickHook by lazy {
        ContactPickHook(
            gate = agentGate,
            onNotice = { chat.postAgentNotice(it) },
        )
    }

    /**
     * The immutable set of tools the assistant may invoke, built once here and
     * never mutated afterwards: what the model is shown and what a Tool Call may
     * resolve to is a fixed set for the lifetime of the process. Adding a tool
     * later is one more entry in the list this is constructed from — the
     * confirmation, retry, background and verifiability rules are read from the
     * tool, so nothing else in the graph changes.
     */
    lateinit var toolRegistry: ToolRegistry
        private set

    /**
     * Grant persistence: the authorisations the user has given, in one
     * user-inspectable file (`agent/grants.json`) with atomic writes and an
     * in-memory index. Reached only through [stepAuthorizer] and the permissions
     * screen; a Grant is created only by an explicit user action, so with the
     * assistant off nothing new is ever written here. Built lazily: its `init`
     * lists the agent directory and parses the grants file, a cost deferred until
     * the permissions screen is opened or the assistant is on.
     */
    val grantStore: GrantStore by lazy { GrantStore(fs, root) }

    /**
     * The bridge between a dispatch that must wait for a human and the card that
     * asks them. Observed by the chat screen; a tap reports back through
     * [ConfirmationController.decide].
     */
    lateinit var confirmationController: ConfirmationController
        private set

    /**
     * The dispatch-time authorisation decision point (ADR 0005): consults the
     * Grant store, shows the confirmation card when the tool's policy requires
     * it, and records a Grant only on an explicit user approval. Wired into
     * [agentTurn]; the whole turn already runs inside [agentGate], so an
     * off-state turn reaches no card and creates no Grant. Built lazily with the
     * turn, so it forces [grantStore] only when the assistant is on.
     */
    val stepAuthorizer: StepAuthorizer by lazy {
        StepAuthorizer(
            store = grantStore,
            confirmations = confirmationController,
            gate = agentGate,
        )
    }

    /**
     * The Agent Turn: a bounded read-then-act loop whose every round is one
     * inference call that may ask for exactly one tool, one strict parse, at most
     * one dispatch. Reached only through [agentGate], so
     * with the assistant off no catalogue is rendered and no tool runs. Built
     * lazily through the provider handed to [chat]: an off-state turn never
     * forces it, so it never forces [stepAuthorizer] or [grantStore].
     */
    val agentTurn: AgentTurn by lazy {
        val monotonicStart = TimeSource.Monotonic.markNow()
        AgentTurn(
            engine = engine,
            registry = toolRegistry,
            gate = agentGate,
            integrations = platformIntegrations(),
            clock = MonotonicClock { monotonicStart.elapsedNow().inWholeMilliseconds },
            // ADR 0001: model gating is enforced where the agent path is
            // entered, not only documented.
            modelAllowsAgentPath = { AgentModelGate.allows(settingsStore.load().activeModel) },
            // ADR 0005: an externally visible step is authorised — and a once
            // Grant consumed at settle — through the confirmation card.
            authorizer = stepAuthorizer,
            // Ticket 23: the single prompt builder with deterministic budget
            // enforcement and halve-and-retry on context overflow.
            contextAssembler = contextAssembler,
            // Ticket 08: an ambiguous contacts lookup parks its numbered,
            // language-neutral pick list with the hook; the next user turn
            // answers it through the gate-registered pre-turn hook below.
            onContactPick = { pick -> contactPickHook.park(pick) },
        )
    }

    /**
     * Plan persistence (ticket 16): one file per Plan under `agent/plans/`,
     * written atomically with an in-memory index and corrupt files quarantined —
     * the same idiom as [memoryStore] and [scheduleStore]. Built lazily and
     * reached only through [planOrchestrator], which is itself gated, so with the
     * assistant off nothing is created, resumed, dispatched or reported and the
     * persisted plans are read-only.
     */
    val planStore: PlanStore by lazy { PlanStore(fs, root) }

    /**
     * Action-receipt persistence (ticket 17): one file per receipt under
     * `agent/receipts/<idempotencyKey>.json`, written atomically with an
     * in-memory index and corrupt files quarantined — the same idiom as
     * [planStore]. Built lazily and reached only through [planOrchestrator],
     * which is gated, so with the assistant off no receipt is written and
     * nothing is dispatched. Pruned at startup in the gated reconcile below.
     */
    val receiptStore: ReceiptStore by lazy { ReceiptStore(fs, root) { currentTimeMillis() } }

    /**
     * The plan engine (ticket 16): turns one multi-app objective into an ordered
     * [com.bonsai.chat.agent.plan.Plan], dispatches its steps strictly
     * sequentially through the same tools the single-tool turn uses, and returns
     * a report generated from the persisted records — never from a summarising
     * model turn. Every entry point ([PlanOrchestrator.run],
     * [PlanOrchestrator.cancelActive]) runs inside [agentGate] and re-checks the
     * model gate, so the 2B stays out of planning entirely and an off-state turn
     * reaches no dispatch.
     */
    val planOrchestrator: PlanOrchestrator by lazy {
        val monotonicStart = TimeSource.Monotonic.markNow()
        PlanOrchestrator(
            storeProvider = { planStore },
            registry = toolRegistry,
            gate = agentGate,
            integrations = platformIntegrations(),
            clock = MonotonicClock { monotonicStart.elapsedNow().inWholeMilliseconds },
            confirmations = confirmationController,
            // One planning Agent Turn produces the whole step list; it renders its
            // own plan state through the assembler's seam so the budget applies.
            planningTurn = EnginePlanningTurn(
                engine = engine,
                contextAssembler = contextAssembler,
                registry = toolRegistry,
                planState = { renderPlanState(planOrchestrator.activePlan.value) },
            ),
            // ADR 0001: the model gate is a property of this entry point too.
            modelAllowsAgentPath = { AgentModelGate.allows(settingsStore.load().activeModel) },
            // Ticket 17: write-ahead receipts, so a side-effecting step is never
            // performed twice and an interrupted one is never guessed about.
            receiptStoreProvider = { receiptStore },
        )
    }

    /**
     * Routes a turn that looks like it spans more than one action to
     * [planOrchestrator] and reports whether the plan path claimed it. Handed to
     * [chat] through `planRouterProvider` and driven as an explicit result-bearing
     * step, so a claim suppresses the single-tool and plain paths — one message
     * dispatches exactly once. Lazy, so an off-state turn forces no plan store and
     * creates no plan. The multi-step cue is the conservative seam tickets
     * 19/27/28 refine.
     */
    val planRoutingHook: PlanRoutingHook by lazy {
        PlanRoutingHook(orchestrator = planOrchestrator)
    }

    /**
     * Answers an explicit Plan Command — continue / status / outcome / cancel /
     * skip, or an answer to a parked clarification — from the persisted execution
     * records (ticket 19). Handed to [chat] through `planCommandRouterProvider`
     * and driven as an explicit result-bearing step **before** [planRoutingHook],
     * so a command about an existing plan is never mistaken for a new objective
     * and never waits on the inference permit. A memory command outranks it (the
     * router's default precedence check defers to the memory parser), and an
     * unresolved command falls through. Lazy, so an off-state turn forces no plan
     * store and creates no plan.
     */
    val planCommandRouter: PlanCommandRouter by lazy {
        PlanCommandRouter(orchestrator = planOrchestrator)
    }

    private lateinit var naturalTts: PhononTtsEngine
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val notificationAuthorizedState = MutableStateFlow(false)

    /**
     * Whether notifications are currently authorized. Observed by the settings
     * row so the Android runtime-permission result — which arrives through the
     * Activity launcher callback rather than inline — still updates the UI.
     */
    val notificationAuthorized: StateFlow<Boolean> = notificationAuthorizedState.asStateFlow()

    var searchProvider: SearchProvider = NoopSearchProvider
        private set

    private var initialized = false

    /**
     * Whether [init] has finished wiring the foreground graph. A background
     * receiver reads this to decide between reusing the live composition root —
     * so a snooze applied from a notification and the foreground service share
     * one index over the same files — and building the minimum standalone graph
     * it needs when the process started without an Activity (see
     * `agent/schedule/ScheduleBackground.kt`).
     */
    val isInitialized: Boolean get() = initialized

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
        // The Context Assembler is constructed with the device's context window
        // (the same value ensureModelLoaded will request), so every prompt is
        // assembled within a deterministic budget from the first turn.
        contextAssembler = ContextAssembler(
            contextWindow = if (com.bonsai.chat.platform.deviceRamGb() >= 8) 8192 else 4096,
        )
        // The registry is built once, before anything that could dispatch: the
        // catalogue the model is shown and the set a Tool Call may resolve to are
        // the same fixed list. Building it reads no directory, so it is not part
        // of the deferred agent index cost.
        toolRegistry = ToolRegistry(
            listOf(
                MapsSearchTool(),
                ContactsLookupTool(),
                CalendarListTool(),
                // The three verified calendar writes (tickets 14–15). Registered
                // here so the catalogue picks them up automatically; their
                // confirmation, retry, background and verifiability rules are
                // data on each tool, and the VERIFIED / COMPLETED / FAILED split
                // is what each tool's read-back sets on ToolResult.verified.
                CalendarCreateTool(),
                CalendarUpdateTool(),
                CalendarDeleteTool(),
                // The three unverifiable external hand-offs (tickets 11–13).
                // Registered here so the catalogue picks them up automatically;
                // their confirmation, retry, background and verifiability rules
                // are data on each tool, not branches in the orchestrator.
                PhoneDialTool(),
                WhatsAppOpenChatTool(),
                AppOpenTool(),
                SmsComposeTool(),
                EmailComposeTool(),
                MapsNavigateTool(),
            ),
        )
        // The card bridge is a plain StateFlow with no store behind it, so it is
        // cheap to build eagerly; the chat screen observes it from first render.
        confirmationController = ConfirmationController()
        // The memory, grant and schedule stores — each of which lists a directory
        // and parses every file in its `init` — are NOT built here. They are lazy
        // properties below, reached only through the gate (an on-state turn, the
        // permissions screen, or a schedule service start), so a user who keeps
        // the assistant off never pays the indexing cost on a cold start.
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
            // A provider, not the instance: the Agent Turn (and the grant store
            // it authorizes through) is built on first use, which only an
            // on-state turn triggers, so an off assistant never indexes.
            agentTurnProvider = { agentTurn },
            // The plan-command router runs before the plan-creation router and
            // answers an explicit continue / status / outcome / cancel / skip — or
            // an answer to a parked clarification — from the persisted records,
            // with no model turn and no wait on the inference permit. A provider
            // (not the instance) so an off-state turn never forces the plan store.
            planCommandRouterProvider = { planCommandRouter },
            // The plan router is the first path a turn takes, driven by the view
            // model as an explicit result-bearing step rather than a fire-and-forget
            // pre-turn hook, so a plan that claims the turn suppresses the
            // single-tool and plain paths: one message dispatches exactly once.
            // A provider (not the instance) so an off-state turn never forces the
            // plan store or the orchestrator behind it.
            planRouterProvider = { planRoutingHook },
            // The single prompt builder (ticket 23): every prompt is assembled
            // through it with deterministic budget enforcement.
            contextAssembler = contextAssembler,
        )
        // The pre-turn hooks are registered as lazy wrappers rather than as the
        // hook instances. The gate invokes a wrapper only on an on-state turn,
        // and only then does the wrapper force the underlying hook — and through
        // it the memory / schedule store it needs. So registering them costs
        // nothing at cold start, an off-state turn reaches no parser and writes
        // no file, and the store behind a hook is built the first time the
        // assistant is actually on. Registration order is preserved: a save
        // instruction is claimed by the memory hook, a forget instruction by the
        // forget hook, a reminder by the schedule hook.
        agentGate.registerPreTurnHook { text -> memoryHook.onUserTurn(text) }
        agentGate.registerPreTurnHook { text -> memoryForgetHook.onUserTurn(text) }
        agentGate.registerPreTurnHook { text -> scheduleHook.onUserTurn(text) }
        agentGate.registerPreTurnHook { text -> contactPickHook.onUserTurn(text) }
        // The memory block is reached the same lazy way: the pre-turn pass
        // captures the turn's text so retrieval ranks against it, and the
        // prompt-block pass renders the memory seam the Agent Turn routes it to.
        // Both are wrappers, so an off-state turn forces neither the block nor
        // the memory store behind it, and the gate renders no block while off.
        agentGate.registerPreTurnHook { text -> memoryPromptBlock.onUserTurn(text) }
        agentGate.registerPromptBlock(
            object : AgentPromptBlock {
                override val id: String = MemoryPromptBlock.ID
                override suspend fun render(): String? = memoryPromptBlock.render()
            },
        )
        // The plan router is NOT a pre-turn hook. It is driven by ChatViewModel as
        // an explicit result-bearing step (see planRouterProvider above), so a plan
        // that claims the turn suppresses the single-tool and plain paths instead of
        // running them anyway. Registering it here as a fire-and-forget hook was the
        // double-dispatch defect: its result was discarded and the turn continued.
        // The plan-state prompt block goes through the gate's block seam, so it is
        // rendered once per on-state turn and handed to the Context Assembler's
        // plan-state allocation — the budget still applies and an off-state turn
        // renders no block. The lambda reads the active plan fresh each render.
        agentGate.registerPromptBlock(PlanStateBlock { planOrchestrator.activePlan.value })
        // Reconcile reminders and seed the notification-authorization state —
        // but only when the assistant is already on. Both passes are gated, so
        // running them while off would arm nothing and only force the schedule
        // store to index for no reason. When the user turns the assistant on
        // later, setAgentEnabled(true) starts them, so enabling still takes
        // effect with no restart and no migration.
        if (agentGate.isEnabled) {
            startScheduleServices()
            // Ticket 17: bound the receipt directory at startup, through the gate.
            // A receipt is pruned only once it is SETTLED, older than the 90-day
            // retention, and its own plan has reached a terminal status — a receipt
            // still in the crash window (DISPATCHED) is never touched, and neither
            // is one whose plan could still be resumed.
            receiptStore.prune { planId ->
                when (planStore.find(planId)?.status) {
                    PlanStatus.COMPLETED, PlanStatus.FAILED, PlanStatus.CANCELLED -> true
                    else -> false
                }
            }
            // Ticket 18: resume the most recent unfinished plan from its first
            // unsettled step, through the gate. A step the crash left in the
            // window is reconciled to UNKNOWN and parked for the user rather than
            // re-dispatched, and a settled step's tool is never called again. This
            // block is only reached with the assistant on, so with the gate off a
            // persisted plan stays read-only and nothing is resumed.
            scope.launch { runCatching { planOrchestrator.resumeActive() } }
        }
        session = VoiceSession(
            speech = speech,
            send = { text ->
                // A spoken approval answers a pending confirmation instead of
                // starting a chat turn: the bridge reaches the confirmation
                // controller's decide, the exact entry point a tap uses, and
                // only when the gate is on and a card is actually waiting. Any
                // other transcript falls through to the ordinary send below.
                if (agentVoiceBridge.tryResolveSpoken(text)) {
                    true
                } else if (activeModelReady()) {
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
        // Ticket 30 voice interaction. The resolver and the guard are pure and
        // cheap; the bridge watches the confirmation card the controller already
        // publishes eagerly, so none of this forces the lazy plan or grant stores
        // and an off assistant still indexes nothing. The guard's mic read spans
        // the overlay and the raw mic so a plan dispatched from a just-taken
        // transcript does not switch apps out from under an open dictation.
        voiceApprovalResolver = VoiceApprovalResolver()
        voiceForegroundGuard = VoiceForegroundGuard { voice.isOpen || speech.isListening.value }
        agentVoiceBridge = AgentVoiceBridge(
            speech = speech,
            confirmations = confirmationController,
            gate = agentGate,
            resolver = voiceApprovalResolver,
            voiceEngaged = { voice.isOpen },
            scope = scope,
        ).also { it.start() }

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
     * The assistant switch. Turning it on also records the sticky
     * [AppSettings.agentEverEnabled] engagement flag, which is what decides
     * whether an off-state turn later carries the one honest line — a user who
     * never engaged is never told about the assistant on every message. It
     * writes those booleans and nothing else: no model is preloaded, no
     * permission is requested, and no stored plan, memory item, receipt, grant
     * or schedule is touched — they stay on disk and become reachable again when
     * the switch goes back on.
     *
     * Enabling starts the schedule services and, through them, forces the lazily
     * built stores, so the change takes effect on the next turn with no restart
     * and no migration. The gate reads settings live; the chat view model is
     * refreshed here so the single settings write is visible at once and no
     * second, stale write is needed at the call site.
     */
    fun setAgentEnabled(enabled: Boolean) {
        val current = settings()
        if (current.agentEnabled == enabled) return
        updateSettings(
            current.copy(
                agentEnabled = enabled,
                // Sticky: set the moment the user first engages, never cleared.
                agentEverEnabled = current.agentEverEnabled || enabled,
            ),
        )
        chat.refreshSettings()
        // Arming reminders and seeding the notification state only make sense
        // with the assistant on; both passes are gated regardless.
        if (enabled) startScheduleServices()
    }

    /**
     * Starts the schedule work that must run whenever the assistant is on:
     * re-arming every persisted reminder (a reboot or a package replace wipes
     * the alarms the platform was holding, and a process start is the first
     * moment this graph exists again) and seeding the notification-authorization
     * state so the settings row shows the truth on first render — a pure query,
     * never a request. Both passes are gated and both force the lazily built
     * [scheduleService], so this is only ever called with the assistant on: at
     * [init] when it is already on, and again the moment the user turns it on. A
     * user who keeps the assistant off never triggers it and never pays the
     * schedule index cost on a cold start.
     */
    private fun startScheduleServices() {
        scope.launch { scheduleService.rearmAll() }
        scope.launch {
            notificationAuthorizedState.value =
                runCatching { scheduleService.isNotificationAuthorized() }.getOrDefault(false)
        }
    }

    /**
     * Delivers one notification action into the shared layer. Called from the
     * foreground entry point on each platform — the Android activity forwards an
     * intent extra here, and the iOS bridge forwards a delegate callback here.
     * Nothing resumes while the assistant is off: the entry point resolves the
     * identifier, shows the reminder and takes no agent action.
     */
    fun deliverNotificationAction(scheduleId: String, action: NotificationAction) {
        if (!initialized) return
        scope.launch { runCatching { notificationActionEntry.deliver(scheduleId, action) } }
    }

    /**
     * Requests notification authorization from a deliberate foreground action
     * only — never from a background trigger and never as a side effect of
     * arming. It is gated: with the assistant off nothing is requested. Returns
     * whether notifications are authorized after the request.
     */
    suspend fun requestNotificationAuthorization(): Boolean {
        if (!initialized) return false
        val granted = scheduleService.requestNotificationAuthorization()
        notificationAuthorizedState.value = granted
        return granted
    }

    /**
     * Reports the result of the Android runtime notification-permission dialog.
     * The dialog is launched by the Activity and resolves asynchronously, so the
     * result lands here rather than inline; iOS resolves inline and never calls
     * this.
     */
    fun onNotificationPermissionResult(granted: Boolean) {
        notificationAuthorizedState.value = granted
    }

    /** Whether notifications are currently authorized. A pure query, no request. */
    suspend fun isNotificationAuthorized(): Boolean {
        if (!initialized) return false
        return scheduleService.isNotificationAuthorized()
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
