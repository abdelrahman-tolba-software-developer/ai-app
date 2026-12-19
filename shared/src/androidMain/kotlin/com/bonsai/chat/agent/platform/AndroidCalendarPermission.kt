package com.bonsai.chat.agent.platform

/**
 * The one place the Android runtime calendar-permission request is held.
 *
 * `READ_CALENDAR` is a runtime permission, and only an Activity can launch the
 * system dialog. The shared layer cannot reach the Activity, so MainActivity
 * installs a launcher here when it is created and clears it when it is
 * destroyed — the same construction the contacts and notification permissions
 * use. The calendar seam invokes it from [PlatformIntegrations.requestPermission],
 * which the calendar read tool calls at the moment it first needs the events
 * (ADR 0005), never at startup.
 *
 * The request suspends rather than firing and forgetting: the system dialog is
 * async and its result arrives in the Activity, which hands it to
 * [PermissionRequest.complete], so this seam answers with what the user actually
 * chose and the same turn can go on to read. A tool that can reach this line
 * declares the extra wait its step is allowed (`consentWaitMs`), because reading a
 * dialog takes time. Once the user grants, every later read sees
 * `isPermissionGranted` as true and never asks again. When no launcher is
 * installed — no Activity is alive — a request does nothing and answers false,
 * which is honest: there is no foreground to ask from.
 *
 * Only `READ_CALENDAR` is asked here. `WRITE_CALENDAR` lives in its own holder,
 * [AndroidCalendarWritePermission], used by the create, update and delete tools;
 * a read never requests it.
 */
object AndroidCalendarPermission {

    /** Installs the launcher that shows the system permission dialog. */
    val request = PermissionRequest()

    /**
     * The launcher MainActivity installs on create and clears on destroy. Clearing
     * it answers an in-flight request as a denial rather than leaving a turn
     * waiting for a dialog that is going away with the Activity.
     */
    var requester: (() -> Unit)?
        get() = request.requester
        set(value) { if (value == null) request.clear() else request.requester = value }
}
