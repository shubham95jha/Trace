package app.trace.android.capture

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.lock.LockExempt
import app.trace.android.errors.ErrorLog
import app.trace.android.errors.attempt
import app.trace.android.ui.Drafts
import app.trace.android.ui.theme.TraceTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The lock-screen note (decisions 415-417): a small card with one text box, opened by the "New note"
 * Quick Settings tile while the phone is locked. It can ADD a note and nothing else: it never reads the
 * notes, shows no list, no titles, no drafts and no "Edit", and has no button that leads into Trace.
 * So someone holding your locked phone can add a note, but can't see one.
 *
 * - showWhenLocked (manifest): drawn on top of the phone's lock screen, without unlocking it.
 * - not exported: only Trace itself (the tile) can open it.
 * - LockExempt: the app lock is for reading notes; this screen has none to read (like "Save to Trace", #69).
 * - Its text lives only in this screen, not in the drafts store (ui/Drafts.kt), because the drafts store
 *   holds what you were typing in Trace, and showing that here would be reading a note.
 *
 * Save saves; Cancel throws the text away; anything else that closes the card (Back, the screen
 * turning off, unlocking and going elsewhere) saves what you typed, so a thought is never lost.
 */
class LockScreenNoteActivity : ComponentActivity(), LockExempt {

    // `by mutableStateOf`: Compose redraws when it changes. Kept here (not only in Compose) so
    // onStop can save it, and in onSaveInstanceState so turning the phone sideways keeps it.
    private var text by mutableStateOf("")
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        text = savedInstanceState?.getString(KEY_TEXT).orEmpty()
        setContent {
            TraceTheme {
                LockScreenNoteCard(
                    text = text,
                    onTextChange = { text = it },
                    onSave = ::saveAndClose,
                    onCancel = {
                        done = true
                        finish()
                    },
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_TEXT, text)
    }

    /** No longer visible (Back, screen off, unlocked and gone elsewhere): keep what was typed. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) saveAndClose()
    }

    private fun saveAndClose() {
        if (!done) {
            done = true
            val typed = text
            if (typed.isNotBlank()) {
                val app = application as TraceApplication
                // The app's scope, not this screen's: the insert finishes even though the screen closes now.
                val name = getString(R.string.app_name)
                app.appScope.launch {
                    // Not saved: the text waits in the box on Trace's first screen, behind the app lock (decision 822).
                    val saved = attempt(ErrorLog.Feature.SAVE, onFailed = { Drafts.of(app).captureFailed(typed) }) { app.notes.addText(typed) }
                    // applicationContext: the toast outlives this screen. It never repeats the note's words.
                    withContext(Dispatchers.Main) {
                        val text = if (saved) "Saved to $name" else "Couldn't save the note. Open $name: your text is in the box."
                        Toast.makeText(app, text, if (saved) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        finish()
    }

    private companion object {
        const val KEY_TEXT = "text"
    }
}

@Composable
private fun LockScreenNoteCard(
    text: String,
    onTextChange: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    // Cursor in the box and the keyboard up, once the window has focus (the keyboard won't open before).
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) {
        if (windowFocused) {
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            // Above the gesture bar and, while typing, above the keyboard.
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
        contentAlignment = Alignment.BottomCenter,
    ) {
        ElevatedCard(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("New note", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = onTextChange,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(focusRequester),
                    placeholder = { Text(stringResource(R.string.lock_note_hint)) },
                    maxLines = 6,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onCancel) { Text("Cancel") }
                    TextButton(onClick = onSave, enabled = text.isNotBlank()) { Text("Save") }
                }
            }
        }
    }
}
