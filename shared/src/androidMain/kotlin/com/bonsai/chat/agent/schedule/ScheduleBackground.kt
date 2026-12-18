package com.bonsai.chat.agent.schedule

import android.content.Context
import com.bonsai.chat.AppGraph
import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.platform.platformNotifier
import com.bonsai.chat.agent.platform.platformScheduler
import com.bonsai.chat.platform.AndroidBootstrap
import com.bonsai.chat.platform.modelRootDir
import com.bonsai.chat.settings.SettingsStore
import okio.FileSystem

/**
 * The minimum graph a background entry point needs: the store, the gate, and
 * the two platform seams.
 *
 * A broadcast receiver can be the first thing the process ever runs, so this
 * deliberately builds **no engine and no chat stack**. The spec forbids loading
 * the on-device model in the background, and nothing here can: the service
 * reads settings, the Schedule files and the platform seams, and that is all.
 * The gate is the same gate the foreground uses — it reads the assistant switch
 * from the same settings file — so an off-state background pass arms nothing.
 */
internal object ScheduleBackground {

    fun service(context: Context): ScheduleService {
        // Idempotent, and required: a boot or alarm broadcast may start the
        // process before any Activity has run.
        AndroidBootstrap.init(context.applicationContext)
        // When the foreground composition root is already wired, reuse its
        // schedule service so the background pass and the foreground share ONE
        // in-memory index over the same files. Building a second service here
        // would create a divergent index, so a snooze or a fire applied from a
        // notification would be invisible to the foreground service. The
        // standalone path below is reserved for a process start with no Activity
        // — a boot or alarm broadcast that woke the process — where AppGraph has
        // not been initialised and there is no foreground index to share.
        if (AppGraph.isInitialized) return AppGraph.scheduleService
        val root = modelRootDir()
        val fs = FileSystem.SYSTEM
        val settings = SettingsStore(fs, root)
        return ScheduleService(
            store = ScheduleStore(fs, root),
            gate = AgentGate { settings.load() },
            scheduler = platformScheduler(),
            notifier = platformNotifier(),
        )
    }

    /**
     * The notification action entry point for a background receiver.
     *
     * Built with the same minimum graph as [service]: no engine, no chat stack,
     * no model load. The gate is the same gate the foreground uses, so an
     * off-state action resolves the identifier and resumes nothing.
     */
    fun notificationActionEntry(context: Context): NotificationActionEntry {
        AndroidBootstrap.init(context.applicationContext)
        // Reuse the foreground entry point when the graph is alive, for the same
        // single-index reason as [service]: a snooze applied from a notification
        // must be visible to the foreground service rather than to a parallel
        // index built only for this broadcast.
        if (AppGraph.isInitialized) return AppGraph.notificationActionEntry
        val root = modelRootDir()
        val fs = FileSystem.SYSTEM
        val settings = SettingsStore(fs, root)
        val store = ScheduleStore(fs, root)
        val gate = AgentGate { settings.load() }
        val service = ScheduleService(
            store = store,
            gate = gate,
            scheduler = platformScheduler(),
            notifier = platformNotifier(),
        )
        return NotificationActionEntry(
            service = service,
            gate = gate,
            store = store,
        )
    }
}
