package app.trace.android.backup.ui

import app.trace.android.ui.theme.TraceLoading
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.trace.android.R
import app.trace.android.backup.AutoBackup
import app.trace.android.backup.BackupAlert
import app.trace.android.backup.BackupFailures
import app.trace.android.backup.BackupFile
import app.trace.android.backup.BackupProblem
import app.trace.android.backup.BackupStaleness
import app.trace.android.backup.BackupKeyBlock
import app.trace.android.ui.formatDateTime
import java.time.LocalDate

/** The backup feature's ViewModel, for the notes screen to hand to BackupHost and BackupMenuItems. */
@Composable
fun backupViewModel(): BackupViewModel = viewModel(factory = BackupViewModel.Factory)

/**
 * The three ⋮ menu entries. [closeMenu] closes the drop-down menu first, as
 * the existing "Export as Markdown" entry does.
 */
@Composable
fun BackupMenuItems(viewModel: BackupViewModel, closeMenu: () -> Unit) {
    DropdownMenuItem(text = { Text("Back up now") }, onClick = { closeMenu(); viewModel.backUpNow() })
    DropdownMenuItem(text = { Text("Restore from backup") }, onClick = { closeMenu(); viewModel.restore() })
    DropdownMenuItem(text = { Text("Automatic backups") }, onClick = { closeMenu(); viewModel.autoBackupSettings() })
}

/**
 * The file pickers and dialogs of the backup feature. Shows nothing while
 * idle. Lives next to the notes screen, not inside the menu: the menu closes
 * (and leaves the screen) as soon as an entry is tapped.
 */
@Composable
fun BackupHost(viewModel: BackupViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val appName = stringResource(R.string.app_name)

    // Android's own pickers (Storage Access Framework): no storage permission;
    // Trace gets access to exactly the file or folder you pick.
    val createFile = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BackupFile.MIME_TYPE),
        viewModel::backupFileCreated,
    )
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), viewModel::backupFileOpened)
    val chooseFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
        viewModel::autoFolderChosen,
    )

    // The ViewModel asks for a picker by setting state.picker; we open it once.
    LaunchedEffect(state.picker) {
        when (state.picker) {
            PickerRequest.CREATE_BACKUP_FILE ->
                createFile.launch("$appName backup ${LocalDate.now()}.${BackupFile.FILE_EXTENSION}")
            // "*/*": phones label .tracebackup files inconsistently, so don't filter by type.
            PickerRequest.OPEN_BACKUP_FILE -> openFile.launch(arrayOf("*/*"))
            PickerRequest.CHOOSE_AUTO_FOLDER -> chooseFolder.launch(null)
            null -> return@LaunchedEffect
        }
        viewModel.pickerOpened()
    }

    // `when` with a sealed type and `val d = ...`: inside each branch `d` is
    // already the right subtype (smart cast).
    when (val d = state.dialog) {
        null -> Unit
        is BackupDialog.CreatePassword -> CreatePasswordDialog(d, viewModel)
        is BackupDialog.Working -> WorkingDialog(d.text)
        is BackupDialog.EnterPassword -> EnterPasswordDialog(d, viewModel)
        is BackupDialog.ConfirmRestore -> ConfirmRestoreDialog(d, viewModel)
        is BackupDialog.Message -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(d.title) },
            text = { Text(d.text) },
            confirmButton = { TextButton(onClick = viewModel::dismiss) { Text("OK") } },
        )
        is BackupDialog.AutoSettings -> AutoSettingsDialog(d, viewModel)
    }
}

@Composable
private fun CreatePasswordDialog(d: BackupDialog.CreatePassword, viewModel: BackupViewModel) {
    // `remember`, not rememberSaveable: a password must never go into the
    // saved-state Bundle that Android may write to disk.
    val password = remember { TextFieldState() }
    val repeat = remember { TextFieldState() }
    var visible by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = viewModel::dismiss,
        // Tapping outside shouldn't throw away a half-typed password.
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text("Set a backup password") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Every backup is locked with this password. Trace doesn't store it anywhere, so nobody " +
                        "can open a backup without it, not even you. Write it down and keep it safe.\n\n" +
                        "At least ${BackupKeyBlock.MIN_PASSWORD_LENGTH} characters. Four random words work well.",
                )
                if (d.then == AfterPassword.NOTHING) {
                    Text(
                        "Backups you already have keep their old password.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PasswordField(password, "Password", visible)
                PasswordField(repeat, "Same password again", visible)
                ShowPassword(visible) { visible = it }
                d.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = { viewModel.createPassword(password.text.toString(), repeat.text.toString(), d.then) }) { Text("Set password") }
        },
        dismissButton = { TextButton(onClick = viewModel::dismiss) { Text("Cancel") } },
    )
}

