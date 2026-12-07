package app.trace.android.ui

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSession

/**
 * Asks the keyboard not to learn from anything typed inside [content]
 * (security review finding 7, DECISIONS.md #260).
 *
 * How a text box talks to the keyboard: when you tap one, Android asks the
 * screen for an [EditorInfo], a small form describing the box (text or
 * number, the Enter key's action, and a set of flags). One of those flags,
 * [EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING], means "don't remember what's
 * typed here": Gboard's incognito mode. The keyboard still suggests and
 * autocorrects from what it already knows; it just doesn't add Trace's words
 * to its personal dictionary or usage history.
 *
 * Compose's text fields have no switch for that flag (KeyboardOptions offers
 * only `privateImeOptions`, a different field). Instead, Compose lets a
 * screen step in between every text field below it and the keyboard
 * ([InterceptPlatformTextInput]). We use that to fill the form as usual and
 * then add the one flag. Everything else the field asked for (keyboard
 * type, Enter key, autocorrect) is left exactly as it was.
 *
 * Applied once, in TraceTheme, which every Trace screen is drawn in, so new
 * text fields are covered without anyone remembering to add it. Dialogs
 * opened from a screen (the Correct box) inherit it too.
 */
@Composable
fun NoKeyboardLearning(content: @Composable () -> Unit) {
    InterceptPlatformTextInput(NoLearningInterceptor, content)
}

/**
 * Runs each time a text field below [NoKeyboardLearning] connects to the
 * keyboard: hands Android the field's own request, wrapped in [NoLearningRequest].
 * `object` = a single shared instance (it holds no state).
 */
internal object NoLearningInterceptor : PlatformTextInputInterceptor {
    override suspend fun interceptStartInputMethod(
        request: PlatformTextInputMethodRequest,
        nextHandler: PlatformTextInputSession,
    ): Nothing = nextHandler.startInputMethod(NoLearningRequest(request))
}

/**
 * A text field's keyboard request with one change: after the field has filled
 * in the [EditorInfo] form (which overwrites `imeOptions` completely), the
 * no-learning flag is added on top. `or` = bitwise OR (`|` in Java): sets that
 * one bit and keeps every other.
 */
internal class NoLearningRequest(private val original: PlatformTextInputMethodRequest) : PlatformTextInputMethodRequest {
    override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
        val connection = original.createInputConnection(outAttributes)
        outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        return connection
    }
}
