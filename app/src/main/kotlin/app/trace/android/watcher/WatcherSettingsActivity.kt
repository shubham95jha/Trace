package app.trace.android.watcher

import app.trace.android.ui.theme.TraceTopBar
import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trace.android.R
import app.trace.android.lock.setLockedContent
import java.time.LocalTime
import kotlinx.coroutines.launch

/**
 * "Requests from messages" settings: the opt-in switch with a plain explanation,
 * Android's notification access, the evening time, how long items are kept,
 * group chats, and which apps are read.
 */
class WatcherSettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val watcher = Watcher.get(this)
        setLockedContent { WatcherSettingsScreen(watcher, onBack = ::finish) }
    }
}

@Composable
private fun WatcherSettingsScreen(watcher: Watcher, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = watcher.settings

    var enabled by remember { mutableStateOf(s.enabled) }
    var hasAccess by remember { mutableStateOf(watcher.hasAccess()) }
    var canNotify by remember { mutableStateOf(notificationsAllowed(context)) }
    var time by remember { mutableStateOf(s.reviewTime) }
    var keepDays by remember { mutableStateOf(s.keepDays) }
    var groups by remember { mutableStateOf(s.includeGroups) }
    var allowed by remember { mutableStateOf(s.allowedApps) }
    var aiFilter by remember { mutableStateOf(s.aiFilter) }
    var ownerName by remember { mutableStateOf(s.ownerName) }
    var confirmFilter by remember { mutableStateOf(false) }
    val examples by watcher.observeExampleCount().collectAsStateWithLifecycle(initialValue = 0)
    var explaining by remember { mutableStateOf(false) }
    var confirmOff by remember { mutableStateOf(false) }

    // Coming back from Android's access screen (or the app's notification settings): look again.
    LifecycleResumeEffect(Unit) {
        hasAccess = watcher.hasAccess()
        canNotify = notificationsAllowed(context)
        onPauseOrDispose { }
    }

    // Step 2 of turning on: the evening notification needs Android 13's notification
    // permission. Whatever you answer, step 3 (notification access) follows.
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        canNotify = granted
        if (!watcher.hasAccess()) context.startActivity(watcher.accessSettingsIntent())
    }

    fun turnOn() {
        watcher.turnOn()
        enabled = true
        if (!notificationsAllowed(context)) {
            notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (!watcher.hasAccess()) {
            context.startActivity(watcher.accessSettingsIntent())
        }
    }

    Scaffold(
        topBar = {
            TraceTopBar("Requests from messages", onBack = onBack)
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
            SwitchRow(
                title = "Catch requests from messages",
                detail = "Reads new message notifications from the apps below and keeps only the ones that ask " +
                    "you for something. Each evening you get one reminder to look through them.",
                checked = enabled,
                onCheckedChange = { on -> if (on) explaining = true else confirmOff = true },
            )

            if (enabled && !hasAccess) {
                InfoCard(
                    "Step left: give Trace \"Notification access\" in Android's settings. Until then nothing is caught.\n\n" +
                        "If Android says the setting is restricted: open Trace's App info, tap ⋮, choose " +
                        "\"Allow restricted settings\", then try again.",
                    button = "Open notification access" to { context.startActivity(watcher.accessSettingsIntent()) },
                    isWarning = true,
                )
            }
            if (enabled && !canNotify) {
                InfoCard(
                    "Notifications from Trace are off, so the evening reminder can't show. The list still fills up; " +
                        "open it from ⋮ → Requests to review.",
                    button = "Allow notifications" to {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                        )
                    },
                )
            }
            if (enabled && hasAccess) {
                Text(
                    "Notification access: given. To take it back completely, turn this off and switch Trace off in " +
                        "Android's notification access screen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider()
            // Evening time: Android's own clock dialog.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        TimePickerDialog(context, { _, h, m ->
                            time = LocalTime.of(h, m)
                            watcher.setReviewTime(time)
                        }, time.hour, time.minute, true).show()
                    }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Evening reminder", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Only if something is waiting. Android may show it a few minutes late.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text("%02d:%02d".format(time.hour, time.minute), style = MaterialTheme.typography.titleMedium)
            }

            Text("Keep unreviewed requests for", style = MaterialTheme.typography.titleSmall)
            Column(modifier = Modifier.selectableGroup()) {
                for (days in WatchRules.KEEP_DAYS_CHOICES) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = days == keepDays, role = Role.RadioButton, onClick = {
                                keepDays = days
                                s.setKeepDays(days)
                            })
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = days == keepDays, onClick = null)
                        Text("$days days", modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
            Text(
                "Older ones are deleted by themselves. Done and dismissed ones lose their text at once.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SwitchRow(
                title = "Include group chats",
                detail = "Off: only one-to-one chats. Groups are full of asks meant for someone else.",
                checked = groups,
                onCheckedChange = { groups = it; s.setIncludeGroups(it) },
            )

            HorizontalDivider()
            // The AI filter (decisions 680-689).
            SwitchRow(
                title = "AI filter (Gemma)",
                detail = "Gemma sorts messages into \"For you\" and \"Just conversation\" right before the evening reminder and while the phone charges. " +
                    "Keeps every message from the apps below for up to 2 days, not only requests." +
                    if (!watcher.filter.gemmaInstalled()) " Needs Gemma: import it in ⋮ → Models." else "",
                checked = aiFilter,
                onCheckedChange = { on ->
                    if (on) confirmFilter = true else {
                        aiFilter = false
                        scope.launch { watcher.setAiFilter(false) }
                    }
                },
            )
            OutlinedTextField(
                value = ownerName,
                onValueChange = { ownerName = it.take(60); s.setOwnerName(ownerName) },
                label = { Text("Your name in chats (optional)") },
                supportingText = { Text("e.g. \"Aman, Amu\". Helps tell \"Aman, bring sweets\" from \"Rohit, bring the ball\" in groups.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (examples > 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "$examples of your corrections are kept as test examples, to measure the filter later. " +
                            "Only the message and the label; deleted when the watcher is turned off.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { scope.launch { watcher.deleteExamples() } }) { Text("Delete") }
                }
            }

            HorizontalDivider()
            Text("Apps", style = MaterialTheme.typography.titleSmall)
            // The usual messaging apps, plus any other app seen posting messages since you turned this on.
            // Usual apps that aren't installed are left out; seen apps exist by definition (and Android's
            // package visibility may hide them from isInstalled).
            val apps = (WatchRules.DEFAULT_APPS.keys + s.seenApps + allowed)
                .distinct()
                .filter { it !in WatchRules.DEFAULT_APPS || watcher.isInstalled(it) }
            for (pkg in apps) {
                SwitchRow(
                    title = watcher.appLabel(pkg),
                    detail = pkg,
                    checked = pkg in allowed,
                    onCheckedChange = { on ->
                        s.setAppAllowed(pkg, on)
                        allowed = s.allowedApps
                    },
                )
            }
            Text(
                "Other messaging apps appear here after they post a message notification.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (explaining) {
        AlertDialog(
            onDismissRequest = { explaining = false },
            title = { Text("Catch requests from messages?") },
            text = {
                Text(
                    "Android will let Trace see every notification on this phone. Trace only looks at the apps " +
                        "you allow here (WhatsApp and SMS to start with) and only keeps messages that ask you for " +
                        "something, like \"can you send me the photos\" or \"kal call karna\". Everything else is " +
                        "ignored and never saved.\n\n" +
                        "It all stays on this phone (Trace has no internet access). Messages you send are never " +
                        "seen. Nothing is done automatically: you decide each evening.\n\n" +
                        "Next, Android asks to allow notifications (for the evening reminder) and then shows its " +
                        "Notification access screen: switch Trace on there.",
                )
            },
            confirmButton = {
                TextButton(onClick = { explaining = false; turnOn() }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { explaining = false }) { Text("Not now") } },
        )
    }

    if (confirmFilter) {
        AiFilterDialog(
            onConfirm = {
                confirmFilter = false
                aiFilter = true
                scope.launch { watcher.setAiFilter(true) }
            },
            onDismiss = { confirmFilter = false },
        )
    }

    if (confirmOff) {
        AlertDialog(
            onDismissRequest = { confirmOff = false },
            title = { Text("Turn off?") },
            text = { Text("Trace stops catching requests and deletes the ones waiting for review, and any corrections kept as test examples. Tasks you made stay.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmOff = false
                    enabled = false
                    scope.launch { watcher.turnOff() }
                }) { Text("Turn off") }
            },
            dismissButton = { TextButton(onClick = { confirmOff = false }) { Text("Cancel") } },
        )
    }
}

private fun notificationsAllowed(context: android.content.Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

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
        Switch(checked = checked, onCheckedChange = null)
    }
}