@Composable
private fun EnterPasswordDialog(d: BackupDialog.EnterPassword, viewModel: BackupViewModel) {
    val password = remember { TextFieldState() }
    var visible by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = viewModel::dismiss,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text("Restore from backup") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Type the backup password that was set when this backup was made.")
                PasswordField(password, "Backup password", visible)
                ShowPassword(visible) { visible = it }
                d.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = { viewModel.unlockBackup(password.text.toString()) }, enabled = password.text.isNotEmpty()) { Text("Open") }
        },
        dismissButton = { TextButton(onClick = viewModel::dismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ConfirmRestoreDialog(d: BackupDialog.ConfirmRestore, viewModel: BackupViewModel) {
    val p = d.preview
    val made = "Backup made ${formatDateTime(p.manifest.createdAt)} by ${p.manifest.appId} ${p.manifest.appVersion}."
    val counts = "It holds ${p.inBackup} notes, ${p.recordings} voice recordings and ${p.images} screenshot images. " +
        "${p.alreadyPresent} notes are already in Trace, ${p.toAdd} are not."
    AlertDialog(
        onDismissRequest = viewModel::dismiss,
        title = { Text(if (p.toAdd == 0) "Nothing to restore" else "Add ${p.toAdd} notes?") },
        text = {
            Text(
                if (p.toAdd == 0) {
                    "$made\n\n$counts"
                } else {
                    "$made\n\n$counts\n\nRestoring only adds the missing notes. Nothing already in Trace is deleted or changed."
                },
            )
        },
        confirmButton = {
            if (p.toAdd == 0) {
                TextButton(onClick = viewModel::dismiss) { Text("OK") }
            } else {
                TextButton(onClick = viewModel::confirmRestore) { Text("Add ${p.toAdd} notes") }
            }
        },
        dismissButton = {
            if (p.toAdd > 0) TextButton(onClick = viewModel::dismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun AutoSettingsDialog(d: BackupDialog.AutoSettings, viewModel: BackupViewModel) {
    AlertDialog(
        onDismissRequest = viewModel::dismiss,
        title = { Text("Automatic backups") },
        // Scrolls: with a problem card on top, the content can be taller than a small screen.
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { AutoSettingsContent(d, viewModel) } },
        confirmButton = { TextButton(onClick = viewModel::dismiss) { Text("Close") } },
    )
}

/**
 * What the Automatic backups dialog (⋮ menu) and screen (the notification) show.
 * A problem comes first, in a red card with the one action that fixes it
 * (decision 307); the settings follow.
 */
@Composable
fun AutoSettingsContent(d: BackupDialog.AutoSettings, viewModel: BackupViewModel) {
    val s: AutoBackup.Status = d.status
    val on = s.folder != null
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (on && s.problem != null) ProblemCard(s, viewModel)
        if (on && s.stale) StaleCard(s, viewModel)
        if (on) {
            Text(
                if (s.problem?.needsYou == true) {
                    "Turned on, but stopped until the problem above is fixed."
                } else {
                    "On. Every night Trace saves an encrypted backup into \"${s.folderName ?: "the chosen folder"}\" " +
                        "and keeps the newest ${AutoBackup.KEEP}. It never asks for your password."
                },
            )
            Text(
                if (s.lastSuccessAt != null) {
                    "Last backup: ${formatDateTime(s.lastSuccessAt)} (${s.lastFileName})"
                } else {
                    "No automatic backup yet."
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            NotificationsLine()
        } else {
            Text(
                "Off. Choose a folder and Trace will save an encrypted backup there every night, " +
                    "keeping the newest ${AutoBackup.KEEP}.\n\n" +
                    "A folder on this phone protects against app problems, not against losing the phone: " +
                    "copy backups to your PC now and then.",
            )
        }
        // The less common actions, as a column of text buttons.
        Column {
            TextButton(onClick = viewModel::chooseAutoFolder) { Text(if (on) "Change folder" else "Choose folder") }
            if (on) {
                TextButton(onClick = viewModel::runAutoBackupNow) { Text("Back up to folder now") }
                TextButton(onClick = viewModel::turnOffAutoBackup) { Text("Turn off") }
            }
            if (d.hasPassword) {
                TextButton(onClick = viewModel::changePassword) { Text("Change backup password") }
            }
        }
    }
}

/** The red card at the top: what's wrong, in plain words, and the button that fixes it. */
@Composable
private fun ProblemCard(s: AutoBackup.Status, viewModel: BackupViewModel) {
    val problem = s.problem ?: return
    RedCard {
        Text(
            if (problem.needsYou) "Backups have stopped" else "The last backup failed",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(s.lastError ?: BackupFailures.message(problem))
        if (problem == BackupProblem.FOLDER_GONE && s.folderName != null) {
            Text("The folder was called \"${s.folderName}\".")
        }
        Text(
            if (s.lastSuccessAt != null) {
                "Last backup that worked: ${formatDateTime(s.lastSuccessAt)}"
            } else {
                "No automatic backup has worked yet."
            },
        )
        when (problem) {
            // A new password needs a folder chosen again too; the picker opens right after.
            BackupProblem.FOLDER_GONE, BackupProblem.NO_ACCESS, BackupProblem.NO_PASSWORD ->
                Button(onClick = viewModel::chooseAutoFolder) { Text("Choose folder") }
            BackupProblem.DISK_FULL, BackupProblem.WRITE_FAILED ->
                Button(onClick = viewModel::runAutoBackupNow) { Text("Try again now") }
        }
    }
}

/**
 * The same red card when nothing failed but no backup has been saved for more than 3 days:
 * the nightly job isn't running at all (decision 317). "No backup since 4 Dec".
 */
@Composable
private fun StaleCard(s: AutoBackup.Status, viewModel: BackupViewModel) {
    val today = LocalDate.now()
    val lastSuccess = s.lastSuccessAt?.let { AutoBackup.localDate(it) }
    RedCard {
        Text(BackupStaleness.title(lastSuccess, today), style = MaterialTheme.typography.titleMedium)
        Text(BackupStaleness.message(lastSuccess, s.onSince?.let { AutoBackup.localDate(it) }, today))
        Button(onClick = viewModel::runAutoBackupNow) { Text("Back up now") }
    }
}

/** The red frame both cards share. */
@Composable
private fun RedCard(content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

/**
 * Without notification permission a failed backup can only show on this screen,
 * so say so, with a button to allow them (Android shows its own Allow / Don't
 * allow question; after two "Don't allow"s it stops asking, hence the Settings hint).
 */
@Composable
private fun NotificationsLine() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(BackupAlert.allowed(context)) }
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        refused = !granted
    }
    if (allowed) return
    Text(
        if (refused) {
            "Notifications are still off. Turn them on in Android Settings > Apps > ${stringResource(R.string.app_name)} > Notifications."
        } else {
            "Notifications are off for ${stringResource(R.string.app_name)}, so a failed backup only shows here."
        },
        color = MaterialTheme.colorScheme.error,
    )
    if (!refused) {
        TextButton(onClick = { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow notifications") }
    }
}

@Composable
private fun WorkingDialog(text: String) {
    AlertDialog(
        onDismissRequest = {}, // can't be dismissed: the job is running
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TraceLoading(size = 48.dp)
                Text(text)
            }
        },
        confirmButton = {},
    )
}

@Composable
private fun PasswordField(state: TextFieldState, label: String, visible: Boolean) {
    // Material's password box: dots instead of letters (the last typed one shows
    // briefly), no copy or cut, and a password keyboard that doesn't learn or
    // suggest what you type.
    OutlinedSecureTextField(
        state = state,
        label = { Text(label) },
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ShowPassword(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text("Show password")
    }
}
