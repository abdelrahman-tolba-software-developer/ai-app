package com.bonsai.chat

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.bonsai.chat.platform.AndroidBootstrap
import com.bonsai.chat.ui.App

/**
 * Thin Android shell (plan: all logic + UI live in :shared).
 * Order matters: AndroidBootstrap supplies the context the platform
 * actuals need, then AppGraph wires the object graph, then Compose renders.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AndroidBootstrap.init(applicationContext)
        setContent {
            App()
        }
    }

    /**
     * Leaving the app is not a pause for voice: a reply keeps reading itself
     * aloud and the mic stays open otherwise. Rotation is excluded, since the
     * new Activity should carry on where this one stopped.
     */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) AppGraph.releaseSpeech()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // forward the Activity-level signal too (covers TRIM_MEMORY_* variants
        // the ComponentCallbacks registration may deliver late)
        if (level >= TRIM_MEMORY_COMPLETE) {
            com.bonsai.chat.platform.AndroidPressureSignal.raise()
        }
    }
}
