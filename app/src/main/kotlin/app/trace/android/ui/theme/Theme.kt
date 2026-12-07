package app.trace.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import app.trace.android.ui.NoKeyboardLearning

/**
 * App-wide look. Colours come from your wallpaper (Material You), light or
 * dark following the phone's setting. minSdk 33 guarantees this API exists
 * (it needs Android 12), so there is no fallback palette to maintain.
 *
 * `content: @Composable () -> Unit` = "a piece of UI passed in". Every
 * screen is drawn inside TraceTheme { ... } and inherits these colours.
 *
 * Not a colour, but here for the same reason: NoKeyboardLearning asks the
 * keyboard not to learn from anything typed in Trace (DECISIONS.md #260).
 * Putting it in the one wrapper every screen already uses means no text
 * field can be forgotten.
 */
@Composable
fun TraceTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colorScheme =
        if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

    MaterialTheme(colorScheme = colorScheme) {
        NoKeyboardLearning(content)
    }
}
