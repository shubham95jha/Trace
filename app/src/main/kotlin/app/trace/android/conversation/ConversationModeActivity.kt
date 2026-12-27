@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.trace.android.conversation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import app.trace.android.lock.setLockedContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ToggleButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import app.trace.android.ui.theme.TraceLoading
import app.trace.android.ui.theme.TraceTopBar
import app.trace.android.ui.theme.VoiceLevelWave
import app.trace.android.ui.theme.WavyProgress
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.trace.android.R
import app.trace.android.models.openSpeechModels
import app.trace.android.voice.formatDuration
import app.trace.speech.ConversationLanguage
import kotlin.math.roundToInt

/** Opens the Conversation mode screen (⋮ menu, the notes screen's status line, the notification). */
fun openConversationMode(context: Context) {
    context.startActivity(Intent(context, ConversationModeActivity::class.java))
}

/**
 * "Conversation mode": record a conversation (with the screen off if you like),
 * import an audio file as one, and teach Trace your voice. DECISIONS.md #57.
 * Its own Activity, like the Speech models screen, so the shared notes screen
 * only gets a menu item and a status line.
 */
class ConversationModeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setLockedContent { ConversationModeRoute(onBack = ::finish) }
    }
}

/** What needs the microphone, and goes on once you allowed it. */
private enum class NeedsMic { RECORD, ENROLL }

@Composable
private fun ConversationModeRoute(onBack: () -> Unit, viewModel: ConversationModeViewModel = viewModel(factory = ConversationModeViewModel.Factory)) {
    val context = LocalContext.current
    val recording by viewModel.recording.collectAsStateWithLifecycle()
    val work by viewModel.work.collectAsStateWithLifecycle()
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val enrolled by viewModel.enrolled.collectAsStateWithLifecycle()
    val enrollment by viewModel.enrollment.collectAsStateWithLifecycle()
    val language by viewModel.language.collectAsStateWithLifecycle()

    fun hasMic() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // Looked at again whenever you come back: the models may have been imported meanwhile.
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose { }
    }

    // What to do once the permission dialogs are answered.
    // remember: survives recomposition (the dialog's answer arrives after a redraw).
    // Refused, now or earlier: after two refusals Android no longer asks and answers "no" by itself, so without
    // a word from Trace the button would seem dead (decision 866).
    var micRefused by remember { mutableStateOf(false) }
    // Saved: with the phone turned while Android asks, the answer comes to a new screen.
    var afterPermission by rememberSaveable { mutableStateOf<NeedsMic?>(null) }
    fun go(action: NeedsMic) = when (action) {
        NeedsMic.RECORD -> viewModel.startRecording()
        NeedsMic.ENROLL -> @Suppress("MissingPermission") viewModel.enroll() // only called with it
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // Notifications are optional (the recording still works, its Stop button
        // just isn't in the shade); the microphone isn't.
        if (result[Manifest.permission.RECORD_AUDIO] == true || hasMic()) afterPermission?.let(::go) else micRefused = true
    }
    if (micRefused) MicRefusedDialog(onDismiss = { micRefused = false })
    fun withMic(action: NeedsMic) {
        val needed = buildList {
            if (!hasMic()) add(Manifest.permission.RECORD_AUDIO)
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isEmpty()) go(action) else {
            afterPermission = action
            permissions.launch(needed.toTypedArray())
        }
    }

    // Android's file picker: any audio file; no storage permission, access to that one file only.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importAudio(uri)
    }

    Scaffold(
        topBar = { TraceTopBar("Record a conversation", onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (remember(resumes, language) { viewModel.modelsMissing(language) }) {
                Card(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Speech models needed", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "You can record now; transcripts appear once " +
                                (if (language == ConversationLanguage.ENGLISH) "Hinglish Swift" else "IndicConformer Hindi") +
                                ", speaker segmentation, speaker voiceprints and Silero VAD are imported.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = { openSpeechModels(context) }) { Text("Import models") }
                    }
                }
            }

            // ---- Record ----
            Card(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (val r = recording) {
                        is ConversationRecording.Active -> {
                            // The new look (decision 617): the time inside a big, slowly morphing shape, and a
                            // wave that grows with the voice under it.
                            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                TraceLoading(size = 168.dp, color = MaterialTheme.colorScheme.errorContainer)
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Recording", style = MaterialTheme.typography.labelLargeEmphasized, color = MaterialTheme.colorScheme.onErrorContainer)
                                    Text(formatDuration(r.elapsedMs), style = MaterialTheme.typography.headlineMediumEmphasized, color = MaterialTheme.colorScheme.onErrorContainer)
                                }
                            }
                            VoiceLevelWave(level = { r.level }, modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.error)
                            Text(
                                "You can turn the screen off or use other apps; Stop is also in the notification.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (r.maxMs < Conversations.MAX_DURATION_MS) {
                                Text("The phone is nearly full: this stops and saves by itself at ${formatDuration(r.maxMs)}.", style = MaterialTheme.typography.bodySmall)
                            }
                            Button(
                                onClick = viewModel::stopRecording,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                                shapes = ButtonDefaults.shapes(),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            ) { Text("Stop and save") }
                        }
                        ConversationRecording.Idle -> {
                            Text("Record a conversation", style = MaterialTheme.typography.titleLargeEmphasized)
                            // The recording type, for both Start recording and Import (DECISIONS.md #145):
                            // a connected pair of buttons in the new look; the chosen one becomes a pill.
                            val types = ConversationLanguage.entries
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                                types.forEachIndexed { i, type ->
                                    ToggleButton(
                                        checked = language == type,
                                        onCheckedChange = { viewModel.chooseLanguage(type) },
                                        shapes = when (i) {
                                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                            types.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                        },
                                        modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                                    ) { Text(type.label, maxLines = 1) }
                                }
                            }
                            Text(
                                (
                                    if (language == ConversationLanguage.ENGLISH) "Mostly English, e.g. a work meeting. "
                                    else "Hindi with people. "
                                    ) +
                                    "Up to 3 hours; keeps going with the screen off. " +
                                    "Afterwards Trace writes who said what, entirely on the phone.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Button(
                                onClick = { withMic(NeedsMic.RECORD) },
                                enabled = enrollment !is Enrollment.Recording,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                                shapes = ButtonDefaults.shapes(),
                            ) { Text("Start recording") }
                            OutlinedButton(
                                onClick = { picker.launch(arrayOf("audio/*", "video/mp4")) },
                                enabled = work.phase != ConversationWork.Phase.IMPORTING,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                shapes = ButtonDefaults.shapes(),
                            ) { Text("Import an audio file") }
                        }
                    }
                }
            }

            // ---- Background work ----
            WorkStatus(work, pending, onImportModels = { openSpeechModels(context) }, onDismiss = viewModel::dismissWorkMessage)

            // ---- Enroll ----
            Card(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Your voice", style = MaterialTheme.typography.titleLargeEmphasized)
                    Text(
                        if (enrolled) "Enrolled: your turns are labelled \"Me\"."
                        else "Not enrolled: everyone is \"Speaker 1, 2…\". Talk for 12 seconds so Trace can label you \"Me\".",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    when (val e = enrollment) {
                        is Enrollment.Recording -> {
                            Text(
                                "Keep talking, in Hindi or English, as you normally would… ${formatDuration(ConversationModeViewModel.ENROLL_MS - e.elapsedMs)}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            VoiceLevelWave(level = { e.level }, modifier = Modifier.fillMaxWidth())
                            TextButton(onClick = viewModel::cancelEnrollment) { Text("Cancel") }
                        }
                        Enrollment.Working -> Row(verticalAlignment = Alignment.CenterVertically) {
                            TraceLoading(size = 32.dp)
                            Text("Making your voiceprint…", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp))
                        }
                        is Enrollment.Done -> {
                            Text(
                                e.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (e.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            )
                            TextButton(onClick = viewModel::dismissEnrollmentMessage) { Text("OK") }
                        }
                        Enrollment.Idle -> {
                            if (remember(resumes) { viewModel.enrollmentModelMissing() }) {
                                Text("Needs the speaker voiceprint model.", style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { openSpeechModels(context) }) { Text("Import models") }
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { withMic(NeedsMic.ENROLL) },
                                        enabled = recording is ConversationRecording.Idle,
                                    ) { Text(if (enrolled) "Enroll again" else "Enroll my voice") }
                                    if (enrolled) TextButton(onClick = viewModel::forgetVoice) { Text("Forget my voice") }
                                }
                            }
                        }
                    }
                    Text(
                        "Only a voiceprint (512 numbers) is kept, in Trace's private storage; the 12 seconds of audio are deleted.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MicRefusedDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Trace can't use the microphone") },
        text = { Text("Nothing was recorded. Android's settings have the switch: Permissions, then Microphone. Then come back and start again.") },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }) { Text("Open settings") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}

