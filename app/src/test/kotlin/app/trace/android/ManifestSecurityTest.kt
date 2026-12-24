package app.trace.android

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Guards Trace's front doors without a phone (security review, DECISIONS.md #202),
 * by reading the two source manifests and the screens' Kotlin files:
 *
 * - no INTERNET, and the rule that strips it from libraries is still there (#4, #13);
 * - only the components we chose are reachable by other apps, each with its guard;
 * - the unused Play delivery components LiteRT brings stay stripped (#262);
 * - the debug-only review-inbox door (#175) and the Speech lab stay out of the
 *   release app's manifest and code folders;
 * - every screen draws through setLockedContent, or is one of the two known
 *   LockExempt screens (#67, #69). AppLock's own check only fires when a debug build
 *   opens the forgotten screen; this one fires at `./gradlew test`.
 *
 * Adding a new exported component or a new lock-exempt screen makes this test fail on
 * purpose: change the expected lists below in the same commit, so the choice is reviewed.
 */
class ManifestSecurityTest {

    private val android = "http://schemas.android.com/apk/res/android"
    private val tools = "http://schemas.android.com/tools"

    private val mainManifest = File("src/main/AndroidManifest.xml")
    private val debugManifest = File("src/debug/AndroidManifest.xml")
    private val trialManifest = File("src/trial/AndroidManifest.xml") // "Trace test", made-up notes (decision 826)
    private val sourceRoots = listOf(File("src/main/kotlin"), File("src/debug/kotlin"))

    private fun parse(file: File): Element {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun Element.children(tag: String): List<Element> {
        val nodes = childNodes
        return (0 until nodes.length).map { nodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == tag }
    }

    private fun Element.android(attr: String): String? = getAttributeNS(android, attr).ifEmpty { null }

    /** A `tools:node="remove"` line: strips a library's component at merge time, declares nothing. */
    private fun Element.isRemoveRule(): Boolean = getAttributeNS(tools, "node") == "remove"

    private val componentTags = listOf("activity", "activity-alias", "service", "receiver", "provider")

    /** The components (activity, service, receiver, provider) declared in [manifest]'s application. */
    private fun components(manifest: Element): List<Element> {
        val app = manifest.children("application").single()
        return componentTags.flatMap { app.children(it) }.filterNot { it.isRemoveRule() }
    }

    /** ".MainActivity" → "app.trace.android.MainActivity"; full names stay as they are. */
    private fun className(component: Element): String {
        val name = component.android("name")!!
        return if (name.startsWith(".")) "app.trace.android$name" else name
    }

    // ---------------------------------------------------------------- network ----

    @Test
    fun internetIsStrippedAndNeverAskedFor() {
        val main = parse(mainManifest)
        val internet = main.children("uses-permission").filter { it.android("name") == "android.permission.INTERNET" }
        assertEquals("exactly one INTERNET line, the remove rule", 1, internet.size)
        assertEquals("remove", internet.single().getAttributeNS(tools, "node"))

        val debug = parse(debugManifest)
        assertTrue(
            "the debug manifest must not ask for INTERNET",
            debug.children("uses-permission").none { it.android("name") == "android.permission.INTERNET" },
        )
    }

    // ---------------------------------------------------------------- exported components ----

    private val expectedExportedMain = mapOf(
        // launcher icon
        "app.trace.android.MainActivity" to null,
        // "Save to Trace" in the share sheet and text-selection menu (LockExempt, #69)
        "app.trace.android.capture.CaptureActivity" to null,
        // only Android itself may bind it
        "app.trace.android.watcher.RequestListenerService" to "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
        // Quick Settings tile (#309): only the system UI may bind it; it opens a lock-gated screen
        "app.trace.android.shortcuts.RecordTileService" to "android.permission.BIND_QUICK_SETTINGS_TILE",
        // "New note" tile (#415): the same guard; it opens the lock-gated notes list or the add-only lock-screen card
        "app.trace.android.shortcuts.NoteTileService" to "android.permission.BIND_QUICK_SETTINGS_TILE",
        // home-screen widget (#410): the launcher's updates arrive as broadcasts. Another app could only make
        // it redraw; the PendingIntents it hands out open the lock-gated notes list.
        "app.trace.android.shortcuts.QuickCaptureWidget" to null,
        // The tasks widget (decision 668): like the capture widget, only the system sends APPWIDGET_UPDATE; its ticks
        // go to the non-exported TaskDoneReceiver through Trace's own PendingIntents.
        "app.trace.android.tasks.TasksWidget" to null,
    )

    private val expectedExportedDebug = mapOf(
        "app.trace.android.speechlab.SpeechLabActivity" to null,
        // only `adb shell` (or a system app) holds DUMP (#175)
        "app.trace.android.review.ReviewSyncReceiver" to "android.permission.DUMP",
        // read-only copies of a fixed list of files, for the PC scripts (decision 827)
        "app.trace.android.review.PcFilesProvider" to "android.permission.DUMP",
    )

    private fun exported(manifest: Element): Map<String, String?> =
        components(manifest).filter { it.android("exported") == "true" }.associate { className(it) to it.android("permission") }

    @Test
    fun onlyTheChosenComponentsAreExportedWithTheirGuards() {
        assertEquals(expectedExportedMain, exported(parse(mainManifest)))
        assertEquals(expectedExportedDebug, exported(parse(debugManifest)))
    }

    /**
     * LiteRT brings Play's model-delivery libraries (for models downloaded through the Play
     * Store), and with them 4 components Trace never uses (security review finding 11,
     * DECISIONS.md #262). The main manifest strips them at merge time.
     */
    private val removedPlayComponents = mapOf(
        "com.google.android.play.core.assetpacks.AssetPackExtractionService" to "service",
        "com.google.android.play.core.assetpacks.ExtractionForegroundService" to "service",
        "com.google.android.play.core.assetpacks.SessionStateBroadcastReceiver" to "receiver",
        "com.google.android.play.core.common.PlayCoreDialogWrapperActivity" to "activity",
    )

    @Test
    fun playDeliveryComponentsAreStripped() {
        val app = parse(mainManifest).children("application").single()
        val removed = componentTags.flatMap { tag ->
            app.children(tag).filter { it.isRemoveRule() }.map { it.android("name")!! to tag }
        }.toMap()
        assertEquals(removedPlayComponents, removed)
    }

    @Test
    fun everyComponentSaysWhetherItIsExported() {
        // Android 12+ refuses components with an intent-filter and no android:exported;
        // spelling it out everywhere keeps the choice visible in review.
        for (file in listOf(mainManifest, debugManifest)) {
            for (c in components(parse(file))) {
                assertTrue("${className(c)} in $file has no android:exported", c.android("exported") != null)
            }
        }
    }

    @Test
    fun traceTestAddsOnlyDumpGuardedDoorsAndItsNoteFillerStaysOutOfTheOtherApps() {
        val trial = parse(trialManifest)
        assertTrue("Trace test asks for no permission", trial.children("uses-permission").isEmpty())
        val doors = components(trial)
        assertEquals(
            setOf(
                "app.trace.android.trial.TrialNotesReceiver", "app.trace.android.trial.MicTestActivity",
                "app.trace.android.review.ReviewSyncReceiver", "app.trace.android.review.PcFilesProvider", // Trace dev's
            ),
            doors.map { className(it) }.toSet(),
        )
        for (door in doors) {
            assertEquals("android.permission.DUMP", door.android("permission"))
            assertTrue(door.children("intent-filter").isEmpty())
        }
        // The note filler turns the app lock off, and the recorder records when the PC says so: neither one's code may be
        // anywhere the real apps are built from.
        assertFalse("trial" in mainManifest.readText() || "trial" in debugManifest.readText())
        assertTrue(sourceRoots.flatMap { it.walk() }.none { file -> file.isFile && listOf("TrialNotes", "MicTestActivity").any { it in file.readText() } })
    }

    @Test
    fun reviewInboxDoorIsDumpOnlyAndHasNoIntentFilter() {
        val receiver = components(parse(debugManifest)).single { className(it).endsWith(".ReviewSyncReceiver") }
        assertEquals("android.permission.DUMP", receiver.android("permission"))
        assertTrue("an intent-filter would let broadcasts arrive without naming the class", receiver.children("intent-filter").isEmpty())
    }

    @Test
    fun debugOnlyCodeIsNotInTheReleaseApp() {
        val main = mainManifest.readText()
        assertFalse("ReviewSyncReceiver" in main)
        assertFalse("PcFiles" in main)
        assertFalse("SpeechLab" in main)
        // The classes themselves live only in src/debug, so the release build can't compile them in.
        val mainSources = File("src/main/kotlin").walk().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(mainSources.isNotEmpty())
        assertTrue(mainSources.none { "class ReviewSyncReceiver" in it.readText() || "class PcFiles" in it.readText() || "class SpeechLabActivity" in it.readText() })
    }

    @Test
    fun onlyTheAddOnlyNoteCardShowsOnThePhonesLockScreen() {
        // Decision 416: a screen drawn over the phone's lock screen can be used by anyone holding the phone.
        // Only the card that adds a note (and reads none) may do that, and only Trace itself may open it.
        val overLockScreen = listOf(mainManifest, debugManifest).flatMap { components(parse(it)) }
            .filter { it.android("showWhenLocked") == "true" || it.android("turnScreenOn") == "true" }
        assertEquals(listOf("app.trace.android.capture.LockScreenNoteActivity"), overLockScreen.map { className(it) })
        assertEquals("false", overLockScreen.single().android("exported"))
        val source = sourceOf("app.trace.android.capture.LockScreenNoteActivity")
        assertFalse("the card must not read notes", Regex("""noteDao|observe|getAll|search|drafts""", RegexOption.IGNORE_CASE).containsMatchIn(source.substringAfter("class LockScreenNoteActivity")))
        // Code can also ask for it at run time; nowhere in the release app may. (Debug-only SpeechLab does, for
        // timing runs on test clips, decision 69; it isn't in the release build, see debugOnlyCodeIsNotInTheReleaseApp.)
        val callers = File("src/main/kotlin").walk().filter { it.isFile && it.extension == "kt" }.toList()
            .filter { "setShowWhenLocked(" in it.readText() || "setTurnScreenOn(" in it.readText() }
        assertTrue(callers.map { it.name }.toString(), callers.isEmpty())
    }

    // ---------------------------------------------------------------- app lock ----

    private val expectedLockExempt = setOf(
        "app.trace.android.capture.CaptureActivity",    // shows only the text you just shared (#69)
        "app.trace.android.capture.LockScreenNoteActivity", // add-only card on the phone's lock screen, reads no notes (#416)
        "app.trace.android.speechlab.SpeechLabActivity", // debug only, test clips, never notes (#69)
    )

    /** The Kotlin file that declares [fullName]'s class. */
    private fun sourceOf(fullName: String): String {
        val pkg = fullName.substringBeforeLast('.')
        val simple = fullName.substringAfterLast('.')
        val declares = Regex("""^\s*(?:(?:open|abstract|internal|public)\s+)*class\s+$simple\b""", RegexOption.MULTILINE)
        // \s* before the line end also eats the "\r" of Windows line endings (git autocrlf).
        val inPackage = Regex("""^package\s+${Regex.escape(pkg)}\s*$""", RegexOption.MULTILINE)
        val files = sourceRoots.flatMap { root -> root.walk().filter { it.isFile && it.extension == "kt" }.toList() }
            .filter { file -> file.readText().let { inPackage.containsMatchIn(it) && declares.containsMatchIn(it) } }
        assertEquals("one file should declare $fullName", 1, files.size)
        return files.single().readText()
    }

    @Test
    fun everyScreenIsBehindTheLockOrAKnownExemption() {
        val activities = listOf(mainManifest, debugManifest).flatMap { file ->
            parse(file).children("application").single().children("activity").filterNot { it.isRemoveRule() }.map(::className)
        }
        assertTrue("the manifests should list Trace's screens", activities.size >= 9)

        val exempt = mutableSetOf<String>()
        for (activity in activities) {
            // AppLock only checks classes under app.trace.android (library screens are skipped).
            assertTrue("$activity is outside app.trace.android", activity.startsWith("app.trace.android."))
            val source = sourceOf(activity)
            val simple = activity.substringAfterLast('.')
            val isExempt = Regex("""class\s+$simple\b[^{]*\bLockExempt\b""").containsMatchIn(source)
            if (isExempt) {
                exempt += activity
            } else {
                assertTrue("$activity must draw through setLockedContent { }", "setLockedContent" in source)
                assertFalse(
                    "$activity calls setContent { } directly, which skips the lock",
                    Regex("""(?<![\w.])setContent\s*\{""").containsMatchIn(source),
                )
            }
        }
        assertEquals(expectedLockExempt, exempt)
    }
}
