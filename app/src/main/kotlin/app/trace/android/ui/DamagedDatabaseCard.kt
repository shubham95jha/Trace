package app.trace.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.data.DamagedDatabase
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** On top of the home list after the notes database was found damaged, until you press Done (decision 825). */
@Composable
fun DamagedDatabaseCard(damaged: DamagedDatabase, onRestore: () -> Unit) {
    val since by damaged.since.collectAsStateWithLifecycle()
    val at = since ?: return
    var confirm by rememberSaveable { mutableStateOf(false) }
    val day = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).let { it.format(DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)) + ", " + clockTime(it) }
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.errorContainer,
        contentColor = colors.onErrorContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)) {
            Text("Your notes were damaged", style = MaterialTheme.typography.titleMedium)
            Text(
                "On $day Trace couldn't read its notes file any more and started an empty one. The damaged file, all recordings, " +
                    "all images and your backups are kept. Restore your latest backup from before then to get your notes back.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row {
                TextButton(onClick = onRestore) { Text("Restore a backup") }
                TextButton(onClick = { confirm = true }) { Text("Done") }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Are your notes back?") },
            text = { Text("Trace starts cleaning up again: recordings and images that no note uses are deleted at its next start, and old automatic backups as new ones are made.") },
            confirmButton = { TextButton(onClick = { confirm = false; damaged.settled() }) { Text("Yes, done") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Not yet") } },
        )
    }
}
