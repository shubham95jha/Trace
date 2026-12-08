package app.trace.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.data.NoteType

/*
 * Small building blocks of the refreshed look (docs/design/ui-refresh.md, decision 270), used by the
 * home screen. Kept apart from NotesScreen so any screen can use them after the branches are merged.
 */

/** The thin outline around calm, flat surfaces: 1 dp in the theme's softest outline colour. */
@Composable
fun outlineBorder(): BorderStroke = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

/**
 * A small muted label above a group: "Recent", "Related", "Summary"… Smaller and quieter than a title,
 * so the content stays what you notice.
 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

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

/** The drawable for each kind of note: lines of text, a microphone, two speech bubbles, a picture. */
fun kindIcon(type: NoteType): Int = when (type) {
    NoteType.TEXT -> R.drawable.ic_home_note
    NoteType.VOICE -> R.drawable.ic_mic
    NoteType.CONVERSATION -> R.drawable.ic_home_conversation
    NoteType.SCREENSHOT -> R.drawable.ic_home_image
}

/**
 * The kind icon at the start of a list row: a 36 dp rounded square in a soft tint, the icon inside.
 * Decorative (contentDescription null): the meta line already says the kind in words, so TalkBack
 * doesn't read it twice.
 */
@Composable
fun KindIcon(type: NoteType, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(kindIcon(type)),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(20.dp),
        )
    }
}
