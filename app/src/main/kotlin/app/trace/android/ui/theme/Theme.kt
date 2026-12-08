package app.trace.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.trace.android.ui.NoKeyboardLearning

/**
 * App-wide look. Colours come from your wallpaper (Material You), light or
 * dark following the phone's setting. minSdk 33 guarantees this API exists
 * (it needs Android 12), so there is no fallback palette to maintain.
 *
 * `content: @Composable () -> Unit` = "a piece of UI passed in". Every
 * screen is drawn inside TraceTheme { ... } and inherits these colours,
 * the text styles ([TraceTypography]) and the corner shapes ([TraceShapes]).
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

    MaterialTheme(colorScheme = colorScheme, typography = TraceTypography, shapes = TraceShapes) {
        NoKeyboardLearning(content)
    }
}

/**
 * Corner rounding for every Material part (decision 270). Material's defaults go from 4 dp (text boxes,
 * menus) to 28 dp (dialogs); the refreshed look (docs/design/ui-refresh.md) wants calm, evenly rounded
 * surfaces of 12–16 dp. So:
 * - extraSmall 8 dp: text boxes and drop-down menus (were 4 dp, which looked sharp next to everything else);
 * - small 10 dp: chips, small buttons;
 * - medium 12 dp: cards, the capture box, quick buttons;
 * - large 16 dp: bigger panels and sheets;
 * - extraLarge 24 dp: dialogs (a little less round than Material's 28 dp).
 *
 * `val` at the top level = created once for the whole app, like a Java static final field.
 */
val TraceShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/**
 * Text styles (decision 270). Material's defaults with three calm changes; sizes stay the same, so
 * nothing on any screen gets bigger or wraps differently:
 * - screen and section titles (titleLarge, headlines) are medium weight instead of regular, so a title
 *   reads as a title without needing a bigger size or a coloured bar behind it;
 * - small labels (labelSmall, labelMedium) have less letter spacing: Material spreads them out for
 *   buttons, which made the muted "Recent" / meta lines look shouty.
 *
 * `Typography()` gives Material's defaults; `.copy(...)` changes only the named properties, like a
 * Java builder that starts from an existing object.
 */
val TraceTypography: Typography = Typography().let { base ->
    base.copy(
        headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Medium),
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Medium),
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Medium),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Medium),
        labelMedium = base.labelMedium.copy(letterSpacing = 0.2.sp),
        labelSmall = base.labelSmall.copy(letterSpacing = 0.2.sp),
    )
}
