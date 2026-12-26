package app.trace.android

import android.app.Application
import app.trace.android.ai.AiServices
import app.trace.android.ai.GemmaSummarizer
import app.trace.android.conversation.Conversations
import app.trace.android.conversation.SummaryJob
import app.trace.android.conversation.VoiceprintStore
import app.trace.android.conversation.speakerDir
import app.trace.android.data.DamagedDatabase
import app.trace.android.data.NoteRepository
import app.trace.android.data.TraceDatabase
import app.trace.android.errors.ErrorLog
import app.trace.android.errors.attempt
import app.trace.android.lock.AppLock
import app.trace.android.reminders.Reminders
import app.trace.android.screenshots.ScreenshotTitles
import app.trace.android.screenshots.Screenshots
import app.trace.android.shortcuts.QuickCaptureWidget
import app.trace.android.voice.TranscriptionQueue
import app.trace.android.voice.VoiceNotes
import app.trace.speech.SpeechModels
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Created by Android once, when the app's process starts, before any screen.
 * It lives as long as the process, so it holds the app-wide objects.
 * Registered in AndroidManifest.xml via android:name=".TraceApplication".
 *
 * `class A : B()` = Java's `class A extends B`.
 */
class TraceApplication : Application() {

    /**
     * A coroutine scope that lives as long as the app, for work that must not
     * be cut short when a screen closes (saving a note from the popup).
     * Screens have their own scopes (viewModelScope), which are cancelled when
     * the screen goes away.
     *
     * SupervisorJob: one failed task doesn't cancel the others.
     * Dispatchers.Default: a pool of background threads.
     */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * The single database for the whole app.
     *
     * `by lazy { ... }` = the block runs the first time `database` is read,
     * and the result is reused after that (thread-safe). Startup stays fast,
     * and there is never a second copy of the database open.
     */
    val database: TraceDatabase by lazy { TraceDatabase.create(this, damagedDatabase) }

    /** Keeps a damaged notes database instead of deleting it, and stops the clean-ups meanwhile (decision 825). */
    val damagedDatabase: DamagedDatabase by lazy { DamagedDatabase.of(this) }

    /**
     * What screens use to read and write notes. Deleting a note cancels its reminder; Undo brings it back.
     */
    val notes: NoteRepository by lazy {
        NoteRepository(database.noteDao(), appScope, onDeleted = { reminders.noteDeleted(it) }, onRestored = { reminders.noteRestored(it) })
    }

    /**
     * Adds [text] as a note; if that fails, puts it in the box on Trace's first screen (decision 822). For the card on
     * the phone's lock screen, which may add but never read (decision 416): it learns only whether the note was saved.
     */
    suspend fun addNoteOrKeep(text: String): Boolean =
        attempt(ErrorLog.Feature.SAVE, onFailed = { app.trace.android.ui.Drafts.of(this).captureFailed(text) }) { notes.addText(text) }

    /**
     * Tasks, apart from notes (tasks/, decisions 660–667). A task ticked from Tasks ticks its note line, and that
     * tick gets its time in the timeline like a tap in the note does (decision 604).
     */
    val tasks: app.trace.android.tasks.Tasks by lazy {
        app.trace.android.tasks.Tasks(
            database.taskDao(),
            appScope,
            onChanged = { id, task -> taskChanged(id, task) },
            onNoteLineTicked = { noteId, before, after, mark -> tickLog.boxTapped(noteId, before, after, mark, System.currentTimeMillis()) },
        )
    }

    /** After every task change: its reminder is booked or cancelled, the tasks widget redrawn. */
    private fun taskChanged(id: Long, task: app.trace.android.data.Task?) {
        taskReminders.changed(id, task)
    }

    /** Task reminders (decision 661). */
    val taskReminders: app.trace.android.tasks.TaskReminders by lazy { app.trace.android.tasks.TaskReminders(this) }

    /** "Remind me" on notes and conversations (reminders/). */
    val reminders: Reminders by lazy { Reminders(this) }

    /** When checklist boxes were ticked with a tap (timeline, decision 604): one small JSON text, like reminders. */
    val tickLog: app.trace.android.timeline.TickLog by lazy {
        val prefs = getSharedPreferences("timeline", MODE_PRIVATE)
        app.trace.android.timeline.TickLog(object : app.trace.android.timeline.TickLog.Storage {
            override fun read(): String? = prefs.getString("ticks", null)
            override fun write(text: String) = prefs.edit().putString("ticks", text).apply()
        })
    }

    /** Daily and weekly digests by Gemma, saved as #digest notes (digest/Digests.kt, decisions 386-389). */
    val digests: app.trace.android.digest.Digests by lazy { app.trace.android.digest.Digests(this) }

    /** "Suggested reminders" found in conversation summaries (reminders/SuggestedTodos.kt, decision 380). */
    val suggestedTodos: app.trace.android.reminders.SuggestedTodoStore by lazy { app.trace.android.reminders.SuggestedTodoStore.create(this) }

    /** Where the speech models live: files/models/ (imported via the Speech models screen). */
    val speechModels: SpeechModels by lazy { SpeechModels(File(filesDir, "models")) }

