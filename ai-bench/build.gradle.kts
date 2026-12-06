// Build file for ":ai-bench": a tiny, separate test app ("Trace AI bench",
// app.trace.aibench) that measures the :ai engines (EmbeddingGemma 2, Gemma 4 E2B)
// on the phone with synthetic notes. Not part of Trace and never shipped.
//
// A separate app (its own applicationId) rather than a screen in Trace dev, so it
// can never touch Trace's data, and so it can run while another session is
// testing Trace dev on the same phone.
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "app.trace.aibench"

    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "app.trace.aibench"
        minSdk = 33
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        // The phone is arm64; skip LiteRT-LM's x86_64 libraries.
        ndk { abiFilters += "arm64-v8a" }
    }
}

dependencies {
    implementation(project(":ai"))
    implementation(libs.litertlm.android) // only to switch on LiteRT-LM's speed counters
    implementation(libs.kotlinx.coroutines.core)
}
