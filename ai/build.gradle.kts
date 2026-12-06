// Build file for the "ai" module: semantic search and "Ask your notes", no UI.
// A library (like :speech): the app reaches it only through its small public API.
// Design: docs/design/semantic-search.md and docs/design/ask.md.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)  // Room's code generator, for the vectors database
    alias(libs.plugins.room) // exports the vectors database's schema to ai/schemas
}

android {
    namespace = "app.trace.ai"

    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 33
        // Keep rules for R8 that travel with this module into the app's release build
        // (LiteRT-LM's Kotlin classes are called from its native code by name).
        consumerProguardFiles("consumer-rules.pro")
    }
}

room {
    // vectors.db is rebuildable (every row is computed from a note), but its schema
    // is still exported, so a later change is a deliberate, reviewed step.
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    // LiteRT-LM: Google's on-device runtime for EmbeddingGemma 2 and Gemma 4
    // (decision 100). Brings LiteRT, its GPU delegate, Gson and coroutines.
    implementation(libs.litertlm.android)

    // The separate, rebuildable vectors database (decision 102).
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)

    implementation(libs.kotlinx.coroutines.core)

    // Unit tests that run on the PC's JVM, without a phone.
    testImplementation(libs.junit)
}
