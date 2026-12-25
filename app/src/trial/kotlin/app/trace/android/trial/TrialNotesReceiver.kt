package app.trace.android.trial

import android.app.Activity
import android.app.ActivityOptions
import android.app.Application
import android.app.Dialog
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.inspector.WindowInspector
import android.widget.LinearLayout
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.trace.android.TraceApplication
import app.trace.android.data.NoteType
import app.trace.android.capture.LockScreenNoteActivity
import app.trace.android.lock.LockTimeout
import app.trace.android.shortcuts.QuickCaptureWidget
import app.trace.android.tasks.TasksWidget
import app.trace.android.watcher.Watcher
import app.trace.speech.ConversationLanguage
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fills "Trace test" with made-up notes and turns its app lock and screenshot block off, so it can be driven and looked
 * at from the PC (decision 826). Only in that app: this folder (src/trial) isn't part of any other build.
 *
 * The answer goes back in the broadcast's result: "ok <what came out>", or what went wrong.
 *
 * "do" = one of the small helpers below, for what the phone checks can't reach from Trace test's own screens: Android's
 * file picker, the notification shade, the home screen (decision 880). There are only made-up notes here to tell about.
 */
class TrialNotesReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as TraceApplication
        // On the main thread, like the settings screen. Not for "screen": it reads what the lock shows.
        if (intent.getStringExtra("do") != "screen") {
            app.appLock.setEnabled(false)
            app.appLock.setBlockScreenshots(false)
        }
        val pending = goAsync()
        app.appScope.launch {
            // "audio" = a WAV already in the app's voice folder: add it as a conversation waiting for its transcript.
            val audio = intent.getStringExtra("audio")
            val doing = intent.getStringExtra("do")
            val result = runCatching {
                when {
                    doing != null -> help(app, doing, intent)
                    audio != null -> TrialNotes(app).addWaiting(audio)
                    else -> TrialNotes(app).fill()
                }
            }
            pending.resultCode = if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED
            pending.resultData = result.fold({ "ok $it" }, { "failed: $it" })
            pending.finish()
        }
    }

    private suspend fun help(app: TraceApplication, what: String, intent: Intent): Any {
        val notes = TrialNotes(app)
        val note = intent.getIntExtra("note", 0).toLong()
        val at = System.currentTimeMillis() + intent.getIntExtra("seconds", 60) * 1000L
        return when (what) {
            // "seconds" of made-up Hindi, as a finished recording, a voice note, or a file being imported.
            "speech" -> {
                val file = notes.makeSpeech(intent.getIntExtra("seconds", 60))
                when (intent.getStringExtra("as")) {
                    "meeting" -> notes.addWaiting(file.name, language = ConversationLanguage.ENGLISH.code)
                    "voice" -> notes.addWaiting(file.name, NoteType.VOICE)
                    "import" -> {
                        val outside = java.io.File(app.cacheDir, file.name)
                        check(file.renameTo(outside)) { "couldn't move the file" }
                        withContext(Dispatchers.Main) { app.conversations.importAudio(Uri.fromFile(outside)) }
                        0
                    }
                    else -> notes.addWaiting(file.name)
                }
            }
            "top-up" -> notes.topUp()
            "forget-speech" -> notes.forgetSpeech()
            "picture" -> notes.addPicture(checkNotNull(intent.getStringExtra("text")), note)
            "screen" -> withContext(Dispatchers.Main) { screen() }
            "notices" -> JSONArray(notices(app).map(::describe))
            "press" -> press(app, checkNotNull(intent.getStringExtra("title")), intent.getStringExtra("action"))
            // A reminder at an exact second; the app's own dialog offers nothing sooner than 3 hours without a clock dialog.
            "remind-note" -> app.reminders.set(checkNotNull(app.database.noteDao().getAllOldestFirst().firstOrNull { it.id == note }), at)
            "remind-task" -> app.tasks.update(checkNotNull(app.tasks.get(intent.getIntExtra("task", 0).toLong())).copy(remindAt = at))
            "block-screenshots" -> withContext(Dispatchers.Main) { app.appLock.setBlockScreenshots(true) }
            // Until the next request, which switches it off again: so no check ever needs a PIN (decision 886).
            "lock" -> withContext(Dispatchers.Main) {
                app.appLock.setTimeout(LockTimeout.IMMEDIATELY)
                app.appLock.setEnabled(true)
            }
            // The card the lock-screen tile opens. Works only while Trace test is on screen (Android's rule).
            "lock-note" -> app.startActivity(Intent(app, LockScreenNoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "widgets" -> withContext(Dispatchers.Main) { showWidgetsOnNextScreen(app) }
            "watch" -> watch(app)
            "review-in" -> {
                // The reminder job counts whole minutes, so the time is a full one.
                val time = LocalTime.now().withSecond(0).withNano(0).plusMinutes(intent.getIntExtra("minutes", 3).toLong())
                Watcher.get(app).setReviewTime(time)
                time
            }
            "unwatch" -> Watcher.get(app).turnOff()
            else -> error("don't know \"$what\"")
        }
    }

    /**
     * Turns the watcher on with NO app allowed: WhatsApp and Messages go off first, so no real message can get in
     * between. Notification access is only given after this, by the script.
     */
    private fun watch(app: TraceApplication): String {
        val watcher = Watcher.get(app)
        for (name in watcher.settings.allowedApps) watcher.settings.setAppAllowed(name, false)
        check(watcher.settings.allowedApps.isEmpty()) { "an app is still allowed" }
        watcher.settings.setOwnerName("Aman")
        watcher.turnOn()
        return "no app allowed"
    }

    /** Trace test's own notifications; Android gives an app nobody else's here. */
    private fun notices(app: TraceApplication): List<StatusBarNotification> =
        app.getSystemService(NotificationManager::class.java).activeNotifications.toList()

    private fun describe(shown: StatusBarNotification): JSONObject = shown.notification.let { n ->
        JSONObject()
            .put("title", n.extras.getCharSequence("android.title")?.toString())
            .put("text", n.extras.getCharSequence("android.text")?.toString())
            .put("lockScreen", n.visibility) // 0 = "private": a locked phone that hides content shows only the public one
            .put("public", n.publicVersion?.extras?.getCharSequence("android.title")?.toString())
            .put("channel", n.channelId)
            .put("actions", JSONArray(n.actions.orEmpty().map { it.title.toString() }))
    }

    /** What a tap on the notification (or on its [action] button) does, without the shade: other apps' notifications are there. */
    private fun press(app: TraceApplication, title: String, action: String?): String {
        val shown = checkNotNull(notices(app).firstOrNull { describe(it).optString("title").contains(title) }) { "no notification \"$title\"" }
        val n = shown.notification
        val target: PendingIntent = if (action == null) checkNotNull(n.contentIntent) { "it opens nothing" }
        else checkNotNull(n.actions.orEmpty().firstOrNull { it.title.toString() == action }?.actionIntent) { "no button \"$action\"" }
        // Android 14 on: whoever sends it has to say that it may open a screen (the shade does the same).
        val options = if (Build.VERSION.SDK_INT >= 34) {
            ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()
        } else null
        target.send(app, 0, null, null, null, null, options)
        if (action == null) app.getSystemService(NotificationManager::class.java).cancel(shown.tag, shown.id)
        return "pressed"
    }

    /**
     * Shows Trace's two real widgets in a box on top of the next screen that opens. Trace test plays the home screen: the
     * script may only tap inside Trace test. Needs `adb shell appwidget grantbind` first.
     */
    private fun showWidgetsOnNextScreen(app: TraceApplication): String {
        app.registerActivityLifecycleCallbacks(object : Callbacks() {
            override fun onActivityResumed(activity: Activity) {
                app.unregisterActivityLifecycleCallbacks(this)
                showWidgets(activity)
            }
        })
        return "waiting for the next screen"
    }

    /** Android wants all seven written out. */
    private open class Callbacks : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    private fun app(activity: Activity) = activity.application

    private fun showWidgets(activity: Activity) {
        val manager = AppWidgetManager.getInstance(activity)
        val host = AppWidgetHost(activity.applicationContext, WIDGET_HOST)
        host.deleteHost() // widgets left by a run that broke off
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        for (widget in listOf(QuickCaptureWidget::class.java, TasksWidget::class.java)) {
            val id = host.allocateAppWidgetId()
            if (!manager.bindAppWidgetIdIfAllowed(id, ComponentName(activity, widget))) continue // the script sees that it's missing
            val height = (activity.resources.displayMetrics.density * 240).toInt()
            box.addView(host.createView(activity, id, manager.getAppWidgetInfo(id)), LinearLayout.LayoutParams(MATCH_PARENT, height))
        }
        host.startListening()
        Dialog(activity).apply {
            setContentView(box)
            setOnDismissListener { host.stopListening(); host.deleteHost() }
            show()
            // A tap that opens a screen pauses this one: the box goes, as the home screen would.
            app(activity).registerActivityLifecycleCallbacks(object : Callbacks() {
                override fun onActivityPaused(activity: Activity) {
                    app(activity).unregisterActivityLifecycleCallbacks(this)
                    dismiss()
                }
            })
        }
    }

    /**
     * The words on Trace test's screen: [[words, left, top, right, bottom], …]. The PC normally reads them with Android's
     * own `uiautomator`, but that waits until nothing moves, which never happens while Trace records or writes an answer.
     */
    private fun screen(): JSONArray {
        val windows = WindowInspector.getGlobalWindowViews().filter { it.isShown }
        val out = JSONArray()
        (windows.lastOrNull { it.hasWindowFocus() } ?: windows.lastOrNull())?.let { read(it, out) }
        return out
    }

    private fun read(view: View, out: JSONArray) {
        if (view is RootForTest) {
            val corner = IntArray(2).also(view::getLocationOnScreen)
            // boundsInWindow is cut off at what scrolling hides, so a line that isn't visible has an empty box.
            val inWindow = IntArray(2).also(view::getLocationInWindow)
            read(view.semanticsOwner.unmergedRootSemanticsNode, corner[0] - inWindow[0], corner[1] - inWindow[1], out)
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) read(view.getChildAt(i), out)
    }

    private fun read(node: SemanticsNode, dx: Int, dy: Int, out: JSONArray) {
        val box = node.boundsInWindow
        if (box.width > 0 && box.height > 0) {
            val words = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text) +
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            for (w in words.filter { it.isNotEmpty() }.distinct()) {
                out.put(JSONArray(listOf(w.take(300), box.left.toInt() + dx, box.top.toInt() + dy, box.right.toInt() + dx, box.bottom.toInt() + dy)))
            }
        }
        for (child in node.children) read(child, dx, dy, out)
    }

    private companion object {
        const val WIDGET_HOST = 880
    }
}