@Composable
internal fun WorkStatus(work: ConversationWork, pending: Int, onImportModels: () -> Unit, onDismiss: () -> Unit = {}) {
    val text = when (work.phase) {
        ConversationWork.Phase.IMPORTING -> "Importing audio… ${percent(work.progress)}"
        ConversationWork.Phase.IMPORT_FAILED -> work.message ?: "Couldn't import that file"
        ConversationWork.Phase.LOADING_MODELS -> "Loading the speech models…"
        ConversationWork.Phase.TRANSCRIBING -> "Transcribing conversation… ${percent(work.progress)}" +
            if (pending > 1) " (${pending - 1} more waiting)" else ""
        ConversationWork.Phase.MODELS_MISSING -> if (pending > 0) "${conversationsWord(pending)} waiting for the speech models" else null
        ConversationWork.Phase.MODEL_FAILED -> "The conversation models didn't load. Import them again?"
        ConversationWork.Phase.SUMMARIZING -> "Writing an English summary… ${percent(work.progress)}"
        ConversationWork.Phase.IDLE -> if (pending > 0) "${conversationsWord(pending)} waiting to be transcribed" else null
    } ?: return
    // Busy without a percentage: the morphing shape beside the words; with one: the wavy line (decision 617).
    val busy = work.phase in setOf(ConversationWork.Phase.IMPORTING, ConversationWork.Phase.LOADING_MODELS, ConversationWork.Phase.TRANSCRIBING, ConversationWork.Phase.SUMMARIZING)
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (busy && work.progress == null) TraceLoading(size = 32.dp, modifier = Modifier.padding(end = 8.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
            work.progress?.let { WavyProgress(progress = { it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
            if (work.phase == ConversationWork.Phase.MODELS_MISSING || work.phase == ConversationWork.Phase.MODEL_FAILED) {
                TextButton(onClick = onImportModels) { Text("Import models") }
            }
            if (work.phase == ConversationWork.Phase.IMPORT_FAILED) TextButton(onClick = onDismiss) { Text("OK") }
        }
    }
}

private fun percent(p: Float?) = p?.let { "${(it * 100).roundToInt()}%" } ?: ""

internal fun conversationsWord(n: Int) = if (n == 1) "1 conversation" else "$n conversations"
