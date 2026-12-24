// Build file for the "app" module: what the APK is, and what it depends on.
plugins {
    alias(libs.plugins.android.application) // build an installable app (APK)
    alias(libs.plugins.kotlin.compose)      // Kotlin compiler plugin that powers @Composable functions
    alias(libs.plugins.ksp)                 // runs code generators, here Room's
    alias(libs.plugins.room)                // Room's Gradle plugin: exports the database schema
}

/**
 * The version of the Room database declared in [path]: its `version = N`, read from the source itself, so the build
 * number below can't be forgotten when a database changes. Gradle notices when the file changes.
 */
fun databaseVersion(path: String): Int {
    val source = providers.fileContents(layout.projectDirectory.file(path)).asText.get()
    val found = Regex("""\bversion = (\d+)\b""").findAll(source).map { it.groupValues[1].toInt() }.toList()
    return found.singleOrNull() ?: error("Expected one \"version = N\" in $path, found ${found.size}")
}

/**
 * The build number (decision 820): trace.db's version, then inbox.db's in two digits. 15 and 2 make 1502.
 *
 * Android refuses to install a lower number over a higher one. So an older build, which can't read a newer database
 * and would crash at every start, can't replace a newer one (it did on 22 Dec 2026). Builds with the same database
 * versions have the same number and can replace each other freely.
 */
val buildNumber: Int = databaseVersion("src/main/kotlin/app/trace/android/data/TraceDatabase.kt") * 100 +
    databaseVersion("src/main/kotlin/app/trace/android/watcher/InboxDatabase.kt").also { check(it < 100) { "inbox.db's version no longer fits in two digits" } }

android {
    // Kotlin/Java package of the code and of the generated R class (resource IDs).
    namespace = "app.trace.android"

    // Compile against Android 17's API, including its first quarterly update (37.1).
    // Only decides which APIs the code may refer to while compiling on the PC; it
    // changes nothing at runtime. 37.1 because Compose 1.13 requires it.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        // The app's permanent identity on the phone (and on Play, if it ever goes there).
        // Changing it later = a different app; existing notes would not carry over.
        applicationId = "app.trace.android"

        // Oldest Android version the app installs on: 33 = Android 13. See docs/DECISIONS.md.
        minSdk = 33

        // "I've tested on Android 17 behaviour." Android applies its newest rules
        // (privacy, background limits, edge-to-edge) to the app.
        targetSdk = 37

        versionCode = buildNumber // integer Android uses to tell which build is newer (see above)
        versionName = "0.1.0"  // human-readable version shown in Settings

        // Only 64-bit ARM phones (every phone Trace targets, the Pixel 9 included). The speech
        // engine's native library already exists only for arm64-v8a; without this filter ML Kit's
        // OCR library would also ship for 3 other CPU types, ~30 MB for nothing (DECISIONS.md #119).
        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        // Runs the tests in src/androidTest/ on a phone (`./gradlew connectedDebugAndroidTest`).
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Only the phone's processor type. sherpa-onnx (:speech) is arm64-only already;
        // LiteRT-LM also ships x86_64 libraries (emulators), which would add ~12 MB
        // to an APK no emulator can run anyway (decision 100).
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        // Trace's own release key. The key file and its password live outside the
        // repo, in %USERPROFILE%\.gradle\gradle.properties (written once by
        // scripts/create-release-key.ps1). If they're missing, release builds are
        // simply left unsigned and debug builds are unaffected.
        val storePath = providers.gradleProperty("trace.release.storeFile").orNull
        val password = providers.gradleProperty("trace.release.storePassword").orNull
        if (storePath != null && password != null) {
            create("release") {
                storeFile = file(storePath)
                storePassword = password
                keyAlias = "trace"
                keyPassword = password // PKCS12 key stores use one password for both
            }
        }
    }

    buildTypes {
        // Development builds become a separate app, "Trace dev"
        // (app.trace.android.debug), with its own database. Experiments never
        // touch the notes in the real app. Signed with the automatic debug key.
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-dev"
        }
        // The app you use daily: shrunk and optimised by R8, signed with your key.
        release {
            isMinifyEnabled = true   // R8: removes unused code, shortens names
            isShrinkResources = true // then removes resources nothing refers to
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") // null = unsigned
        }
        // "Trace test" (decision 826): the release app's settings with made-up notes (src/trial). New versions are
        // tried here first. Its own app, so it can be cleared or broken without touching anyone's notes.
        create("trial") {
            initWith(getByName("release"))
            applicationIdSuffix = ".trial"
            versionNameSuffix = "-test"
            signingConfig = signingConfigs.getByName("debug") // no password needed
            matchingFallbacks += "release" // :speech and :ai have no "trial" build
            // `-Ptrial.slow` builds it like Trace dev's debug build instead, to compare the two speeds.
            if (providers.gradleProperty("trial.slow").isPresent) {
                isDebuggable = true
                isMinifyEnabled = false
                isShrinkResources = false
            }
        }
        // Trace dev at full speed (decision 829): the same app on the phone (same id, key, notes and PC doors) as the
        // debug build, but built like the release app. Either one installs over the other as a normal update.
        create("daily") {
            initWith(getByName("release"))
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-dev"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    // Both are Trace dev's and use its files in src/debug, its PC doors above all.
    sourceSets.getByName("daily") {
        manifest.srcFile("src/debug/AndroidManifest.xml")
        kotlin.directories.add("src/debug/kotlin")
        res.directories.add("src/debug/res")
    }
    sourceSets.getByName("trial").kotlin.directories.add("src/debug/kotlin") // R8 drops what its manifest doesn't name
    // Trace test's notes: the capture test's own file, copied at build time so there's one copy to keep.
    sourceSets.getByName("trial").assets.directories.add(layout.buildDirectory.dir("generated/trialNotes").get().asFile.path)

    buildFeatures {
        compose = true
    }
}

