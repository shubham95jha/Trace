package app.trace.android.errors

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import app.trace.ai.NativeModels
import app.trace.android.TraceApplication
import app.trace.android.conversation.ConversationRecording
import app.trace.android.conversation.ConversationWork
import app.trace.android.voice.TranscriptionQueue
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.system.exitProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Trace's private error log (decisions 450-459): every crash, every failure that matters, and every time
 * Android closed Trace for a bad reason, kept in a small file on the phone so they can be read later. logcat,
 * Android's own log, keeps only about 3 minutes, so a crash at lunch was gone by night.
 *
 * Three ways in:
 * - **Crashes** in Kotlin/Java code: [install] puts a handler in front of Android's own (decision 450), writes
 *   the crash, then hands it on, so Android still closes Trace and shows its usual message.
 * - **Failures Trace catches and survives** (a transcription, a summary, a backup…): one [caught] call at each
 *   place that already catches the error (decision 457).
 * - **What no handler can catch** (native crashes, "not responding", low-memory kills): Android's own record of
 *   each exit, read at the next start ([ExitReasons], decision 455).
 *
 * Privacy (decision 452): only fixed text, code names, numbers and [Redact]ed messages are written; the file is in
 * Trace's private no-backup folder, never in Trace's backups or the Markdown export, and leaves the phone only by
 * "Share" on the Error log screen or the PC's USB pull of Trace dev.
 *
 * `object` = a single instance, like a Java class with only static members.
 */
object ErrorLog {
    private const val TAG = "TraceErrorLog"
    private const val PREFS = "error_log"
    private const val KEY_SEEN_EXITS = "seenExits"

    /** Folder inside Trace's private "no backup" storage (files Android never copies anywhere). */
    const val DIR = "error-log"

    /**
     * The places that report a caught failure, each with the plain-English line the Error log shows.
     * Fixed text only: the line never includes anything about the note, the file or what you asked.
     */
    enum class Feature(val what: String) {
        VOICE_TRANSCRIPTION("Voice note transcription failed"),
        SPEECH_MODEL_LOAD("Speech model failed to load"),
        CONVERSATION_TRANSCRIPTION("Conversation transcription failed"),
        CONVERSATION_MODEL_LOAD("Conversation speech models failed to load"),
        SUMMARY("Conversation summary failed"),
        EMBEDDING("Search indexing failed"),
        SEARCH("Meaning-based search failed (keyword results only)"),
        RELATED("Related notes failed"),
        GEMMA_LOAD("Gemma failed to load"),
        ASK("Ask failed"),
        ASK_MIC("Ask's microphone or speech model failed"),
        MODEL_IMPORT("Model import failed"),
        BACKUP("Backup failed"),
        BACKUP_KEY("Setting the backup password failed"),
        AUTO_BACKUP("Automatic backup failed"),
        BACKUP_OPEN("Couldn't open a backup"),
        RESTORE("Restore failed"),
        EXPORT("Markdown export failed"),
        OCR("Reading text from a screenshot failed"),
        SCREENSHOT_IMPORT("Screenshot import failed"),
        SCREENSHOT_SCAN("Background screenshot scan failed"),
        REMINDER("Reminder failed"),
        EVENING_REVIEW("The evening look at requests from messages failed"),
        WATCHER("Reading a notification for requests failed"),
        WATCHER_AI("Sorting requests with Gemma failed"),
        RECORDING("Voice note recording failed"),
        PLAYBACK("Playing a recording failed"),
        CONVERSATION_RECORDING("Conversation recording failed"),
        CONVERSATION_SERVICE("Conversation service failed"),
        FOREGROUND("Couldn't start recording or processing in the foreground"),
        AUDIO_IMPORT("Audio import failed"),
        ENROLLMENT("Voice enrollment failed"),
        SAVE("Saving a change to your notes failed"),
        SAVE_TASK("Saving a task failed"),
        START_UP("A start-up step failed"),
        DATABASE("The notes database was damaged; it is kept, and Trace started an empty one"),
    }

    /** Everything that exists only after [install]: before it (and in PC tests) every call does nothing. */
    private class State(
        val app: Context,
        val files: LogFiles,
        val device: ErrorEntry.DeviceInfo,
        val writer: ExecutorService,
    )

    @Volatile
    private var state: State? = null
    private val throttle = Throttle()

    /** What Trace is busy with in the background right now ("summarizing a conversation"), or null. */
    @Volatile
    private var doing: String? = null

    private val _changes = MutableStateFlow(0)

