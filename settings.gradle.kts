// settings.gradle.kts: the first file Gradle reads.
// It says WHERE to download things from, and WHICH modules make up the project.

pluginManagement {
    // Where Gradle looks for build plugins (the Android plugin, Kotlin, KSP, Room).
    repositories {
        // Google's Maven repository: Android Gradle Plugin and all androidx libraries.
        // The content filter means only these groups are ever requested from Google,
        // so a lookup for anything else never hits this repository.
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        // Maven Central: Kotlin, KSP and general Java/Kotlin libraries.
        mavenCentral()
    }
}

dependencyResolutionManagement {
    // Where Gradle looks for the libraries the app itself uses.
    // FAIL_ON_PROJECT_REPOS: a module may not quietly add its own repository.
    // Every download source is listed here, in one place.
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Trace"

// The modules that make up the project:
// - app:    the Android app itself (screens, database).
// - speech: speech-to-text engine (sherpa-onnx + Hinglish Swift), no UI.
//           A separate module so the app can only reach it through its small
//           public API, and so its 25 MB native library stays out of builds
//           that don't use it.
include(":app")
include(":speech")
// - recognizer-probe: a separate debug-only test app ("Trace probe", app.trace.probe)
//           that measures Android's own on-device speech recognizer. Not part of
//           Trace; see docs/design/android-recognizer.md.
include(":recognizer-probe")
// - ai:     semantic search + "Ask your notes": LiteRT-LM running EmbeddingGemma 2 and
//           Gemma 4 E2B, chunking, the separate vectors database. No UI.
//           Its own module for the same reason as :speech (small public API; the
//           native engine stays in one place). docs/design/semantic-search.md, ask.md.
include(":ai")
// - ai-bench: a separate debug-only test app ("Trace AI bench", app.trace.aibench)
//           that measures the :ai engines on the phone with synthetic notes.
//           Never touches Trace's data. See docs/design/semantic-search.md.
include(":ai-bench")
