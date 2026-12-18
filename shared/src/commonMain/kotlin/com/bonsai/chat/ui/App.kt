package com.bonsai.chat.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.bonsai.chat.AppGraph
import com.bonsai.chat.briefing.BriefingAction
import com.bonsai.chat.briefing.BriefingItem
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.ui.actionlog.ActionLogScreen
import com.bonsai.chat.ui.briefing.BriefingScreen
import com.bonsai.chat.ui.chat.ChatScreen
import com.bonsai.chat.ui.memory.MemoryInspectorScreen
import com.bonsai.chat.ui.model.DownloadProgressScreen
import com.bonsai.chat.ui.model.ModelPickerScreen
import com.bonsai.chat.ui.schedules.SchedulesScreen
import com.bonsai.chat.ui.settings.SettingsScreen
import com.bonsai.chat.ui.shell.AppTab
import com.bonsai.chat.ui.shell.LumiBottomBar
import com.bonsai.chat.ui.shell.LumiTopBar
import com.bonsai.chat.ui.theme.BonsaiTheme
import com.bonsai.chat.ui.theme.Motion
import com.bonsai.chat.ui.voice.VoiceScreen
import kotlinx.coroutines.delay

/**
 * Full-screen routes that live *outside* the tab shell.
 *
 * `MODEL`, `DOWNLOAD` and `SETTINGS` keep this shape on purpose: the first-launch
 * gate and the settings sheet must not show a bottom nav the mockups don't draw,
 * and neither is a place you "switch tabs" from.
 *
 * [MEMORY], [SCHEDULES] and [ACTION_LOG] are appended — never inserted — because
 * ordinal position drives the transition direction in [AnimatedContent].
 */
enum class AppRoute { MODEL, DOWNLOAD, TABS, SETTINGS, MEMORY, SCHEDULES, ACTION_LOG }

/**
 * Root composable shared by both platforms (plan §Compose UI).
 *
 * Once a model is on disk the app is the shell all three mockups share — one
 * [LumiTopBar], one tab destination, one [LumiBottomBar] — and the pre-chat routes
 * render bare. Navigation stays a pair of enum states rather than a back-stack:
 * four routes, three tabs.
 */
