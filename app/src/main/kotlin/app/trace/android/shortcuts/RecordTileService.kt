package app.trace.android.shortcuts

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.trace.android.TraceApplication
import app.trace.android.conversation.ConversationModeActivity
import app.trace.android.conversation.ConversationRecording

/**
 * The "Record a conversation" Quick Settings tile (decision 309). Add it from the
 * pencil in the Quick Settings panel; tapping it opens Conversation mode, where
 * the Record button is. It doesn't start recording by itself: that needs a change
 * in the Conversation mode screen, and Android only lets the microphone start
 * while a Trace screen is in front anyway.
 *
 * The way in stays guarded twice:
 * - phone locked: Android asks for the phone's own unlock first ([unlockAndRun]);
 * - Trace locked: Conversation mode draws through the app lock (setLockedContent),
 *   so the lock screen comes first and nothing behind it.
 *
 * Android's system UI (SystemUI) binds this service when the tile is shown. That's
 * why it's exported, and why the manifest requires BIND_QUICK_SETTINGS_TILE: a
 * permission only the system holds, so no app can bind it.
 */
class RecordTileService : TileService() {

    /** The panel was opened: show whether a recording is running right now. */
    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val recording = (application as TraceApplication).conversations.recording.value is ConversationRecording.Active
        tile.state = if (recording) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = if (recording) "Recording" else null
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun(::openRecorder) else openRecorder()
    }

    /** Closes the panel and opens Conversation mode (on top of Trace, if Trace is open). */
    private fun openRecorder() {
        val intent = Intent(this, ConversationModeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Android 14+ only accepts a PendingIntent here (minSdk is 33, so check for 13).
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
