package com.bonsai.chat.agent.platform

/**
 * The actions a reminder notification offers. Every action is identical in kind
 * on both platforms, so the shared layer never branches on the platform.
 *
 * [RUN_NOW] opens the app and resumes the schedule or plan in the foreground.
 * [SNOOZE_10] and [SNOOZE_60] defer the reminder by ten minutes or one hour.
 * [DISMISS] acknowledges the reminder without acting on it.
 */
enum class NotificationAction {
    RUN_NOW,
    SNOOZE_10,
    SNOOZE_60,
    DISMISS,
}

/**
 * The seam that posts a reminder notification.
 *
 * Declared in common code and bound per platform through [platformNotifier], in
 * the same shape as [platformIntegrations] and [platformScheduler].
 *
 * **Notification actions.** [postWithActions] attaches actions to a
 * notification so the user can act from the shade without opening the app. The
 * actions are delivered into the shared layer through [NotificationActionEntry],
 * the single entry point the spec requires.
 *
 * **Authorization.** [requestAuthorization] asks the platform for permission to
 * post notifications. It is called only from a deliberate foreground path — never
 * from a background trigger and never as a side effect of arming — and is gated:
 * nothing is requested while the assistant is off.
 *
 * Delivery is subject to the user's own notification setting on both platforms;
 * [post] reports whether the request was handed to the system, not whether the
 * user saw it.
 */
interface PlatformNotifier {

    /** Posts one notification. False when the system refused the request. */
    suspend fun post(id: String, title: String, body: String): Boolean

    /**
     * Posts one notification with actions attached. The actions are delivered
     * into the shared layer through [NotificationActionEntry] when the user taps
     * one. False when the system refused the request.
     */
    suspend fun postWithActions(
        id: String,
        title: String,
        body: String,
        actions: List<NotificationAction>,
    ): Boolean

    /** Removes a notification by identifier. False when there was none. */
    suspend fun cancel(id: String): Boolean

    /**
     * True when the platform reports notification authorization is already held.
     * A query, never a request: no code path in this app may acquire that
     * permission without calling [requestAuthorization].
     */
    suspend fun isAuthorized(): Boolean

    /**
     * Requests notification authorization from the platform.
     *
     * Called only from a deliberate foreground path — the user reaches it
     * through a settings row or a first-run prompt, never from a background
     * trigger and never as a side effect of arming. Returns true when granted,
     * false when denied or when the platform refused the request.
     */
    suspend fun requestAuthorization(): Boolean
}

/** What the seam returns on a platform that cannot post notifications. */
object AbsentPlatformNotifier : PlatformNotifier {
    override suspend fun post(id: String, title: String, body: String): Boolean = false
    override suspend fun postWithActions(
        id: String,
        title: String,
        body: String,
        actions: List<NotificationAction>,
    ): Boolean = false
    override suspend fun cancel(id: String): Boolean = false
    override suspend fun isAuthorized(): Boolean = false
    override suspend fun requestAuthorization(): Boolean = false
}

/** Platform bindings; both platforms bind the same common interface. */
expect fun platformNotifier(): PlatformNotifier
