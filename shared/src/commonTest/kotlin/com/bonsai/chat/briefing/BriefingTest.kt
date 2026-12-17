package com.bonsai.chat.briefing

import com.bonsai.chat.chat.ChatRoleDto
import com.bonsai.chat.chat.Conversation
import com.bonsai.chat.chat.StoredMessage
import com.bonsai.chat.download.DownloadEvent
import com.bonsai.chat.download.ModelState
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.models.BonsaiModelId
import com.bonsai.chat.models.ModelCatalog
import com.bonsai.chat.speech.VoiceMode
import com.bonsai.chat.speech.VoicePackState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BriefingTest {

    private val active = BonsaiModelId.BONSAI_4B
    private fun state(status: ModelStatus, event: DownloadEvent? = null) =
        ModelState(ModelCatalog.byId(active), status, event)

    private fun input(
        downloads: Map<BonsaiModelId, ModelState> = emptyMap(),
        hasToken: Boolean = true,
        voiceMode: VoiceMode = VoiceMode.OS,
        pack: VoicePackState = VoicePackState.NotDownloaded,
        conversations: List<Conversation> = emptyList(),
        openId: String? = null,
        generating: Boolean = false,
    ) = BriefingInput(downloads, active, hasToken, voiceMode, pack, conversations, openId, generating)

    @Test
    fun quietDayIsEmpty() {
        val b = buildBriefing(input())
        assertTrue(b.isEmpty)
        assertEquals("All clear. Ask anything.", b.summary())
    }

    @Test
    fun gatedFailureWithoutTokenAsksForTheToken() {
        val b = buildBriefing(
            input(
                downloads = mapOf(active to state(ModelStatus.NOT_DOWNLOADED, DownloadEvent.Failed("HTTP 401 — add a token", false))),
                hasToken = false,
            ),
        )
        val item = b.needsYou.single()
        assertEquals(BriefingAction.OPEN_SETTINGS, item.action)
        assertEquals("Add token", item.actionLabel)
    }

    @Test
    fun runningDownloadIsWorkInProgressWithPercent() {
        val b = buildBriefing(
            input(downloads = mapOf(active to state(ModelStatus.DOWNLOADING, DownloadEvent.Progress(50_000_000, 200_000_000, 1, 1)))),
        )
        assertTrue(b.needsYou.isEmpty())
        assertTrue(b.workingOn.single().detail.startsWith("25%"))
    }

    @Test
    fun naturalVoiceChosenButMissingNeedsTheUser() {
        val b = buildBriefing(input(voiceMode = VoiceMode.NATURAL, pack = VoicePackState.NotDownloaded))
        assertEquals("Download voice", b.needsYou.single().actionLabel)
        // with the OS voice selected the missing pack is nobody's problem
        assertTrue(buildBriefing(input(voiceMode = VoiceMode.OS)).isEmpty)
    }

    @Test
    fun comingUpListsRecentOtherChatsNewestFirst() {
        fun conv(id: String, ts: Long) = Conversation(
            id = id,
            title = "Chat $id",
            messages = listOf(StoredMessage(ChatRoleDto.USER, "hi", timestampMs = ts)),
        )
        val b = buildBriefing(
            input(conversations = listOf(conv("a", 10), conv("b", 30), conv("c", 20), conv("open", 99)), openId = "open"),
        )
        assertEquals(listOf("b", "c"), b.comingUp.map { it.conversationId })
    }

    @Test
    fun summaryCountsEachSection() {
        val b = Briefing(
            needsYou = listOf(BriefingItem("1", "x", "")),
            workingOn = listOf(BriefingItem("2", "y", ""), BriefingItem("3", "z", "")),
            comingUp = emptyList(),
        )
        assertEquals("1 thing needs you, 2 in progress.", b.summary())
    }
}
