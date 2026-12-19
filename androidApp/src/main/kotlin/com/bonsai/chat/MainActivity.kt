package com.bonsai.chat

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.bonsai.chat.agent.platform.AndroidCalendarPermission
import com.bonsai.chat.agent.platform.AndroidCalendarWritePermission
import com.bonsai.chat.agent.platform.AndroidContactsPermission
import com.bonsai.chat.agent.platform.AndroidNotificationPermission
import com.bonsai.chat.agent.platform.NotificationAction
import com.bonsai.chat.agent.schedule.ScheduleActionReceiver
import com.bonsai.chat.platform.AndroidBootstrap
import com.bonsai.chat.ui.App

/**
 * Thin Android shell (plan: all logic + UI live in :shared).
 * Order matters: AndroidBootstrap supplies the context the platform
 * actuals need, then AppGraph wires the object graph, then Compose renders.
 */
class MainActivity : ComponentActivity() {

    /**
     * The runtime notification-permission dialog. Registered as a field so it is
     * ready before [onCreate]. Its result is reported to [AppGraph], which the
     * settings row observes — the shared layer cannot reach the Activity, so this
     * is the deliberate foreground path the notification seam invokes.
     */
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            AppGraph.onNotificationPermissionResult(granted)
        }

    /**
     * The runtime contacts-permission dialog. The contacts seam fires it at the
     * moment a lookup first needs the address book (ADR 0005) and suspends on the
     * answer, so the result is handed back here and the same turn can read once
     * the user grants.
     */
    private val contactsPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            AndroidContactsPermission.request.complete(granted)
        }

    /**
     * The runtime calendar-permission dialog. The calendar seam fires it at the
     * moment a date-range read first needs the events (ADR 0005) and suspends on
     * the answer, so the result is handed back here. Only READ_CALENDAR is asked:
     * a read never requests the write permission.
     */
    private val calendarPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            AndroidCalendarPermission.request.complete(granted)
        }

    /**
     * The runtime calendar **write**-permission dialog, separate from the read
     * one so a date-range read never triggers a WRITE_CALENDAR request. The
     * calendar write seam fires it at the moment a create, update or delete
     * first needs to write (ADR 0005) and suspends on the answer, so the result
     * is handed back here. Both halves are required: a write the app cannot read
     * back is not a verified write.
     */
    private val calendarWritePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            AndroidCalendarWritePermission.request.complete(
                grants[Manifest.permission.WRITE_CALENDAR] == true &&
                    grants[Manifest.permission.READ_CALENDAR] == true,
            )
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AndroidBootstrap.init(applicationContext)
        // Install the foreground permission launcher for the notification seam.
        // POST_NOTIFICATIONS is a runtime permission only on Android 13+; below
        // that notifications are granted at install and the truth is the current
        // enabled state.
        AndroidNotificationPermission.requester = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                AppGraph.onNotificationPermissionResult(true)
            }
        }
        // Install the foreground permission launcher for the contacts seam,
        // asked at first need rather than at startup (ADR 0005).
        AndroidContactsPermission.requester = {
            contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
        }
        // Install the foreground permission launcher for the calendar seam,
        // asked at first need rather than at startup (ADR 0005). Only the read
        // permission is requested; a calendar read never asks to write.
        AndroidCalendarPermission.requester = {
            calendarPermissionLauncher.launch(Manifest.permission.READ_CALENDAR)
        }
        // Install the foreground launcher for the calendar write seam, asked at
        // first need rather than at startup (ADR 0005). WRITE_CALENDAR is a
        // separate permission from the read one; only a create, update or delete
        // requests it, never a read.
        AndroidCalendarWritePermission.requester = {
            calendarWritePermissionLauncher.launch(arrayOf(
                Manifest.permission.WRITE_CALENDAR, Manifest.permission.READ_CALENDAR,
            ))
        }
        setContent {
            App()
        }
        // AppGraph.init() ran during the composition above, so a notification
        // action carried on the launching intent can be delivered now. This is
        // the single foreground entry point; the shared layer decides whether
        // anything resumes (nothing does while the assistant is off).
        handleNotificationIntent(intent)
    }

    override fun onDestroy() {
        // Clear the launcher so a request with no live Activity does nothing
        // rather than reaching into a destroyed one.
        AndroidNotificationPermission.requester = null
        AndroidContactsPermission.requester = null
        AndroidCalendarPermission.requester = null
        AndroidCalendarWritePermission.requester = null
        super.onDestroy()
    }

    /**
     * A notification action tapped while the app was already open arrives as a
     * new intent on the same task. Forward it through the one entry point.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    /**
     * Reads the schedule identifier and action the notification carried and
     * delivers them into the shared layer. A missing or unknown action is
     * ignored: an ordinary launch has neither extra.
     */
    private fun handleNotificationIntent(intent: Intent?) {
        val id = intent?.getStringExtra(ScheduleActionReceiver.EXTRA_SCHEDULE_ID) ?: return
        val actionName = intent.getStringExtra(ScheduleActionReceiver.EXTRA_ACTION) ?: return
        val action = runCatching { NotificationAction.valueOf(actionName) }.getOrNull() ?: return
        AppGraph.deliverNotificationAction(id, action)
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
