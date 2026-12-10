package app.trace.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import app.trace.android.backup.AutoBackup
import app.trace.android.lock.setLockedContent
import app.trace.android.reminders.Reminders
import app.trace.android.shortcuts.NewNoteShortcut
import app.trace.android.ui.NotesRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The one screen Android launches from the app icon (see the LAUNCHER
 * intent-filter in AndroidManifest.xml). It does nothing but hand the
 * window over to Compose.
 */
class MainActivity : ComponentActivity() {

    // `override fun` = Java's @Override method. `Bundle?`: may be null
    // (it's null on a fresh start, non-null when Android recreates the screen).
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Tapping Trace's icon while Trace is already open behind other screens: show what was open
        // (the conversation you were in, the list where you left it), not a second, fresh list on top.
        if (isRepeatLauncherStart(isTaskRoot, intent?.action, intent?.categories)) {
            finish() // Android then shows the screen underneath, unchanged
            return
        }

        // Draw behind the status bar and gesture bar; the screen adds its own
        // padding where needed. Android 15+ requires this for targetSdk 35+.
        enableEdgeToEdge()

        // A tapped reminder: its note opens once Trace is unlocked (reminders/). Not again on rotation.
        if (savedInstanceState == null) Reminders.handleOpenIntent(intent)
        // The "New note" shortcut: cursor in the capture box once unlocked. Not again on rotation.
        if (savedInstanceState == null) NewNoteShortcut.handleIntent(intent)

        // Like setContent, plus the app lock: the notes are drawn only after
        // unlocking (lock/LockGate.kt). The theme is included.
        setLockedContent {
            NotesRoute()
        }
    }

    // A reminder or the widget tapped while Trace was already open (both use "single top").
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Reminders.handleOpenIntent(intent)
        // The home-screen widget's buttons reach an open Trace here (decision 411).
        NewNoteShortcut.handleIntent(intent)
    }

    // Every time Trace comes on screen: transcribe conversations still waiting
    // (cut short earlier, restored from a backup, models just imported). Here and
    // not at app start, because their foreground service may only be started
    // while Trace is on screen.
    override fun onStart() {
        super.onStart()
        lifecycleScope.launch { (application as TraceApplication).conversations.kickIfPending() }
        // Auto-import (if on): pick up screenshots taken since Trace was last open.
        (application as TraceApplication).screenshots.onAppVisible()
        // Automatic backups on but none for 3 days: one notification a day at most (decision 318).
        lifecycleScope.launch(Dispatchers.IO) { AutoBackup(applicationContext).warnIfStale() }
    }
}

/**
 * Whether this MainActivity is an extra copy that Android stacked on top of a Trace that was
 * already open, because the icon was tapped (decision 232).
 *
 * How that happens: Android remembers how Trace's window stack ("task") was first opened. When
 * the icon is tapped later and that first opening wasn't the icon (installing from the PC over USB
 * and starting Trace with `adb shell am start -n …`, which is what the nightly install does), Android
 * doesn't just bring Trace back: it puts a brand-new notes list on top of whatever was open. So you
 * lost the conversation you were in and landed on the top note. A long-standing Android behaviour;
 * the usual fix is this check: a copy that isn't the bottom of the stack ([isTaskRoot] false) and
 * was started by the icon (ACTION_MAIN + CATEGORY_LAUNCHER) closes itself at once.
 *
 * Plain values in, so a JVM test can check it (LauncherStartTest).
 */
internal fun isRepeatLauncherStart(isTaskRoot: Boolean, action: String?, categories: Set<String>?): Boolean =
    !isTaskRoot && action == Intent.ACTION_MAIN && categories.orEmpty().contains(Intent.CATEGORY_LAUNCHER)
