package com.bonsai.chat.agent.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The platform configuration a contacts lookup depends on, asserted from the
 * sources and the manifests the app actually ships — the same construction the
 * Maps hand-off configuration test uses.
 *
 * These are the facts a device would otherwise have to show. Without
 * `READ_CONTACTS` in the manifest the runtime dialog can never grant anything;
 * without the `<queries>` provider entry package visibility may hide the
 * contacts provider; without `NSContactsUsageDescription` iOS terminates the
 * app the moment it asks for access. In every case the assistant would report
 * a permission failure that is really a missing declaration — so the
 * declarations are checked here, where they can be checked, rather than left
 * to a manual pass.
 *
 * The guard reads files, so it runs on the JVM unit-test variant only. It is a
 * configuration check, not a behavioural one: a real provider read is still a
 * device fact.
 */
class ContactsLookupConfigurationTest {

    @Test
    fun theAndroidManifestDeclaresTheContactsPermissionAndProviderVisibility() {
        val manifest = File(repoRoot(), "androidApp/src/main/AndroidManifest.xml")
        assertTrue(manifest.isFile, "the Android manifest must exist at " + manifest.path)

        val xml = manifest.readText()
        assertTrue(
            xml.contains("<uses-permission android:name=\"android.permission.READ_CONTACTS\" />"),
            "READ_CONTACTS must be declared, or the runtime dialog can never grant it",
        )
        val queries = between(xml, "<queries>", "</queries>")
        assertTrue(queries.isNotEmpty(), "the manifest must declare a <queries> block")
        assertTrue(
            queries.contains("com.android.contacts"),
            "package visibility must declare the contacts provider authority",
        )
    }

    @Test
    fun theMainActivityInstallsAndClearsTheContactsPermissionLauncher() {
        val code = source(MAIN_ACTIVITY)

        listOf(
            "AndroidContactsPermission.requester",
            "contactsPermissionLauncher",
            "Manifest.permission.READ_CONTACTS",
        ).forEach { token ->
            assertTrue(code.contains(token), "$MAIN_ACTIVITY must still wire $token")
        }
        assertTrue(
            code.contains("AndroidContactsPermission.requester = null"),
            "the launcher must be cleared with the Activity, like the notification one",
        )
    }

    @Test
    fun theAndroidActualReadsTheProviderLiterallyAndChecksThePermissionFirst() {
        val code = source(ANDROID_ACTUAL)

        listOf(
            "ContactsContract.Contacts.CONTENT_URI",
            "DISPLAY_NAME_PRIMARY",
            "LIKE ? ESCAPE",
            "Manifest.permission.READ_CONTACTS",
            "checkSelfPermission",
            "AndroidContactsPermission.request.request()",
            "Dispatchers.IO",
            "runCatching",
        ).forEach { token ->
            assertTrue(code.contains(token), "$ANDROID_ACTUAL must still use $token")
        }
    }

    @Test
    fun theIosInfoPlistDeclaresTheContactsUsageDescription() {
        val plist = File(repoRoot(), "iosApp/iosApp/Info.plist")
        assertTrue(plist.isFile, "the iOS Info.plist must exist at " + plist.path)

        val xml = plist.readText()
        assertTrue(
            xml.contains("<key>NSContactsUsageDescription</key>"),
            "without this key iOS terminates the app the moment it asks for access",
        )
        val description = between(xml, "<key>NSContactsUsageDescription</key>", "</string>")
        assertTrue(description.isNotBlank(), "the usage description must say why, not exist empty")
    }

    @Test
    fun theIosActualReadsTheContactsFrameworkAndAsksThroughTheStore() {
        val code = source(IOS_ACTUAL)

        listOf(
            "CNContactStore",
            "authorizationStatusForEntityType",
            "requestAccessForEntityType",
            "unifiedContactsMatchingPredicate",
            "CNContactPhoneNumbersKey",
            "CNContactPostalAddressesKey",
            "suspendCancellableCoroutine",
        ).forEach { token ->
            assertTrue(code.contains(token), "$IOS_ACTUAL must still use $token")
        }
    }

    @Test
    fun theCommonSeamDeclaresTheLookupAndTheRequestAndDegradesToAbsent() {
        val code = source(COMMON_SEAM)

        assertTrue(
            code.contains("suspend fun lookupContacts(query: String): List<ContactCandidate>"),
            "the lookup seam method",
        )
        assertTrue(
            code.contains("suspend fun requestPermission(permission: PlatformPermission): Boolean"),
            "the first-need request seam method (ADR 0005)",
        )
        assertTrue(
            code.contains("override suspend fun lookupContacts(query: String): List<ContactCandidate> = emptyList()"),
            "an unimplemented platform must answer absent rather than throw",
        )
        assertTrue(
            code.contains("override suspend fun requestPermission(permission: PlatformPermission): Boolean = false"),
            "an unimplemented platform must deny rather than pretend",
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
