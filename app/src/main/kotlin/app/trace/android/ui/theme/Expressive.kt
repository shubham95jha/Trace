@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package app.trace.android.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ripple
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import app.trace.android.R
import app.trace.android.data.NoteType
import app.trace.android.ui.components.kindIcon

/*
 * The shared Material 3 Expressive parts (docs/design/new-look.md). Three of them are still marked
 * "experimental" by Google (LoadingIndicator, MaterialShapes, the wavy progress line): they may be
 * renamed in a future Compose update. Every screen uses them only through this file, so such an
 * update means fixing this one file.
 */

// ---------------------------------------------------------------------------------------------
// Shapes for kinds of things (decision 613)
// ---------------------------------------------------------------------------------------------

/** One MaterialShape per note kind, so you can tell kinds apart without reading the icon. */
fun kindPolygon(type: NoteType): RoundedPolygon = when (type) {
    NoteType.TEXT -> MaterialShapes.Square
    NoteType.VOICE -> MaterialShapes.Circle
    NoteType.CONVERSATION -> MaterialShapes.Clover4Leaf
    NoteType.SCREENSHOT -> MaterialShapes.Cookie4Sided
}

/** Trace's own answers (Ask, Chat): a soft burst. */
val AnswerPolygon: RoundedPolygon get() = MaterialShapes.SoftBurst

/** People (avatars) and the lock screen: a 9-scallop cookie. */
val PersonPolygon: RoundedPolygon get() = MaterialShapes.Cookie9Sided

/** The fill and icon colour of each kind's shape, taken from the colour scheme. */
@Composable
fun kindColours(type: NoteType): ChipColours {
    val c = MaterialTheme.colorScheme
    return when (type) {
        NoteType.TEXT -> ChipColours(c.secondaryContainer, c.onSecondaryContainer)
        NoteType.VOICE -> ChipColours(c.tertiaryContainer, c.onTertiaryContainer)
        NoteType.CONVERSATION -> ChipColours(c.primaryContainer, c.onPrimaryContainer)
        NoteType.SCREENSHOT -> ChipColours(c.surfaceContainerHighest, c.onSurfaceVariant)
    }
}

/**
 * An icon inside a coloured MaterialShape. Decorative unless [contentDescription] is given.
 * `toShape()` turns Google's polygon into a Compose Shape that clip() can use.
 */
@Composable
fun ShapedIcon(
    @DrawableRes icon: Int,
    polygon: RoundedPolygon,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    contentDescription: String? = null,
) {
    Box(
        modifier = modifier.size(size).clip(polygon.toShape()).background(container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription, tint = content, modifier = Modifier.size(size * 0.5f))
    }
}

/** The kind's icon in the kind's shape and colours: the leading picture of every list row. */
@Composable
fun KindShapeIcon(type: NoteType, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val colours = kindColours(type)
    ShapedIcon(kindIcon(type), kindPolygon(type), colours.container, colours.content, modifier, size)
}

