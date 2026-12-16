package com.bonsai.chat.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.bonsai.chat.AppGraph
import com.bonsai.chat.download.ModelStatus
import com.bonsai.chat.ui.chat.ChatScreen
import com.bonsai.chat.ui.model.DownloadProgressScreen
import com.bonsai.chat.ui.model.ModelPickerScreen
import com.bonsai.chat.ui.settings.SettingsScreen
import com.bonsai.chat.ui.theme.BonsaiTheme
import kotlinx.coroutines.delay

enum class AppScreen { MODEL, DOWNLOAD, CHAT, SETTINGS }

/**
 * Root composable shared by both platforms (plan §Compose UI). Navigation is
 * a single enum state — four screens, no back-stack complexity needed:
 * MODEL gates first launch, DOWNLOAD shows the active job, CHAT is the app,
 * SETTINGS is reachable from CHAT.
 */
@Composable
fun App() {
    AppGraph.init()

    val downloadStates by AppGraph.downloadRepo.states.collectAsState()
    val activeModel = AppGraph.activeModel()
    val activeState = downloadStates[activeModel.id]

    var screen by rememberSaveable {
        mutableStateOf(
            if (AppGraph.activeModelReady()) AppScreen.CHAT else AppScreen.MODEL,
        )
    }

    // first-launch auto-download (requirement #1): start on unmetered net,
    // otherwise the picker prompts for an explicit tap
    val autoStarted = remember { AppGraph.firstLaunchAutoStart() }
    LaunchedEffect(autoStarted) {
        if (autoStarted) screen = AppScreen.DOWNLOAD
    }

    // download finished -> unlock chat automatically
    LaunchedEffect(activeState?.status) {
        if (activeState?.status == ModelStatus.READY &&
            (screen == AppScreen.DOWNLOAD || screen == AppScreen.MODEL)
        ) {
            delay(420) // let the Completed state render briefly
            screen = AppScreen.CHAT
        }
    }

    // Hoisted here on purpose: a SnackbarHostState constructed inside the
    // Scaffold slot is a new object per recomposition, so nothing ever showed.
    val snackbar = remember { SnackbarHostState() }

    BonsaiTheme {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(hostState = snackbar) },
        ) { insets ->
            AnimatedContent(
                targetState = screen,
                // Scaffold insets must still be applied: it carries the status
                // bar / notch on iOS and the edge-to-edge bars on Android.
                modifier = Modifier.fillMaxSize().padding(insets),
                transitionSpec = {
                    // Moving forward through the flow (MODEL->DOWNLOAD->CHAT)
                    // slides left; going back slides right. Read the states from
                    // the transition scope, not the captured `screen` variable,
                    // which already equals the target by the time this runs.
                    val sign = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    (
                        slideInHorizontally(tween(260)) { full -> full / 9 * sign } +
                            fadeIn(tween(220))
                        ) togetherWith (
                        slideOutHorizontally(tween(200)) { full -> -full / 9 * sign } +
                            fadeOut(tween(150))
                        )
                },
                label = "screen",
            ) { target ->
                when (target) {
                    AppScreen.MODEL -> ModelPickerScreen(
                        onContinue = {
                            screen =
                                if (AppGraph.activeModelReady()) AppScreen.CHAT else AppScreen.DOWNLOAD
                        },
                        onOpenSettings = { screen = AppScreen.SETTINGS },
                    )

                    AppScreen.DOWNLOAD -> DownloadProgressScreen(onBack = { screen = AppScreen.MODEL })

                    AppScreen.CHAT -> ChatScreen(
                        snackbar = snackbar,
                        onManageModels = { screen = AppScreen.MODEL },
                        onOpenSettings = { screen = AppScreen.SETTINGS },
                        onOpenDownloads = { screen = AppScreen.DOWNLOAD },
                    )

                    AppScreen.SETTINGS -> SettingsScreen(
                        onBack = {
                            screen = if (AppGraph.activeModelReady()) AppScreen.CHAT else AppScreen.MODEL
                        },
                    )
                }
            }
        }
    }
}
