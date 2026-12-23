package app.trace.android.digest

import app.trace.android.ui.theme.WavyProgressIndeterminate
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.TraceApplication
import app.trace.android.morning.MorningSettingsSection
import app.trace.android.ui.detail.OpenNoteRequest
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Home ⋮ → "Morning & digest" (decisions 386, 707): the morning card's settings and the digest share one dialog, since
 * the morning card's "Yesterday" line opens the digest the night wrote.
 */
@Composable
fun DigestMenuItem(onOpen: () -> Unit, closeMenu: () -> Unit) {
    DropdownMenuItem(text = { Text("Morning & digest") }, onClick = { closeMenu(); onOpen() })
}

/**
 * The digest dialog: "Write today's digest", "Write this week's digest", and the nightly switch. Writing runs
 * in the app's scope, so closing the dialog or the screen doesn't stop it; the new note opens when it's ready.
 */
@Composable
fun DigestDialog(open: Boolean, onClose: () -> Unit) {
    if (!open) return
    val context = LocalContext.current
    val app = context.applicationContext as TraceApplication
    val digests = app.digests
    val writing by digests.writing.collectAsStateWithLifecycle()
    var nightly by remember { mutableStateOf(digests.nightly) }

    fun start(weekly: Boolean) {
        app.appScope.launch {
            val today = LocalDate.now()
            val result = if (weekly) digests.writeWeekly(today) else digests.writeDaily(today)
            withContext(Dispatchers.Main) {
                val message = when (result.outcome) {
                    Digests.Outcome.SAVED -> "Digest saved as a #digest note"
                    Digests.Outcome.UPDATED -> "Digest written again (same note)"
                    Digests.Outcome.NOTHING -> if (weekly) "Nothing saved this week yet" else "Nothing saved today yet"
                    Digests.Outcome.NO_MODEL -> "Import the Ask model (Gemma 4 E2B) first: ⋮ → Speech models"
                    Digests.Outcome.FAILED -> "The digest couldn't be written. Try again later."
                }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                result.note?.let { OpenNoteRequest.pending.value = it.id }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Morning & digest") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                MorningSettingsSection()
                Text(
                    "Daily digest",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                )
                Text(
                    "Gemma writes a short digest of the day's notes and conversations, saved as a note tagged #digest.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (writing) {
                    Text("Writing… (about a minute; longer the first time after an update)", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                    WavyProgressIndeterminate(Modifier.fillMaxWidth().padding(top = 8.dp))
                } else {
                    TextButton(onClick = { start(weekly = false) }, enabled = digests.available()) { Text("Write today's digest") }
                    TextButton(onClick = { start(weekly = true) }, enabled = digests.available()) { Text("Write this week's digest") }
                    if (!digests.available()) {
                        Text("Needs the Ask model (Gemma 4 E2B).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .clickable { nightly = !nightly; digests.nightly = nightly },
                ) {
                    Checkbox(checked = nightly, onCheckedChange = { nightly = it; digests.nightly = it })
                    Text(
                        "Write it each night, only while charging and not in use (Sundays: the week too)",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}
