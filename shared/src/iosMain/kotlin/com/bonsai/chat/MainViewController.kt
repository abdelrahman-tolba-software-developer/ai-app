package com.bonsai.chat

import androidx.compose.ui.window.ComposeUIViewController
import com.bonsai.chat.agent.platform.NotificationAction
import com.bonsai.chat.platform.fireMemoryPressure
import com.bonsai.chat.ui.App
import platform.UIKit.UIViewController

/**
 * iOS entry point exported to Swift (iosApp hosts this controller).
 * AppGraph is init'ing lazily here; Swift-side has nothing to wire.
 */
fun MainViewController(): UIViewController {
    AppGraph.init()
    return ComposeUIViewController { App() }
}

/** Swift-visible helper object (name stable for the iosApp shell). */
object SharedSwiftBridge {
    fun onMemoryWarning() = fireMemoryPressure()

    /** Stops read-aloud and closes the mic when the app leaves the foreground. */
    fun onBackground() = AppGraph.releaseSpeech()

    /**
     * Delivers a notification action into the shared layer.
     *
     * Called from the iOS notification delegate when the user taps an action
     * on a reminder notification. [scheduleId] identifies the Schedule the
     * action belongs to; [actionName] is the [NotificationAction] name.
     *
     * With the assistant off, the same entry point resolves the identifier and
     * resumes nothing: it shows the reminder and says the assistant is off.
     */
    fun onNotificationAction(scheduleId: String, actionName: String) {
        val action = runCatching { NotificationAction.valueOf(actionName) }.getOrNull() ?: return
        AppGraph.deliverNotificationAction(scheduleId, action)
    }
}

/** Swift calls this from `didReceiveMemoryWarning` / UIApplication notification. */
fun onMemoryWarning() {
    fireMemoryPressure()
}