    /** Goes up by one whenever an entry is written or the log is cleared: the Error log screen reloads. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /**
     * Called first thing in TraceApplication.onCreate. Puts the crash handler in place at once; reads
     * Android's exit records and starts following what Trace is doing in the background.
     */
    fun install(app: TraceApplication) {
        if (state != null) return
        try {
            // By name, not by the debuggable flag: Trace dev's fast build isn't debuggable (decision 829).
            val dev = app.packageName.endsWith(".debug")
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            val device = ErrorEntry.DeviceInfo(
                app = "${info.versionName} (${info.longVersionCode})",
                build = if (dev) "dev" else "release",
                android = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            )
            // A daemon thread: it never keeps the process alive on its own.
            val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "TraceErrorLog").apply { isDaemon = true } }
            state = State(app, LogFiles(File(app.noBackupFilesDir, DIR)), device, writer)
        } catch (t: Throwable) {
            Log.e(TAG, "Error log not available", t) // Trace works on without it
            return
        }
        installCrashHandler()
        app.appScope.launch(Dispatchers.IO) { recordExits() }
        // After onCreate has finished: following the work touches objects onCreate sets up first.
        Handler(Looper.getMainLooper()).post { app.appScope.launch { followWork(app) } }
    }

    /**
     * A failure Trace caught and survived. Call it inside the existing `catch`, next to the Log call. Never
     * throws, never blocks: the entry is written on the log's own thread. Cancellation (a screen closed, a job
     * stopped) is not a failure and is ignored.
     */
    fun caught(feature: Feature, t: Throwable) {
        val s = state ?: return
        try {
            if (t is CancellationException) return
            val now = System.currentTimeMillis()
            val key = feature.name + "|" + t.javaClass.name + "|" + (t.stackTrace.firstOrNull()?.toString() ?: "")
            val repeats = throttle.admit(key, now) ?: return
            val thread = Thread.currentThread().name
            val busy = doing
            s.writer.execute {
                write(
                    s,
                    ErrorEntry(
                        time = now, kind = ErrorEntry.Kind.CAUGHT, feature = feature.name, what = feature.what,
                        device = s.device, memory = memoryNow(s.app), doing = busy, thread = thread,
                        area = StackText.area(t), error = StackText.headline(t), stack = StackText.lines(t), repeats = repeats,
                    ),
                )
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Couldn't record a failure", e)
        }
    }

    /** The log's files, or null before [install]. */
    fun files(): LogFiles? = state?.files

    /** Every readable entry, newest first. Reads the files: call it off the main thread. */
    fun entries(): List<ErrorEntry> = state?.files?.entriesNewestFirst().orEmpty()

    /** "Clear" on the Error log screen. */
    fun clear() {
        val s = state ?: return
        s.files.clear()
        throttle.clear()
        _changes.update { it + 1 }
    }

    /** Header line, then every entry as readable text (newest first), cut to [maxChars] for the share sheet. */
    fun shareText(entries: List<ErrorEntry>, maxChars: Int = 100_000): String {
        val device = state?.device
        val header = "Trace error log" + (device?.let { " (Trace ${it.app}, ${it.build}, Android ${it.android})" } ?: "") +
            ": crashes, failures and times Android closed Trace, with time, app version, memory, feature and code " +
            "stack traces. It holds no note text, transcripts, titles, searches, Ask questions or answers, file names or contact names."
        val out = StringBuilder(header).append("\n\n")
        var shown = 0
        for (entry in entries) {
            val text = entry.toText()
            if (out.length + text.length > maxChars - 100) break
            out.append(text).append('\n')
            shown++
        }
        if (shown < entries.size) out.append("(${entries.size - shown} older entries left out to keep this short.)\n")
        if (entries.isEmpty()) out.append("No errors recorded.\n")
        return out.toString()
    }

    // ---- Crashes ----

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, t ->
            try {
                recordCrash(thread, t)
            } catch (_: Throwable) {
                // Never let the log stop Android's own crash handling.
            }
            if (previous != null) {
                previous.uncaughtException(thread, t)
            } else {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        }
    }

    /** Written at once, on the crashing thread: the process ends right after. */
    private fun recordCrash(thread: Thread, t: Throwable) {
        val s = state ?: return
        // Failures queued a moment before the crash are written first.
        s.writer.shutdown()
        if (Thread.currentThread().name != "TraceErrorLog") s.writer.awaitTermination(300, TimeUnit.MILLISECONDS)
        s.files.append(
            ErrorEntry(
                time = System.currentTimeMillis(), kind = ErrorEntry.Kind.CRASH, feature = "CRASH",
                what = "Trace crashed" + (StackText.area(t)?.let { " (in $it code)" } ?: ""),
                device = s.device, memory = memoryNow(s.app), doing = doing, thread = thread.name,
                area = StackText.area(t), error = StackText.headline(t), stack = StackText.lines(t),
            ).toJson().toString(),
        )
    }

    // ---- Android's exit records ----

    private fun recordExits() {
        val s = state ?: return
        try {
            val am = s.app.getSystemService(ActivityManager::class.java)
            val infos = am.getHistoricalProcessExitReasons(s.app.packageName, 0, 0)
            val records = infos.map { record(it) }
            val prefs = s.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val seen = ExitReasons.decodeSeen(prefs.getString(KEY_SEEN_EXITS, null))
            val crashTimes = s.files.entriesNewestFirst().filter { it.kind == ErrorEntry.Kind.CRASH }.map { it.time }
            val selection = ExitReasons.select(records, seen, crashTimes)
            for (r in selection.toLog) {
                val info = infos.firstOrNull { it.timestamp == r.timestamp } ?: continue
                write(s, exitEntry(s, r, info))
            }
            prefs.edit().putString(KEY_SEEN_EXITS, ExitReasons.encodeSeen(selection.seenNow)).apply()
        } catch (t: Throwable) {
            Log.w(TAG, "Couldn't read Android's exit records", t)
        }
    }

    private fun record(info: ApplicationExitInfo) = ExitReasons.Record(
        timestamp = info.timestamp,
        reason = info.reason,
        importance = info.importance,
        status = info.status,
        pssKb = info.pss,
        rssKb = info.rss,
        description = info.description,
        doing = info.processStateSummary?.let { WorkText.clean(String(it, Charsets.UTF_8)) },
    )

    private fun exitEntry(s: State, r: ExitReasons.Record, info: ApplicationExitInfo): ErrorEntry {
        var error: String? = null
        var thread: String? = null
        var area: String? = null
        var stack: List<String> = emptyList()
        // Android's saved trace, if any. A trace that can't be read leaves the entry without a stack.
        try {
            when (r.reason) {
                ApplicationExitInfo.REASON_ANR -> {
                    val text = readTrace(info)?.let { String(it, Charsets.UTF_8) }
                    if (text != null) {
                        stack = ExitReasons.anrMainThread(text)
                        thread = "main"
                    }
                }
                ApplicationExitInfo.REASON_CRASH_NATIVE -> {
                    val tombstone = readTrace(info)?.let { Tombstone.read(it) }
                    if (tombstone != null) {
                        error = listOfNotNull(tombstone.signal, tombstone.abortMessage?.let { "abort: $it" }).joinToString(" · ").ifEmpty { null }
                        thread = tombstone.thread
                        stack = tombstone.frames
                        area = nativeArea(tombstone.frames)
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Couldn't read the trace of an exit", t)
        }
        return ErrorEntry(
            time = r.timestamp, kind = ErrorEntry.Kind.EXIT, feature = ExitReasons.reasonName(r.reason), what = ExitReasons.what(r),
            device = s.device, memory = ErrorEntry.MemoryInfo(pssMb = r.pssKb / 1024, rssMb = r.rssKb / 1024),
            doing = r.doing, thread = thread, area = area, error = error, stack = stack,
            exit = ErrorEntry.ExitDetails(r.reason, r.importance, r.status, Redact.message(r.description)),
        )
    }

    /** The first [MAX_TRACE_BYTES] of the trace Android kept with an exit record, or null if there is none. */
    private fun readTrace(info: ApplicationExitInfo): ByteArray? = info.traceInputStream?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (out.size() < MAX_TRACE_BYTES) {
            val n = input.read(buffer, 0, minOf(buffer.size, MAX_TRACE_BYTES - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        out.toByteArray()
    }

    /** Which engine a native crash happened in, from the library names on its stack. */
    private fun nativeArea(frames: List<String>): String? {
        for (frame in frames) {
            val f = frame.lowercase()
            if ("sherpa" in f || "onnxruntime" in f) return "speech (sherpa-onnx)"
            if ("litert" in f || "tflite" in f || "tensorflow" in f) return "ai (LiteRT-LM)"
            if ("mlkit" in f || "barhopper" in f) return "screenshots (ML Kit)"
        }
        return null
    }

    // ---- What Trace is doing ----

    /**
     * Follows the background work (recording, transcribing, summarising, Gemma answering, indexing) and tells
     * Android in a few words (decision 456). Android keeps those words with its record of the process, so if
     * Trace is closed for low memory, the log says it happened "while summarizing a conversation". The words
     * also go into crash and failure entries. Fixed words only.
     */
    private suspend fun followWork(app: TraceApplication) {
        try {
            val am = app.getSystemService(ActivityManager::class.java)
            combine(
                app.conversations.recording,
                app.conversations.work,
                app.transcription.status,
                combine(app.ai.answering, app.ai.summarizing, app.ai.progress) { a, s, p -> Triple(a, s, p.running) },
                NativeModels.steps,
            ) { recording, work, voice, (answering, summarizing, indexing), native ->
                WorkText.describe(
                    recording = recording is ConversationRecording.Active,
                    conversationPhase = work.phase.takeIf { it != ConversationWork.Phase.IDLE }?.name,
                    voiceNote = voice == TranscriptionQueue.Status.WORKING,
                    answering = answering,
                    summarizing = summarizing,
                    indexing = indexing,
                    native = native.keys.map { it.phrase },
                )
            }.distinctUntilChanged().collect { text ->
                doing = text
                // At most 128 bytes, Android's limit (the phrases are plain ASCII); an empty array clears it.
                try {
                    am.setProcessStateSummary((text ?: "").toByteArray(Charsets.UTF_8).take(128).toByteArray())
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't tell Android what Trace is doing", e)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "Couldn't follow the background work", t)
        }
    }

    // ---- Writing ----

    private fun write(s: State, entry: ErrorEntry) {
        try {
            s.files.append(entry.toJson().toString())
            _changes.update { it + 1 }
        } catch (t: Throwable) {
            Log.w(TAG, "Couldn't write the error log", t)
        }
    }

    private fun memoryNow(context: Context): ErrorEntry.MemoryInfo = try {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        val runtime = Runtime.getRuntime()
        ErrorEntry.MemoryInfo(
            freeMb = info.availMem / MB,
            totalMb = info.totalMem / MB,
            low = info.lowMemory,
            javaHeapMb = (runtime.totalMemory() - runtime.freeMemory()) / MB,
            nativeHeapMb = Debug.getNativeHeapAllocatedSize() / MB,
        )
    } catch (t: Throwable) {
        ErrorEntry.MemoryInfo()
    }

    private const val MB = 1024L * 1024
    private const val MAX_TRACE_BYTES = 4 * 1024 * 1024
}

/**
 * The few words that say what Trace is busy with (decision 456). Fixed phrases only, so a crafted or broken
 * process summary read back from Android can't put anything else in the log ([clean]).
 */
object WorkText {
    private val PHASES = mapOf(
        "IMPORTING" to "importing audio",
        "LOADING_MODELS" to "loading speech models",
        "TRANSCRIBING" to "transcribing a conversation",
        "SUMMARIZING" to "summarizing a conversation",
    )

    fun describe(
        recording: Boolean,
        conversationPhase: String?,
        voiceNote: Boolean,
        answering: Boolean,
        summarizing: Boolean,
        indexing: Boolean,
        /** Native model steps running now (NativeModels.Step phrases, decision 554): most telling, so first. */
        native: Collection<String> = emptyList(),
    ): String? {
        val parts = LinkedHashSet<String>()
        native.filter { it in NATIVE }.forEach { parts += it }
        if (recording) parts += "recording a conversation"
        conversationPhase?.let { PHASES[it] }?.let { parts += it }
        if (voiceNote) parts += "transcribing a voice note"
        if (answering) parts += "Gemma answering in Ask"
        if (summarizing && "summarizing a conversation" !in parts) parts += "Gemma summarizing"
        if (indexing) parts += "indexing notes for search"
        // Android keeps 128 bytes: whole phrases only, since a phrase cut in half fails [clean] and loses all.
        val kept = ArrayList<String>()
        for (part in parts) if ((kept + part).joinToString(", ").length <= MAX_BYTES) kept += part
        return kept.joinToString(", ").ifEmpty { null }
    }

    private const val MAX_BYTES = 128
    private val NATIVE = NativeModels.Step.entries.map { it.phrase }.toSet()

    /** Text read back from Android: kept only if it is made of the phrases above. */
    fun clean(text: String): String? {
        val parts = text.split(", ").filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        return if (parts.all { it in ALL }) parts.joinToString(", ") else null
    }

    private val ALL = PHASES.values.toSet() + NATIVE + setOf(
        "recording a conversation", "transcribing a voice note", "Gemma answering in Ask", "Gemma summarizing", "indexing notes for search",
    )
}
