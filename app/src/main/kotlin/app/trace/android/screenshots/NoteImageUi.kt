package app.trace.android.screenshots

import app.trace.android.ui.theme.TraceLoading
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.trace.android.TraceApplication
import app.trace.android.data.Note
import kotlinx.coroutines.launch

/**
 * An image attached to a text note (decision 370): picking it, "Reading the image…" while its text is
 * read, and the text read from it, shown apart from what you typed.
 */
class ImageAttacher(
    /** Opens Android's photo picker; the picked image is attached to the note. */
    val pick: () -> Unit,
    /** True while the picked image is being copied and read. */
    val busy: Boolean,
)

@Composable
fun rememberImageAttacher(noteId: Long): ImageAttacher {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(noteId) { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        // Runs in the app's scope: closing the note doesn't stop it. This screen only waits for the outcome.
        val work = (context.applicationContext as TraceApplication).screenshots.attachInBackground(noteId, uri)
        scope.launch {
            val result = work.await()
            busy = false
            val message = when (result) {
                Screenshots.Attached.ATTACHED -> null // the image and its text appear on the note
                Screenshots.Attached.NO_TEXT -> "Image attached. No text was found in it."
                Screenshots.Attached.TOO_LARGE -> "That image is too large to attach (over 64 MB)."
                Screenshots.Attached.FAILED -> "Couldn't attach that image."
            }
            message?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        }
    }
    return ImageAttacher(
        pick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        busy = busy,
    )
}

/** "Reading the image…" with a small spinner, while an image is being attached. */
@Composable
fun AttachingImageLine(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TraceLoading(size = 28.dp)
        Spacer(Modifier.width(8.dp))
        Text("Reading the image…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Under an attached image: "Text in the image" (folded; tap to show what the phone read in it, selectable)
 * and "Remove image" (asks first; the typed text stays).
 */
@Composable
fun AttachedImageControls(note: Note, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showText by rememberSaveable(note.id) { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val imageText = note.imageText
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!imageText.isNullOrBlank()) {
                TextButton(onClick = { showText = !showText }) {
                    Text(if (showText) "Hide text in the image" else "Text in the image")
                }
            } else {
                Text("No text in the image", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { confirmRemove = true }) { Text("Remove image") }
        }
        if (showText && !imageText.isNullOrBlank()) {
            SelectionContainer {
                Text(
                    imageText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove the image?") },
            text = { Text("The image and the text read from it are taken off this note. What you typed stays.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    scope.launch { (context.applicationContext as TraceApplication).notes.removeImage(note.id) }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
}
