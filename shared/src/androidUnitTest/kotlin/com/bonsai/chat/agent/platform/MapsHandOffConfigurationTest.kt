package com.bonsai.chat.agent.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The platform configuration a Maps hand-off depends on, asserted from the
 * sources and the manifests the app actually ships.
 *
 * These are the facts a device would otherwise have to show. Without the
 * package-visibility entry the Android resolve probe reads as "nothing
 * installed"; without `LSApplicationQueriesSchemes` iOS refuses `canOpenURL`
 * outright. In both cases the assistant would report that the device has no
 * Maps application, which would be false — so the declarations are checked
 * here, where they can be checked, rather than left to a manual pass.
 *
 * The guard reads files, so it runs on the JVM unit-test variant only. It is a
 * configuration check, not a behavioural one: what the platform does after the
 * hand-off is still unobservable by design.
 */
class MapsHandOffConfigurationTest {

    @Test
    fun theAndroidManifestDeclaresPackageVisibilityForTheGeoIntent() {
        val manifest = File(repoRoot(), "androidApp/src/main/AndroidManifest.xml")
        assertTrue(manifest.isFile, "the Android manifest must exist at " + manifest.path)

        val queries = between(manifest.readText(), "<queries>", "</queries>")
        assertTrue(queries.isNotEmpty(), "the manifest must declare a <queries> block")
        listOf(
            "android.intent.action.VIEW",
            "android:scheme=\"geo\"",
        ).forEach { declaration ->
            assertTrue(
                queries.contains(declaration),
                "package visibility must declare $declaration, or the probe reports Maps absent",
            )
        }
    }

    @Test
    fun theAndroidActualProbesFirstAndHandsOffWithAGeoViewIntent() {
        val code = source(ANDROID_ACTUAL)

        listOf(
            "Intent.ACTION_VIEW",
            "geo:0,0?q=",
            "resolveActivity",
            "Dispatchers.Main",
            "runCatching",
        ).forEach { token ->
            assertTrue(code.contains(token), "$ANDROID_ACTUAL must still use $token")
        }
    }

    @Test
    fun theIosInfoPlistDeclaresTheMapsProbeScheme() {
        val plist = File(repoRoot(), "iosApp/iosApp/Info.plist")
        assertTrue(plist.isFile, "the iOS Info.plist must exist at " + plist.path)

        val xml = plist.readText()
        assertTrue(xml.contains("<key>LSApplicationQueriesSchemes</key>"), "canOpenURL needs this key")
        val schemes = between(xml, "<key>LSApplicationQueriesSchemes</key>", "</array>")
        assertTrue(
            schemes.contains("<string>maps</string>"),
            "the maps scheme must be declared, or canOpenURL is refused and Maps reads as absent",
        )
    }

    @Test
    fun theIosActualProbesTheMapsSchemeAndOpensOnTheMainQueue() {
        val code = source(IOS_ACTUAL)

        listOf(
            "canOpenURL",
            "maps://",
            "maps.apple.com",
            "NSURLComponents",
            "dispatch_get_main_queue",
        ).forEach { token ->
            assertTrue(code.contains(token), "$IOS_ACTUAL must still use $token")
        }
    }

    @Test
    fun theCommonSeamDeclaresTheHandOffAndDegradesToAbsent() {
        val code = source(COMMON_SEAM)

        assertTrue(code.contains("suspend fun openMapsSearch(query: String): Boolean"), "the seam method")
        assertTrue(
            code.contains("override suspend fun openMapsSearch(query: String): Boolean = false"),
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
    }
}
