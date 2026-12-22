// Build file for the "speech" module: on-device speech-to-text, no UI.
// A library (not an app): it becomes part of whichever app depends on it.
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.library)
}

android {
    // Package of this module's generated classes. Our own Kotlin code lives in
    // app.trace.speech; sherpa-onnx's Kotlin files keep their original package
    // com.k2fsa.sherpa.onnx, because the native library looks them up by that name.
    namespace = "app.trace.speech"

    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 33
        // Keep rules for R8 that travel with this module into the app's release build.
        consumerProguardFiles("consumer-rules.pro")
    }
}

dependencies {
    // Coroutines: run the slow native work off the main thread (withContext) and
    // allow only one transcription at a time (Mutex).
    implementation(libs.kotlinx.coroutines.core)

    // ONNX Runtime (Microsoft, MIT): IndicConformer run by Trace itself, so words come with confidence scores for
    // "unsure words" (decisions 540-549). The app keeps only its arm64 library (abiFilters in app/build.gradle.kts).
    implementation(libs.onnxruntime.android)

    // Unit tests that run on the PC's JVM, without a phone.
    testImplementation(libs.junit)
}

// ---------------------------------------------------------------------------
// The native library (src/main/jniLibs/arm64-v8a/libsherpa-onnx-jni.so) is not
// in git. scripts/get-sherpa-onnx.sh puts it there. Before every build, this
// task checks it's present and is exactly the file in sherpa-onnx.sha256, so a
// corrupted or swapped library never gets into the app.
// ---------------------------------------------------------------------------
val nativeLibPath = "src/main/jniLibs/arm64-v8a/libsherpa-onnx-jni.so"
val expectedNativeLibSha256: String = file("sherpa-onnx.sha256").readLines()
    .first { it.endsWith("  $nativeLibPath") }
    .substringBefore("  ")
val nativeLib = file(nativeLibPath)

val verifySherpaOnnx = tasks.register("verifySherpaOnnx") {
    description = "Checks the sherpa-onnx native library against speech/sherpa-onnx.sha256."
    doLast {
        check(nativeLib.isFile) {
            "Missing $nativeLib.\nRun this in Git Bash from the repo root: scripts/get-sherpa-onnx.sh"
        }
        val actual = MessageDigest.getInstance("SHA-256").digest(nativeLib.readBytes())
            .joinToString("") { "%02x".format(it) }
        check(actual == expectedNativeLibSha256) {
            "$nativeLib has SHA-256 $actual, expected $expectedNativeLibSha256.\n" +
                "Delete it and run scripts/get-sherpa-onnx.sh again."
        }
    }
}
tasks.named("preBuild") { dependsOn(verifySherpaOnnx) }
