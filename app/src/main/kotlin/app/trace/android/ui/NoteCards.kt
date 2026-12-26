@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)

package app.trace.android.ui

import android.graphics.Bitmap
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.TraceApplication
import app.trace.android.ui.components.kindIcon
import app.trace.android.ui.theme.TraceLoading
import app.trace.android.ui.theme.WavyProgress
import app.trace.android.ui.theme.kindColours
import app.trace.android.ui.theme.rowColour
import app.trace.android.voice.formatDuration
import app.trace.android.reminders.Reminder
import app.trace.android.reminders.ReminderTimes
import java.time.Instant
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * How the home screen draws one note (decisions 690–696). Two looks, switched from the top bar:
 * - a card in a two-column grid ([NoteCard]), the way Keep shows notes: the note's own lines, its picture,
 *   its checklist, with colour only where it says something (a voice note's length, a conversation);
 * - a compact row ([NoteListRow]), the way Apple Notes and Samsung Notes list them: a bold title and one
 *   line under it that starts with the time. Search results always use rows: a match needs a wide line.
 */

/**
 * One note as a card (decision 691). Top to bottom: its picture (screenshots and notes with an image), a
 * coloured chip for a recording's length, a bold title when the note has a short first line, the note's
 * own lines (up to [bodyLines]; boxes drawn as ☐ / ☑), then the time and #tags. A conversation Trace is
 * working on shows the loading shape and a wavy line instead of its text ([working]).
 * While selecting ([selecting]), every card shows a round tick in its corner; a ticked one is outlined.
 */
@Composable
internal fun NoteCard(
    note: Note,
    now: ZonedDateTime,
    working: NoteWork?,
    reminder: String?,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    below: (@Composable () -> Unit)? = null,
) {
    val card = remember(note) { cardText(note) }
    val tags = remember(note) { hashtags(note.text) }
    val date = remember(note, now) { formatShortDate(note.createdAt, now) }
    val c = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // Pressed, the card rounds a little more with the theme's spring (decision 612): it answers the finger.
    val corner by animateDpAsState(if (pressed) 32.dp else 22.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "corner")
    val shape = RoundedCornerShape(corner)
    Box(modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(if (selected) c.secondaryContainer else rowColour())
                .then(if (selected) Modifier.border(2.dp, c.primary, shape) else Modifier)
                .combinedClickable(
                    interactionSource = interaction,
                    indication = ripple(),
                    onLongClickLabel = if (onLongClick != null && !selecting) "Select" else null,
                    onLongClick = onLongClick,
                    onClick = onClick,
                ),
        ) {
            note.imageFile?.let { CardPicture(it, note.type) }
            Column(
                Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                KindChip(note)
                if (working != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TraceLoading(size = 28.dp)
                        Text("Processing…", style = MaterialTheme.typography.titleSmall, color = c.onSurfaceVariant)
                    }
                    Text(working.label, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    working.progress?.let { p -> WavyProgress({ p }, Modifier.fillMaxWidth()) }
                } else {
                    val muted = c.onSurfaceVariant
                    card.title?.let { title ->
                        Text(
                            checklistRowText(title, emptyList(), muted),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (note.transcriptPending) muted else c.onSurface,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (card.body.isNotEmpty()) {
                        // Without a title the text is the note itself, in the main text colour; under a title
                        // it's the rest, a step quieter.
                        Text(
                            cardLines(card.body, muted.copy(alpha = 0.6f)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (card.title == null) c.onSurface else muted,
                            maxLines = bodyLines(note, card),
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                CardFooter(date, note, tags, reminder)
                below?.invoke()
            }
        }
        if (selecting) SelectCircle(selected, Modifier.align(Alignment.TopEnd).padding(10.dp))
    }
}

/**
 * A card's text with its boxes drawn as ☐ / ☑ and ticked items struck through, line by line: the row
 * version ([checklistRowText]) reads one " · "-joined line, so on a card only the first line's box turned
 * into ☐ and a tick's strike-through ran on into the lines under it.
 */
@Composable
private fun cardLines(text: String, tickedColor: Color): AnnotatedString {
    val lines = text.split('\n')
    return buildAnnotatedString {
        lines.forEachIndexed { i, line ->
            if (i > 0) append('\n')
            append(checklistRowText(line, emptyList(), tickedColor))
        }
    }
}

/**
 * How many lines of text a card shows: fewer under a picture or a conversation's title, more for plain text.
 * Checked on the Pixel (decision 691): 10 lines made the first two cards walls of text; at 6 a screen holds
 * about six notes and each still shows enough to recognise it.
 */
private fun bodyLines(note: Note, card: CardText): Int = when {
    note.imageFile != null -> 2
    note.type == NoteType.CONVERSATION -> 3
    card.title == null -> 6
    else -> 4
}

/**
 * A recording's chip at the top of its card: the mic or the speech bubbles and the length, in the kind's
 * colours ("0:42", "Conversation · 33:49"). Text notes and screenshots have none: their text and picture
 * say what they are. TalkBack hears the kind ("Voice note, 0:42").
 */
@Composable
private fun KindChip(note: Note) {
    if (note.type != NoteType.VOICE && note.type != NoteType.CONVERSATION) return
    val colours = kindColours(note.type)
    val length = formatDuration(note.audioDurationMs ?: 0)
    val label = if (note.type == NoteType.CONVERSATION) "${conversationName(note)} · $length" else length
    Row(
        Modifier
            .clip(CircleShape)
            .background(colours.container)
            .padding(start = 8.dp, end = 10.dp, top = 4.dp, bottom = 4.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = if (note.type == NoteType.VOICE) "Voice note, $length" else label
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(kindIcon(note.type)), contentDescription = null, tint = colours.content, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = colours.content, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The card's last line: the time (or date) and the app a screenshot came from, then the #tags as small chips. */
@Composable
private fun CardFooter(date: String, note: Note, tags: List<String>, reminder: String?) {
    val c = MaterialTheme.colorScheme
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 2.dp),
    ) {
        val source = note.sourceApp?.takeIf { note.type == NoteType.SCREENSHOT }
        Text(
            if (source != null) "$source · $date" else date,
            style = MaterialTheme.typography.labelMedium,
            color = c.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (reminder != null) ReminderMark(reminder)
        tags.forEach { tag ->
            Text(
                "#$tag",
                style = MaterialTheme.typography.labelMedium,
                color = c.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(c.surfaceContainerHighest)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/** The small alarm clock on a note with a reminder (decision 904). TalkBack hears when: "Reminder Tomorrow 9:00 am". */
@Composable
private fun ReminderMark(text: String, modifier: Modifier = Modifier) {
    Icon(painterResource(R.drawable.ic_alarm), contentDescription = text, tint = MaterialTheme.colorScheme.primary, modifier = modifier.size(16.dp))
}

/** What [ReminderMark] says for [note], or null without a mark: no reminder, or one of an older note with the same id. */
internal fun reminderMark(reminder: Reminder?, note: Note, now: ZonedDateTime): String? =
    reminder?.takeIf { it.noteCreatedAt == note.createdAt }
        ?.let { "Reminder " + ReminderTimes.label(Instant.ofEpochMilli(it.at).atZone(now.zone).toLocalDateTime(), now.toLocalDateTime()) }

/**
 * The note's picture across the top of its card, cropped from the top (most screenshots say what they
 * are at the top), between a wide strip and a tall portrait. A grey block holds its place while it loads.
 */
@Composable
private fun CardPicture(imageFile: String, type: NoteType) {
    val context = LocalContext.current
    val widthPx = with(LocalDensity.current) { CARD_PICTURE_WIDTH.roundToPx() }
    val bitmap by produceState<Bitmap?>(null, imageFile) {
        value = withContext(Dispatchers.IO) { (context.applicationContext as TraceApplication).screenshots.store.thumbnail(imageFile, widthPx) }
    }
    val image = bitmap
    val ratio = image?.let { (it.width.toFloat() / it.height).coerceIn(0.75f, 1.8f) } ?: 1f
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (image != null) {
            Image(
                image.asImageBitmap(),
                contentDescription = if (type == NoteType.SCREENSHOT) "Screenshot" else "Picture",
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

/** Pictures are decoded this wide: a card is about 190 dp on a phone, a little more on a wide screen. */
private val CARD_PICTURE_WIDTH = 240.dp

/**
 * One note as a compact row (decision 692): a bold title, then one line that starts with the time, the
 * kind's small icon for recordings and screenshots, the #tags in the accent colour and the start of the
 * text. While searching ([words] not empty) the title and the line get two lines each, with the matches
 * marked, so you can see why a note was found. A small picture sits at the end for notes that have one.
 */
@Composable
internal fun NoteListRow(
    note: Note,
    words: List<String>,
    now: ZonedDateTime,
    working: NoteWork?,
    reminder: String?,
    index: Int,
    count: Int,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    below: (@Composable () -> Unit)? = null,
) {
    val text = remember(note) { rowText(note) }
    val title = remember(text) { stripLeadingTags(text.title).ifEmpty { text.title } }
    val preview = remember(note, text, words) { searchPreview(note, text, words) }
    val date = remember(note, now) { formatShortDate(note.createdAt, now) }
    val tags = remember(note) { hashtags(note.text) }
    val c = MaterialTheme.colorScheme
    val muted = c.onSurfaceVariant
    val searching = words.isNotEmpty()
    app.trace.android.ui.theme.GroupedRow(
        index = index,
        count = count,
        onClick = onClick,
        onLongClick = onLongClick,
        onLongClickLabel = if (onLongClick != null && !selecting) "Select" else null,
        colour = if (selected) c.secondaryContainer else rowColour(),
        modifier = Modifier.padding(horizontal = 16.dp),
    ) {
        when {
            selecting -> SelectCircle(selected)
            working != null -> TraceLoading(size = 32.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(
                if (working != null) AnnotatedString("Processing…") else checklistRowText(title, words, muted),
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = if (working != null || note.transcriptPending) muted else c.onSurface,
                maxLines = if (searching) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.Top) {
                kindGlyph(note.type)?.let { icon ->
                    Icon(
                        painterResource(icon),
                        contentDescription = kindName(note),
                        tint = kindColours(note.type).content.takeIf { c.surface.isLight() } ?: c.primary,
                        modifier = Modifier.padding(top = 2.dp, end = 4.dp).size(16.dp),
                    )
                }
                if (reminder != null) ReminderMark(reminder, Modifier.padding(top = 2.dp, end = 4.dp))
                val accent = c.primary
                val line = buildAnnotatedString {
                    withStyle(SpanStyle(color = c.onSurface, fontWeight = FontWeight.Medium)) { append(date) }
                    if (working != null) {
                        append("  ")
                        append(working.label)
                    } else {
                        if (tags.isNotEmpty()) {
                            append("  ")
                            withStyle(SpanStyle(color = accent)) { append(tags.joinToString(" ") { "#$it" }) }
                        }
                        if (preview.isNotEmpty()) {
                            append("  ")
                            append(checklistRowText(preview, words, muted.copy(alpha = 0.6f)))
                        }
                    }
                }
                Text(
                    line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                    maxLines = if (searching) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            working?.progress?.let { p -> WavyProgress({ p }, Modifier.fillMaxWidth().padding(top = 8.dp)) }
            below?.invoke()
        }
        note.imageFile?.let { app.trace.android.screenshots.ScreenshotThumbnail(it, Modifier.size(44.dp).clip(MaterialTheme.shapes.medium)) }
    }
}

/** The small icon on a row's second line: recordings and screenshots only (a text note needs none). */
@DrawableRes
private fun kindGlyph(type: NoteType): Int? = if (type == NoteType.TEXT) null else kindIcon(type)

private fun Color.isLight(): Boolean = (red * 0.299f + green * 0.587f + blue * 0.114f) > 0.5f

/**
 * The round tick shown while selecting (decision 693): an empty ring on every note, a filled tick on the
 * ticked ones, like Photos and Apple Notes, so you can see at once that taps now tick instead of open.
 */
@Composable
internal fun SelectCircle(selected: Boolean, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Box(
        modifier
            .size(26.dp)
            .semantics { stateDescription = if (selected) "Selected" else "Not selected" },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(Modifier.size(22.dp).clip(CircleShape).background(c.surface))
            Icon(painterResource(R.drawable.ic_check_circle), contentDescription = null, tint = c.primary, modifier = Modifier.size(26.dp))
        } else {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(c.surface.copy(alpha = 0.7f))
                    .border(2.dp, c.outline, CircleShape),
            )
        }
    }
}

/**
 * Lets a full-width item of the card grid (a group label, the banners) reach past the grid's side padding
 * ([pad]), so it lines up exactly as in the list look. Nothing changes when [pad] is 0.
 */
internal fun Modifier.fullBleed(pad: Dp): Modifier = if (pad == 0.dp) this else layout { measurable, constraints ->
    val side = pad.roundToPx()
    val width = constraints.maxWidth + 2 * side
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-side, 0) }
}

/** Spacing of the card grid: its side padding, and the gap between cards. */
internal val GRID_SIDE: Dp = 12.dp
internal val GRID_GAP: Dp = 10.dp
