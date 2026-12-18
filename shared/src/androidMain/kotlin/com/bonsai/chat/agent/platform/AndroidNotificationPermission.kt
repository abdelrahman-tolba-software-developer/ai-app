package com.bonsai.chat.agent.platform

/**
 * The one place the Android runtime notification-permission request is held.
 *
 * `POST_NOTIFICATIONS` is a runtime permission on Android 13+, and only an
 * Activity can launch the system dialog. The shared layer cannot reach the
 * Activity, so [MainActivity] installs a launcher here when it is created and
 * clears it when it is destroyed. The notification seam invokes it from
 * [PlatformNotifier.requestAuthorization].
 *
 * This is a deliberate foreground path only: it is reached from a settings row
 * the user taps, never from a background trigger and never as a side effect of
 * arming. When no launcher is installed — no Activity is alive — a request does
 * nothing, which is honest: there is no foreground to ask from.
 */
object AndroidNotificationPermission {

    /** Installs the launcher that shows the system permission dialog. */
    var requester: (() -> Unit)? = null
}
