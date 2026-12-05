package app.trace.android.lock

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.TraceApplication

/** The ⋮ menu entry that opens App lock settings. */
@Composable
fun LockMenuItem(closeMenu: () -> Unit) {
    val context = LocalContext.current
    DropdownMenuItem(text = { Text("App lock") }, onClick = { closeMenu(); openLockSettings(context) })
}

fun openLockSettings(context: Context) {
    context.startActivity(Intent(context, LockSettingsActivity::class.java))
}

/**
 * "App lock" settings: lock on/off, the timeout, and screenshot blocking.
 * Its own small Activity, like Speech models, so the notes screen file barely
 * changes. Locked like every other Trace screen: changing the lock needs you
 * to be unlocked first.
 */
class LockSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val lock = (application as TraceApplication).appLock
        setLockedContent {
            LockSettingsScreen(lock, onBack = ::finish)
        }
    }
}

@Composable
private fun LockSettingsScreen(lock: AppLock, onBack: () -> Unit) {
    val context = LocalContext.current
    val appName = stringResource(R.string.app_name)
    // Local copies so the switches move at once; every change is also saved through AppLock.
    var enabled by remember { mutableStateOf(lock.settings.enabled) }
    var timeout by remember { mutableStateOf(lock.settings.timeout) }
    var blockScreenshots by remember { mutableStateOf(lock.settings.blockScreenshots) }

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
                    Text("App lock", style = MaterialTheme.typography.titleLarge)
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
            if (!lock.phoneHasScreenLock) {
                // Without a PIN/pattern/password there's nothing to unlock with,
                // so the lock stays off rather than locking you out.
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "This phone has no screen lock, so $appName can't be locked. Set a PIN, pattern or " +
                                "password (and a fingerprint, if you like) in the phone's Settings, and the lock " +
                                "starts working by itself.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }) {
                            Text("Open security settings")
                        }
                    }
                }
            }

            SwitchRow(
                title = "Lock $appName",
                detail = "Ask for your fingerprint or screen lock when $appName opens.",
                checked = enabled,
                onCheckedChange = { enabled = it; lock.setEnabled(it) },
            )

            Text("Lock again when you've been away", style = MaterialTheme.typography.titleSmall)
            // selectableGroup: screen readers announce the radio buttons as one group.
            Column(modifier = Modifier.selectableGroup()) {
                for (option in LockTimeout.entries) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            // The whole row is the tap target, not just the small circle.
                            .selectable(
                                selected = option == timeout,
                                enabled = enabled,
                                role = Role.RadioButton,
                                onClick = { timeout = option; lock.setTimeout(option) },
                            )
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option == timeout, onClick = null, enabled = enabled)
                        Text(option.label, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
            Text(
                "\"Immediately\" also locks after every file picker (export, backup, model import), " +
                    "since that is another app's screen.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SwitchRow(
                title = "Block screenshots",
                detail = "No screenshots, screen recording or casting of $appName's screens. " +
                    "The Recents screen never shows your notes while the lock is on.",
                checked = blockScreenshots,
                onCheckedChange = { blockScreenshots = it; lock.setBlockScreenshots(it) },
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null) // null: the row handles the tap
    }
}
