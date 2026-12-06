package app.trace.android.watcher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.lock.setLockedContent
import app.trace.android.ui.formatDateTime
import kotlinx.coroutines.launch

/** The ⋮ menu entry: the review list (which leads to the settings when the watcher is off). */
@Composable
fun WatcherMenuItem(closeMenu: () -> Unit) {
    val context = LocalContext.current
    DropdownMenuItem(text = { Text("Requests to review") }, onClick = { closeMenu(); openReview(context) })
}

fun openReview(context: Context) {
    context.startActivity(Intent(context, ReviewActivity::class.java))
}

/**
 * The evening review: requests caught from your messages, oldest first, each
 * with Save as note / Done / Dismiss. Opened from the evening notification or the
 * ⋮ menu. Behind the app lock like every Trace screen with your data.
 */
class ReviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val watcher = Watcher.get(this)
        val appScope = (application as TraceApplication).appScope
        setLockedContent {
            ReviewScreen(
                watcher,
                onBack = ::finish,
                onSettings = { startActivity(Intent(this, WatcherSettingsActivity::class.java)) },
                // Writes in the app's scope: they finish even if you leave the screen at once.
                act = { block -> appScope.launch { block() } },
            )
        }
    }

    override fun onStart() {
        super.onStart()
        // The list is open: the "N requests to review" notification has done its job.
        NotificationManagerCompat.from(this).cancel(EveningReview.NOTIFICATION_ID)
    }
}

@Composable
private fun ReviewScreen(
    watcher: Watcher,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    act: (suspend () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val items by watcher.observePending().collectAsStateWithLifecycle(initialValue = null)
    // Re-read on every return to the screen (from settings, or Android's access screen).
    var enabled by remember { mutableStateOf(watcher.settings.enabled) }
    var hasAccess by remember { mutableStateOf(watcher.hasAccess()) }
    LifecycleResumeEffect(Unit) {
        enabled = watcher.settings.enabled
        hasAccess = watcher.hasAccess()
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        watcher.cleanUp()
        watcher.ensureScheduled()
    }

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
                    Text("Requests", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onSettings) { Text("Settings") }
                }
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!enabled) {
                item {
                    InfoCard(
                        "Trace can watch your WhatsApp and SMS notifications for things people ask you " +
                            "(\"can you send me the photos\", \"kal call karna\") and list them here each evening. " +
                            "It's off.",
                        button = "Set up" to onSettings,
                    )
                }
            } else if (!hasAccess) {
                item {
                    InfoCard(
                        "Android hasn't given Trace notification access, so nothing is being caught.",
                        button = "Give access" to { context.startActivity(watcher.accessSettingsIntent()) },
                        isWarning = true,
                    )
                }
            }
            val list = items
            if (list != null && list.isEmpty() && enabled) {
                item {
                    Text(
                        "Nothing waiting. Requests from your messages show up here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(list.orEmpty(), key = { it.id }) { item ->
                RequestCard(
                    item,
                    appName = watcher.appLabel(item.packageName),
                    onSave = { act { watcher.saveAsNote(item) } },
                    onDone = { act { watcher.resolve(item, RequestStatus.DONE) } },
                    onDismiss = { act { watcher.resolve(item, RequestStatus.DISMISSED) } },
                )
            }
        }
    }
}

@Composable
private fun RequestCard(item: RequestItem, appName: String, onSave: () -> Unit, onDone: () -> Unit, onDismiss: () -> Unit) {
    val kind = runCatching { RequestDetector.Kind.valueOf(item.kind) }.getOrDefault(RequestDetector.Kind.TASK)
    val who = if (item.conversation.isNotBlank() && item.conversation != item.sender) "${item.sender} in ${item.conversation}" else item.sender
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = {}, label = { Text(kind.label) })
                Text(
                    "$who · $appName · ${formatDateTime(item.receivedAt)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(item.text, style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSave) { Text("Save as note") }
                OutlinedButton(onClick = onDone) { Text("Done") }
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        }
    }
}

@Composable
internal fun InfoCard(text: String, button: Pair<String, () -> Unit>? = null, isWarning: Boolean = false) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            button?.let { (label, onClick) -> OutlinedButton(onClick = onClick) { Text(label) } }
        }
    }
}
