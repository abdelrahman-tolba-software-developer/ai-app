import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

// Lumi's design system names three faces (Red Hat Display, Commissioner,
// Spline Sans Mono) and ships companion artwork, so the shared module owns
// Compose resources. Naming the package explicitly keeps the generated `Res`
// out of the default `resources` package the UI code would otherwise import.
//
// iOS path, verified against a built .app rather than assumed: the `iosApp`
// target's "Kotlin Backend Check" phase calls `embedAndSignAppleFrameworkForXcode`,
// which pulls in `syncComposeResourcesForIos` and `assembleIosArm64MainResources`,
// and the resources land in `bonsaiApp.app/compose-resources/composeResources/
// com.bonsai.chat.res/{font,drawable}`. CMP 1.13 does *not* emit a
// `SharedResources.bundle`, so looking for one finds nothing and means no problem.
// No extra copy-sources build phase is needed.
//
// `syncComposeResourcesForIos` cannot be run on its own: it derives its output
// directory and target archs from Xcode's environment, so drive it through
// `xcodebuild` when checking the artefact. (There is no `provideOnly` property on
// this extension in CMP 1.13 — the resources are provided to both targets as-is.)
compose.resources {
    packageOfResClass = "com.bonsai.chat.res"
    publicResClass = false
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    listOf(
        iosArm64(),
        iosSimulatorArm64(),
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "Shared"
            // Must be dynamic: `linkerOpts` below only takes effect if there is
            // a real link step. With isStatic = true the binary is just an `ar`
            // archive of objects, so -force_load is silently ignored and the
            // bonsai_*/llama_* symbols stay undefined and break the app link.
            isStatic = false
            // llama.cpp / ggml static libraries produced by
            // native/ios/build-llama-xcframework.sh (see native/PIN.md)
            linkerOpts(
                "-force_load", "${rootProject.projectDir}/native/ios/prebuilt/libbonsai-bridge.a",
                // ggml-blas.o and ops.o reference vecLib (vDSP_*, cblas_sgemm);
                // the combined archive pulls libggml-blas.a in, so the framework
                // that supplies them must be named at the framework link.
                "-framework", "Accelerate",
            )
        }
        iosTarget.compilations.getByName("main").cinterops.create("bonsai") {
            defFile(file("src/nativeInterop/cinterop/bonsai.def"))
            packageName("com.bonsai.chat.cinterop")
            includeDirs(rootProject.file("native/bridge"))
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.material3)
            implementation(libs.compose.components.resources)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            implementation(libs.okio)
            implementation(libs.ktor.client.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.okio.fakefilesystem)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.kotlinx.coroutines.android)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
    }
}

// android.newDsl=false (gradle.properties) keeps the classic LibraryExtension
// here: `externalNativeBuild { cmake }` (the JNI bridge build) is not exposed by
// AGP 9's com.android.kotlin.multiplatform.library DSL yet.
@Suppress("DEPRECATION")
android {
    namespace = "com.bonsai.chat.shared"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    compileSdkMinor = libs.versions.android.compileSdkMinor.get().toInt()
    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_static",
                    "-DBONSAI_ANDROID=ON",
                )
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
    }
    testOptions {
        // JVM unit tests have no Android framework: without this, an unmocked
        // android.util.Log call throws inside OkHttp's logger and distorts
        // anything measured through the HTTP client.
        unitTests.isReturnDefaultValues = true
    }
    externalNativeBuild {
        cmake {
            path = rootProject.file("native/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}
