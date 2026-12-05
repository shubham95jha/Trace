package app.trace.android.speechlab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.trace.android.lock.LockExempt
import app.trace.android.ui.theme.TraceTheme
import java.util.Locale

/**
 * Speech lab: a development-only screen (it lives in src/debug/, so release
 * builds don't contain it) for trying the speech module on the phone before
 * voice notes exist. It has its own launcher icon in "Trace dev".
 *
 * LockExempt: it shows test transcripts, never notes, and speed tests started
 * from the PC must run without anyone at the phone to unlock it.
 */
class SpeechLabActivity : ComponentActivity(), LockExempt {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // A speed test started from the PC (with the "autorun" extra) must run in
        // the foreground to get the fast cores. If the phone is locked, show this
        // screen over the lock screen, the way alarm and call screens do. It never
        // unlocks the phone: pressing back or power returns to the lock screen.
        if (intent.getBooleanExtra("autorun", false)) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        setContent {
            TraceTheme {
                SpeechLabScreen()
            }
        }
    }
}

@Composable
private fun SpeechLabScreen(viewModel: SpeechLabViewModel = viewModel(factory = SpeechLabViewModel.Factory)) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val idle = state.busy == null

    // Keep the screen on while a job runs. With the screen off, Android moves even
    // the visible app onto the 4 slow cores (cpuset "background"), and transcription
    // gets 3-4x slower. DisposableEffect runs its block whenever `idle` changes;
    // onDispose undoes it when the screen closes.
    val view = LocalView.current
    DisposableEffect(idle) {
        view.keepScreenOn = !idle
        onDispose { view.keepScreenOn = false }
    }

    Scaffold { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = innerPadding,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    text = "Speech lab",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(top = 16.dp),
                )
                Text(
                    text = "Development only. Hinglish Swift, ${state.threads} threads.\n${state.engine}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.missingModelFiles.isNotEmpty()) {
                item {
                    Text(
                        text = "Missing model files: ${state.missingModelFiles.joinToString()}.\n" +
                            "Push them from the PC with scripts/push-speech-models.sh.",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.transcribeAll() }, enabled = idle && state.clips.isNotEmpty()) {
                        Text("Transcribe all")
                    }
                    OutlinedButton(onClick = viewModel::refresh, enabled = idle) {
                        Text("Refresh")
                    }
                }
            }
            // `?.let { }` runs the block only when the value isn't null; `it` is the value.
            state.busy?.let {
                item {
                    Text(it)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            state.error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            state.loadMillis?.let { item { Text("Model loaded in $it ms") } }

            item { Text("Clips", style = MaterialTheme.typography.titleMedium) }
            if (state.clips.isEmpty()) {
                item { Text("No WAV files in files/speech-lab yet.") }
            }
            items(state.clips) { clip ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(clip, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { viewModel.transcribe(clip) }, enabled = idle) {
                        Text("Transcribe")
                    }
                }
            }

            if (state.results.isNotEmpty()) {
                item { Text("Results", style = MaterialTheme.typography.titleMedium) }
            }
            items(state.results) { result -> ResultCard(result) }
        }
    }
}

@Composable
private fun ResultCard(result: ClipResult) {
    val t = result.transcript
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = String.format(
                    Locale.US,
                    "%s · pass %d · %.1f s of audio in %.1f s · %.1fx real time",
                    result.clip, result.pass, t.audioSeconds, t.processingMillis / 1000.0, t.speedFactor,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (segment in t.segments) {
                Text(String.format(Locale.US, "[%.1f s] %s", segment.startSeconds, segment.text))
            }
        }
    }
}
