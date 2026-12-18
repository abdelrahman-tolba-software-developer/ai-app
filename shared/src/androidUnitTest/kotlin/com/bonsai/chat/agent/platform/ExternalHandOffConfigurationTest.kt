package com.bonsai.chat.agent.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The platform configuration the three external hand-offs (tickets 11–13) depend
 * on, asserted from the sources and the manifests the app actually ships — the
 * same construction the Maps, Contacts and Calendar configuration guards use.
 *
 * These are the facts a device would otherwise have to show, and every one of
 * them fails silently rather than loudly if it is missing:
 *  - without `CALL_PHONE` in the manifest the opt-in direct-call path can never
 *    hold the permission, so it would always report `PERMISSION_DENIED`;
 *  - without the `<queries>` `tel` DIAL entry the Android resolve probe reads the
 *    phone application as absent under package visibility (Android 11+), and the
 *    assistant would report a failure that is not true;
 *  - without the `<queries>` package entries WhatsApp is invisible to
 *    `getPackageInfo` and reads as not installed even when it is;
 *  - without the `tel` / `whatsapp` entries in `LSApplicationQueriesSchemes`, iOS
 *    refuses `canOpenURL` outright and both applications read as absent.
 *
 * In every case the assistant would tell the user an application is missing or a
 * permission is denied when the real cause is a missing declaration — so the
 * declarations are checked here, where they can be checked, rather than left to a
 * manual pass on a device.
 *
 * The guard reads files, so it runs on the JVM unit-test variant only. It is a
 * configuration check, not a behavioural one: what the platform does after any of
 * these hand-offs is still unobservable by design.
 */
class ExternalHandOffConfigurationTest {

    // ---- ticket 11: phone dial --------------------------------------------

    @Test
    fun theAndroidManifestDeclaresTheCallPermissionAndDialPackageVisibility() {
        val xml = manifest()
        assertTrue(
            xml.contains("<uses-permission android:name=\"android.permission.CALL_PHONE\" />"),
            "CALL_PHONE must be declared, or the opt-in direct-call path can never hold it",
        )
        val queries = between(xml, "<queries>", "</queries>")
        assertTrue(queries.isNotEmpty(), "the manifest must declare a <queries> block")
        assertTrue(
            queries.contains("android.intent.action.DIAL"),
            "package visibility must declare the DIAL action, or the tel: probe reads the phone app absent",
        )
        assertTrue(
            queries.contains("android:scheme=\"tel\""),
            "package visibility must declare the tel scheme for the dialler probe",
        )
    }

    @Test
    fun theAndroidActualOpensTheDiallerByDefaultAndOnlyCallsDirectlyWithThePermission() {
        val code = source(ANDROID_ACTUAL)
        listOf(
            "Intent.ACTION_DIAL",
            "Intent.ACTION_CALL",
            "Manifest.permission.CALL_PHONE",
            "Dispatchers.Main",
            "runCatching",
        ).forEach { token ->
            assertTrue(code.contains(token), "$ANDROID_ACTUAL must still use $token")
        }
        // The default path must be ACTION_DIAL, and direct placement must be
        // defended by the permission check before any ACTION_CALL is built.
        assertTrue(
            code.contains("if (placeCall) Intent.ACTION_CALL else Intent.ACTION_DIAL"),
            "the default hand-off is ACTION_DIAL; only the opt-in path is ACTION_CALL",
        )
        assertTrue(
            code.contains("if (placeCall && !isPermissionGranted(PlatformPermission.CALL)) return false"),
            "direct placement is refused without the OS call permission",
        )
    }

    @Test
    fun theIosActualOpensThePhoneApplicationOverTheTelScheme() {
        val code = source(IOS_ACTUAL)
        listOf(
            "tel://",
            "canOpenURL",
            "dispatch_get_main_queue",
        ).forEach { token ->
            assertTrue(code.contains(token), "$IOS_ACTUAL must still use $token")
        }
        // iOS has no runtime call permission: the tel: hand-off is gated by the
        // system's own confirmation, so CALL reports granted and never fakes a
        // permission dialog.
        assertTrue(
            code.contains("PlatformPermission.CALL -> true"),
            "iOS has no runtime call permission; the probe must answer honestly rather than lack one",
        )
    }

    @Test
    fun theIosInfoPlistDeclaresTheTelProbeScheme() {
        val schemes = querySchemes()
        assertTrue(
            schemes.contains("<string>tel</string>"),
            "the tel scheme must be declared, or canOpenURL is refused and the Phone app reads as absent",
        )
    }

    // ---- ticket 12: WhatsApp hand-off -------------------------------------

