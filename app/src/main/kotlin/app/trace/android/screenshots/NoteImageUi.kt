package app.trace.android.screenshots

import app.trace.android.errors.ErrorLog
import app.trace.android.errors.attempt
import androidx.compose.ui.text.TextLayoutResult
import app.trace.android.ui.NoteLanding
import app.trace.android.ui.OpenAt
import app.trace.android.ui.landAt
import app.trace.android.ui.landingMarks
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
import app.trace.android.R
import app.trace.android.data.Note
import app.trace.android.data.NoteImage
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.painterResource
import kotlinx.coroutines.launch

/**
 * Images attached to a text note (decisions 370, 624): picking them (several at once), "Reading the image…"
 * while their text is read, and each image with the text read from it, shown apart from what you typed.
 */
class ImageAttacher(
    /** Opens Android's photo picker; the picked images are added to the note, after its others. */
    val pick: () -> Unit,
    /** True while picked images are being copied and read. */
    val busy: Boolean,
)

/** At most this many images per pick; more can be added with another pick. */
private const val MAX_PICK = 10

@Composable
fun rememberImageAttacher(noteId: Long): ImageAttacher {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(noteId) { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK)) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        busy = true
        // Runs in the app's scope: closing the note doesn't stop it. This screen only waits for the outcome.
        val work = (context.applicationContext as TraceApplication).screenshots.attachAllInBackground(noteId, uris)
        scope.launch {
            val results = work.await()
            busy = false
            attachMessage(results)?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        }
    }
    return ImageAttacher(
        pick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        busy = busy,
    )
}

/** What to say after attaching (null = nothing: the images and their text simply appear). */
internal fun attachMessage(results: List<Screenshots.Attached>): String? {
    val failed = results.count { it == Screenshots.Attached.FAILED }
    val tooLarge = results.count { it == Screenshots.Attached.TOO_LARGE }
    val noText = results.count { it == Screenshots.Attached.NO_TEXT }
    if (results.size == 1) {
        return when (results.single()) {
            Screenshots.Attached.ATTACHED -> null
            Screenshots.Attached.NO_TEXT -> "Image attached. No text was found in it."
            Screenshots.Attached.TOO_LARGE -> "That image is too large to attach (over 64 MB)."
            Screenshots.Attached.FAILED -> "Couldn't attach that image."
        }
    }
    val added = results.size - failed - tooLarge
    return when {
        failed + tooLarge == 0 && noText == 0 -> null
        failed + tooLarge == 0 -> "$added images attached. ${if (noText == 1) "One has" else "$noText have"} no text."
        else -> "$added of ${results.size} images attached." + (if (tooLarge > 0) " $tooLarge too large (over 64 MB)." else "")
    }
}

/** "Reading the image…" with a small spinner, while images are being attached. */
@Composable
fun AttachingImageLine(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TraceLoading(size = 28.dp)
        Spacer(Modifier.width(8.dp))
        Text("Reading the image…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Every image attached to [note], in order (decision 624). Each one: the picture (tap: full screen, pinch
 * to zoom), "Text in the image" folded under it (what the phone read, selectable, never mixed into your
 * text), and ⋮ with Move up / Move down (decision 626) and Remove image (asks first; your text stays).
 */
@Composable
fun AttachedImages(
    note: Note,
    modifier: Modifier = Modifier,
    // What the note was opened for, when it isn't in what you typed (decision 851); [landed]: already scrolled there.
    openAt: OpenAt? = null,
    landed: Boolean = true,
    onLanded: () -> Unit = {},
) {
    val repository = (LocalContext.current.applicationContext as TraceApplication).notes
    val images by remember(note.id) { repository.observeImages(note.id) }.collectAsState(initial = emptyList())
    Column(modifier.fillMaxWidth()) {
        val found = remember(openAt, images) { images.map { image -> openAt?.let { NoteLanding.find(it, image.text.orEmpty()) } } }
        val first = found.indexOfFirst { it != null }
        images.forEachIndexed { index, image ->
            // Every image's words are marked; the page scrolls to the first.
            val shown = if (landed || index != first) found[index]?.copy(scrollTo = null) else found[index]
            AttachedImage(note.id, image, number = index + 1, count = images.size, shown, onLanded)
        }
    }
}

@Composable
private fun AttachedImage(noteId: Long, image: NoteImage, number: Int, count: Int, found: NoteLanding?, onLanded: () -> Unit) {
    val context = LocalContext.current
    val repository = (context.applicationContext as TraceApplication).notes
    val scope = rememberCoroutineScope()
    fun change(block: suspend () -> Unit) {
        scope.launch {
            if (!attempt(ErrorLog.Feature.SAVE, block = block)) Toast.makeText(context, "Couldn't save the change", Toast.LENGTH_SHORT).show()
        }
    }
    var showText by rememberSaveable(image.id) { mutableStateOf(found != null) }
    var confirmRemove by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val imageText = image.text
    // "image 2" only when there's more than one, so a single image reads as before.
    val which = if (count > 1) " $number" else ""
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        ScreenshotImage(image.file)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!imageText.isNullOrBlank()) {
                TextButton(onClick = { showText = !showText }) {
                    Text(if (showText) "Hide text in image$which" else "Text in image$which")
                }
            } else {
                Text(
                    "No text in image$which",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "Image$which options")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (number > 1) {
                        DropdownMenuItem(text = { Text("Move up") }, onClick = {
                            menu = false
                            change { repository.moveImage(noteId, image.id, -1) }
                        })
                    }
                    if (number < count) {
                        DropdownMenuItem(text = { Text("Move down") }, onClick = {
                            menu = false
                            change { repository.moveImage(noteId, image.id, +1) }
                        })
                    }
                    DropdownMenuItem(text = { Text("Remove image") }, onClick = {
                        menu = false
                        confirmRemove = true
                    })
                }
            }
        }
        if (showText && !imageText.isNullOrBlank()) {
            SelectionContainer {
                var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                Text(
                    landingMarks(imageText, found),
                    onTextLayout = { layout = it },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp).landAt(found, layout, onLanded),
                )
            }
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove image$which?") },
            text = { Text("The image and the text read from it are taken off this note. What you typed stays.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    change { repository.removeImage(noteId, image.id) }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
}
