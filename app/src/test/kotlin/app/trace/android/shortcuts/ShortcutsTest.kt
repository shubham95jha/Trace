package app.trace.android.shortcuts

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * The app shortcuts (decision 308), checked without a phone: Android ignores a
 * shortcut with a mistake in it without saying anything, and a shortcut to the wrong
 * package would open the real Trace from Trace dev (or not open at all).
 */
class ShortcutsTest {

    private val android = "http://schemas.android.com/apk/res/android"

    private fun parse(path: String): Element {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(File(path)).documentElement
    }

    private fun Element.all(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun Element.android(attr: String): String = getAttributeNS(android, attr)

    private val intents = parse("src/main/res/xml/shortcuts.xml").all("intent")

    private fun packageString(path: String): String =
        parse(path).all("string").single { it.getAttribute("name") == "shortcut_target_package" }.textContent.trim()

    @Test
    fun everyIntentHasAnActionAndNamesTheAppThroughTheStringResource() {
        assertTrue(intents.isNotEmpty())
        for (intent in intents) {
            assertTrue("Android skips shortcut intents without an action", intent.android("action").isNotEmpty())
            assertEquals("@string/shortcut_target_package", intent.android("targetPackage"))
        }
    }

    @Test
    fun newNoteOpensOnlyTheNotesListWithTheExtraMainActivityReads() {
        // Decision 319: one screen (the notes list), and the extra NewNoteShortcut looks for.
        val shortcut = parse("src/main/res/xml/shortcuts.xml").all("shortcut").single { it.android("shortcutId") == "new_note" }
        val intent = shortcut.all("intent").single()
        assertEquals("app.trace.android.MainActivity", intent.android("targetClass"))
        val extra = intent.all("extra").single()
        assertEquals(NewNoteShortcut.EXTRA, extra.android("name"))
        assertEquals("true", extra.android("value"))
    }

    @Test
    fun everyShortcutHasItsWordsAndIcon() {
        val strings = parse("src/main/res/values/shortcuts.xml").all("string").map { it.getAttribute("name") }.toSet()
        val shortcuts = parse("src/main/res/xml/shortcuts.xml").all("shortcut")
        assertEquals(listOf("record_conversation", "ask_notes", "new_note", "tasks"), shortcuts.map { it.android("shortcutId") })
        for (shortcut in shortcuts) {
            for (attr in listOf("shortcutShortLabel", "shortcutLongLabel")) {
                val ref = shortcut.android(attr)
                assertTrue("$ref: no such string", ref.startsWith("@string/") && ref.removePrefix("@string/") in strings)
            }
            val icon = shortcut.android("icon")
            assertTrue("$icon: no such drawable", File("src/main/res/drawable/${icon.removePrefix("@drawable/")}.xml").exists())
        }
    }

    @Test
    fun thePackageMatchesEachBuild() {
        val gradle = File("build.gradle.kts").readText()
        val appId = Regex("""applicationId\s*=\s*"([^"]+)"""").find(gradle)!!.groupValues[1]
        // Trace dev's suffix, then Trace test's (decision 826), in the order build.gradle.kts has them.
        val (suffix, trial) = Regex("""applicationIdSuffix\s*=\s*"([^"]+)"""").findAll(gradle).map { it.groupValues[1] }.toList()
        assertEquals(appId, packageString("src/main/res/values/shortcuts.xml"))
        assertEquals(appId + suffix, packageString("src/debug/res/values/shortcuts.xml"))
        assertEquals(appId + trial, packageString("src/trial/res/values/trial.xml"))
    }

    @Test
    fun shortcutsOpenOnlyTraceScreensThatNoOtherAppCanOpen() {
        val activities = parse("src/main/AndroidManifest.xml").all("activity").associateBy {
            val name = it.android("name")
            if (name.startsWith(".")) "app.trace.android$name" else name
        }
        for (intent in intents) {
            val target = intent.android("targetClass")
            val activity = activities[target]
            assertTrue("$target is not a screen in the manifest", activity != null)
            // MainActivity is the launcher icon anyway; every other target stays closed to other apps.
            if (target != "app.trace.android.MainActivity") {
                assertEquals("$target must not be exported", "false", activity!!.android("exported"))
            }
        }
    }
}
