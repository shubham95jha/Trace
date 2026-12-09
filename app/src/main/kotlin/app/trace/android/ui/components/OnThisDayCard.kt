package app.trace.android.ui.components

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.data.Note
import java.time.ZonedDateTime

/**
 * The "On this day" card above the home list (decision 385): one line, tap to show the notes, ✕ to hide it
 * until tomorrow. Nothing at all when no note was written a week, a month or a year ago today.
 * [row] draws a note as on the list, so tapping one opens it as usual.
 */
@Composable
fun OnThisDayCard(notes: List<Note>, now: ZonedDateTime, modifier: Modifier = Modifier, row: @Composable (Note) -> Unit) {
    val context = LocalContext.current
    val today = now.toLocalDate().toString()
    var hiddenOn by remember { mutableStateOf(prefs(context).getString(KEY_HIDDEN, null)) }
    var open by rememberSaveable { mutableStateOf(false) }
    val groups = remember(notes, today) { onThisDay(notes, now) }
    if (groups.isEmpty() || hiddenOn == today) return
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .clickable { open = !open }
                .padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                onThisDayText(groups),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f).padding(vertical = 10.dp),
            )
            IconButton(onClick = {
                prefs(context).edit().putString(KEY_HIDDEN, today).apply()
                hiddenOn = today
            }) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "Hide until tomorrow", Modifier.size(18.dp))
            }
        }
        if (open) {
            groups.forEach { group ->
                Text(
                    group.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp),
                )
                group.notes.forEach { row(it) }
            }
        }
    }
}

private const val KEY_HIDDEN = "onThisDayHiddenOn"

private fun prefs(context: Context) = context.getSharedPreferences("home", Context.MODE_PRIVATE)