    // Voice notes' audio files: files/voice/ (app-private).
    private val voiceDir: File by lazy { File(filesDir, "voice") }

    /** Background transcription of voice notes, one at a time. */
    val transcription: TranscriptionQueue by lazy { TranscriptionQueue(appScope, notes, speechModels, voiceDir, myFixes = { conversations.withMyFixes(it) }) }

    /** Recording files and their life cycle (see VoiceNotes). */
    val voiceNotes: VoiceNotes by lazy { VoiceNotes(voiceDir, notes, transcription, keepUnused = { damagedDatabase.keepEverything }) }

    /** Conversation mode: recording, import, transcription queue, your voiceprint (conversation/). */
    val conversations: Conversations by lazy {
        // GemmaSummarizer: English summaries once the Gemma model is imported (DECISIONS.md #111).
        Conversations(this, voiceDir, database.conversationDao(), speechModels, VoiceprintStore(speakerDir(filesDir)), GemmaSummarizer(ai), database.correctionDao(), suggestedTodos, database.peopleDao(), appScope, bookSummaryJob = { SummaryJob.book(this) })
    }

    /** Screenshot notes: import, OCR, auto-import (screenshots/). */
    val screenshots: Screenshots by lazy { Screenshots(this, notes, appScope, keepUnused = { damagedDatabase.keepEverything }, onNewNotes = { screenshotTitles.kick() }) }

    /** AI titles and key details for screenshot notes, by Gemma when it's imported (decision 376). */
    val screenshotTitles: ScreenshotTitles by lazy { ScreenshotTitles(GemmaSummarizer(ai), database.noteDao(), appScope, inUse = { ai.visible.value }) }

    /**
     * The app lock (lock/AppLock.kt). Lazy because a Context isn't usable yet
     * while this object is being constructed; it's created in onCreate below.
     */
    val appLock: AppLock by lazy { AppLock(this) }

    /**
     * Semantic search and Ask (ai/AiServices.kt): the AI models in files/models/,
     * the separate vectors.db, and the indexer that keeps it in step with the notes.
     */
    val ai: AiServices by lazy { AiServices(this, appScope, notes, File(filesDir, "models")) }

    /** 👍 / 👎 on answers (decisions 580–581): private, outside Android's backups like the error log. */
    val feedback: app.trace.android.feedback.FeedbackLog by lazy {
        app.trace.android.feedback.FeedbackLog(File(noBackupFilesDir, "feedback"))
    }

    /** "0.1.0-dev (1)": this install's version, as the error log writes it. */
    val versionText: String by lazy {
        runCatching { packageManager.getPackageInfo(packageName, 0).let { "${it.versionName} (${it.longVersionCode})" } }.getOrDefault("?")
    }

    /**
     * One thing Trace does at every start. If it fails, the others still run and Trace opens; without this, one
     * failure closed Trace at every start (decision 822). Returns whether it worked.
     */
    private suspend fun startStep(block: suspend () -> Unit): Boolean = attempt(ErrorLog.Feature.START_UP, block = block)

    override fun onCreate() {
        super.onCreate()
        // First: from here on crashes and failures go to the private error log (errors/ErrorLog.kt, decision 450).
        app.trace.android.errors.ErrorLog.install(this)
        // Before any screen exists: from now on Android tells the lock about
        // every Trace activity (DECISIONS.md #67). Background work doesn't
        // pass through it, so backups and transcription run while locked.
        registerActivityLifecycleCallbacks(appLock)
        // At every start: save recordings cut off by a crash (voice notes and
        // conversations), delete audio of deleted notes, then transcribe whatever
        // is waiting (now and later). In the background, so the first screen isn't
        // held up. Conversations recover first: the clean-up must see their notes.
        // (Waiting conversations are started from MainActivity: their foreground
        // service may only be started while Trace is on screen.)
        appScope.launch {
            // The clean-up only after a recovery that worked: it must see the recovered notes.
            if (startStep { conversations.recover() }) startStep { voiceNotes.recoverAndClean() }
            startStep { transcription.start() }
            // Once after the fix rules change (decision 510): every conversation's fix-list lines redone.
            startStep { conversations.applyFixRulesOnce() }
        }
        // Screenshots left waiting by a crash get read; images of deleted notes go.
        appScope.launch { startStep { screenshots.recoverAndClean() } }
        // Task reminders still ahead are booked (WorkManager keeps them, but a restore adds new ones; decision 672).
        appScope.launch { startStep { taskReminders.rebookAll() } }
        // The morning notification, if it's on and somehow not booked (decision 706).
        appScope.launch { startStep { app.trace.android.morning.MorningNotice.ensureBooked(this@TraceApplication) } }
        // The tasks widget, if there is one, follows open tasks, the day and the app lock (decisions 668-669).
        appScope.launch { startStep { app.trace.android.tasks.TasksWidget.follow(this@TraceApplication) } }
        // The home-screen widget, if there is one, follows the newest notes and the app lock (decision 413).
        appScope.launch { startStep { QuickCaptureWidget.follow(this@TraceApplication) } }
        // Keeps search vectors up to date in the background whenever the search
        // model is imported; does nothing otherwise (decision 98).
        ai.start()
    }
}
