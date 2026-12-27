package app.trace.android.ui.theme

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.trace.speech.SpeakerLabels

/** Where Trace's colours come from (decision 611). */
enum class ColourSource { WALLPAPER, INK }

/**
 * How the home screen shows notes (decision 690): CARDS = a two-column grid of cards that show each note's
 * own lines, pictures and checklists, like Keep; LIST = one compact row per note, like Apple Notes.
 */
enum class NoteLayout { CARDS, LIST }

/**
 * The look settings, kept in their own small preferences file. One instance for the app ([get]).
 * [colours] is Compose state: changing it redraws every open screen at once, no restart needed.
 */
class LookSettings private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("look", Context.MODE_PRIVATE)

    var colours: ColourSource by mutableStateOf(
        if (prefs.getString(KEY_COLOURS, null) == ColourSource.INK.name) ColourSource.INK else ColourSource.WALLPAPER,
    )
        private set

    fun chooseColours(source: ColourSource) {
        colours = source
        prefs.edit().putString(KEY_COLOURS, source.name).apply()
    }

    var noteLayout: NoteLayout by mutableStateOf(
        if (prefs.getString(KEY_LAYOUT, null) == NoteLayout.LIST.name) NoteLayout.LIST else NoteLayout.CARDS,
    )
        private set

    fun chooseNoteLayout(layout: NoteLayout) {
        noteLayout = layout
        prefs.edit().putString(KEY_LAYOUT, layout.name).apply()
    }

    companion object {
        private const val KEY_COLOURS = "colours"
        private const val KEY_LAYOUT = "noteLayout"

        @Volatile private var instance: LookSettings? = null

        fun get(context: Context): LookSettings =
            instance ?: synchronized(this) {
                instance ?: LookSettings(context.applicationContext).also { instance = it }
            }
    }
}

/**
 * "Trace ink" (decision 611): indigo ink, a warm coral highlighter, slightly warm paper. Hand-picked
 * from Material's tone steps (containers at tone 90 / text on them at tone 30 in light mode, the
 * reverse in dark mode). Every text/background pair measures at least 6:1 contrast.
 */
val InkLight = lightColorScheme(
    primary = Color(0xFF4A53C0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDFE0FF),
    onPrimaryContainer = Color(0xFF2F3592),
    inversePrimary = Color(0xFFBEC2FF),
    secondary = Color(0xFF5C5D72),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE2E0F9),
    onSecondaryContainer = Color(0xFF454559),
    tertiary = Color(0xFF8F4C2C),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDBCB),
    onTertiaryContainer = Color(0xFF723518),
    background = Color(0xFFFBF8F4),
    onBackground = Color(0xFF1C1B1F),
    surface = Color(0xFFFBF8F4),
    onSurface = Color(0xFF1C1B1F),
    surfaceVariant = Color(0xFFE4E1EC),
    onSurfaceVariant = Color(0xFF47464F),
    surfaceTint = Color(0xFF4A53C0),
    inverseSurface = Color(0xFF313033),
    inverseOnSurface = Color(0xFFF4EFF4),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    outline = Color(0xFF787680),
    outlineVariant = Color(0xFFC8C5D0),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFBF8F4),
    surfaceDim = Color(0xFFDCD9D5),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F2EE),
    surfaceContainer = Color(0xFFF0ECE8),
    surfaceContainerHigh = Color(0xFFEAE6E2),
    surfaceContainerHighest = Color(0xFFE4E1DC),
)

val InkDark = darkColorScheme(
    primary = Color(0xFFBEC2FF),
    onPrimary = Color(0xFF1A2079),
    primaryContainer = Color(0xFF3239A6),
    onPrimaryContainer = Color(0xFFDFE0FF),
    inversePrimary = Color(0xFF4A53C0),
    secondary = Color(0xFFC5C4DD),
    onSecondary = Color(0xFF2E2F42),
    secondaryContainer = Color(0xFF45455A),
    onSecondaryContainer = Color(0xFFE2E0F9),
    tertiary = Color(0xFFFFB592),
    onTertiary = Color(0xFF552008),
    tertiaryContainer = Color(0xFF723518),
    onTertiaryContainer = Color(0xFFFFDBCB),
    background = Color(0xFF141316),
    onBackground = Color(0xFFE6E1E5),
    surface = Color(0xFF141316),
    onSurface = Color(0xFFE6E1E5),
    surfaceVariant = Color(0xFF47464F),
    onSurfaceVariant = Color(0xFFC8C5D0),
    surfaceTint = Color(0xFFBEC2FF),
    inverseSurface = Color(0xFFE6E1E5),
    inverseOnSurface = Color(0xFF313033),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF928F99),
    outlineVariant = Color(0xFF47464F),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF3A383C),
    surfaceDim = Color(0xFF141316),
    surfaceContainerLowest = Color(0xFF0F0E11),
    surfaceContainerLow = Color(0xFF1C1B1F),
    surfaceContainer = Color(0xFF201F23),
    surfaceContainerHigh = Color(0xFF2B292D),
    surfaceContainerHighest = Color(0xFF363438),
)

/** A chip's fill and the text/icon colour on it. */
data class ChipColours(val container: Color, val content: Color)

/**
 * Speaker colours (decision 611), replacing the five fixed colours ConversationActivity had:
 * - "Me": the scheme's primary container, so it follows the wallpaper;
 * - speakers 1 and 2: the tertiary and secondary containers, also from the scheme;
 * - speakers 3–5: three extra hues (green, teal, pink, from the old fixed list), as tone pairs that
 *   match the containers' contrast in light and dark mode;
 * - "?" (not sure who): a neutral grey container.
 * After speaker 5 the list repeats.
 */
@Composable
fun speakerColours(speaker: Int): ChipColours {
    val c = MaterialTheme.colorScheme
    val dark = c.surface.luminance() < 0.5f
    return when (speaker) {
        SpeakerLabels.ME -> ChipColours(c.primaryContainer, c.onPrimaryContainer)
        SpeakerLabels.UNKNOWN -> ChipColours(c.surfaceContainerHighest, c.onSurfaceVariant)
        else -> when ((speaker - 1).mod(5)) {
            0 -> ChipColours(c.tertiaryContainer, c.onTertiaryContainer)
            1 -> ChipColours(c.secondaryContainer, c.onSecondaryContainer)
            2 -> extra(dark, light = 0xFFC8F0C2, onLight = 0xFF1F5223)
            3 -> extra(dark, light = 0xFFBDEEF2, onLight = 0xFF004F55)
            else -> extra(dark, light = 0xFFFFD9E3, onLight = 0xFF7A1F3F)
        }
    }
}

/** A speaker's name written straight on the page, without their chip behind it. */
@Composable
fun speakerNameColour(speaker: Int): Color = readableOn(MaterialTheme.colorScheme.surface, speakerColours(speaker))

/**
 * The chip's tone that stands out more on [background]. Its text colour alone isn't enough: some wallpapers give
 * bright chips with dark text also in dark mode, and that text can't be read on a dark page (decision 990).
 */
internal fun readableOn(background: Color, chip: ChipColours): Color {
    fun contrast(c: Color): Float {
        val (a, b) = c.luminance() to background.luminance()
        return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
    }
    return if (contrast(chip.content) >= contrast(chip.container)) chip.content else chip.container
}

/** In dark mode the two tones swap: a deep container with light text on it. */
private fun extra(dark: Boolean, light: Long, onLight: Long): ChipColours =
    if (dark) ChipColours(Color(onLight), Color(light)) else ChipColours(Color(light), Color(onLight))
