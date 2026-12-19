package com.bonsai.chat.agent.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The platform configuration the calendar **write** tools (create, update,
 * delete — tickets 14 and 15) depend on, asserted from the sources and manifests
 * the app actually ships. This is the write side of [CalendarReadConfigurationTest],
 * in the same construction: a declaration a device would otherwise have to prove
 * is checked here, in CI, so a missing one fails the build rather than surfacing
 * as a permission failure on a phone.
 *
 * The facts pinned:
 *  - `WRITE_CALENDAR` is declared in the Android manifest and asked for at first
 *    need through its own launcher, which MainActivity installs and clears, so a
 *    read never triggers a write dialog;
 *  - the Android actual implements the create/read-back/update/delete seam over
 *    the provider's `Events` table and maps `CALENDAR_WRITE` to `WRITE_CALENDAR`;
 *  - the iOS actual writes through EventKit under **full** access — never a
 *    narrowed write-only level, which is a settled decision — and its read-back
 *    needs that same full access;
 *  - the common seam declares the update and delete members, degrades them to a
 *    truthful `false` when absent, and carries `CALENDAR_WRITE` in the permission
 *    enum.
 *
 * The guard reads files, so it runs on the JVM unit-test variant only. It is a
 * configuration check, not a behavioural one: a real provider write and its
 * read-back are still device facts.
 */
class CalendarWriteConfigurationTest {

    @Test
    fun theAndroidManifestDeclaresTheWriteCalendarPermission() {
        val manifest = File(repoRoot(), "androidApp/src/main/AndroidManifest.xml")
        assertTrue(manifest.isFile, "the Android manifest must exist at " + manifest.path)

        val xml = manifest.readText()
        assertTrue(
            xml.contains("<uses-permission android:name=\"android.permission.WRITE_CALENDAR\" />"),
            "WRITE_CALENDAR must be declared, or a create/update/delete can never be granted",
        )
        assertTrue(
            xml.contains("<uses-permission android:name=\"android.permission.READ_CALENDAR\" />"),
            "the read-back that verifies a write still needs READ_CALENDAR",
        )
    }

    @Test
    fun theMainActivityInstallsAndClearsASeparateWritePermissionLauncher() {
        val code = source(MAIN_ACTIVITY)

        listOf(
            "AndroidCalendarWritePermission.requester",
            "calendarWritePermissionLauncher",
            "Manifest.permission.WRITE_CALENDAR",
        ).forEach { token ->
            assertTrue(code.contains(token), "$MAIN_ACTIVITY must wire $token")
        }
        assertTrue(
            code.contains("AndroidCalendarWritePermission.requester = null"),
            "the write launcher must be cleared with the Activity, like the read one",
        )
    }

    @Test
    fun theAndroidActualImplementsTheWriteAndReadBackSeam() {
        val code = source(ANDROID_ACTUAL)

        listOf(
            "override suspend fun createCalendarEvent",
            "override suspend fun readCalendarEvent",
            "override suspend fun updateCalendarEvent",
            "override suspend fun deleteCalendarEvent",
            "CalendarContract.Events.CONTENT_URI",
            "Manifest.permission.WRITE_CALENDAR",
            "AndroidCalendarWritePermission.request.request()",
            "PlatformPermission.CALENDAR_WRITE",
        ).forEach { token ->
            assertTrue(code.contains(token), "$ANDROID_ACTUAL must still use $token")
        }
    }

    @Test
    fun theIosActualWritesThroughEventKitUnderFullAccessNeverWriteOnly() {
        val code = source(IOS_ACTUAL)

        listOf(
            "override suspend fun createCalendarEvent",
            "override suspend fun updateCalendarEvent",
            "override suspend fun deleteCalendarEvent",
            "override suspend fun readCalendarEvent",
            "EKEventStore",
            "saveEvent",
            "removeEvent",
            "EKAuthorizationStatusFullAccess",
        ).forEach { token ->
            assertTrue(code.contains(token), "$IOS_ACTUAL must still use $token")
        }
        assertTrue(
            !code.contains("WriteOnly"),
            "the settled decision is full access; a write must never narrow iOS to the write-only level",
        )
    }

