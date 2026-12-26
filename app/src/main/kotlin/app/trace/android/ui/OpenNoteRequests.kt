package app.trace.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.TraceApplication
import app.trace.android.ui.detail.OpenNoteRequest
import kotlinx.coroutines.flow.first

/**
 * Home's side of [OpenNoteRequest] (decisions 312, 854): a tapped reminder or widget title, the digest or the morning
 * card asks for note N, and this opens it on top of home. Home is drawn only after unlocking, so a reminder's note never
 * opens past the app lock. A note that no longer exists: the request is dropped and home stays.
 * Settings uses it too, for a digest written there.
 */
@Composable
internal fun HandleOpenNoteRequest(minActiveState: Lifecycle.State = Lifecycle.State.STARTED) {
    val request by OpenNoteRequest.pending.collectAsStateWithLifecycle(minActiveState = minActiveState)
    val context = LocalContext.current
    LaunchedEffect(request) {
        val id = request ?: return@LaunchedEffect
        // Any note by its id, whatever the search shows; its kind says which screen.
        val note = (context.applicationContext as TraceApplication).conversations.observeNote(id).first()
        // Taken by now if home was drawn again meanwhile: once is enough.
        if (OpenNoteRequest.pending.compareAndSet(id, null) && note != null) openNote(context, note)
    }
}
