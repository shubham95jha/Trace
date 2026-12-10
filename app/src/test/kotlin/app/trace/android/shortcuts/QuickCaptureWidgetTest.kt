package app.trace.android.shortcuts

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** The home-screen widget (decisions 410-414), checked without a phone. */
class QuickCaptureWidgetTest {

    private fun note(id: Long, text: String, type: NoteType = NoteType.TEXT, summary: String? = null) =
        Note(id = id, text = text, createdAt = id, type = type).copy(summary = summary)

    private val newest = listOf(
        note(3, "\n  Call the plumber about the kitchen tap\nsecond line"),
        note(2, "A: hello\nB: hi", type = NoteType.CONVERSATION, summary = "Planned Diwali travel. Then other things."),
        note(1, "an older note"),
    )

    @Test
    fun appLockOnShowsNoTitlesAtAll() {
        // Decision 413: the lock protects reading, and a widget is readable by anyone who sees the home screen.
        assertEquals(emptyList<QuickCaptureWidget.Title>(), QuickCaptureWidget.titles(newest, appLockOn = true))
    }

    @Test
    fun appLockOffShowsTheTwoNewestTitlesAndWhichNoteATapOpens() {
        val titles = QuickCaptureWidget.titles(newest, appLockOn = false)
        assertEquals(
            listOf(
                QuickCaptureWidget.Title(3, "Call the plumber about the kitchen tap"),
                QuickCaptureWidget.Title(2, "Planned Diwali travel."), // a conversation: its summary, not "A: hello"
            ),
            titles,
        )
    }

    @Test
    fun noNotesYetMeansNoTitles() {
        assertEquals(emptyList<QuickCaptureWidget.Title>(), QuickCaptureWidget.titles(emptyList(), appLockOn = false))
    }

    // ---- the XML the launcher reads ----

    private val android = "http://schemas.android.com/apk/res/android"

    private fun parse(path: String): Element {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(File(path)).documentElement
    }

    @Test
    fun providerNeverWakesTraceOnATimerAndUsesTheLayout() {
        val provider = parse("src/main/res/xml/quick_capture_widget.xml")
        assertEquals("0", provider.getAttributeNS(android, "updatePeriodMillis"))
        assertEquals("@layout/widget_quick_capture", provider.getAttributeNS(android, "initialLayout"))
        assertEquals("home_screen", provider.getAttributeNS(android, "widgetCategory")) // not keyguard (decision 417)
    }

    @Test
    fun layoutUsesOnlyViewsALauncherWillDraw() {
        // A launcher shows "Can't load widget" for any view outside this list, and the build doesn't notice.
        val allowed = setOf("LinearLayout", "FrameLayout", "TextView", "ImageView")
        val layout = parse("src/main/res/layout/widget_quick_capture.xml")
        val nodes = layout.getElementsByTagName("*")
        val used = (0 until nodes.length).map { (nodes.item(it) as Element).tagName }.toSet() + layout.tagName
        assertTrue("not allowed in a widget: ${used - allowed}", allowed.containsAll(used))
        val source = File("src/main/res/layout/widget_quick_capture.xml").readText()
        for (id in listOf("widget_note", "widget_voice", "widget_title_1", "widget_title_2")) {
            assertTrue("$id is missing from the layout", "@+id/$id\"" in source)
        }
    }
}
