package app.trace.android.models

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.trace.android.R
import app.trace.android.lock.setLockedContent

/** Opens the Speech models screen (from the ⋮ menu, or the "Import" buttons). */
fun openSpeechModels(context: Context) {
    context.startActivity(Intent(context, ModelsActivity::class.java))
}

/**
 * "Speech models": shows whether the models voice notes need are installed,
 * and imports them from files you copied to the phone. Design: DECISIONS.md #28.
 *
 * Its own Activity rather than a third screen inside the notes screen: it's
 * opened rarely (once per model version), and this keeps the shared notes
 * screen file almost untouched. Not exported: other apps can't open it.
 */
class ModelsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setLockedContent {
            ModelsRoute(onBack = ::finish)
        }
    }
}

@Composable
private fun ModelsRoute(onBack: () -> Unit, viewModel: ModelsViewModel = viewModel(factory = ModelsViewModel.Factory)) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // Android's own pickers (Storage Access Framework). No storage permission:
    // Trace can read only what you pick, once.
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.importFolder(uri)
    }
    val filesPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.importFiles(uris)
    }

    ModelsScreen(
        state = state,
        onBack = onBack,
        onPickFolder = { folderPicker.launch(null) }, // null = let the picker choose where to start
        onPickFiles = { filesPicker.launch(arrayOf("*/*")) }, // .onnx files have no standard type, so allow all
        onCancel = viewModel::cancelImport,
    )
}

@Composable
private fun ModelsScreen(state: ModelsState, onBack: () -> Unit, onPickFolder: () -> Unit, onPickFiles: () -> Unit, onCancel: () -> Unit) {
    Scaffold(
        topBar = {
            Surface {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                    Text("Models", style = MaterialTheme.typography.titleLarge)
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "Voice notes and conversations are turned into text on this phone by these models (voice notes need the first " +
                    "two, Conversation mode Silero VAD and the last three). They aren't part of the app: " +
                    "copy the model folders from your PC to the phone over USB, into a folder of their own " +
                    "(e.g. Download/trace-models), then choose that folder below. Trace checks every file " +
                    "byte for byte and copies it into its private storage.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "The last two are AI models: EmbeddingGemma 2 lets search find notes by meaning (also across " +
                    "Hindi and English), and Gemma 4 E2B answers questions in \"Ask your notes\". Each is one " +
                    ".litertlm file; pick it with \"Choose files\". Gemma is 2.6 GB: the copy takes a minute or two.",
                style = MaterialTheme.typography.bodyMedium,
            )
            for (status in state.packs) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(status.pack.title, style = MaterialTheme.typography.titleMedium)
                        val size = "${ModelInstaller.megabytes(status.pack.totalBytes)} MB"
                        Text(
                            if (status.installed) "Ready · $size" else "Not imported · $size · " + status.pack.files.joinToString { it.name },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (status.installed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            val idle = state.busy == null
            Button(onClick = onPickFolder, enabled = idle, modifier = Modifier.fillMaxWidth()) { Text("Choose folder") }
            OutlinedButton(onClick = onPickFiles, enabled = idle, modifier = Modifier.fillMaxWidth()) { Text("Choose files") }
            Text(
                "Android doesn't let apps pick the Download folder itself, only a folder inside it. " +
                    "\"Choose files\" works anywhere: select all of one model's files at once.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            state.busy?.let { busy ->
                Text(busy, style = MaterialTheme.typography.bodyMedium)
                val progress = state.progress
                if (progress != null) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) // moving bar: no known end
                }
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel import") }
            }
            for (line in state.report) {
                Text(line, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
