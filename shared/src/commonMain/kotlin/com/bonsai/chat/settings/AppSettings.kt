package com.bonsai.chat.settings

import com.bonsai.chat.models.BonsaiModelId
import com.bonsai.chat.speech.VoiceMode
import com.bonsai.chat.thinking.ReasoningLevel
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toPath

@Serializable
data class AppSettings(
    val activeModelId: String = BonsaiModelId.BONSAI_4B.name,
    val reasoningLevel: String = ReasoningLevel.STANDARD.name,
    val webSearchEnabled: Boolean = false,
    val showLargeModels: Boolean = false,
    val firstLaunchDone: Boolean = false,
    /**
     * Model ids the user explicitly acknowledged as oversized for this device
     * ("Force download"). [BonsaiModelId.name] values. Without an entry here a
     * model below its `minRamGb` is reported TOO_LARGE_FOR_DEVICE on every
     * launch, which would hide a deliberately forced download.
     */
    val forceAllowedModelIds: List<String> = emptyList(),
    /**
     * Hugging Face read token, sent as `Authorization: Bearer` on the model
     * probe and download. The prism-ml Bonsai repos are gated: without a token
     * they answer 401 and nothing downloads. Stored in settings.json inside
     * app-private storage, and never sent anywhere except huggingface.co.
     */
    val hfToken: String = "",
    /**
     * Read every finished assistant reply aloud through the OS voice. Off by
     * default: audio that starts on its own is not something to surprise a user
     * with on the first turn.
     */
    val autoSpeakReplies: Boolean = false,
    /**
     * [VoiceMode] name: OS voice (default) or the downloaded Phonon natural
     * voice. Falls back to the OS voice whenever the natural one cannot speak.
     */
    val voiceMode: String = VoiceMode.OS.name,
    /**
     * The assistant master switch, read by every agent entry point through
     * `agent/AgentGate.kt`. Off by default and stays off until the user turns
     * it on in Settings: while it is false the app is the plain chat app it
     * ships as — no tool catalogue, memory block or plan state block is
     * rendered into a prompt, no plan is created or resumed, no memory is
     * written, no agent trigger is armed and no agent row reaches the briefing.
     *
     * Flipping it never touches stored data: plans, memory items, receipts,
     * grants and schedules stay on disk and become inspectable again when the
     * switch goes back on. Turning it on requests no permission and preloads
     * nothing; it takes effect on the next turn.
     */
    val agentEnabled: Boolean = false,
    /**
     * Sticky record that the user has, at least once, turned the assistant on —
     * that is, engaged with it. Set when [agentEnabled] goes true and never
     * cleared, so turning the assistant off again leaves it true.
     *
     * It exists only to decide whether the off-state line is worth showing: a
     * user who has engaged knows the assistant exists and might mistake a plain
     * answer for an agentic one, so an off turn carries the one honest line. A
     * user who has never engaged — including everyone who upgrades from a build
     * that had no assistant — is not told about a feature they never asked for
     * on every single message.
     */
    val agentEverEnabled: Boolean = false,
) {
    val activeModel: BonsaiModelId get() = BonsaiModelId.of(activeModelId) ?: BonsaiModelId.BONSAI_4B
    val reasoning: ReasoningLevel get() = ReasoningLevel.of(reasoningLevel)
    val voice: VoiceMode get() = VoiceMode.of(voiceMode)

    fun allowsOversized(id: BonsaiModelId): Boolean = forceAllowedModelIds.contains(id.name)

    /** Trimmed token, or null when none is configured. */
    val hfAuthToken: String? get() = hfToken.trim().ifBlank { null }
}

/** settings.json + conversations/ under the models root (plan: no Datastore). */
class SettingsStore(private val fs: FileSystem, private val rootDir: String) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val file = rootDir.toPath() / "settings.json"

    fun load(): AppSettings = try {
        if (fs.exists(file)) {
            json.decodeFromString(AppSettings.serializer(), fs.read(file) { readUtf8() })
        } else {
            AppSettings()
        }
    } catch (_: Throwable) {
        AppSettings()
    }

    fun save(settings: AppSettings) {
        runCatching {
            fs.createDirectories(rootDir.toPath())
            fs.write(file) { writeUtf8(json.encodeToString(AppSettings.serializer(), settings)) }
        }
    }
}
