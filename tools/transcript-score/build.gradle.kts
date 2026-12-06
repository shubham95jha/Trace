// PC-only tool: scores transcripts against the user's hand corrections (decision 160). Not part of the app build.
plugins {
    kotlin("jvm") version "2.5.0"
    application
}
// The word alignment and loose spelling rules come straight from the app, so the PC and the phone agree.
val root = "$rootDir/../.."
kotlin {
    jvmToolchain(17)
    sourceSets["main"].kotlin.srcDir("$root/app/src/main/kotlin")
    sourceSets["main"].kotlin.srcDir("$root/speech/src/main/kotlin")
    sourceSets["main"].kotlin.include(
        "app/trace/android/correction/WordAlign.kt",
        "app/trace/android/search/LooseRoman.kt",
        "app/trace/android/search/KeywordSearch.kt",
        "app/trace/speech/Romanizer.kt",
        "score/**",
    )
}
application { mainClass.set("score.MainKt"); applicationDefaultJvmArgs = listOf("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8") }
