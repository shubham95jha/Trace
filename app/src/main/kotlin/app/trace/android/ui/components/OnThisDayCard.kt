@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.trace.android.ui.components

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.trace.android.data.Note
import app.trace.android.ui.theme.HighlightCard
import app.trace.android.ui.theme.ShapedLetter
import java.time.ZonedDateTime

/**
 * The "On this day" card above the home list (decision 385): one line, tap to show the notes, ✕ to hide it
 * until tomorrow. Nothing at all when no note was written a week, a month or a year ago today.
 * New look (decision 616): a secondaryContainer card with 28 dp corners and today's date in a sunny shape.
 * [row] draws a note as on the list (its place in the group and the group's size), so tapping one opens it.
 */
@Composable
fun OnThisDayCard(notes: List<Note>, now: ZonedDateTime, modifier: Modifier = Modifier, row: @Composable (Note, Int, Int) -> Unit) {
    val context = LocalContext.current
    val today = now.toLocalDate().toString()
    var hiddenOn by remember { mutableStateOf(prefs(context).getString(KEY_HIDDEN, null)) }
    var open by rememberSaveable { mutableStateOf(false) }
    val groups = remember(notes, today) { onThisDay(notes, now) }
    if (groups.isEmpty() || hiddenOn == today) return
    val c = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        HighlightCard(
            text = onThisDayText(groups),
            // A calm tonal card; the colour is in its badge only (decision 694).
            container = c.surfaceContainerHigh,
            content = c.onSurface,
            open = open,
            onClick = { open = !open },
            onHide = {
                prefs(context).edit().putString(KEY_HIDDEN, today).apply()
                hiddenOn = today
            },
            hideLabel = "Hide until tomorrow",
        ) {
            ShapedLetter(now.dayOfMonth.toString(), c.secondaryContainer, c.onSecondaryContainer, size = 36.dp, polygon = MaterialShapes.Sunny)
        }
        if (open) {
            groups.forEach { group ->
                SectionLabel(group.label, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp))
                group.notes.forEachIndexed { i, note -> row(note, i, group.notes.size) }
            }
        }
    }
}

private const val KEY_HIDDEN = "onThisDayHiddenOn"

private fun prefs(context: Context) = context.getSharedPreferences("home", Context.MODE_PRIVATE)
