package app.trace.android.screenshots

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.R
import app.trace.android.TraceApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Context.screenshots: Screenshots get() = (applicationContext as TraceApplication).screenshots

/**
 * What the ⋮ menu entries need to do: open the photo picker, open the
 * auto-import dialog. Created by [rememberScreenshotController] next to the
 * notes screen, because the menu (and anything inside it) leaves the screen as
 * soon as an entry is tapped, and a picker launcher must outlive that.
 */
@Stable
class ScreenshotController internal constructor(
    val pickImages: () -> Unit,
    internal val showDialog: MutableState<Boolean>,
)

@Composable
fun rememberScreenshotController(): ScreenshotController {
    val context = LocalContext.current
    // Android's photo picker: no permission; Trace gets only the images you pick.
    // Up to 100 at once (the picker's own limit on most phones).
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            Toast.makeText(context, "Importing ${images(uris.size)}…", Toast.LENGTH_SHORT).show()
            context.screenshots.importPicked(uris)
        }
    }
    val dialog = rememberSaveable { mutableStateOf(false) }
    return remember(picker) {
        ScreenshotController(
            pickImages = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            showDialog = dialog,
        )
    }
}

/** The two ⋮ menu entries. */
@Composable
fun ScreenshotMenuItems(controller: ScreenshotController, closeMenu: () -> Unit) {
    DropdownMenuItem(text = { Text("Import images") }, onClick = { closeMenu(); controller.pickImages() })
    DropdownMenuItem(text = { Text("Auto-import screenshots") }, onClick = { closeMenu(); controller.showDialog.value = true })
}

/**
 * Lives next to the notes screen: the auto-import dialog when it's open, and
 * short messages when an import finishes.
 */
@Composable
fun ScreenshotHost(controller: ScreenshotController) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        context.screenshots.events.collect { event ->
            Toast.makeText(context, describe(event), Toast.LENGTH_LONG).show()
        }
    }
    if (controller.showDialog.value) AutoImportDialog(onClose = { controller.showDialog.value = false })
}

private fun describe(event: Screenshots.Event): String = when (event) {
    is Screenshots.Event.Imported -> buildList {
        add(if (event.added == 1) "Added 1 screenshot note" else "Added ${event.added} screenshot notes")
        if (event.duplicates > 0) add("${event.duplicates} already in Trace")
        if (event.failed > 0) add("${event.failed} couldn't be read")
    }.joinToString(", ") + if (event.added > 0) ". They're dated when they were taken." else "."
    is Screenshots.Event.OcrFailed -> "Couldn't read the text in an image (${event.reason}). It was saved without text."
}

private fun images(n: Int) = if (n == 1) "1 image" else "$n images"

@Composable
private fun AutoImportDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val screenshots = context.screenshots
    var enabled by remember { mutableStateOf(screenshots.settings.autoImport) }
    // Re-checked every time Trace comes back on screen (you may have changed it in Settings).
    var access by remember { mutableStateOf(mediaAccess(context)) }
    var refused by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        access = mediaAccess(context)
        onPauseOrDispose { }
    }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = mediaAccess(context)
        if (access == MediaAccess.NONE) {
            refused = true
        } else if (!enabled) {
            screenshots.enableAutoImport()
            enabled = true
            screenshots.onAppVisible()
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Auto-import screenshots") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "When this is on, Trace copies each new screenshot into its own private storage and reads " +
                        "the text in it (English and Hindi), all on this phone. Your screenshots also stay in " +
                        "Photos.\n\nOnly screenshots taken after you turn this on are imported. For older ones, " +
                        "use ⋮ → Import images.",
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Auto-import", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Switch(
                        checked = enabled,
                        onCheckedChange = { on ->
                            refused = false
                            if (!on) {
                                screenshots.disableAutoImport()
                                enabled = false
                            } else if (access == MediaAccess.FULL) {
                                screenshots.enableAutoImport()
                                enabled = true
                                screenshots.onAppVisible()
                            } else {
                                askPermission.launch(mediaPermissions())
                            }
                        },
                    )
                }
                val warning = when {
                    refused -> "Android didn't give Trace access to photos. To allow it: Settings → Permissions → " +
                        "Photos and videos → Allow all."
                    enabled && access == MediaAccess.PARTIAL -> "Trace can only see the photos you selected, so new " +
                        "screenshots won't be found. Choose \"Allow all\" to import them automatically."
                    enabled && access == MediaAccess.NONE -> "Auto-import is on, but Trace isn't allowed to see " +
                        "photos any more, so nothing is imported."
                    else -> null
                }
                if (warning != null) {
                    Text(warning, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { openAppSettings(context) }) { Text("Open Trace's settings") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
}

private fun openAppSettings(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
    )
}

