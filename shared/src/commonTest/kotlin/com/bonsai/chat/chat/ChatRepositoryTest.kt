package com.bonsai.chat.chat

import com.bonsai.chat.search.SearchHit
import com.bonsai.chat.settings.AppSettings
import com.bonsai.chat.settings.SettingsStore
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatRepositoryTest {

    @Test
    fun conversationsRoundTrip() {
        val fs = FakeFileSystem()
        val repo = ChatRepository(fs, "/models")
        val conv = Conversation(
            id = "c1",
            title = "Test",
            modelId = "BONSAI_4B",
            createdAtMs = 10,
            messages = listOf(
                StoredMessage(ChatRoleDto.USER, "hi", timestampMs = 11),
                StoredMessage(
                    role = ChatRoleDto.ASSISTANT,
                    content = "hello",
                    thinking = "because",
                    sources = listOf(SearchHit("t", "https://x")),
                    reasoningLevel = "STANDARD",
                    timestampMs = 12,
                ),
            ),
        )
        repo.save(conv)
        val loaded = repo.list()
        assertEquals(1, loaded.size)
        assertEquals(conv, loaded.first())

        repo.delete("c1")
        assertTrue(repo.list().isEmpty())
    }

    @Test
    fun corruptConversationFileIgnored() {
        val fs = FakeFileSystem()
        val repo = ChatRepository(fs, "/models")
        fs.createDirectories("/models/conversations".toOkioPath())
        fs.write("/models/conversations/bad.json".toOkioPath()) { writeUtf8("{not json") }
        assertTrue(repo.list().isEmpty())
    }

    @Test
    fun settingsRoundTripAndDefaults() {
        val fs = FakeFileSystem()
        val store = SettingsStore(fs, "/models")
        assertEquals(AppSettings(), store.load()) // defaults when missing
        val next = AppSettings(
            activeModelId = "BONSAI_9B",
            reasoningLevel = "EXTENDED",
            webSearchEnabled = true,
            firstLaunchDone = true,
        )
        store.save(next)
        assertEquals(next, store.load())
        assertEquals(
            com.bonsai.chat.models.BonsaiModelId.BONSAI_9B,
            store.load().activeModel,
        )
    }
}

private fun String.toOkioPath(): okio.Path = toPath()