@Composable
fun App() {
    AppGraph.init()

    val vm = AppGraph.chat
    val speech = AppGraph.speech
    val downloadStates by AppGraph.downloadRepo.states.collectAsState()
    val chatUi by vm.state.collectAsState()
    val voiceNotice by speech.notice.collectAsState()
    val activeState = downloadStates[AppGraph.activeModel().id]

    var route by rememberSaveable {
        mutableStateOf(if (AppGraph.activeModelReady()) AppRoute.TABS else AppRoute.MODEL)
    }
    var tab by rememberSaveable { mutableStateOf(AppTab.CHAT) }

    // Hoisted out of ChatScreen on purpose: AnimatedContent disposes a tab that is
    // not showing, so anything left inside it would be lost by glancing at the
    // briefing and coming back mid-sentence.
    var input by remember { mutableStateOf("") }
    var searchOverride by remember { mutableStateOf<Boolean?>(null) }
    val expandedThinking = remember { mutableStateListOf<String>() }

    // Hoisted here on purpose: a SnackbarHostState constructed inside the
    // Scaffold slot is a new object per recomposition, so nothing ever showed. It
    // belongs to the app rather than to Chat, because any store can post a toast
    // and any tab may be the one on screen when it does.
    val snackbar = remember { SnackbarHostState() }

    // first-launch auto-download (requirement #1): start on unmetered net,
    // otherwise the picker prompts for an explicit tap
    val autoStarted = remember { AppGraph.firstLaunchAutoStart() }
    LaunchedEffect(autoStarted) {
        if (autoStarted) route = AppRoute.DOWNLOAD
    }

    // download finished -> unlock the shell automatically
    LaunchedEffect(activeState?.status) {
        if (activeState?.status == ModelStatus.READY && route != AppRoute.TABS && AppGraph.activeModelReady()) {
            delay(420) // let the Completed state render briefly
            route = AppRoute.TABS
        }
    }

    chatUi.toast?.let { message ->
        LaunchedEffect(message) {
            snackbar.showSnackbar(message)
            vm.consumeToast()
        }
    }
    voiceNotice?.let { message ->
        LaunchedEffect(message) {
            snackbar.showSnackbar(message)
            speech.consumeNotice()
        }
    }

    // The mic follows the tab rather than a local visibility flag, so leaving
    // Voice — by the dock, by the nav, or by navigating away entirely — closes it.
    // Both calls are idempotent, so a recomposition cannot double-open the mic.
    LaunchedEffect(route, tab) {
        if (route == AppRoute.TABS && tab == AppTab.VOICE) AppGraph.voice.open() else AppGraph.voice.close()
    }

    fun onBriefingItem(item: BriefingItem) {
        when (item.action) {
            BriefingAction.OPEN_SETTINGS -> route = AppRoute.SETTINGS
            BriefingAction.OPEN_DOWNLOADS -> route = AppRoute.DOWNLOAD
            BriefingAction.RESUME_DOWNLOAD -> {
                AppGraph.downloadRepo.start(AppGraph.activeModel()) { speech.postNotice(it) }
                route = AppRoute.DOWNLOAD
            }
            BriefingAction.OPEN_CONVERSATION -> {
                vm.openConversation(item.conversationId)
                tab = AppTab.CHAT
            }
            // A confirmation card is waiting in the chat; take the user back to it.
            BriefingAction.OPEN_CHAT -> tab = AppTab.CHAT
            // A plan row: open the chat where the plan card lives.
            BriefingAction.OPEN_PLAN -> tab = AppTab.CHAT
            BriefingAction.RESUME_PLAN -> tab = AppTab.CHAT
            // A plan waiting on a decision: take the user to the chat to resolve it.
            BriefingAction.RESOLVE_DECISION -> tab = AppTab.CHAT
            BriefingAction.NONE -> Unit
        }
    }

    BonsaiTheme {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(hostState = snackbar) },
        ) { insets ->
            if (route == AppRoute.TABS) {
                // ---- the shared shell: header · tab · bottom nav --------------
                Column(Modifier.fillMaxSize().padding(insets)) {
                    LumiTopBar(
                        onOpenModelPicker = { route = AppRoute.MODEL },
                        onOpenSettings = { route = AppRoute.SETTINGS },
                    )
                    Box(Modifier.weight(1f)) {
                        AnimatedContent(
                            targetState = tab,
                            transitionSpec = {
                                // The tabs sit side by side rather than forward and
                                // back in a flow, so they crossfade; a slide would
                                // imply a depth the shell does not have.
                                fadeIn(tween(Motion.STATE_CHANGE_MS, easing = Motion.enterEasing)) togetherWith
                                    fadeOut(tween(Motion.STATE_CHANGE_MS, easing = Motion.exitEasing))
                            },
                            label = "tab",
                        ) { target ->
                            when (target) {
                                AppTab.BRIEFING -> BriefingScreen(
                                    onItem = ::onBriefingItem,
                                    onOpenChat = { tab = AppTab.CHAT },
                                    onOpenVoice = { tab = AppTab.VOICE },
                                )

                                AppTab.CHAT -> ChatScreen(
                                    input = input,
                                    onInputChange = { input = it },
                                    searchOverride = searchOverride,
                                    onSearchOverrideChange = { searchOverride = it },
                                    expandedThinking = expandedThinking,
                                    onManageModels = { route = AppRoute.MODEL },
                                    onOpenDownloads = { route = AppRoute.DOWNLOAD },
                                    onGoVoice = { tab = AppTab.VOICE },
                                )

                                AppTab.VOICE -> VoiceScreen(
                                    onTypeInstead = { heard ->
                                        // carry what was said into the composer so
                                        // typing continues the thought
                                        if (heard.isNotBlank() && heard != input) {
                                            input = if (input.isBlank()) heard else "$input\n$heard"
                                        }
                                        tab = AppTab.CHAT
                                    },
                                    onClose = { tab = AppTab.CHAT },
                                )
                            }
                        }
                    }
                    LumiBottomBar(selected = tab, onSelect = { tab = it })
                }
            } else {
                // ---- bare routes: no header, no nav ---------------------------
                AnimatedContent(
                    targetState = route,
                    // Scaffold insets must still be applied: it carries the status
                    // bar / notch on iOS and the edge-to-edge bars on Android.
                    modifier = Modifier.fillMaxSize().padding(insets),
                    transitionSpec = {
                        // Moving forward through the gate (MODEL->DOWNLOAD->SETTINGS)
                        // slides left; going back slides right. Read the states from
                        // the transition scope, not the captured `route` variable,
                        // which already equals the target by the time this runs.
                        val sign = if (targetState.ordinal > initialState.ordinal) 1 else -1
                        (
                            slideInHorizontally(
                                tween(Motion.SURFACE_ENTER_MS, easing = Motion.enterEasing),
                            ) { full -> full / 9 * sign } +
                                fadeIn(tween(Motion.SURFACE_ENTER_MS))
                            ) togetherWith (
                            slideOutHorizontally(
                                tween(Motion.SURFACE_EXIT_MS, easing = Motion.exitEasing),
                            ) { full -> -full / 9 * sign } +
                                fadeOut(tween(Motion.SURFACE_EXIT_MS))
                            )
                    },
                    label = "route",
                ) { target ->
                    when (target) {
                        AppRoute.MODEL -> ModelPickerScreen(
                            onContinue = {
                                route = if (AppGraph.activeModelReady()) AppRoute.TABS else AppRoute.DOWNLOAD
                            },
                            onOpenSettings = { route = AppRoute.SETTINGS },
                        )

                        AppRoute.DOWNLOAD -> DownloadProgressScreen(onBack = { route = AppRoute.MODEL })

                        AppRoute.SETTINGS -> SettingsScreen(
                            onBack = {
                                route = if (AppGraph.activeModelReady()) AppRoute.TABS else AppRoute.MODEL
                            },
                            onOpenMemory = { route = AppRoute.MEMORY },
                            onOpenSchedules = { route = AppRoute.SCHEDULES },
                            onOpenActionLog = { route = AppRoute.ACTION_LOG },
                        )

                        // The memory inspector sits after Settings, so it slides
                        // forward from it and back returns to it. It is reachable
                        // only while the assistant is on (the Settings row that
                        // opens it is shown only then), so it never reads a store
                        // the gate has not been asked to build.
                        AppRoute.MEMORY -> MemoryInspectorScreen(onBack = { route = AppRoute.SETTINGS })

                        // The schedules screen sits after Memory, reachable only
                        // while the assistant is on.
                        AppRoute.SCHEDULES -> SchedulesScreen(onBack = { route = AppRoute.SETTINGS })

                        // The action log sits after Schedules, reachable only
                        // while the assistant is on.
                        AppRoute.ACTION_LOG -> ActionLogScreen(onBack = { route = AppRoute.SETTINGS })

                        AppRoute.TABS -> Unit
                    }
                }
            }
        }
    }
}
