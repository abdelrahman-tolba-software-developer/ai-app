package com.bonsai.chat

import androidx.compose.ui.window.ComposeUIViewController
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
}

/** Swift calls this from `didReceiveMemoryWarning` / UIApplication notification. */
fun onMemoryWarning() {
    fireMemoryPressure()
}
