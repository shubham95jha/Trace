package app.trace.android.ui.detail

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.ui.components.SectionLabel
import app.trace.android.ui.components.sectionLabelGap
import app.trace.android.ui.formatShortDate
import app.trace.android.ui.theme.KindShapeIcon
import java.time.ZonedDateTime

/*
 * The pieces shared by the note screen and the conversation screen, in the new look
 * (docs/design/new-look.md): the kind's shape with the meta line, a big bold title, #tags as small
 * chips, and "Related" as a sideways row of cards.
 * Colours come from the theme only (wallpaper or Trace ink), so light and dark both work.
 */

/** The style of a note's or conversation's title: big and bold (decision 614). */
@Composable
fun detailTitleStyle() = MaterialTheme.typography.headlineMediumEmphasized

/**
 * The kind's shape and the meta line ("Voice note · 0:42 · 5 Dec 2026, 10:15 am"), above the title.
 * [type] null: the meta line alone.
 */
@Composable
fun DetailKindLine(meta: String, type: NoteType?, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (type != null) KindShapeIcon(type, Modifier.padding(end = 10.dp), size = 28.dp)
        Text(meta, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Kind and meta line, then the title and tag chips, at the top of a note or conversation.
 * [title] null: the caller draws the title itself (a text note's tappable first line) right after
 * this; [showMeta] false then skips the meta line (the caller already drew it above its title).
 */
@Composable
fun DetailHeader(
    title: String?,
    meta: String,
    modifier: Modifier = Modifier,
    tags: List<String> = emptyList(),
    type: NoteType? = null,
    showMeta: Boolean = true,
) {
    Column(modifier) {
        if (showMeta) DetailKindLine(meta, type, Modifier.padding(bottom = 8.dp))
        if (title != null) Text(title, style = detailTitleStyle(), color = MaterialTheme.colorScheme.onSurface)
        if (tags.isNotEmpty()) TagChips(tags, Modifier.padding(top = 10.dp))
    }
}

/**
 * The note's #tags as small tonal chips. Only shown, not tappable yet: searching by a tag
 * from here needs the notes list's search (a later idea, decision 281).
 */
@Composable
fun TagChips(tags: List<String>, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.forEach { tag ->
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.extraSmall) {
                Text(
                    "#$tag",
                    style = MaterialTheme.typography.labelLargeEmphasized,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

/**
 * "Related": up to three notes close in meaning (decision 283), as a sideways row of cards. Nothing at
 * all when [notes] is empty (no search model, nothing close enough, still looking).
 */
@Composable
fun RelatedSection(notes: List<Note>, onOpen: (Note) -> Unit, modifier: Modifier = Modifier) {
    if (notes.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        SectionLabel("Related", Modifier.sectionLabelGap(), hint = "Close in meaning, found on this phone")
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            notes.forEach { note -> RelatedCard(note, onClick = { onOpen(note) }) }
        }
    }
}

@Composable
private fun RelatedCard(note: Note, onClick: () -> Unit) {
    // The date as the notes list shows it (decision 303): "10:15 am" today, "Yesterday", "5 Dec".
    val now = remember { ZonedDateTime.now() }
    // Surface(onClick = …): a tappable card with the theme's ripple; 200 dp wide so a third card peeks in.
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.largeIncreased,
        modifier = Modifier.width(200.dp).heightIn(min = 120.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            KindShapeIcon(note.type, size = 32.dp)
            Text(
                DetailText.title(note),
                style = MaterialTheme.typography.titleSmallEmphasized,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                DetailText.relatedMeta(note) { formatShortDate(it, now) },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
