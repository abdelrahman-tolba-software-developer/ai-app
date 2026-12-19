package com.bonsai.chat.agent.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The platform configuration a calendar read depends on, asserted from the
 * sources and the manifests the app actually ships — the same construction the
 * Contacts lookup configuration test uses.
 *
 * These are the facts a device would otherwise have to show. Without
 * `READ_CALENDAR` in the manifest the runtime dialog can never grant anything;
 * without the `<queries>` provider entry package visibility may hide the
 * calendar provider; without `NSCalendarsFullAccessUsageDescription` iOS
 * terminates the app the moment it asks for access. In every case the assistant
 * would report a permission failure that is really a missing declaration — so
 * the declarations are checked here, where they can be checked, rather than left
 * to a manual pass.
 *
 * Two decisions from the ticket are pinned here because they are load-bearing
 * and easy to regress:
 *  - the read is **read-only**: neither platform declares or asks for a write
 *    permission, and the later create/update/delete tickets add those additively;
 *  - iOS asks for **full** EventKit access, never the write-only level, because a
 *    level that cannot read cannot answer a date-range question.
 *
 * The guard reads files, so it runs on the JVM unit-test variant only. It is a
 * configuration check, not a behavioural one: a real provider read is still a
 * device fact.
 */
class CalendarReadConfigurationTest {

    @Test
    fun theAndroidManifestDeclaresTheReadCalendarPermissionAndProviderVisibility() {
        val manifest = File(repoRoot(), "androidApp/src/main/AndroidManifest.xml")
        assertTrue(manifest.isFile, "the Android manifest must exist at " + manifest.path)

        val xml = manifest.readText()
        assertTrue(
            xml.contains("<uses-permission android:name=\"android.permission.READ_CALENDAR\" />"),
            "READ_CALENDAR must be declared, or the runtime dialog can never grant it",
        )
        // The write tickets (14–15) have landed, so WRITE_CALENDAR is now declared
        // beside the read permission. It is a separate permission the read tool
        // never requests; CalendarWriteConfigurationTest pins the write side.
        assertTrue(
            xml.contains("<uses-permission android:name=\"android.permission.WRITE_CALENDAR\" />"),
            "the calendar write tools need WRITE_CALENDAR declared",
        )
        val queries = between(xml, "<queries>", "</queries>")
        assertTrue(queries.isNotEmpty(), "the manifest must declare a <queries> block")
        assertTrue(
            queries.contains("com.android.calendar"),
            "package visibility must declare the calendar provider authority",
        )
    }

    @Test
    fun theMainActivityInstallsAndClearsTheCalendarPermissionLauncher() {
        val code = source(MAIN_ACTIVITY)

        listOf(
            "AndroidCalendarPermission.requester",
            "calendarPermissionLauncher",
            "Manifest.permission.READ_CALENDAR",
        ).forEach { token ->
            assertTrue(code.contains(token), "$MAIN_ACTIVITY must still wire $token")
        }
        assertTrue(
            code.contains("AndroidCalendarPermission.requester = null"),
            "the launcher must be cleared with the Activity, like the contacts one",
        )
        // The write tickets added a *separate* WRITE_CALENDAR launcher; the read
        // launcher itself must still ask only for READ_CALENDAR, so a date-range
        // read never triggers a write-permission dialog.
        val readLauncher = between(code, "AndroidCalendarPermission.requester = {", "}")
        assertTrue(readLauncher.isNotEmpty(), "the read launcher wiring must still exist")
        assertTrue(
            readLauncher.contains("Manifest.permission.READ_CALENDAR"),
            "the read launcher asks for READ_CALENDAR",
        )
        assertTrue(
            !readLauncher.contains("WRITE_CALENDAR"),
            "a read-only launcher must never ask for WRITE_CALENDAR at runtime",
        )
    }

    @Test
    fun theAndroidActualReadsTheInstancesViewAndChecksThePermissionFirst() {
        val code = source(ANDROID_ACTUAL)

        listOf(
            "CalendarContract.Instances.query",
            "CalendarContract.Instances.BEGIN",
            "Manifest.permission.READ_CALENDAR",
            "checkSelfPermission",
            "AndroidCalendarPermission.request.request()",
            "Dispatchers.IO",
            "runCatching",
        ).forEach { token ->
            assertTrue(code.contains(token), "$ANDROID_ACTUAL must still use $token")
        }
    }

    @Test
    fun theIosInfoPlistDeclaresTheFullAccessUsageDescription() {
        val plist = File(repoRoot(), "iosApp/iosApp/Info.plist")
        assertTrue(plist.isFile, "the iOS Info.plist must exist at " + plist.path)

        val xml = plist.readText()
        assertTrue(
            xml.contains("<key>NSCalendarsFullAccessUsageDescription</key>"),
            "without this key iOS terminates the app the moment it asks for full access",
        )
        val description = between(xml, "<key>NSCalendarsFullAccessUsageDescription</key>", "</string>")
        assertTrue(description.isNotBlank(), "the usage description must say why, not exist empty")
        assertTrue(
            !xml.contains("NSCalendarsWriteOnlyUsageDescription"),
            "the read needs full access; a write-only usage description must not appear",
        )
    }

    @Test
    fun theIosActualAsksForFullAccessAndNeverTheWriteOnlyLevel() {
        val code = source(IOS_ACTUAL)

        listOf(
            "EKEventStore",
            "requestFullAccessToEventsWithCompletion",
            "EKAuthorizationStatusFullAccess",
            "predicateForEventsWithStartDate",
            "eventsMatchingPredicate",
            "suspendCancellableCoroutine",
        ).forEach { token ->
            assertTrue(code.contains(token), "$IOS_ACTUAL must still use $token")
        }
        assertTrue(
            !code.contains("WriteOnly"),
            "the settled decision is full access; the write-only level must never be requested",
        )
    }

    @Test
    fun theCommonSeamDeclaresTheRangeReadAndDegradesToAbsent() {
        val code = source(COMMON_SEAM)

        assertTrue(
            code.contains("suspend fun readCalendarEvents(fromEpochMs: Long, toEpochMs: Long): List<CalendarEvent>"),
            "the range-read seam method both platforms answer through",
        )
        assertTrue(
            code.contains(
                "override suspend fun readCalendarEvents(fromEpochMs: Long, toEpochMs: Long): " +
                    "List<CalendarEvent> = emptyList()",
            ),
            "an unimplemented platform must answer absent rather than throw",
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