room {
    // Room writes a JSON description of the database here at every build.
    // Committed to git, these files let Room generate and check migrations later,
    // so a future schema change upgrades your notes instead of losing them.
    schemaDirectory("$projectDir/schemas")
}

val copyTrialNotes = tasks.register<Copy>("copyTrialNotes") {
    from("../scripts/capture-test/captures.json")
    into(layout.buildDirectory.dir("generated/trialNotes"))
}
tasks.configureEach { if (name.contains("Trial") && name != "copyTrialNotes") dependsOn(copyTrialNotes) }

// The build number, for BuildNumberTest: PC tests can't see the app's manifest.
tasks.withType<Test>().configureEach { systemProperty("trace.buildNumber", buildNumber) }

dependencies {
    // Compose: the BOM pins every Compose library to versions that work together.
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)   // Material 3 widgets (pulls in Compose UI, foundation, runtime)
    implementation(libs.androidx.activity.compose)    // setContent { } to host Compose in an Activity
    // Pinned above what activity/Compose bring (1.1.0): 1.2.0 fixes the crash when you swipe back while a
    // ⋮ menu is open ("This input is not added to any dispatcher"). DECISIONS.md #90.
    implementation(libs.androidx.navigationevent)
    implementation(libs.androidx.navigationevent.compose)

    // ViewModel: keeps screen state alive across rotation; viewModel() helper for Compose
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // collectAsStateWithLifecycle(): only listens to the database while the app is visible
    implementation(libs.androidx.lifecycle.runtime.compose)

    // Room: SQLite database with compile-time-checked queries
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)  // generates the DAO/database implementation at build time

    // Speech-to-text module: voice notes (and, in debug builds, the Speech lab).
    // Adds its 25 MB native library to every build, release included.
    implementation(project(":speech"))

    // Semantic search and "Ask your notes" (LiteRT-LM, EmbeddingGemma 2, Gemma 4 E2B).
    // Adds LiteRT-LM's native libraries (~25 MB for arm64). The models themselves are
    // imported by the user, never part of the APK (decision 105).
    implementation(project(":ai"))

    // Unit tests that run on the PC's JVM, without a phone (src/test/).
    testImplementation(libs.junit)
    // Tests that run on the phone (src/androidTest/); never part of the app itself.
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)

    // WorkManager: runs the nightly encrypted backup, even after a restart (docs/DECISIONS.md #42)
    implementation(libs.androidx.work.runtime)
    // Android has org.json built in, but the PC test runner only sees empty
    // stand-ins for Android's classes, so the backup tests get the real library.
    testImplementation(libs.org.json)
    // Real SQLite (with its native library for Windows/Linux/macOS) in PC tests only: runs the
    // database migrations against an actual database (MigrationTest). Never part of the app.
    testImplementation(libs.sqlite.jdbc)

    // Screenshot OCR (screenshots/): Google's ML Kit text recognition, Latin and Devanagari
    // scripts, with the models bundled in the APK (no download at run time; DECISIONS.md #111).
    implementation(libs.mlkit.text.latin)
    implementation(libs.mlkit.text.devanagari)
}
