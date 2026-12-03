// Build file for the "app" module: what the APK is, and what it depends on.
plugins {
    alias(libs.plugins.android.application) // build an installable app (APK)
    alias(libs.plugins.kotlin.compose)      // Kotlin compiler plugin that powers @Composable functions
    alias(libs.plugins.ksp)                 // runs code generators, here Room's
    alias(libs.plugins.room)                // Room's Gradle plugin: exports the database schema
}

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

        versionCode = 1        // integer Android uses to tell which build is newer
        versionName = "0.1.0"  // human-readable version shown in Settings
    }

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

dependencies {
    // Compose: the BOM pins every Compose library to versions that work together.
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)   // Material 3 widgets (pulls in Compose UI, foundation, runtime)
    implementation(libs.androidx.activity.compose)    // setContent { } to host Compose in an Activity

    // ViewModel: keeps screen state alive across rotation; viewModel() helper for Compose
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // collectAsStateWithLifecycle(): only listens to the database while the app is visible
    implementation(libs.androidx.lifecycle.runtime.compose)

    // Room: SQLite database with compile-time-checked queries
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)  // generates the DAO/database implementation at build time
}
