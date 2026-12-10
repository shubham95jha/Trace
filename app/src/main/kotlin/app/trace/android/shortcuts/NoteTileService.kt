package app.trace.android.shortcuts

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import app.trace.android.MainActivity
import app.trace.android.capture.LockScreenNoteActivity

/**
 * The "New note" Quick Settings tile (decision 415). Add it from the pencil in the Quick Settings panel.
 *
 * - Phone unlocked: opens the notes list with the cursor in "What's on your mind?", like the "New note"
 *   app shortcut and the widget (behind the app lock as usual).
 * - Phone locked: opens the lock-screen note card ([LockScreenNoteActivity]) right there, without
 *   unlocking. That card can only add a note; it can't show any (decision 416).
 *
 * Exported and guarded by BIND_QUICK_SETTINGS_TILE, like RecordTileService: only the system can bind it.
 */
class NoteTileService : TileService() {

    override fun onClick() {
        super.onClick()
        val intent = if (isLocked) {
            Intent(this, LockScreenNoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(this, MainActivity::class.java)
                .putExtra(NewNoteShortcut.EXTRA, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        // Android 14+ only accepts a PendingIntent here (minSdk is 33, so check for 13).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
