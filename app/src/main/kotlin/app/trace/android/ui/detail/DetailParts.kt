package app.trace.android.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.trace.android.data.Note
import app.trace.android.ui.components.SectionLabel
import app.trace.android.ui.components.kindIcon
import app.trace.android.ui.components.sectionLabelGap
import app.trace.android.ui.formatShortDate
import java.time.ZonedDateTime

/*
 * The pieces shared by the note screen and the conversation screen, in the look of screen 3 of the
 * 2 Dec mockup (docs/design/ui-refresh.md, decision 280): a title, a muted meta line, #tags as small
 * chips, and the "Related" rows. Section labels and kind icons are the shared ones in ui/components
 * (decision 300).
 * Colours come from the theme only (Material You), so light and dark both work.
 */

/**
 * Title, meta line and tag chips at the top of a note or conversation.
 * [title] null: the caller draws the title itself (a text note's tappable first line).
 */
@Composable
fun DetailHeader(title: String?, meta: String, modifier: Modifier = Modifier, tags: List<String> = emptyList()) {
    Column(modifier) {
        if (title != null) Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
        Text(
            meta,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        if (tags.isNotEmpty()) TagChips(tags, Modifier.padding(top = 8.dp))
    }
}

/**
 * The note's #tags as small tinted chips. Only shown, not tappable yet: searching by a tag
 * from here needs the notes list's search (a later idea, decision 281).
 */
@Composable
fun TagChips(tags: List<String>, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.forEach { tag ->
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(8.dp)) {
                Text(
                    "#$tag",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

/**
 * "Related": up to three notes close in meaning (decision 283), one row each with a thin line above it,
 * like the mockup. Nothing at all when [notes] is empty (no search model, nothing close enough, still
 * looking), so the screen looks exactly as before then.
 */
@Composable
fun RelatedSection(notes: List<Note>, onOpen: (Note) -> Unit, modifier: Modifier = Modifier) {
    if (notes.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        SectionLabel("Related", Modifier.sectionLabelGap(), hint = "Close in meaning, found on this phone")
        notes.forEach { note -> RelatedRow(note, onClick = { onOpen(note) }) }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun RelatedRow(note: Note, onClick: () -> Unit) {
    // The date as the notes list shows it (decision 303): "10:15 am" today, "Yesterday", "5 Dec".
    val now = remember { ZonedDateTime.now() }
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            // 56 dp: a comfortable touch target for two lines of text (the minimum is 48).
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(kindIcon(note.type)),
                contentDescription = null, // the meta line below says the kind
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 12.dp).size(20.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(DetailText.title(note), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
}
