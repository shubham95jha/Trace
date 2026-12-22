package app.trace.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.trace.android.ui.NoKeyboardLearning

/**
 * App-wide look: Material 3 Expressive (docs/design/new-look.md, decisions 610–615).
 *
 * - Colours: from your wallpaper (Material You) by default, or Trace's own "ink" palette when chosen
 *   ([LookSettings], [InkLight] / [InkDark]). Light or dark follows the phone's setting.
 * - Shapes: the expressive corner scale ([TraceShapes]).
 * - Type: emphasized titles and the phone's own Google font when it shares it ([TraceTypography]).
 * - Motion: `MotionScheme.expressive()`. Things you move (menus, toolbars, shape changes) spring a
 *   little past where they stop and settle; colour and fade changes don't (decision 615).
 *
 * `content: @Composable () -> Unit` = "a piece of UI passed in". Every screen is drawn inside
 * TraceTheme { ... } (through setLockedContent in lock/LockGate.kt, or directly in the two capture
 * popups), so changing this one function restyles the whole app.
 *
 * Not a colour, but here for the same reason: NoKeyboardLearning asks the keyboard not to learn from
 * anything typed in Trace (DECISIONS.md #260). Putting it in the one wrapper every screen already uses
 * means no text field can be forgotten.
 */
@Composable
fun TraceTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val colorScheme = when (LookSettings.get(context).colours) {
        ColourSource.INK -> if (dark) InkDark else InkLight
        ColourSource.WALLPAPER -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = TraceShapes,
        typography = TraceTypography,
    ) {
        NoKeyboardLearning(content)
    }
}

/**
 * Corner rounding for every Material part (decision 612). The expressive scale adds three bigger steps
 * (largeIncreased, extraLargeIncreased, extraExtraLarge) on top of the classic five:
 * - extraSmall 8 dp: text boxes, menus, tags;
 * - small 12 dp: chips, small buttons;
 * - medium 16 dp: cards and source cards;
 * - large 20 dp: transcript lines, panels;
 * - largeIncreased 24 dp: grouped list cards (outer corners);
 * - extraLarge 28 dp: dialogs, banners, sheets;
 * - extraLargeIncreased 32 dp and extraExtraLarge 48 dp: big hero surfaces.
 *
 * `val` at the top level = created once for the whole app, like a Java static final field.
 */
val TraceShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
    largeIncreased = RoundedCornerShape(24.dp),
    extraLargeIncreased = RoundedCornerShape(32.dp),
    extraExtraLarge = RoundedCornerShape(48.dp),
)

/**
 * The font (decision 614): Pixel phones carry Google's own font, and an app can ask the phone for it by
 * name instead of bundling a copy (nothing downloaded, no licence question). The newest name first;
 * when the phone doesn't share a name, Compose moves on to the next, and finally to Roboto, the default.
 * Weights are applied by Android on top of the one font file (they are variable fonts).
 */
private val GoogleSans: FontFamily = FontFamily(
    Font(DeviceFontFamilyName("google-sans-flex")),
    Font(DeviceFontFamilyName("google-sans")),
    Font(DeviceFontFamilyName("google-sans-flex"), FontWeight.Medium),
    Font(DeviceFontFamilyName("google-sans"), FontWeight.Medium),
    Font(DeviceFontFamilyName("google-sans-flex"), FontWeight.SemiBold),
    Font(DeviceFontFamilyName("google-sans"), FontWeight.SemiBold),
    Font(DeviceFontFamilyName("google-sans-flex"), FontWeight.Bold),
    Font(DeviceFontFamilyName("google-sans"), FontWeight.Bold),
)

/**
 * Text styles (decision 614). Material's expressive defaults, in the phone's Google font, with:
 * - the "Emphasized" styles (bold titles) used for screen titles and section labels: those are what
 *   make a screen look like a 2025 Google app;
 * - list sizes unchanged from before, so as many notes fit on a screen;
 * - small labels with less letter spacing (decision 270): Material spreads them out for buttons, which
 *   made the muted meta lines look shouty.
 *
 * `Typography()` gives Material's defaults; `.copy(...)` changes only the named properties, like a Java
 * builder that starts from an existing object. [font] applies the font family to one style.
 */
val TraceTypography: Typography = Typography().let { base ->
    fun TextStyle.font() = copy(fontFamily = GoogleSans)
    fun TextStyle.bold() = copy(fontFamily = GoogleSans, fontWeight = FontWeight.Bold)
    base.copy(
        displayLarge = base.displayLarge.font(),
        displayMedium = base.displayMedium.font(),
        displaySmall = base.displaySmall.font(),
        headlineLarge = base.headlineLarge.font().copy(fontWeight = FontWeight.Medium),
        headlineMedium = base.headlineMedium.font().copy(fontWeight = FontWeight.Medium),
        headlineSmall = base.headlineSmall.font().copy(fontWeight = FontWeight.Medium),
        titleLarge = base.titleLarge.font().copy(fontWeight = FontWeight.Medium),
        titleMedium = base.titleMedium.font(),
        titleSmall = base.titleSmall.font(),
        bodyLarge = base.bodyLarge.font(),
        bodyMedium = base.bodyMedium.font(),
        bodySmall = base.bodySmall.font(),
        labelLarge = base.labelLarge.font(),
        labelMedium = base.labelMedium.font().copy(letterSpacing = 0.2.sp),
        labelSmall = base.labelSmall.font().copy(letterSpacing = 0.2.sp),
        displayLargeEmphasized = base.displayLargeEmphasized.bold(),
        displayMediumEmphasized = base.displayMediumEmphasized.bold(),
        displaySmallEmphasized = base.displaySmallEmphasized.bold().copy(letterSpacing = (-0.5).sp),
        headlineLargeEmphasized = base.headlineLargeEmphasized.bold(),
        headlineMediumEmphasized = base.headlineMediumEmphasized.bold().copy(letterSpacing = (-0.25).sp),
        headlineSmallEmphasized = base.headlineSmallEmphasized.bold(),
        titleLargeEmphasized = base.titleLargeEmphasized.bold(),
        titleMediumEmphasized = base.titleMediumEmphasized.font().copy(fontWeight = FontWeight.SemiBold),
        titleSmallEmphasized = base.titleSmallEmphasized.font().copy(fontWeight = FontWeight.SemiBold),
        bodyLargeEmphasized = base.bodyLargeEmphasized.font(),
        bodyMediumEmphasized = base.bodyMediumEmphasized.font(),
        bodySmallEmphasized = base.bodySmallEmphasized.font(),
        labelLargeEmphasized = base.labelLargeEmphasized.bold(),
        labelMediumEmphasized = base.labelMediumEmphasized.font().copy(fontWeight = FontWeight.SemiBold),
        labelSmallEmphasized = base.labelSmallEmphasized.font().copy(fontWeight = FontWeight.SemiBold),
    )
}
