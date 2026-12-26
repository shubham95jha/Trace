package app.trace.android.settings

import android.app.NotificationManager
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {

    @Test
    fun everyGroupHasRowsAndNoTitleTwice() {
        assertEquals(SettingsGroup.entries.toSet(), SettingsItem.entries.map { it.group }.toSet())
        assertEquals(SettingsItem.entries.size, SettingsItem.entries.map { it.title }.toSet().size)
    }

    @Test
    fun rowsSayOnOrOffFirst() {
        assertEquals("On · x", settingLine(true, "x"))
        assertEquals("Off · x", settingLine(false, "x"))
        assertEquals("x", settingLine(null, "x"))
    }

    // ---- notifications (decision 901) ----

    @Test
    fun aKindLeadsToWhereItCanBeChanged() {
        fun lead(allowed: Boolean, blocked: Boolean, on: Boolean?) = noticeState(allowed, blocked, on).run { label to lead }
        val android = "Off in Android's settings"
        // Without a switch of its own: Android's.
        assertEquals("On" to NoticeLead.ANDROID_KIND, lead(allowed = true, blocked = false, on = null))
        assertEquals(android to NoticeLead.ANDROID_KIND, lead(allowed = true, blocked = true, on = null))
        assertEquals(android to NoticeLead.ANDROID_ALL, lead(allowed = false, blocked = true, on = null))
        // With one: Trace's, unless only Android is in the way.
        assertEquals("On" to NoticeLead.TRACE, lead(allowed = true, blocked = false, on = true))
        assertEquals("Off" to NoticeLead.TRACE, lead(allowed = false, blocked = true, on = false))
        assertEquals(android to NoticeLead.ANDROID_KIND, lead(allowed = true, blocked = true, on = true))
        assertEquals(android to NoticeLead.ANDROID_ALL, lead(allowed = false, blocked = false, on = true))
    }

    /** Settings may make a channel before its feature does, and the first one decides its sound: both must be the same. */
    @Test
    fun theChannelsAreTheFeaturesOwn() {
        val importance = mapOf(
            "HIGH" to NotificationManager.IMPORTANCE_HIGH,
            "DEFAULT" to NotificationManager.IMPORTANCE_DEFAULT,
            "LOW" to NotificationManager.IMPORTANCE_LOW,
        )
        val made = Regex("""NotificationChannel\(CHANNEL, "([^"]+)", NotificationManager\.IMPORTANCE_(\w+)\)\.apply \{\s*description = "([^"]+)"([^}]*)}""")
        val inFeatures = File("src/main/kotlin").walk().filter { it.extension == "kt" && it.name != "NoticeKinds.kt" }.flatMap { file ->
            val code = file.readText()
            val channels = made.findAll(code).map { m ->
                val id = Regex("""const val CHANNEL = "([^"]+)"""").find(code)!!.groupValues[1]
                listOf(id, m.groupValues[1], m.groupValues[3], importance.getValue(m.groupValues[2]), "VISIBILITY_PRIVATE" in m.groupValues[4])
            }.toList()
            assertEquals("${file.name}: a channel this test can't read", Regex("""[ (]NotificationChannel\(""").findAll(code).count(), channels.size)
            channels
        }.toSet()
        assertTrue(inFeatures.isNotEmpty())
        assertEquals(inFeatures, NoticeKind.entries.map { listOf(it.channel, it.title, it.description, it.importance, it.private) }.toSet())
    }
}