    @Test
    fun theAndroidManifestDeclaresWhatsAppPackageVisibilityForBothEditions() {
        val queries = between(manifest(), "<queries>", "</queries>")
        listOf("com.whatsapp", "com.whatsapp.w4b").forEach { pkg ->
            assertTrue(
                queries.contains("<package android:name=\"$pkg\" />"),
                "package visibility must declare $pkg, or WhatsApp reads as not installed",
            )
        }
    }

    @Test
    fun theAndroidActualProbesWhatsAppByPackageAndHandsOffWithNoFallbackChannel() {
        val code = source(ANDROID_ACTUAL)
        listOf(
            "getPackageInfo",
            "https://wa.me/",
            "setPackage",
        ).forEach { token ->
            assertTrue(code.contains(token), "$ANDROID_ACTUAL must still use $token")
        }
        // WhatsApp is probed by package presence, not by intent resolution, so a
        // browser that answers wa.me never reads as WhatsApp installed.
        assertTrue(
            code.contains("WHATSAPP_PACKAGES"),
            "the WhatsApp probe must resolve a concrete package rather than any wa.me handler",
        )
    }

    @Test
    fun theIosActualOpensWhatsAppOverItsOwnSendScheme() {
        val code = source(IOS_ACTUAL)
        listOf(
            "whatsapp://send",
            "NSURLComponents",
            "canOpenURL",
        ).forEach { token ->
            assertTrue(code.contains(token), "$IOS_ACTUAL must still use $token")
        }
    }

    @Test
    fun theIosInfoPlistDeclaresTheWhatsAppProbeScheme() {
        val schemes = querySchemes()
        assertTrue(
            schemes.contains("<string>whatsapp</string>"),
            "the whatsapp scheme must be declared, or canOpenURL is refused and WhatsApp reads as absent",
        )
    }

    // ---- ticket 13: Maps navigation ---------------------------------------

    @Test
    fun theAndroidActualHandsNavigationOffAsADirectionsRoute() {
        val code = source(ANDROID_ACTUAL)
        assertTrue(
            code.contains("https://www.google.com/maps/dir/"),
            "$ANDROID_ACTUAL must open a directions route, not a bare search, for navigation",
        )
        assertTrue(
            code.contains("destination="),
            "the navigation hand-off must carry the destination as a route end point",
        )
    }

    @Test
    fun theIosActualHandsNavigationOffWithADestinationAndDrivingFlag() {
        val code = source(IOS_ACTUAL)
        listOf("daddr", "dirflg").forEach { token ->
            assertTrue(code.contains(token), "$IOS_ACTUAL must build a navigation URL carrying $token")
        }
    }

    // ---- the common seam ---------------------------------------------------

    @Test
    fun theCommonSeamDeclaresAllThreeHandOffsAndDegradesToAbsent() {
        val code = source(COMMON_SEAM)
        listOf(
            "suspend fun openMapsNavigation(destination: String): Boolean",
            "suspend fun openDialer(number: String, placeCall: Boolean): Boolean",
            "suspend fun openWhatsAppChat(number: String, prefilledText: String): Boolean",
        ).forEach { declaration ->
            assertTrue(code.contains(declaration), "the seam must declare $declaration")
        }
        listOf(
            "override suspend fun openMapsNavigation(destination: String): Boolean = false",
            "override suspend fun openDialer(number: String, placeCall: Boolean): Boolean = false",
            "override suspend fun openWhatsAppChat(number: String, prefilledText: String): Boolean = false",
        ).forEach { absent ->
            assertTrue(code.contains(absent), "an unimplemented platform must answer absent rather than throw: $absent")
        }
    }

    @Test
    fun thePlatformPermissionEnumCarriesTheCallPermission() {
        val code = source(COMMON_SEAM)
        val permissionEnum = between(code, "enum class PlatformPermission {", "}")
        assertTrue(permissionEnum.contains("CALL"), "the seam must model the CALL permission the direct-dial path checks")
    }

    // ---- helpers ----------------------------------------------------------

    private fun manifest(): String {
        val file = File(repoRoot(), "androidApp/src/main/AndroidManifest.xml")
        assertTrue(file.isFile, "the Android manifest must exist at " + file.path)
        return file.readText()
    }

    private fun querySchemes(): String {
        val plist = File(repoRoot(), "iosApp/iosApp/Info.plist")
        assertTrue(plist.isFile, "the iOS Info.plist must exist at " + plist.path)
        val xml = plist.readText()
        assertTrue(xml.contains("<key>LSApplicationQueriesSchemes</key>"), "canOpenURL needs this key")
        return between(xml, "<key>LSApplicationQueriesSchemes</key>", "</array>")
    }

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
    }
}