/** "Reading text from 3 images…" above the note box while the importer works; nothing otherwise. */
@Composable
fun ScreenshotStatusLine() {
    val waiting by LocalContext.current.screenshots.waiting.collectAsStateWithLifecycle()
    if (waiting == 0) return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(
            "Reading text from ${images(waiting)}…",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}

/** The small picture on a screenshot note's card: the top of the image, cropped. */
@Composable
fun ScreenshotThumbnail(imageFile: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val widthPx = with(LocalDensity.current) { 64.dp.roundToPx() }
    val bitmap by produceState<Bitmap?>(null, imageFile) {
        value = withContext(Dispatchers.IO) { context.screenshots.store.thumbnail(imageFile, widthPx) }
    }
    val shape = RoundedCornerShape(8.dp)
    Box(modifier.size(64.dp, 85.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)) {
        bitmap?.let {
            Image(it.asImageBitmap(), contentDescription = "Screenshot", contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter, modifier = Modifier.fillMaxSize())
        }
    }
}

/**
 * The image on a screenshot note's screen, whole and at most 280 dp tall.
 * Tap it to see it full screen, where it can be zoomed.
 */
@Composable
fun ScreenshotImage(imageFile: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, imageFile) {
        value = withContext(Dispatchers.IO) { context.screenshots.store.full(imageFile) }
    }
    var fullScreen by rememberSaveable { mutableStateOf(false) }
    val image = bitmap
    if (image == null) {
        Box(modifier.fillMaxWidth().heightIn(min = 120.dp, max = 280.dp))
        return
    }
    Image(
        image.asImageBitmap(),
        contentDescription = "Screenshot. Tap to zoom.",
        contentScale = ContentScale.Fit,
        alignment = Alignment.CenterStart,
        modifier = modifier.fillMaxWidth().heightIn(max = 280.dp).clickable { fullScreen = true },
    )
    if (fullScreen) ZoomableImage(image, onClose = { fullScreen = false })
}

/**
 * Full-screen viewer: pinch to zoom (up to 8x), drag to move, double-tap to
 * zoom in or back out, ✕ or back to close. Plain Compose gestures, no library.
 */
@Composable
private fun ZoomableImage(bitmap: Bitmap, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        var size by remember { mutableStateOf(IntSize.Zero) }
        // Keeps the picture from being dragged off the screen: at zoom s, it can
        // move at most (s - 1) / 2 of the screen in each direction.
        fun clamp(o: Offset, s: Float) = Offset(
            o.x.coerceIn(-(s - 1) * size.width / 2, (s - 1) * size.width / 2),
            o.y.coerceIn(-(s - 1) * size.height / 2, (s - 1) * size.height / 2),
        )
        Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { size = it }) {
            Image(
                bitmap.asImageBitmap(),
                contentDescription = "Screenshot, zoomable",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 8f)
                            offset = clamp(offset + pan, scale)
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { tap ->
                            if (scale > 1f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 3f
                                // Zoom towards the tapped point.
                                offset = clamp(Offset(size.width / 2f - tap.x, size.height / 2f - tap.y) * 2f, scale)
                            }
                        })
                    }
                    .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
            )
            IconButton(
                onClick = onClose,
                modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBars).padding(8.dp),
            ) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "Close", tint = Color.White)
            }
        }
    }
}
