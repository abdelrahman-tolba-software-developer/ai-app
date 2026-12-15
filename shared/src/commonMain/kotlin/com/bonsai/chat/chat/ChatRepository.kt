package com.bonsai.chat.chat

import com.bonsai.chat.platform.currentTimeMillis
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toPath

/**
 * Conversation persistence: one JSON file per conversation under
 * `<root>/conversations/` (plan: okio + kotlinx-serialization, no Datastore).
 */
class ChatRepository(
    private val fs: FileSystem,
    private val rootDir: String,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val dir get() = rootDir.toPath() / "conversations"

    fun list(): List<Conversation> = try {
        if (!fs.exists(dir)) return emptyList()
        fs.list(dir)
            .filter { it.name.endsWith(".json") }
            .mapNotNull { path ->
                runCatching {
                    json.decodeFromString(
                        Conversation.serializer(),
                        fs.read(path) { readUtf8() },
                    )
                }.getOrNull()
            }
            .sortedByDescending { it.createdAtMs }
    } catch (_: Throwable) {
        emptyList()
    }

    fun save(conversation: Conversation) {
        runCatching {
            fs.createDirectories(dir)
            fs.write(dir / "${conversation.id}.json") {
                writeUtf8(json.encodeToString(Conversation.serializer(), conversation))
            }
        }
    }

    fun delete(id: String) {
        runCatching { fs.delete(dir / "$id.json") }
    }

    fun newConversation(modelId: String): Conversation = Conversation(
        id = "c_${currentTimeMillis()}_${kotlin.random.Random.nextInt(1_000_000)}",
        title = "New chat",
        modelId = modelId,
        createdAtMs = currentTimeMillis(),
    )
}
