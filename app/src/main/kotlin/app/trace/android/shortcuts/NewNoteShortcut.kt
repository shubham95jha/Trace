package app.trace.android.shortcuts

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The "New note" app shortcut (decision 319). Android starts MainActivity with [EXTRA]
 * (res/xml/shortcuts.xml); MainActivity hands it to [handleIntent], which turns it into
 * [pending]. The notes screen's capture box watches [pending]: once it's on screen (so after
 * the app lock), it takes the cursor, brings up the keyboard and sets [pending] back to false.
 *
 * A process-wide value like OpenNoteRequest (ui/detail/RelatedNotes.kt), so the request
 * waits behind the lock screen, and is used once: turning the phone sideways doesn't bring
 * the keyboard back.
 */
object NewNoteShortcut {

    /** The shortcut's extra. Must match `<extra android:name>` in res/xml/shortcuts.xml. */
    const val EXTRA = "app.trace.android.NEW_NOTE"

    val pending = MutableStateFlow(false)

    /**
     * Called by MainActivity on a fresh start and from onNewIntent (the widget, decision 411). The extra is removed, so the same intent never
     * asks twice. hasExtra, not getBooleanExtra: Android may store the XML's "true" as a
     * boolean or as text, and either way it's a request.
     */
    fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.hasExtra(EXTRA)) {
            intent.removeExtra(EXTRA)
            pending.value = true
        }
        if (intent.hasExtra(EXTRA_VOICE)) {
            intent.removeExtra(EXTRA_VOICE)
            voicePending.value = true
        }
    }

    /**
     * The widget's mic button (decision 411): start a voice note once Trace is unlocked. Same idea as
     * [EXTRA]: voice/VoiceCapture.kt watches [voicePending], which only happens behind the app lock, presses
     * its own mic button once (so the microphone permission question still works) and sets it back to false.
     */
    const val EXTRA_VOICE = "app.trace.android.NEW_VOICE_NOTE"
    val voicePending = MutableStateFlow(false)
}
