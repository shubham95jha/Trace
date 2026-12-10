package app.trace.android.shortcuts

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import app.trace.android.MainActivity
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.ask.AskTurns
import app.trace.android.data.Note
import app.trace.android.reminders.Reminders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The home-screen widget (decisions 410-414): a "Note" button and a "Voice" button, and under them
 * the two newest note titles, but only while the app lock is off.
 *
 * A classic widget (RemoteViews), not Jetpack Glance (decision 410): the launcher draws the layout in
 * res/layout/widget_quick_capture.xml itself, and Trace only hands it "what to show" and "what a tap
 * opens". No new library is needed.
 *
 * Both buttons open the notes list (MainActivity) with a request extra, the same way the "New note"
 * app shortcut does (decision 319). The notes list draws behind the app lock, so a locked Trace asks
 * for your fingerprint first, then puts the cursor in "What's on your mind?" or starts the voice note.
 * The widget itself never opens a way around the lock.
 *
 * An AppWidgetProvider is a broadcast receiver: Android calls [onUpdate] when a widget is added and
 * after Trace is updated or the phone restarts. While Trace runs, [follow] redraws it when notes change.
 */
class QuickCaptureWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val app = context.applicationContext as TraceApplication
        // goAsync(): a receiver normally has to be done when onUpdate returns; this keeps it alive
        // (up to ~10 seconds) while the newest notes are read in the background.
        val result = goAsync()
        app.appScope.launch {
            try {
                val newest = app.database.noteDao().observeNewest(TITLES).first()
                draw(app, titles(newest, appLockOn = app.appLock.settings.enabled))
            } finally {
                result.finish()
            }
        }
    }

    /** A note title on the widget: which note a tap opens, and its words. */
    data class Title(val noteId: Long, val text: String)

    companion object {
        private const val TITLES = 2

        /**
         * Whether the app lock is on, as the widget last heard. Set by [follow] at app start and by
         * [appLockChanged]; a StateFlow, so turning the lock on hides the titles straight away.
         */
        private val appLockOn = MutableStateFlow(true)

        /**
         * What the widget lists (decision 413): nothing while the app lock is on (your notes stay behind
         * the lock, even on the home screen), otherwise the newest notes' titles, written the same way as
         * the source cards in Ask (a conversation's first summary sentence, else the first line).
         */
        fun titles(newest: List<Note>, appLockOn: Boolean): List<Title> =
            if (appLockOn) emptyList()
            else newest.take(TITLES).map { Title(it.id, AskTurns.sourceTitle(it, fallbackText = "")) }

        /**
         * Runs for as long as Trace's process lives (started by TraceApplication): redraws the widget
         * when the newest notes or the app lock change. Cheap when there's no widget: [draw] returns
         * at once, and distinctUntilChanged skips changes that don't touch the titles.
         */
        suspend fun follow(app: TraceApplication) {
            appLockOn.value = app.appLock.settings.enabled
            try {
                combine(app.database.noteDao().observeNewest(TITLES), appLockOn, ::titles)
                    .distinctUntilChanged()
                    .collect { draw(app, it) }
            } catch (e: CancellationException) {
                throw e // the scope stopping is not a failure
            } catch (e: Exception) {
                // A widget that stops updating must not take Trace down with it. Nothing private in the log line.
                Log.w("QuickCaptureWidget", "widget updates stopped: ${e.javaClass.simpleName}")
            }
        }

        /** Called by the app lock's switch, so titles disappear the moment the lock goes on. */
        fun appLockChanged(enabled: Boolean) {
            appLockOn.value = enabled
        }

        /** Hands every Trace widget on the home screen its buttons and titles. */
        private fun draw(context: Context, titles: List<Title>) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, QuickCaptureWidget::class.java))
            if (ids.isEmpty()) return

            val views = RemoteViews(context.packageName, R.layout.widget_quick_capture)
            views.setOnClickPendingIntent(R.id.widget_note, open(context, REQUEST_NOTE, NewNoteShortcut.EXTRA))
            views.setOnClickPendingIntent(R.id.widget_voice, open(context, REQUEST_VOICE, NewNoteShortcut.EXTRA_VOICE))
            listOf(R.id.widget_title_1, R.id.widget_title_2).forEachIndexed { i, viewId ->
                val title = titles.getOrNull(i)
                if (title == null) {
                    views.setViewVisibility(viewId, View.GONE)
                    views.setTextViewText(viewId, "") // no old title left in the launcher's copy
                } else {
                    views.setViewVisibility(viewId, View.VISIBLE)
                    views.setTextViewText(viewId, title.text)
                    // The same "open this note" a reminder uses: it waits behind the app lock too.
                    views.setOnClickPendingIntent(
                        viewId,
                        PendingIntent.getActivity(context, REQUEST_TITLE + i, Reminders.openIntent(context, title.noteId), FLAGS),
                    )
                }
            }
            manager.updateAppWidget(ids, views)
        }

        /**
         * A tap target that opens the notes list with [extra]. Clear top + single top, like a reminder: an
         * open Trace returns to its notes list (the note you were in is saved first) and gets the request
         * there (MainActivity.onNewIntent); a closed Trace starts fresh.
         */
        private fun open(context: Context, requestCode: Int, extra: String): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
                .putExtra(extra, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(context, requestCode, intent, FLAGS)
        }

        // Different request codes, or Android would treat the PendingIntents as one and both buttons
        // would do the same thing. IMMUTABLE: the launcher can't change where a tap goes.
        private const val REQUEST_NOTE = 4101
        private const val REQUEST_VOICE = 4102
        private const val REQUEST_TITLE = 4110
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}
