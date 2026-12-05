// Build file for ":recognizer-probe": a tiny, separate test app ("Trace probe")
// that measures Android's own on-device speech recognizer (the Google engine
// behind SpeechRecognizer) on a recording. Not part of Trace and never shipped:
// it only exists to answer "could Trace use that engine?" (docs/design/android-recognizer.md).
//
// A separate app (its own applicationId) rather than a screen in Trace dev, so
// installing it can never touch Trace's data, and so it has none of Trace's code.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.trace.probe"

    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "app.trace.probe"
        // 33 = Android 13: the first version where SpeechRecognizer can read audio
        // from a file (EXTRA_AUDIO_SOURCE) and report which languages are installed.
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.core)
}
