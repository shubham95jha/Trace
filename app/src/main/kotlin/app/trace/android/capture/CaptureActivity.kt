package app.trace.android.capture

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import app.trace.android.R
import app.trace.android.capture.CaptureViewModel.Notice
import app.trace.android.capture.CaptureViewModel.State
import app.trace.android.lock.LockExempt
import app.trace.android.ui.theme.TraceTheme

/**
 * "Save to Trace": the entry in Android's text-selection menu
 * (ACTION_PROCESS_TEXT) and in the share sheet (ACTION_SEND, text/plain).
 * Both are declared in AndroidManifest.xml; the menu shows this activity's
 * label, "Save to Trace".
 *
 * The window is see-through (Theme.Trace.Capture), so the app you were in
 * stays visible. We save the text immediately, then show a small card at the
 * bottom with Undo and Edit, which closes by itself after a few seconds.
 *
 * LockExempt: works while Trace is locked (DECISIONS.md #69). It only ever
 * shows the text you just shared, never your other notes.
 */
class CaptureActivity : ComponentActivity(), LockExempt {

    // `by viewModels { ... }` = "get this activity's ViewModel, creating it
    // with this factory the first time". Same object again after a rotation.
    private val viewModel: CaptureViewModel by viewModels { CaptureViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Does nothing after a rotation: the ViewModel already saved the note.
        viewModel.start(intent.sharedText())

        setContent {
            TraceTheme {
                val state = viewModel.state
                if (state is State.Finished) {
                    // Side effects (toast, finish) don't belong in the drawing code
                    // itself; LaunchedEffect runs them once when `state` becomes Finished.
                    LaunchedEffect(state) {
                        state.notice?.let { showToast(it) }
                        finish()
                    }
                }
                CaptureScreen(
                    state = state,
                    draft = viewModel.draft,
                    onDraftChange = viewModel::updateDraft,
                    onUndo = viewModel::undo,
                    onEdit = viewModel::edit,
                    onClose = viewModel::close,
                )
            }
        }
    }

    /**
     * Called when the popup is no longer visible: you pressed Home, switched
     * apps, or the screen turned off. The popup has done its job, so save
     * any open edit and close, instead of waiting in the background.
     * isChangingConfigurations = this is a rotation, not leaving.
     */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            viewModel.close()
            finish()
        }
    }

    private fun showToast(notice: Notice) {
        val appName = getString(R.string.app_name)
        val text = when (notice) {
            Notice.NOTHING_TO_SAVE -> "Nothing to save"
            Notice.REMOVED -> "Removed from $appName"
            Notice.NOT_SAVED -> "Couldn't save. Open $appName: your text is in the box."
            Notice.NOT_REMOVED -> "Couldn't remove it from $appName"
        }
        // applicationContext: the toast outlives this activity, which is closing.
        Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
    }
}

/**
 * The text another app handed us, or null if there is none.
 *
 * An extension function: written outside the Intent class but called as
 * if it were one of its methods (intent.sharedText()). Inside, `this` is
 * the Intent, so `action` means this.getAction().
 */
private fun Intent.sharedText(): String? = when (action) {
    // Text selected in another app. The menu also appears for text you are
    // typing; the sending app then offers to replace it with our "result",
    // but we never return one, so your text is left as it was.
    Intent.ACTION_PROCESS_TEXT -> getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()

    Intent.ACTION_SEND -> withSubject(
        text = getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
        subject = getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString(),
    )

    else -> null
}

/**
 * Some apps share a subject separately from the text: a browser shares the
 * page title as the subject and the link as the text. Keep both, title first,
 * unless the text already contains it.
 */
private fun withSubject(text: String?, subject: String?): String? = when {
    // isNullOrBlank() is null-safe and smart-casts: after these checks the
    // compiler knows text and subject are not null.
    subject.isNullOrBlank() -> text
    text.isNullOrBlank() -> subject
    text.contains(subject.trim()) -> text
    else -> "${subject.trim()}\n$text"
}
