// Root build file. It only declares which plugin versions the project uses;
// "apply false" means "load it, but don't switch it on here". The app module
// (app/build.gradle.kts) switches on the ones it needs.
plugins {
    alias(libs.plugins.android.application) apply false

    // Since AGP 9, Android builds compile Kotlin themselves ("built-in Kotlin"),
    // so this plugin is never applied. Declaring it here only pins the Kotlin
    // compiler to the catalog's version instead of the older one AGP ships with.
    alias(libs.plugins.kotlin.android) apply false

    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
}
