package app.trace.android.settings

/** The groups of the Settings screen, top to bottom. The notification kinds ([NoticeKind]) come after them. */
enum class SettingsGroup(val title: String) {
    EVERY_DAY("Every day"),
    CONVERSATIONS("Voice and conversations"),
    LOOK("Look"),
    PRIVACY("Privacy and backup"),
    CHECKING("How well Trace works"),
}

/**
 * Every row of Settings (decision 900) but the notifications. [about] is the line under the title; rows that are on or
 * off say that first. What a tap does: SettingsActivity.
 */
enum class SettingsItem(val group: SettingsGroup, val title: String, val about: String) {
    MORNING(SettingsGroup.EVERY_DAY, "Morning & digest", "The morning card, and Gemma's digest of your day"),
    REQUESTS(SettingsGroup.EVERY_DAY, "Requests from messages", "Which apps, at what time, and the AI filter"),
    SCREENSHOTS(SettingsGroup.EVERY_DAY, "Auto-import screenshots", "New screenshots become notes"),

    VOICE(SettingsGroup.CONVERSATIONS, "Your voice", "A 12-second sample, so Trace can label you \"Me\". Under the recording button"),
    FIXES(SettingsGroup.CONVERSATIONS, "My fixes", "Words Trace corrects by itself in new transcripts"),
    MODELS(SettingsGroup.CONVERSATIONS, "Models", "The files for speech, search and Gemma"),

    COLOURS(SettingsGroup.LOOK, "Colours", "Your wallpaper's, or Trace ink"),

    APP_LOCK(SettingsGroup.PRIVACY, "App lock", "Fingerprint or PIN, and blocking screenshots"),
    BACK_UP_NOW(SettingsGroup.PRIVACY, "Back up now", "Everything in one file, locked with your password"),
    RESTORE(SettingsGroup.PRIVACY, "Restore from backup", "Adds the notes that are missing"),
    AUTO_BACKUP(SettingsGroup.PRIVACY, "Automatic backups", "The folder, the password and the last result"),
    EXPORT(SettingsGroup.PRIVACY, "Export as Markdown", "Every note as plain text, not locked"),

    RATINGS(SettingsGroup.CHECKING, "Answer ratings", "Your 👍 and 👎 on Gemma's answers"),
    ERRORS(SettingsGroup.CHECKING, "Error log", "Crashes and failures, without your notes' words"),
}

/** "On · New screenshots become notes"; only [about] for a row that isn't on or off ([on] null). */
internal fun settingLine(on: Boolean?, about: String): String = when (on) {
    null -> about
    true -> "On · $about"
    false -> "Off · $about"
}
