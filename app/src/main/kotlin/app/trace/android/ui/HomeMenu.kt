package app.trace.android.ui

/**
 * Home's ⋮ menu, top to bottom (decision 900): things to do or look at. Whatever you set once belongs in Settings
 * (settings/SettingsItems.kt). At most seven: HomeMenuTest.
 */
enum class HomeMenuItem(val label: String) {
    RECORD("Record a conversation"),
    TIMELINE("Timeline"),
    REQUESTS("Requests from messages"),
    IMPORT_IMAGES("Import images"),
    CHAT("Chat with Gemma (no notes)"),
    SETTINGS("Settings"),
}
