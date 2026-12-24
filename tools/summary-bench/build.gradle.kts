// PC-only measuring tool for conversation summaries (docs/design/conversation-summary.md). Not part of the app build.
plugins {
    kotlin("jvm") version "2.5.0"
    application
}
// The summariser code itself, straight from the :ai module (only its pure-Kotlin files).
val wt = "$rootDir/../../ai/src/main/kotlin"
kotlin {
    jvmToolchain(25)
    sourceSets["main"].kotlin.srcDir(wt)
    // The watcher's rule-based request detector, as the no-model baseline for "Suggested reminders" (TodoBench).
    sourceSets["main"].kotlin.srcDir("$rootDir/../../app/src/main/kotlin")
    sourceSets["main"].kotlin.srcDir("$rootDir/../../speech/src/main/kotlin") // Romanizer only (vision bench)
    sourceSets["main"].kotlin.include("app/trace/android/watcher/RequestDetector.kt", "app/trace/android/search/KeywordSearch.kt", "app/trace/android/search/LooseRoman.kt", "app/trace/android/search/TaskMatcher.kt", "app/trace/ai/Chunker.kt", "app/trace/ai/VectorIndex.kt", "app/trace/ai/SearchTuning.kt", "app/trace/ai/GemmaText.kt", "app/trace/ai/summary/**", "app/trace/ai/ask/**", "app/trace/ai/chat/**", "app/trace/ai/triage/**", "bench/**", "app/trace/speech/Romanizer.kt")
}
dependencies {
    implementation("com.google.ai.edge.litertlm:litertlm-jvm:0.20.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
}
application { mainClass.set("bench.MainKt"); applicationDefaultJvmArgs = listOf("-Xmx4g", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8") }
