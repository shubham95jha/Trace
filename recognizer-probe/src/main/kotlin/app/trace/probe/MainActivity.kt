package app.trace.probe

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

/** The probe's one screen: engines and languages, options, "Transcribe file", progress and log. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { ProbeScreen() } } }
    }
}

@Composable
private fun ProbeScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by ProbeState.status.collectAsStateWithLifecycle()
    val progress by ProbeState.progress.collectAsStateWithLifecycle()
    val log by ProbeState.log.collectAsStateWithLifecycle()
    val engines = remember { listOf(Recognizer.ON_DEVICE) + Recognizer.services(context) }
    var engine by remember { mutableStateOf(Recognizer.ON_DEVICE) }
    var chunk by remember { mutableStateOf("60") }
    var segmented by remember { mutableStateOf(true) }
    var languageSwitch by remember { mutableStateOf(false) }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            // Keep read access after the picker closes, so the service can read the file.
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ProbeService.start(context, ProbeService.ACTION_TRANSCRIBE) {
                putExtra("uri", uri.toString())
                putExtra("engine", engine)
                putExtra("chunk", chunk.toIntOrNull() ?: 60)
                putExtra("segmented", segmented)
                putExtra("switch", languageSwitch)
            }
        }
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Trace probe", style = MaterialTheme.typography.headlineSmall)
        Text("On-device recognizer available: ${SpeechRecognizer.isOnDeviceRecognitionAvailable(context)}")
        Text("Engine", style = MaterialTheme.typography.titleSmall)
        engines.forEach { e ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = engine == e, onClick = { engine = e })
                Text(e.substringAfterLast('.'), fontSize = 13.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
            }) { Text("Permissions") }
            Button(onClick = {
                scope.launch {
                    ProbeState.log("[$engine]\n" + Recognizer.support(context, engine, ProbeService.LANGUAGES))
                }
            }) { Text("Check languages") }
        }
        // Downloads a Google language pack over the network (in Google's app, not ours).
        OutlinedButton(onClick = {
            ProbeService.start(context, ProbeService.ACTION_DOWNLOAD) { putExtra("engine", engine); putExtra("lang", "hi-IN") }
        }) { Text("Download Hindi (hi-IN) offline model") }

        Text("Transcription", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = chunk, onValueChange = { chunk = it },
            label = { Text("Seconds per session (0 = whole file)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(segmented, { segmented = it }); Text("Segmented session")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(languageSwitch, { languageSwitch = it }); Text("Hindi/English language switch")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { picker.launch(arrayOf("audio/*", "video/mp4")) }) { Text("Transcribe file…") }
            OutlinedButton(onClick = { ProbeService.start(context, ProbeService.ACTION_STOP) }) { Text("Stop") }
        }
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        Text(status)
        Text("Files: ${context.getExternalFilesDir(null)}", fontSize = 11.sp)
        log.reversed().forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp) }
    }
}
