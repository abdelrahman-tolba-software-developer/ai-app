package com.bonsai.chat.agent.platform

/**
 * The one place the Android runtime calendar **write**-permission request is
 * held, beside — never replacing — [AndroidCalendarPermission]'s read request.
 *
 * `WRITE_CALENDAR` is a runtime permission distinct from `READ_CALENDAR`, and
 * only an Activity can launch the system dialog. The shared layer cannot reach
 * the Activity, so MainActivity installs a launcher here when it is created and
 * clears it when it is destroyed — the same construction the read calendar,
 * contacts and notification permissions use. The calendar write seam invokes it
 * from [PlatformIntegrations.requestPermission] with
 * [PlatformPermission.CALENDAR_WRITE], which the create, update and delete tools
 * call at the moment they first need to write (ADR 0005), never at startup.
 *
 * Keeping the write request in its own holder is deliberate: a calendar *read*
 * must never trigger a `WRITE_CALENDAR` dialog, so the read tool asks only for
 * [AndroidCalendarPermission] and the write tools ask only for this one. Over-
 * asking for a permission a read does not need is exactly what the read-only
 * ticket forbade.
 *
 * The request suspends rather than firing and forgetting: the system dialog is
 * async and its result arrives in the Activity, which hands it to
 * [PermissionRequest.complete], so this seam answers with what the user actually
 * chose and the same write goes on in that turn. A tool that can reach this line
 * declares the extra wait its step is allowed (`consentWaitMs`), because reading a
 * dialog takes time. Once the user grants, every later write sees
 * `isPermissionGranted` as true and never asks again. When no launcher is
 * installed — no Activity is alive — a request does nothing and answers false,
 * which is honest: there is no foreground to ask from.
 */
object AndroidCalendarWritePermission {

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
