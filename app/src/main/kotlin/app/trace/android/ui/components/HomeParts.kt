package app.trace.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.trace.android.ui.theme.KindShapeIcon
import app.trace.android.R
import app.trace.android.data.NoteType

/*
 * Small building blocks of the refreshed look (docs/design/ui-refresh.md, decision 270), shared by
 * every screen: the notes list, a note's page, a conversation, Ask (decision 300). One copy of each,
 * so a label or an icon looks the same wherever it appears.
 */

/** The thin outline around calm, flat surfaces: 1 dp in the theme's softest outline colour. */
@Composable
fun outlineBorder(): BorderStroke = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

/**
 * A small bold label above a group: "Today", "Related", "Summary", "Transcript", "Sources"…
 * In the new look (decision 614) it is the emphasized label style in the main colour: it marks where a
 * group starts without a line or a box. One style on every screen (decision 302).
 *
 * [hint] = a smaller, muted second part after it, e.g. "Tap a line to play it" next to "Transcript".
 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, hint: String? = null) {
    val style = MaterialTheme.typography.labelLargeEmphasized
    val color = MaterialTheme.colorScheme.primary
    if (hint == null) {
        Text(text, style = style, color = color, modifier = modifier)
        return
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Text(text, style = style, color = color)
        Text(
            hint,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp).weight(1f, fill = false),
        )
    }
}

/**
 * The space around a section label on a note's or conversation's page: room above it, a little
 * below. (In the notes list and Ask the label sits in a list that spaces it already.)
 */
fun Modifier.sectionLabelGap(): Modifier = padding(top = 16.dp, bottom = 4.dp)

/**
 * The one accent-coloured strip for a highlight, e.g. "Today: 3 older notes related to …".
 * Tappable when [onClick] is given.
 */
@Composable
fun AccentBanner(text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val shape = MaterialTheme.shapes.medium
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            // Only clickable when there is something to do on a tap (Modifier = "no change").
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

/**
 * The drawable for each kind of note, the same on every screen: a page with lines, a microphone,
 * two speech bubbles, a picture (decisions 300, 301).
 */
fun kindIcon(type: NoteType): Int = when (type) {
    NoteType.TEXT -> R.drawable.ic_note
    NoteType.VOICE -> R.drawable.ic_mic
    NoteType.CONVERSATION -> R.drawable.ic_conversation
    NoteType.SCREENSHOT -> R.drawable.ic_image
}

/**
 * The kind icon at the start of a list row: the kind's own MaterialShape and colours (decision 613),
 * the icon inside. Decorative (contentDescription null): the meta line already says the kind in words,
 * so TalkBack doesn't read it twice.
 */
@Composable
fun KindIcon(type: NoteType, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    KindShapeIcon(type, modifier, size)
}
