package app.trace.android.backup.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.R
import app.trace.android.lock.setLockedContent

/**
 * Automatic backups as a screen of its own, opened by the "couldn't back up"
 * notification (decision 307). The ⋮ menu keeps opening the same settings as a
 * dialog over the notes; this screen exists because the notes screen belongs to
 * MainActivity, and a notification can't open a dialog inside it without changing
 * that screen.
 *
 * Behind the app lock (setLockedContent) like every Trace screen, and
 * exported="false": only Trace itself (its notification) can open it.
 */
class AutoBackupActivity : ComponentActivity() {

    private val viewModel: BackupViewModel by viewModels { BackupViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        viewModel.settingsOnScreen = true
        setLockedContent { AutoBackupScreen(viewModel, onBack = ::finish) }
    }
}

@Composable
private fun AutoBackupScreen(viewModel: BackupViewModel, onBack: () -> Unit) {
    val auto by viewModel.auto.collectAsStateWithLifecycle()

    // Each time the screen comes back (from the folder picker, or from the Files app
    // where you may have just made the folder again): look at the folder afresh.
    LifecycleResumeEffect(viewModel) {
        viewModel.refreshAuto()
        onPauseOrDispose { }
    }

    // The pickers and the password / message dialogs, same as on the notes screen.
    BackupHost(viewModel)

    Scaffold(
        topBar = {
            Surface {
                Row(
                    modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back") }
                    Text("Automatic backups", style = MaterialTheme.typography.titleLarge)
                }
            }
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState())) {
            // null only for the moment before the first read finishes.
            auto?.let { AutoSettingsContent(it, viewModel) }
        }
    }
}
