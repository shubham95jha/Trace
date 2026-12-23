package app.trace.android.tasks

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.data.Task
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

/**
 * The tasks widget (decisions 668-669): "Today · 3 open", +, and today's and overdue tasks with a tick each. A tick
 * marks the task done in the background (TaskDoneReceiver); its note line is ticked too.
 *
 * App lock on: only "3 tasks today"; a tap opens Tasks through the lock. No titles, no ticks (decision 669,
 * as decision 413 for the capture widget).
 *
 * A classic RemoteViews widget like the capture widget (decision 410), with six fixed rows instead of a scrolling
 * list: no RemoteViewsService, and a phone's "today" rarely needs more; "and 4 more" opens Tasks.
 *
 * After midnight "today" moves on even when Trace isn't running (decision 725): every draw books one alarm for
 * just after the next midnight that redraws it. A non-waking alarm (RTC, not RTC_WAKEUP): it never wakes a
 * sleeping phone, it rings the next time the screen comes on, which is when anyone can see the widget. No
 * permission needed (it's not an exact alarm), and the launcher's own update after a reboot books it again.
 */
class TasksWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val app = context.applicationContext as TraceApplication
        val result = goAsync()
        app.appScope.launch {
            try {
                draw(app, content(app.tasks.open(), LocalDate.now(), appLockOn = app.appLock.settings.enabled))
            } finally {
                result.finish()
            }
        }
    }

    /** The last widget was removed: no more midnight alarm. */
    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(midnightIntent(context))
    }

    /** What the widget shows. [rows]: (task id, title); [more]: open tasks of today not shown. */
    data class Content(val header: String, val rows: List<Pair<Long, String>>, val more: Int, val locked: Boolean)

    companion object {
        const val ROWS = 6

        private val appLockOn = MutableStateFlow(true)

        /** Pure: TasksWidgetTest. Today = due today or overdue (decision 666's Today section). */
        fun content(open: List<Task>, today: LocalDate, appLockOn: Boolean): Content {
            val todays = TaskRules.sections(open, today).today
            if (appLockOn) {
                val header = when (todays.size) { 0 -> "No tasks today"; 1 -> "1 task today"; else -> "${todays.size} tasks today" }
                return Content(header, emptyList(), 0, locked = true)
            }
            val header = if (todays.isEmpty()) "Today · nothing open" else "Today · ${todays.size} open"
            return Content(header, todays.take(ROWS).map { it.id to it.title }, (todays.size - ROWS).coerceAtLeast(0), locked = false)
        }

        /** Redraws while Trace's process lives: when tasks, the app lock or the day change (else the midnight alarm). */
        suspend fun follow(app: TraceApplication) {
            appLockOn.value = app.appLock.settings.enabled
            // The day, checked every 10 minutes: after midnight "today" moves on.
            val days = flow { while (true) { emit(LocalDate.now()); delay(10 * 60_000L) } }.distinctUntilChanged()
            try {
                combine(app.tasks.observeOpen(), appLockOn, days) { open, locked, day -> content(open, day, locked) }
                    .distinctUntilChanged()
                    .collect { draw(app, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("TasksWidget", "widget updates stopped: ${e.javaClass.simpleName}")
            }
        }

        fun appLockChanged(enabled: Boolean) {
            appLockOn.value = enabled
        }

        private val ROW_IDS = listOf(R.id.task_row_1, R.id.task_row_2, R.id.task_row_3, R.id.task_row_4, R.id.task_row_5, R.id.task_row_6)
        private val TICK_IDS = listOf(R.id.task_tick_1, R.id.task_tick_2, R.id.task_tick_3, R.id.task_tick_4, R.id.task_tick_5, R.id.task_tick_6)
        private val TITLE_IDS = listOf(R.id.task_title_1, R.id.task_title_2, R.id.task_title_3, R.id.task_title_4, R.id.task_title_5, R.id.task_title_6)

        private fun draw(context: Context, content: Content) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, TasksWidget::class.java))
            if (ids.isEmpty()) return
            val views = RemoteViews(context.packageName, R.layout.widget_tasks)
            views.setTextViewText(R.id.tasks_header, content.header)
            views.setOnClickPendingIntent(R.id.tasks_header, openTasks(context, REQUEST_OPEN, add = false))
            views.setOnClickPendingIntent(R.id.tasks_add, openTasks(context, REQUEST_ADD, add = true))
            ROW_IDS.forEachIndexed { i, rowId ->
                val row = content.rows.getOrNull(i)
                if (row == null) {
                    views.setViewVisibility(rowId, View.GONE)
                    views.setTextViewText(TITLE_IDS[i], "") // no old title left in the launcher's copy
                } else {
                    views.setViewVisibility(rowId, View.VISIBLE)
                    views.setTextViewText(TITLE_IDS[i], row.second)
                    views.setOnClickPendingIntent(TITLE_IDS[i], openTasks(context, REQUEST_OPEN, add = false))
                    val done = PendingIntent.getBroadcast(
                        context, REQUEST_TICK + i,
                        Intent(context, TaskDoneReceiver::class.java).putExtra(TaskReminders.KEY_TASK, row.first),
                        FLAGS,
                    )
                    views.setOnClickPendingIntent(TICK_IDS[i], done)
                }
            }
            if (content.more > 0) {
                views.setViewVisibility(R.id.tasks_more, View.VISIBLE)
                views.setTextViewText(R.id.tasks_more, "and ${content.more} more")
                views.setOnClickPendingIntent(R.id.tasks_more, openTasks(context, REQUEST_OPEN, add = false))
            } else {
                views.setViewVisibility(R.id.tasks_more, View.GONE)
            }
            manager.updateAppWidget(ids, views)
            bookMidnight(context)
        }

        /** One alarm, replaced on every draw (same request code), for just after the next midnight. */
        private fun bookMidnight(context: Context) {
            val alarms = context.getSystemService(AlarmManager::class.java) ?: return
            runCatching { alarms.set(AlarmManager.RTC, nextRedrawAt(ZonedDateTime.now()), midnightIntent(context)) }
                .onFailure { Log.w("TasksWidget", "midnight redraw not booked: ${it.javaClass.simpleName}") }
        }

        /** Pure: TasksWidgetTest. One minute after the next local midnight (a day with a clock change included). */
        fun nextRedrawAt(now: ZonedDateTime): Long =
            now.toLocalDate().plusDays(1).atStartOfDay(now.zone).plusMinutes(1).toInstant().toEpochMilli()

        /** The launcher's own "update this widget" broadcast, sent to TasksWidget itself: [onUpdate] redraws. */
        private fun midnightIntent(context: Context): PendingIntent {
            val ids = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, TasksWidget::class.java))
            val intent = Intent(context, TasksWidget::class.java)
                .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            return PendingIntent.getBroadcast(context, REQUEST_MIDNIGHT, intent, FLAGS)
        }

        /** Opens the Tasks screen (behind the app lock, as every Trace screen). */
        private fun openTasks(context: Context, requestCode: Int, add: Boolean): PendingIntent {
            val intent = Intent(context, TasksActivity::class.java)
                .putExtra(EXTRA_ADD, add)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(context, requestCode, intent, FLAGS)
        }

        private const val REQUEST_OPEN = 5201
        private const val REQUEST_ADD = 5202
        private const val REQUEST_TICK = 5210
        private const val REQUEST_MIDNIGHT = 5220
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}
