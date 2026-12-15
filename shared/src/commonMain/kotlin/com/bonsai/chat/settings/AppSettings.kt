package com.bonsai.chat.settings

import com.bonsai.chat.models.BonsaiModelId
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
) {
    val activeModel: BonsaiModelId get() = BonsaiModelId.of(activeModelId) ?: BonsaiModelId.BONSAI_4B
    val reasoning: ReasoningLevel get() = ReasoningLevel.of(reasoningLevel)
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
