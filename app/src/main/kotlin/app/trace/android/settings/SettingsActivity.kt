package app.trace.android.settings

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.trace.android.TraceApplication
import app.trace.android.backup.ui.AutoBackupActivity
import app.trace.android.backup.ui.BackupHost
import app.trace.android.backup.ui.backupViewModel
import app.trace.android.conversation.openConversationMode
import app.trace.android.conversation.openFixList
import app.trace.android.digest.DigestDialog
import app.trace.android.errors.openErrorLog
import app.trace.android.feedback.FeedbackDialog
import app.trace.android.lock.openLockSettings
import app.trace.android.lock.setLockedContent
import app.trace.android.models.openSpeechModels
import app.trace.android.morning.MorningSettings
import app.trace.android.screenshots.AutoImportDialog
import app.trace.android.ui.AfterOpenNote
import app.trace.android.ui.HandleOpenNoteRequest
import app.trace.android.ui.components.SectionLabel
import app.trace.android.ui.theme.GroupedRow
import app.trace.android.ui.theme.TraceTopBar
import app.trace.android.watcher.Watcher
import app.trace.android.watcher.WatcherSettingsActivity
import kotlinx.coroutines.launch

fun openSettings(context: Context) {
    context.startActivity(Intent(context, SettingsActivity::class.java))
}

/**
 * Home ⋮ → Settings (decision 900): one list of everything you can set, and of Trace's notifications (901). It only leads
 * to the features' own screens and dialogs. Behind the app lock like every Trace screen.
 */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setLockedContent { AfterOpenNote { SettingsScreen(onBack = ::finish) } }
    }
}

/** The settings that are a dialog, not a screen. */
private enum class OpenDialog { MORNING, SCREENSHOTS, COLOURS, EXPORT, RATINGS }

@Composable
private fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as TraceApplication
    val scope = rememberCoroutineScope()
    var dialog by rememberSaveable { mutableStateOf<OpenDialog?>(null) }
    // What is on is read again when you come back from another screen, and when a dialog opens or closes.
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose { }
    }
    val morningNotice = remember(resumes, dialog) { MorningSettings(context).notifyOn }
    val requestsOn = remember(resumes, dialog) { Watcher.get(context).settings.enabled }
    val autoImport = remember(resumes, dialog) { app.screenshots.settings.autoImport }
    val lockOn = remember(resumes, dialog) { app.appLock.settings.enabled && app.appLock.phoneHasScreenLock }

    val backup = backupViewModel()
    BackupHost(backup)
    // A digest written from here opens when it's ready (only while this screen is in front; otherwise Home does it).
    HandleOpenNoteRequest(Lifecycle.State.RESUMED)
    val close = { dialog = null }
    DigestDialog(dialog == OpenDialog.MORNING, onClose = close)
    if (dialog == OpenDialog.SCREENSHOTS) AutoImportDialog(onClose = close)
    if (dialog == OpenDialog.COLOURS) ColoursDialog(onClose = close)
    ExportHost(dialog == OpenDialog.EXPORT, onClose = close)
    FeedbackDialog(dialog == OpenDialog.RATINGS, onClose = close)

    fun open(item: SettingsItem) {
        when (item) {
            SettingsItem.MORNING -> dialog = OpenDialog.MORNING
            SettingsItem.REQUESTS -> context.startActivity(Intent(context, WatcherSettingsActivity::class.java))
            SettingsItem.SCREENSHOTS -> dialog = OpenDialog.SCREENSHOTS
            SettingsItem.VOICE -> openConversationMode(context)
            SettingsItem.FIXES -> openFixList(context)
            SettingsItem.MODELS -> openSpeechModels(context)
            SettingsItem.COLOURS -> dialog = OpenDialog.COLOURS
            SettingsItem.APP_LOCK -> openLockSettings(context)
            SettingsItem.BACK_UP_NOW -> backup.backUpNow()
            SettingsItem.RESTORE -> backup.restore()
            SettingsItem.AUTO_BACKUP -> context.startActivity(Intent(context, AutoBackupActivity::class.java))
            SettingsItem.EXPORT -> scope.launch {
                if (app.notes.allOldestFirst().isEmpty()) Toast.makeText(context, "No notes to export yet", Toast.LENGTH_SHORT).show()
                else dialog = OpenDialog.EXPORT
            }
            SettingsItem.RATINGS -> dialog = OpenDialog.RATINGS
            SettingsItem.ERRORS -> openErrorLog(context)
        }
    }

    Scaffold(topBar = { TraceTopBar("Settings", onBack = onBack) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            for (group in SettingsGroup.entries) {
                Label(group.title)
                val items = SettingsItem.entries.filter { it.group == group }
                items.forEachIndexed { i, item ->
                    val on = when (item) {
                        SettingsItem.REQUESTS -> requestsOn
                        SettingsItem.SCREENSHOTS -> autoImport
                        SettingsItem.APP_LOCK -> lockOn
                        else -> null
                    }
                    SettingRow(i, items.size, item.title, settingLine(on, item.about)) { open(item) }
                }
            }
            Label("Notifications")
            val manager = remember { context.getSystemService(NotificationManager::class.java) }
            val allowed = remember(resumes) { manager.areNotificationsEnabled() }
            NoticeKind.entries.forEachIndexed { i, kind ->
                val blocked = remember(resumes) { manager.getNotificationChannel(kind.channel)?.importance == NotificationManager.IMPORTANCE_NONE }
                val state = noticeState(
                    allowed,
                    blocked,
                    when (kind) {
                        NoticeKind.MORNING -> morningNotice
                        NoticeKind.REQUESTS -> requestsOn
                        else -> null
                    },
                )
                SettingRow(i, NoticeKind.entries.size, kind.title, "${state.label} · ${kind.about}") {
                    when (state.lead) {
                        NoticeLead.TRACE -> open(if (kind == NoticeKind.MORNING) SettingsItem.MORNING else SettingsItem.REQUESTS)
                        NoticeLead.ANDROID_KIND -> {
                            kind.create(context)
                            context.startActivity(androidPage(context, Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, kind.channel))
                        }
                        NoticeLead.ANDROID_ALL -> context.startActivity(androidPage(context, Settings.ACTION_APP_NOTIFICATION_SETTINGS))
                    }
                }
            }
        }
    }
}

private fun androidPage(context: Context, action: String) = Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

@Composable
private fun Label(text: String) = SectionLabel(text, Modifier.padding(start = 12.dp, top = 20.dp, bottom = 8.dp))

@Composable
private fun SettingRow(index: Int, count: Int, title: String, line: String, onClick: () -> Unit) {
    GroupedRow(index, count, onClick = onClick) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
