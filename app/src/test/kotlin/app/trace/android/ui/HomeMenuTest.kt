package app.trace.android.ui

import app.trace.android.settings.SettingsItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Home's ⋮ menu stays short, and nothing that was in it is lost (decision 900). */
class HomeMenuTest {

    @Test
    fun atMostSevenAndSettingsLast() {
        assertTrue(HomeMenuItem.entries.size <= 7)
        assertEquals(HomeMenuItem.SETTINGS, HomeMenuItem.entries.last())
    }

    @Test
    fun everythingFromTheOldMenuHasAPlace() {
        // The old menu's 17 items, top to bottom, and what each is called now.
        val now = mapOf(
            "Export as Markdown" to SettingsItem.EXPORT.title,
            "Models" to SettingsItem.MODELS.title,
            "My fixes" to SettingsItem.FIXES.title,
            "Conversation mode" to HomeMenuItem.RECORD.label,
            "Chat with Gemma (no notes)" to HomeMenuItem.CHAT.label,
            "Timeline" to HomeMenuItem.TIMELINE.label,
            "Import images" to HomeMenuItem.IMPORT_IMAGES.label,
            "Auto-import screenshots" to SettingsItem.SCREENSHOTS.title,
            "Back up now" to SettingsItem.BACK_UP_NOW.title,
            "Restore from backup" to SettingsItem.RESTORE.title,
            "Automatic backups" to SettingsItem.AUTO_BACKUP.title,
            "App lock" to SettingsItem.APP_LOCK.title,
            "Error log" to SettingsItem.ERRORS.title,
            "Requests to review" to HomeMenuItem.REQUESTS.label,
            "Morning & digest" to SettingsItem.MORNING.title,
            "Answer ratings" to SettingsItem.RATINGS.title,
            "Colours" to SettingsItem.COLOURS.title,
        )
        assertEquals(17, now.size)
        val renamed = now.filter { (old, new) -> old != new }
        assertEquals(mapOf("Conversation mode" to "Record a conversation", "Requests to review" to "Requests from messages"), renamed)
    }
}