    @Test
    fun theCommonSeamDeclaresTheWritesAndDegradesToAbsent() {
        val code = source(COMMON_SEAM)

        assertTrue(
            code.contains("suspend fun updateCalendarEvent(ref: CalendarEventRef, draft: CalendarEventDraft): Boolean"),
            "the update seam method both platforms answer through",
        )
        assertTrue(
            code.contains("suspend fun deleteCalendarEvent(ref: CalendarEventRef): Boolean"),
            "the delete seam method both platforms answer through",
        )
        assertTrue(
            code.contains(
                "override suspend fun updateCalendarEvent(ref: CalendarEventRef, draft: CalendarEventDraft): " +
                    "Boolean = false",
            ),
            "an unimplemented platform must answer a truthful false rather than throw",
        )
        assertTrue(
            code.contains("override suspend fun deleteCalendarEvent(ref: CalendarEventRef): Boolean = false"),
            "an unimplemented platform must answer a truthful false rather than throw",
        )
    }

    @Test
    fun thePlatformPermissionEnumCarriesTheCalendarWritePermission() {
        val code = source(COMMON_SEAM)
        val enumBody = between(code, "enum class PlatformPermission {", "}")
        assertTrue(enumBody.isNotEmpty(), "the PlatformPermission enum must exist")
        assertTrue(enumBody.contains("CALENDAR_WRITE"), "the enum must carry CALENDAR_WRITE")
    }

    @Test
    fun theIosInfoPlistStillDeclaresFullAccessAndNeverAWriteOnlyDescription() {
        val plist = File(repoRoot(), "iosApp/iosApp/Info.plist")
        assertTrue(plist.isFile, "the iOS Info.plist must exist at " + plist.path)

        val xml = plist.readText()
        assertTrue(
            xml.contains("<key>NSCalendarsFullAccessUsageDescription</key>"),
            "a calendar write needs full access, whose usage description must be present",
        )
        assertTrue(
            !xml.contains("NSCalendarsWriteOnlyUsageDescription"),
            "full access is the settled decision; a write-only usage description must not appear",
        )
    }

    // ---- helpers ----------------------------------------------------------

    private fun source(relativePath: String): String {
        val file = File(repoRoot(), relativePath)
        assertTrue(file.isFile, "the source must exist at " + file.path)
        return file.readText()
    }

    /** The text between [from] and [to], or empty when either marker is absent. */
    private fun between(text: String, from: String, to: String): String {
        val start = text.indexOf(from)
        if (start < 0) return ""
        val end = text.indexOf(to, start + from.length)
        if (end < 0) return ""
        return text.substring(start + from.length, end)
    }

    /** The repository root, found by walking up from wherever the test task runs. */
    private fun repoRoot(): File {
        var dir: File? = File("").absoluteFile
        var depth = 0
        while (dir != null && depth < 8) {
            if (File(dir, "shared/src/androidMain/kotlin").isDirectory) return dir
            dir = dir.parentFile
            depth++
        }
        error("could not locate the repository root from " + File("").absolutePath)
    }

    private companion object {
        const val ANDROID_ACTUAL =
            "shared/src/androidMain/kotlin/com/bonsai/chat/agent/platform/PlatformIntegrations.android.kt"
        const val IOS_ACTUAL =
            "shared/src/iosMain/kotlin/com/bonsai/chat/agent/platform/PlatformIntegrations.ios.kt"
        const val COMMON_SEAM =
            "shared/src/commonMain/kotlin/com/bonsai/chat/agent/platform/PlatformIntegrations.kt"
        const val MAIN_ACTIVITY =
            "androidApp/src/main/kotlin/com/bonsai/chat/MainActivity.kt"
    }
}
