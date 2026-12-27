package app.trace.android.settings

import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.data.NoteType
import app.trace.android.errors.ErrorLog
import app.trace.android.export.MarkdownExport
import java.io.IOException
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Export as Markdown": asks which text of the conversations to use, then for the file. Call it always, not only while
 * [open]: Android's file picker answers after the question has closed.
 */
@Composable
internal fun ExportHost(open: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as TraceApplication
    val appName = stringResource(R.string.app_name)
    // Conversations with your corrections, or as the model heard them (decision 175): asked before the picker.
    var corrected by rememberSaveable { mutableStateOf(true) }
    // Android's "Save to…" picker (Storage Access Framework): no storage permission, only the one file you choose.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) { // null = you backed out
            val withCorrections = corrected
            // The app's scope: it finishes even if you leave the screen.
            app.appScope.launch {
                val message = exportMarkdown(app, uri, withCorrections)
                withContext(Dispatchers.Main) { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
            }
        }
    }
    if (!open) return
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Conversations in the export") },
        // The last sentence (decision 204): unlike a backup, the export is plain text.
        text = {
            Text(
                "Use the lines you corrected, or what the speech model heard? Notes other than conversations are the same either way.\n\n" +
                    "The file isn't encrypted: anyone who can open it can read every note.",
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onClose()
                corrected = true
                picker.launch("$appName notes ${LocalDate.now()}.md")
            }) { Text("My corrections") }
        },
        dismissButton = {
            TextButton(onClick = {
                onClose()
                corrected = false
                picker.launch("$appName notes ${LocalDate.now()} (model text).md")
            }) { Text("What the model heard") }
        },
    )
}

/** Writes every note as Markdown into [uri]; gives what to tell you. [corrected]: decision 175. */
private suspend fun exportMarkdown(app: TraceApplication, uri: Uri, corrected: Boolean): String = try {
    val all = app.notes.allOldestFirst()
    val notes = if (corrected) all else all.map { n ->
        if (n.type == NoteType.CONVERSATION) app.conversations.modelNoteText(n.id)?.let { n.copy(text = it) } ?: n else n
    }
    val markdown = MarkdownExport.render(notes, ZonedDateTime.now(), app.notes.allImagesByNote(), app.database.taskDao().all())
    withContext(Dispatchers.IO) {
        // "wt" = write + truncate: replaces all of a file that was there ("w" can leave old text at the end).
        val stream = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("No stream for the export")
        stream.use { it.write(markdown.toByteArray(Charsets.UTF_8)) }
    }
    if (notes.size == 1) "Exported 1 note" else "Exported ${notes.size} notes"
} catch (e: IOException) {
    exportFailed(e)
} catch (e: SecurityException) { // the app that owns the file took back our access
    exportFailed(e)
}

private fun exportFailed(e: Exception): String {
    Log.w("Trace", "Export failed", e)
    ErrorLog.caught(ErrorLog.Feature.EXPORT, e)
    return "Export failed: the file couldn't be written"
}
