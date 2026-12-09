package app.trace.android.backup.ui

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.trace.android.backup.AutoBackup
import app.trace.android.backup.BackupException
import app.trace.android.backup.BackupKeyBlock
import app.trace.android.backup.Backups
import app.trace.android.errors.ErrorLog
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which dialog the backup feature shows; null = none. */
sealed interface BackupDialog {
    /** Set a backup password (first time, or a new one). [then] = what happens after. */
    data class CreatePassword(val then: AfterPassword, val error: String? = null) : BackupDialog

    /** A spinner with [text]; can't be dismissed while work runs. */
    data class Working(val text: String) : BackupDialog

    /** Type the password of the backup being restored. */
    data class EnterPassword(val error: String? = null) : BackupDialog

    data class ConfirmRestore(val preview: Backups.RestorePreview) : BackupDialog

    data class Message(val title: String, val text: String) : BackupDialog

    data class AutoSettings(val status: AutoBackup.Status, val hasPassword: Boolean) : BackupDialog
}

enum class AfterPassword { BACK_UP_TO_FILE, CHOOSE_AUTO_FOLDER, NOTHING }

/** A system picker the screen should open (pickers must be launched from the UI). */
enum class PickerRequest { CREATE_BACKUP_FILE, OPEN_BACKUP_FILE, CHOOSE_AUTO_FOLDER }

data class BackupUiState(val dialog: BackupDialog? = null, val picker: PickerRequest? = null)

/**
 * The backup feature's screen logic: a small state machine of dialogs.
 * The flows (each arrow is one user action or one finished job):
 *
 *   Back up now:   [no password yet → CreatePassword] → file picker → Working → Message
 *   Restore:       file picker → EnterPassword → Working → ConfirmRestore → Working → Message
 *   Automatic:     AutoSettings → [CreatePassword] → folder picker → AutoSettings
 */
