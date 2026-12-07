package app.trace.android.ui

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSession
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The keyboard is asked not to learn from Trace's text fields (security review
 * finding 7, DECISIONS.md #260), and nothing else about the field changes.
 *
 * Runs on the PC: EditorInfo here is Android's empty stand-in class, but its
 * fields are plain ints, which is all this needs. Whether Gboard actually goes
 * incognito is a phone check (`adb shell dumpsys input_method`).
 */
class NoKeyboardLearningTest {

    private val learningOff = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING

    /** A do-nothing InputConnection: only its identity matters here. */
    private val connection = Proxy.newProxyInstance(
        InputConnection::class.java.classLoader,
        arrayOf(InputConnection::class.java),
    ) { _, _, _ -> null } as InputConnection

    /**
     * Stands in for a real text field's request. Like Compose's own, it
     * overwrites imeOptions and inputType completely: the search box asks
     * for a Search key and autocorrect.
     */
    private val searchField = object : PlatformTextInputMethodRequest {
        override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
            outAttributes.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            outAttributes.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            return connection
        }
    }

    @Test
    fun theFlagIsAddedAfterTheFieldFillsTheForm() {
        val info = EditorInfo()
        val returned = NoLearningRequest(searchField).createInputConnection(info)

        assertTrue("no-learning flag set", info.imeOptions and learningOff != 0)
        assertSame("the field's own connection is used unchanged", connection, returned)
    }

    @Test
    fun everythingElseTheFieldAskedForIsKept() {
        val info = EditorInfo()
        NoLearningRequest(searchField).createInputConnection(info)

        assertEquals("Enter is still Search", EditorInfo.IME_ACTION_SEARCH, info.imeOptions and EditorInfo.IME_MASK_ACTION)
        assertTrue("other flags kept", info.imeOptions and EditorInfo.IME_FLAG_NO_EXTRACT_UI != 0)
        assertEquals(
            "keyboard type and autocorrect untouched",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT,
            info.inputType,
        )
    }

    private class Stop : RuntimeException()

    @Test
    fun theInterceptorHandsOnTheWrappedRequest() {
        var handedOn: PlatformTextInputMethodRequest? = null
        // Android's side of the chain: remembers the request instead of opening a keyboard.
        val system = object : PlatformTextInputSession {
            override val view: View get() = error("not used")
            override suspend fun startInputMethod(request: PlatformTextInputMethodRequest): Nothing {
                handedOn = request
                throw Stop()
            }
        }
        runBlocking {
            try {
                NoLearningInterceptor.interceptStartInputMethod(searchField, system)
            } catch (_: Stop) {
                // expected: the fake session never returns, like the real one
            }
        }

        val info = EditorInfo()
        handedOn!!.createInputConnection(info)
        assertTrue("what reaches Android carries the flag", info.imeOptions and learningOff != 0)
    }

    // ---------------------------------------------------------------- every screen ----

    /**
     * The interceptor lives in TraceTheme, so it covers a screen only if the
     * screen draws inside TraceTheme. Locked screens get it from setLockedContent;
     * the two LockExempt screens call setContent themselves.
     */
    @Test
    fun everyScreenDrawsInsideTraceTheme() {
        val theme = File("src/main/kotlin/app/trace/android/ui/theme/Theme.kt").readText()
        assertTrue("TraceTheme must wrap its content in NoKeyboardLearning", "NoKeyboardLearning(content)" in theme)

        // Only files that import Compose's setContent can call it; this skips the
        // notification builders' setContentTitle and AppLock's error message.
        val sources = listOf(File("src/main/kotlin"), File("src/debug/kotlin"))
            .flatMap { root -> root.walk().filter { it.isFile && it.extension == "kt" }.toList() }
            .filter { "import androidx.activity.compose.setContent" in it.readText() }
        // A real call, not one in `backticks` in a comment.
        val call = Regex("""(?<![\w.`])setContent\s*\{""")
        val wrapped = Regex("""(?<![\w.`])setContent\s*\{\s*TraceTheme\s*\{""")
        var calls = 0
        for (file in sources) {
            val text = file.readText()
            val n = call.findAll(text).count()
            calls += n
            assertEquals("${file.name}: every setContent { } must start with TraceTheme { }", n, wrapped.findAll(text).count())
        }
        // setLockedContent, CaptureActivity and the debug Speech lab.
        assertTrue("expected the 3 known setContent calls, found $calls", calls >= 3)
    }
}