/** Initials (or a number) in a coloured cookie shape: people and speakers. */
@Composable
fun ShapedLetter(
    letter: String,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    polygon: RoundedPolygon = PersonPolygon,
) {
    Box(
        modifier = modifier.size(size).clip(polygon.toShape()).background(container),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            letter,
            color = content,
            style = if (size >= 40.dp) MaterialTheme.typography.titleMediumEmphasized else MaterialTheme.typography.labelMediumEmphasized,
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Waiting (decision 617)
// ---------------------------------------------------------------------------------------------

/** Waiting with no percentage: a shape that morphs through seven forms while turning. */
@Composable
fun TraceLoading(modifier: Modifier = Modifier, size: Dp = 48.dp, color: Color = MaterialTheme.colorScheme.primary) {
    LoadingIndicator(modifier = modifier.size(size), color = color)
}

/** The same in a filled circle: for a bigger wait shown on its own (Ask reading notes). */
@Composable
fun TraceContainedLoading(modifier: Modifier = Modifier, size: Dp = 48.dp) {
    ContainedLoadingIndicator(modifier = modifier.size(size))
}

/**
 * A known percentage: the wavy line. [progress] is a function (`{ value }`) so it can change every
 * frame without redrawing the whole screen. [waving] = false flattens the wave (a paused player).
 */
@Composable
fun WavyProgress(progress: () -> Float, modifier: Modifier = Modifier, waving: Boolean = true) {
    LinearWavyProgressIndicator(
        progress = progress,
        modifier = modifier,
        amplitude = { if (waving) 1f else 0f },
    )
}

/**
 * A microphone level meter: a full-width wavy line whose waves grow with the voice ([level] 0..1, read
 * every frame) and flatten in silence. Used while recording and while enrolling your voice.
 */
@Composable
fun VoiceLevelWave(level: () -> Float, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    LinearWavyProgressIndicator(
        progress = { 1f },
        modifier = modifier,
        color = color,
        amplitude = { level().coerceIn(0.05f, 1f) },
    )
}

/** Busy, with no percentage, where a line fits better than a shape (inside a row). */
@Composable
fun WavyProgressIndeterminate(modifier: Modifier = Modifier) {
    LinearWavyProgressIndicator(modifier = modifier)
}

// ---------------------------------------------------------------------------------------------
// Grouped rows, Android 16 style (decision 612)
// ---------------------------------------------------------------------------------------------

/**
 * The shape of row [index] in a group of [count]: the group reads as one card with big outer corners
 * (24 dp) and small inner ones (6 dp); rows sit 2 dp apart. While [pressed], the row rounds fully,
 * with the theme's spring, so a press feels alive.
 */
@Composable
fun groupedShape(index: Int, count: Int, pressed: Boolean = false): Shape {
    val outer = 24.dp
    val inner = 6.dp
    val pressedCorner = 28.dp
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Dp>()
    val top by animateDpAsState(if (pressed) pressedCorner else if (index == 0) outer else inner, spec, label = "top")
    val bottom by animateDpAsState(if (pressed) pressedCorner else if (index == count - 1) outer else inner, spec, label = "bottom")
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/**
 * One row of a group (decision 612): its place in the group gives its corners, a press rounds it fully
 * with the theme's spring, and rows sit [GroupGap] apart. 56 dp tall at least: an easy target.
 */
@Composable
fun GroupedRow(
    index: Int,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    onLongClickLabel: String? = null,
    // The fill; a ticked note on the home list passes secondaryContainer.
    colour: Color = rowColour(),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val shape = groupedShape(index, count, pressed)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = if (index < count - 1) GroupGap else 0.dp)
            .clip(shape)
            .background(colour)
            .combinedClickable(
                interactionSource = interaction,
                indication = ripple(),
                onClickLabel = onClickLabel,
                onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = verticalAlignment,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

/**
 * A highlight above the home list (decision 616): "Today: 3 older notes related to …", "On this day".
 * A full-width card in a container colour with 28 dp corners and a shape at its start ([leading]).
 * Tapping it shows or hides its notes ([open] says which); [onHide] adds a ✕ labelled [hideLabel].
 */
@Composable
fun HighlightCard(
    text: String,
    container: Color,
    content: Color,
    open: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onHide: (() -> Unit)? = null,
    hideLabel: String = "Hide",
    leading: @Composable () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(MaterialTheme.shapes.extraLarge)
            .background(container)
            .clickable(onClickLabel = if (open) "Hide these notes" else "Show these notes", onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(start = 12.dp, end = if (onHide != null) 4.dp else 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading()
        // Two lines at most (decision 694): a hint above the notes, not a headline.
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = content,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onHide != null) {
            IconButton(onClick = onHide, shapes = IconButtonDefaults.shapes()) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = hideLabel, tint = content)
            }
        }
    }
}

/** The gap between rows of one group. */
val GroupGap: Dp = 2.dp

/** The fill of a grouped row: the lightest container on light paper, a raised one in dark mode. */
@Composable
fun rowColour(): Color {
    val c = MaterialTheme.colorScheme
    return if (c.surface.luminance() < 0.5f) c.surfaceContainer else c.surfaceContainerLowest
}

// ---------------------------------------------------------------------------------------------
// Top bars (decision 618)
// ---------------------------------------------------------------------------------------------

/** "🔒 Runs on this phone" under the Ask and Chat titles: the reassurance, now where you look first. */
@Composable
fun RunsOnThisPhone() {
    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painterResource(R.drawable.ic_lock),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(12.dp),
        )
        Text(
            "Runs on this phone",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

/** Trace's name with its burst shape, above each answer in Ask and Chat. */
@Composable
fun AnswerByline(label: String = "Trace") {
    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
        ShapedIcon(R.drawable.ic_home_ask, AnswerPolygon, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, size = 28.dp)
        Text(label, style = MaterialTheme.typography.labelLargeEmphasized, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Back arrow with the expressive press shape. */
@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) {
        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
    }
}

/**
 * The small top bar (Ask, Chat, settings screens): back, a bold title with an optional line under it,
 * actions on the right. Insets for the status bar are handled by TopAppBar itself.
 */
@Composable
fun TraceTopBar(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null,
    // A screen that already pads for the status bar itself passes WindowInsets(0) here.
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
) {
    TopAppBar(
        title = {
            Column {
                Text(title, style = MaterialTheme.typography.titleLargeEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                subtitle?.invoke()
            }
        },
        modifier = modifier,
        navigationIcon = { if (onBack != null) BackButton(onBack) },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        scrollBehavior = scrollBehavior,
        windowInsets = windowInsets,
    )
}

/**
 * The large top bar (a note, a conversation, a person): a big bold title that shrinks into a normal
 * bar as you scroll ([scrollBehavior] from `TopAppBarDefaults.exitUntilCollapsedScrollBehavior()`).
 */
@Composable
fun TraceLargeTopBar(
    title: String,
    onBack: (() -> Unit)?,
    scrollBehavior: TopAppBarScrollBehavior,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    // A screen with more under the bar (Timeline's filters) keeps one colour scrolled or not.
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(
        containerColor = MaterialTheme.colorScheme.surface,
        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
    ),
) {
    LargeFlexibleTopAppBar(
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        modifier = modifier,
        subtitle = subtitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        navigationIcon = { if (onBack != null) BackButton(onBack) },
        actions = actions,
        colors = colors,
        scrollBehavior = scrollBehavior,
    )
}