class BackupViewModel(
    private val backups: Backups,
    private val autoBackup: AutoBackup,
) : ViewModel() {

    private val _state = MutableStateFlow(BackupUiState())
    val state: StateFlow<BackupUiState> = _state.asStateFlow()

    /**
     * The Automatic backups settings as last read, for the full-screen version
     * (AutoBackupActivity, opened from the "couldn't back up" notification).
     */
    private val _auto = MutableStateFlow<BackupDialog.AutoSettings?>(null)
    val auto: StateFlow<BackupDialog.AutoSettings?> = _auto.asStateFlow()

    /**
     * true = the settings are a screen of their own (AutoBackupActivity), so
     * they update [auto] instead of opening as a dialog. Set once, before the
     * screen draws.
     */
    var settingsOnScreen = false

    // Between the steps of a restore. Plain fields: not shown on screen.
    private var restoreUri: Uri? = null
    private var openedBackup: Backups.OpenedBackup? = null

    // --- Menu entries --------------------------------------------------------

    fun backUpNow() = viewModelScope.launch {
        if (backups.currentKey() == null) {
            show(BackupDialog.CreatePassword(AfterPassword.BACK_UP_TO_FILE))
        } else {
            openPicker(PickerRequest.CREATE_BACKUP_FILE)
        }
    }

    fun restore() = openPicker(PickerRequest.OPEN_BACKUP_FILE)

    fun autoBackupSettings() = viewModelScope.launch { showAutoSettings() }

    // --- Pickers --------------------------------------------------------------

    fun pickerOpened() = _state.update { it.copy(picker = null) }

    /** The "Save to…" picker returned; null = the user backed out. */
    fun backupFileCreated(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            show(BackupDialog.Working("Backing up…"))
            show(
                try {
                    val result = backups.backUpTo(uri)
                    BackupDialog.Message(
                        "Backup saved",
                        "${plural(result.notes, "note")}, ${plural(result.recordings, "recording")} and ${plural(result.images, "image")}, ${size(result.bytes)}. Checked: the file reads back correctly.\n\n" +
                            "Copy it somewhere other than this phone, e.g. your PC. " +
                            "To restore it you'll need your backup password.",
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Backup failed", e)
                    ErrorLog.caught(ErrorLog.Feature.BACKUP, e)
                    BackupDialog.Message("Backup failed", "The file couldn't be written. Nothing was saved. (${e.message})")
                },
            )
        }
    }

    /** The "Open" picker returned a backup file to restore. */
    fun backupFileOpened(uri: Uri?) {
        if (uri == null) return
        restoreUri = uri
        show(BackupDialog.EnterPassword())
    }

    fun autoFolderChosen(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { autoBackup.enable(uri) }
            } catch (e: SecurityException) {
                Log.w(TAG, "Folder access refused", e)
                show(BackupDialog.Message("Can't use that folder", "Android didn't let Trace keep access to it. Pick another folder."))
                return@launch
            }
            showAutoSettings()
        }
    }

    // --- Dialog buttons -------------------------------------------------------

    fun createPassword(password: String, repeat: String, then: AfterPassword) {
        val error = when {
            password.length < BackupKeyBlock.MIN_PASSWORD_LENGTH ->
                "Use at least ${BackupKeyBlock.MIN_PASSWORD_LENGTH} characters."
            password != repeat -> "The two passwords don't match."
            else -> null
        }
        if (error != null) {
            show(BackupDialog.CreatePassword(then, error))
            return
        }
        viewModelScope.launch {
            show(BackupDialog.Working("Creating your backup key… (a few seconds)"))
            val chars = password.toCharArray()
            try {
                backups.createKey(chars)
            } catch (e: Exception) {
                Log.w(TAG, "Key creation failed", e)
                ErrorLog.caught(ErrorLog.Feature.BACKUP_KEY, e)
                show(BackupDialog.Message("Couldn't set the password", "${e.message}"))
                return@launch
            } finally {
                chars.fill(' ')
            }
            when (then) {
                AfterPassword.BACK_UP_TO_FILE -> openPicker(PickerRequest.CREATE_BACKUP_FILE)
                AfterPassword.CHOOSE_AUTO_FOLDER -> openPicker(PickerRequest.CHOOSE_AUTO_FOLDER)
                AfterPassword.NOTHING -> show(
                    BackupDialog.Message(
                        "Backup password changed",
                        "New backups use the new password. Backups made before keep the old one.",
                    ),
                )
            }
        }
    }

    fun unlockBackup(password: String) {
        val uri = restoreUri ?: return dismiss()
        viewModelScope.launch {
            show(BackupDialog.Working("Opening the backup…"))
            val chars = password.toCharArray()
            show(
                try {
                    val opened = backups.open(uri, chars)
                    openedBackup = opened
                    BackupDialog.ConfirmRestore(backups.preview(opened))
                } catch (e: BackupException) {
                    Log.w(TAG, "Backup not usable: ${e.reason}", e)
                    if (e.reason == BackupException.Reason.DAMAGED) ErrorLog.caught(ErrorLog.Feature.BACKUP_OPEN, e)
                    when (e.reason) {
                        BackupException.Reason.WRONG_PASSWORD -> BackupDialog.EnterPassword(
                            "Wrong password. (If you're sure it's right, this file may be damaged.)",
                        )
                        BackupException.Reason.NOT_A_BACKUP ->
                            BackupDialog.Message("Not a Trace backup", "That file isn't a Trace backup.")
                        BackupException.Reason.NEWER_FORMAT, BackupException.Reason.NEWER_DATABASE ->
                            BackupDialog.Message(
                                "Backup from a newer Trace",
                                "This backup was made by a newer version of Trace. Update Trace on this phone, then restore again.",
                            )
                        BackupException.Reason.DAMAGED -> BackupDialog.Message(
                            "Backup is damaged",
                            "This file was changed or cut short after it was written, so Trace won't use any of it. " +
                                "Nothing was changed. Try another backup.",
                        )
                    }
                } catch (e: IOException) {
                    Log.w(TAG, "Backup unreadable", e)
                    ErrorLog.caught(ErrorLog.Feature.BACKUP_OPEN, e)
                    BackupDialog.Message("Couldn't read the file", "${e.message}")
                } finally {
                    chars.fill(' ')
                },
            )
        }
    }

    fun confirmRestore() {
        val opened = openedBackup ?: return dismiss()
        viewModelScope.launch {
            show(BackupDialog.Working("Restoring…"))
            show(
                try {
                    val r = backups.restore(opened)
                    val adopted = if (r.keyAdopted) {
                        "\n\nThis phone had no backup password, so it now uses this backup's password for new backups."
                    } else {
                        ""
                    }
                    BackupDialog.Message(
                        "Restore finished",
                        "Added ${plural(r.added, "note")} (${plural(r.recordingsAdded, "recording")}, ${plural(r.imagesAdded, "image")}). " +
                            "${plural(r.alreadyPresent, "note")} from the backup " +
                            "were already in Trace and were skipped.$adopted",
                    )
                } catch (e: Exception) {
                    // The restore runs in one transaction: a failure adds nothing.
                    Log.w(TAG, "Restore failed", e)
                    ErrorLog.caught(ErrorLog.Feature.RESTORE, e)
                    BackupDialog.Message("Restore failed", "No notes were added or changed. (${e.message})")
                } finally {
                    openedBackup = null
                    restoreUri = null
                    backups.discard() // unpacked recordings not used (or left by a failed restore)
                },
            )
        }
    }

    fun chooseAutoFolder() = viewModelScope.launch {
        if (backups.currentKey() == null) {
            show(BackupDialog.CreatePassword(AfterPassword.CHOOSE_AUTO_FOLDER))
        } else {
            openPicker(PickerRequest.CHOOSE_AUTO_FOLDER)
        }
    }

    fun turnOffAutoBackup() = viewModelScope.launch {
        withContext(Dispatchers.IO) { autoBackup.disable() }
        showAutoSettings()
    }

    fun runAutoBackupNow() {
        autoBackup.runNow()
        show(
            BackupDialog.Message(
                "Backup started",
                "It runs in the background in a moment. Come back to Automatic backups to see the result.",
            ),
        )
    }

    fun changePassword() = show(BackupDialog.CreatePassword(AfterPassword.NOTHING))

    /** Closes the dialog (Cancel, back, or tap outside). A running job's spinner can't be closed. */
    fun dismiss() {
        if (_state.value.dialog is BackupDialog.Working) return
        if (openedBackup != null) {
            openedBackup = null
            // Delete the recordings unpacked from the backup that won't be restored.
            viewModelScope.launch { backups.discard() }
        }
        show(null)
    }

    // --- Helpers --------------------------------------------------------------

    /** Reads the settings again and looks at the folder (the full screen does this each time it comes back). */
    fun refreshAuto() = viewModelScope.launch { readAuto() }

    private suspend fun readAuto(): BackupDialog.AutoSettings {
        val status = withContext(Dispatchers.IO) { autoBackup.status() }
        return BackupDialog.AutoSettings(status, hasPassword = backups.currentKey() != null).also { _auto.value = it }
    }

    private suspend fun showAutoSettings() {
        val settings = readAuto()
        if (!settingsOnScreen) show(settings)
    }

    private fun show(dialog: BackupDialog?) = _state.update { it.copy(dialog = dialog) }

    private fun openPicker(picker: PickerRequest) = _state.update { BackupUiState(dialog = null, picker = picker) }

    private fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"

    private fun size(bytes: Long) = when {
        bytes < 1024 -> "$bytes bytes"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    }

    companion object {
        private const val TAG = "Trace"

        /** Builds the ViewModel by hand, like NotesViewModel (docs/DECISIONS.md #15). */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY]!!
                BackupViewModel(Backups.get(app), AutoBackup(app))
            }
        }
    }
}
