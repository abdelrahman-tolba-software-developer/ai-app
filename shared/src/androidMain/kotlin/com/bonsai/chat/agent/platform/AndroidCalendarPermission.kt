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
 * The request is fire-and-forget by construction: the system dialog is async
 * and its result arrives in the Activity, not here, so the seam answers
 * `false` for this turn and the tool reports the denial honestly. Once the
 * user grants, the next read sees `isPermissionGranted` as true and never asks
 * again. When no launcher is installed — no Activity is alive — a request does
 * nothing, which is honest: there is no foreground to ask from.
 *
 * Only `READ_CALENDAR` is asked here. `WRITE_CALENDAR` is a separate runtime
 * permission the later calendar create, update and delete tickets add beside
 * this one; a read never requests it.
 */
object AndroidCalendarPermission {

    /** Installs the launcher that shows the system permission dialog. */
    var requester: (() -> Unit)? = null
}
