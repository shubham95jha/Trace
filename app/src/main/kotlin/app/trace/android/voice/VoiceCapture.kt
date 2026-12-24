package app.trace.android.voice

import app.trace.android.ui.theme.VoiceLevelWave
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.trace.android.R
import app.trace.android.models.openSpeechModels
import app.trace.android.shortcuts.NewNoteShortcut

/**
 * Voice recording for the notes screen's bottom bar.
 *
 * While idle it shows [content] (the normal text input), handing it a ready-made
 * mic button to place. While recording it shows the recording bar instead
 * (time, level, Stop, Cancel). Above either, a status line says when voice
 * notes are being transcribed or are waiting for the speech model.
 *
 * `content: @Composable (micButton: @Composable () -> Unit) -> Unit` is a
 * function that takes a function: the caller decides where the button goes,
 * this file decides what it does. The notes screen only needed a one-line wrap.
 */
@Composable
fun VoiceCapture(
    snackbarHostState: SnackbarHostState,
    viewModel: VoiceViewModel = viewModel(factory = VoiceViewModel.Factory),
    content: @Composable (micButton: @Composable () -> Unit) -> Unit,
) {
    val recorder by viewModel.recorder.collectAsStateWithLifecycle()
    val status by viewModel.transcriptStatus.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = LocalActivity.current

    // Asks Android's "Allow Trace to record audio?" dialog; the lambda gets the answer.
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            @Suppress("MissingPermission") // just granted
            viewModel.start()
        } else {
            // After a second "Don't allow", Android stops showing the dialog at all;
            // shouldShowRequestPermissionRationale then returns false. Only the
            // system settings can turn the permission on from there.
            val canAskAgain = activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == true
            viewModel.permissionDenied(canAskAgain)
        }
    }
    val onMic = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.start()
        } else {
            permissionRequest.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // The widget's mic button (decision 411): this screen only exists behind the app lock, so by now Trace
    // is unlocked. Wait for the window to have focus (the permission dialog needs it), then press our own mic
    // button once. Not while a recording is already running.
    val voiceRequest by NewNoteShortcut.voicePending.collectAsStateWithLifecycle()
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(voiceRequest, windowFocused) {
        if (voiceRequest && windowFocused) {
            NewNoteShortcut.voicePending.value = false
            if (recorder is RecorderState.Idle) onMic()
        }
    }

    // Leaving the app (home button, switching apps, screen off) stops and saves:
    // Android cuts off the microphone for apps that aren't on screen anyway.
    // A rotation also passes through ON_STOP, but the recording lives in the
    // ViewModel and carries on, so that case is skipped.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) viewModel.stop()
    }

    // Keep the screen on while recording: otherwise the 1-minute screen timeout
    // would end a longer note in the middle.
    val view = LocalView.current
    val isRecording = recorder is RecorderState.Recording
    DisposableEffect(isRecording) {
        view.keepScreenOn = isRecording
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(message) {
        val current = message ?: return@LaunchedEffect
        showVoiceMessage(snackbarHostState, current, onOpenSettings = {
            // The app's own page in Android's settings (Permissions > Microphone).
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            )
        }, onImportModels = { openSpeechModels(context) }, onUndoCancel = viewModel::undoCancel, onDropCancelled = viewModel::dropCancelled)
        viewModel.messageShown(current)
    }

    Column {
        status?.let { TranscriptStatusLine(it, onImport = { openSpeechModels(context) }) }
        // `when` on a sealed type: Kotlin knows these are the only two cases.
        when (val state = recorder) {
            RecorderState.Idle -> content { MicButton(onClick = onMic) }
            is RecorderState.Recording -> RecordingBar(state, onStop = viewModel::stop, onCancel = viewModel::cancel)
        }
    }
}

@Composable
private fun MicButton(onClick: () -> Unit) {
    // New look (decision 616): a filled round button inside the capture pill, squaring a little when pressed.
    FilledIconButton(onClick = onClick, shapes = androidx.compose.material3.IconButtonDefaults.shapes()) {
        Icon(painterResource(R.drawable.ic_mic), contentDescription = "Record a voice note")
    }
}

@Composable
private fun RecordingBar(state: RecorderState.Recording, onStop: () -> Unit, onCancel: () -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconButton(onClick = onCancel) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "Cancel recording")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Recording ${formatDuration(state.elapsedMs)}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                // The level wave: its waves grow with how loud the microphone hears you right now.
                VoiceLevelWave(
                    level = { state.level },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    color = MaterialTheme.colorScheme.error,
                )
                if (state.elapsedMs > state.maxMs - 60_000) {
                    Text("Stops by itself at ${formatDuration(state.maxMs)}", style = MaterialTheme.typography.labelSmall)
                }
            }
            FilledIconButton(onClick = onStop, modifier = Modifier.width(56.dp)) {
                Icon(painterResource(R.drawable.ic_stop), contentDescription = "Stop and save")
            }
        }
    }
}

@Composable
private fun TranscriptStatusLine(status: TranscriptStatus, onImport: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val (text, showImport) = when (status) {
                is TranscriptStatus.Working -> "Transcribing ${voiceNotes(status.waiting)}…" to false
                is TranscriptStatus.WaitingForModel -> "${voiceNotes(status.waiting).replaceFirstChar { it.uppercase() }} waiting for the speech model" to true
                is TranscriptStatus.ModelFailed -> "The speech model didn't load. Import it again?" to true
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
            if (showImport) TextButton(onClick = onImport) { Text("Import") }
        }
    }
}

private fun voiceNotes(count: Int) = if (count == 1) "1 voice note" else "$count voice notes"

private suspend fun showVoiceMessage(
    host: SnackbarHostState,
    message: VoiceMessage,
    onOpenSettings: () -> Unit,
    onImportModels: () -> Unit,
    onUndoCancel: () -> Unit,
    onDropCancelled: () -> Unit,
) {
    when (message) {
        VoiceMessage.CANCELLED -> {
            // Long = 10 seconds, like Undo for a deleted note.
            val result = host.showSnackbar("Recording deleted", actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) onUndoCancel() else onDropCancelled()
        }
        VoiceMessage.NO_SPACE -> host.showSnackbar(RecordingSpace.MESSAGE, duration = SnackbarDuration.Long)
        VoiceMessage.NOT_SAVED_YET -> host.showSnackbar("Couldn't save the note. The recording is kept; Trace tries again when it next starts.")
        VoiceMessage.TOO_SHORT -> host.showSnackbar("Too short to save. Tap the mic, speak, then tap stop.")
        VoiceMessage.MIC_FAILED -> host.showSnackbar("The microphone couldn't be used. Is another app recording?")
        VoiceMessage.PERMISSION_NEEDED -> host.showSnackbar("Trace needs the microphone to record voice notes.")
        VoiceMessage.PERMISSION_BLOCKED -> {
            val result = host.showSnackbar(
                "Microphone access is off for Trace.",
                actionLabel = "Settings",
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) onOpenSettings()
        }
        VoiceMessage.SAVED_NEEDS_MODEL -> {
            val result = host.showSnackbar(
                "Voice note saved. Its text appears once the speech model is imported.",
                actionLabel = "Import",
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) onImportModels()
        }
    }
}
