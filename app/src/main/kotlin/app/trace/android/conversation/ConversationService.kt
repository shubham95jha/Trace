package app.trace.android.conversation

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.widget.Toast
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.trace.android.R
import app.trace.android.TraceApplication
import app.trace.android.errors.ErrorLog
import app.trace.android.voice.RecordingSpace
import app.trace.android.voice.VoiceRecorder
import app.trace.android.voice.Wav
import app.trace.speech.ConversationLanguage
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The foreground service behind Conversation mode. DECISIONS.md #57.
 *
 * A foreground service is Android's way of saying "the user knows this app is
 * working right now": it must show a notification the whole time, and in
 * return Android keeps it running with the screen off and gives it the faster
 * CPU cores (DECISIONS.md #29). Two jobs; the second one pauses while the first runs (decision 861):
 *
 *  - Recording (type "microphone"): Android only lets an app use the microphone
 *    in the background through a microphone-type foreground service, started
 *    while the app is on screen. The notification shows the time and a Stop button.
 *  - Importing and transcribing (type "mediaProcessing", Android 15+; "dataSync"
 *    before): turning hours of audio into text takes minutes, which plain
 *    background work would do slowly on the small cores, if Android let it finish.
 *
 * A partial wake lock keeps the CPU running while the screen is off. The service
 * stops itself when there's nothing left to do.
 */
class ConversationService : Service() {

    // Main thread: the job fields below are only ever touched there, so no locks are
    // needed. The slow parts switch to background threads themselves.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val conversations get() = (application as TraceApplication).conversations
    private val notices by lazy { TranscriptNotices(this) }

    private var recorder: VoiceRecorder? = null
    private var recordingJob: Job? = null
    private var processingJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    /** Work was asked for while [processingJob] was running. */
    private var lookAgain = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "Service start #$startId: ${intent?.action} data=${intent?.data != null} flags=$flags")
        // startForegroundService() requires a notification within seconds, whatever happens next.
        try {
            handle(intent)
        } catch (e: Exception) {
            // Never fail silently: whatever went wrong, say so in the log and stop cleanly.
            Log.e(TAG, "Conversation service couldn't handle ${intent?.action}", e)
            ErrorLog.caught(ErrorLog.Feature.CONVERSATION_SERVICE, e)
            if (intent?.action == ACTION_IMPORT) conversations.importFailed("Couldn't import that file: ${e.message ?: e.javaClass.simpleName}")
            stopIfIdle()
        }
        // NOT_STICKY: if Android kills the service, don't restart it with no
        // intent; waiting work resumes the next time Trace is opened.
        return START_NOT_STICKY
    }

    private fun handle(intent: Intent?) {
        when (intent?.action) {
            ACTION_RECORD -> startRecording(languageOf(intent))
            ACTION_STOP -> {
                ensureForeground(recordingNotification(stopping = true), microphone = recordingJob != null)
                recorder?.stop()
                if (recordingJob == null) startProcessing()
            }
            ACTION_IMPORT -> intent.data?.let { startImport(it, languageOf(intent)) } ?: startProcessing()
            else -> startProcessing() // ACTION_PROCESS, or Android restarting us
        }
    }

    // ---------------------------------------------------------------- recording ----

    private fun languageOf(intent: Intent) = ConversationLanguage.fromCode(intent.getStringExtra(EXTRA_LANGUAGE))

    private fun startRecording(language: ConversationLanguage) {
        if (recordingJob != null) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "No microphone permission; not recording")
            ensureForeground(workNotification("Microphone permission needed"), microphone = false)
            stopIfIdle()
            return
        }
        val startedAt = System.currentTimeMillis()
        val part = conversations.newRecordingFile(startedAt, language)
        val maxMs = RecordingSpace.longestMs(part, Conversations.MAX_DURATION_MS)
        if (maxMs == null) {
            // Said on the spot too: a transcription in progress soon replaces the message on the screen (decision 824).
            Toast.makeText(this, RecordingSpace.MESSAGE, Toast.LENGTH_LONG).show()
            if (processingJob?.isActive != true) conversations.importFailed(RecordingSpace.MESSAGE)
            ensureForeground(workNotification("Not enough free space to record"), microphone = false)
            stopIfIdle()
            return
        }
        // A new recording comes first: a transcription in progress pauses by itself as long as the state below says
        // "recording", and goes on afterwards (decision 861).
        conversations.setRecording(ConversationRecording.Active(startedAt, 0, 0f, maxMs))
        if (!ensureForeground(recordingNotification(), microphone = true)) {
            conversations.setRecording(ConversationRecording.Idle)
            stopIfIdle()
            return
        }
        acquireWakeLock()
        val rec = VoiceRecorder(part, maxMs)
        recorder = rec
        recordingJob = scope.launch {
            try {
                @Suppress("MissingPermission") // checked above
                val durationMs = rec.run { elapsed, level ->
                    conversations.setRecording(ConversationRecording.Active(startedAt, elapsed, level, maxMs))
                }
                // No note although the audio is there (the storage is full): it's tried again at the next start.
                if (conversations.finish(part, durationMs, startedAt) == null && part.exists()) notices.recordingFailed(null, kept = true)
            } catch (e: Exception) {
                Log.e(TAG, "Conversation recording failed", e)
                ErrorLog.caught(ErrorLog.Feature.CONVERSATION_RECORDING, e)
                // Keep whatever audio reached the file.
                val saved = runCatching { conversations.finish(part, Wav.repair(part), startedAt) }.getOrNull()
                notices.recordingFailed(saved, kept = part.exists())
            } finally {
                recorder = null
                conversations.setRecording(ConversationRecording.Idle)
                recordingJob = null
                startProcessing() // now transcribe it (and anything else waiting)
            }
        }
    }

    // ------------------------------------------------------- import + transcribe ----

    private fun startImport(uri: Uri, language: ConversationLanguage) {
        if (recordingJob != null) {
            Log.w(TAG, "Import ignored: a recording is running")
            conversations.importFailed("Stop the recording first, then import.")
            return // the screens don't offer import while recording
        }
        if (!ensureForeground(workNotification("Importing audio…"), microphone = false)) {
            conversations.importFailed("Android didn't let Trace start the import. Try again with Trace open.")
            return stopIfIdle()
        }
        acquireWakeLock()
        val previous = processingJob
        processingJob = scope.launch {
            if (previous?.isActive == true) Log.i(TAG, "Import waits for the running transcription")
            previous?.join()
            val createdAt = System.currentTimeMillis()
            val part = conversations.newRecordingFile(createdAt, language)
            Log.i(TAG, "Importing into ${part.name}")
            try {
                conversations.setWork(ConversationWork(ConversationWork.Phase.IMPORTING, 0f))
                val durationMs = withContext(Dispatchers.IO) {
                    AudioDecoder.decodeToWav(this@ConversationService, uri, part) { p ->
                        conversations.setWork(ConversationWork(ConversationWork.Phase.IMPORTING, wholePercent(p)))
                    }
                }
                Log.i(TAG, "Import decoded: ${durationMs / 1000} s")
                if (conversations.finish(part, durationMs, createdAt) == null && part.exists()) {
                    conversations.importFailed("Couldn't save it yet. Trace tries again the next time it starts.")
                    notifyImportFailed()
                }
            } catch (e: CancellationException) {
                part.delete()
                conversations.setWork(ConversationWork())
                throw e
            } catch (e: Exception) {
                // The file's address and Android's error messages can contain the file's name
                // ("…/Recordings/<name>.m4a"), often a person's name. Release builds log only the
                // error's type; the full detail goes to the screen, which is behind the lock (#203).
                if (isDebugBuild()) Log.e(TAG, "Importing $uri failed", e) else Log.e(TAG, "Import failed: ${e.javaClass.simpleName}")
                ErrorLog.caught(ErrorLog.Feature.AUDIO_IMPORT, e)
                part.delete()
                conversations.importFailed("Couldn't import that file: ${e.message ?: "Android couldn't decode it"}")
                notifyImportFailed()
            }
            transcribePending()
        }.also { job -> job.invokeOnCompletion { onWorkDone(job) } }
    }

    /** If even noting a failure can't be saved (a full phone), the conversation waits; Trace stays open (decision 822). */
    private suspend fun transcribePending() {
        try {
            conversations.transcribePending(onModelsFailed = notices::modelsFailed, onTranscript = notices::transcript)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Working on conversations failed", e)
            ErrorLog.caught(ErrorLog.Feature.CONVERSATION_SERVICE, e)
            conversations.setWork(ConversationWork())
        }
    }

    private fun startProcessing() {
        if (recordingJob != null || processingJob?.isActive == true) {
            // Already busy; but the service must still be in the foreground for this start. After a recording this is
            // where the paused transcription goes on, and "microphone" becomes "mediaProcessing".
            lookAgain = true
            acquireWakeLock()
            val recording = recordingJob != null
            val shown = if (recording) recordingNotification() else workNotification(textOf(conversations.work.value) ?: "Working on conversations…")
            if (!ensureForeground(shown, microphone = recording) && !recording) {
                // Android refused: as before, the work waits until Trace is next opened.
                lookAgain = false
                processingJob?.cancel()
                processingJob = null
                stopIfIdle()
            }
            return
        }
        if (!ensureForeground(workNotification("Working on conversations…"), microphone = false)) return stopIfIdle()
        acquireWakeLock()
        lookAgain = false
        processingJob = scope.launch { transcribePending() }
            .also { job -> job.invokeOnCompletion { onWorkDone(job) } }
    }

    override fun onCreate() {
        super.onCreate()
        // Keep the notification's percentage current while importing or transcribing.
        scope.launch {
            conversations.work.collect { work ->
                if (recordingJob != null || processingJob?.isActive != true) return@collect
                val text = textOf(work) ?: return@collect
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, workNotification(text))
            }
        }
    }

    private fun textOf(work: ConversationWork): String? = when (work.phase) {
        ConversationWork.Phase.IMPORTING -> "Importing audio… ${percent(work.progress)}"
        ConversationWork.Phase.LOADING_MODELS -> "Loading the speech models…"
        ConversationWork.Phase.TRANSCRIBING -> "Transcribing conversation… ${percent(work.progress)}"
        ConversationWork.Phase.SUMMARIZING -> "Writing an English summary… ${percent(work.progress)}"
        else -> null
    }

    // Completion handlers can run on any thread: hop back to the main thread.
    private fun onWorkDone(job: Job) {
        scope.launch {
            if (processingJob === job) processingJob = null // a newer job may have replaced it meanwhile
            // Asked to work while the job was just ending: it may not have seen the new conversation. One more look.
            if (lookAgain && processingJob == null && recordingJob == null) startProcessing() else stopIfIdle()
        }
    }

    private fun stopIfIdle() {
        if (recordingJob != null || processingJob?.isActive == true) return
        Log.i(TAG, "Conversation service idle: stopping")
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * Android 15+ limits media-processing services to 6 hours a day; when that's
     * used up it calls this, and we must stop. The conversation stays waiting.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service time limit reached (type $fgsType)")
        lookAgain = false
        processingJob?.cancel()
        recorder?.stop()
        stopSelf()
    }

    override fun onDestroy() {
        Log.i(TAG, "Conversation service destroyed")
        recorder?.stop() // the recording thread finishes the file
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    // ------------------------------------------------------------ notifications ----

    /** Puts the service in the foreground with [notification]. False if Android refused. */
    private fun ensureForeground(notification: Notification, microphone: Boolean): Boolean = try {
        val type = when {
            microphone -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            Build.VERSION.SDK_INT >= 35 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        // Android's own startForeground, not ServiceCompat.startForeground: the
        // androidx.core version we use takes its API-34 path even on newer Android
        // and masks the type to those that existed in API 34. mediaProcessing came
        // in API 35, so it became 0 ("type none"), which Android refuses for
        // targetSdk 34+. Every import and transcription failed that way
        // (DECISIONS.md #73). minSdk 33 has this three-argument form anyway.
        startForeground(NOTIFICATION_ID, notification, type)
        Log.i(TAG, "In the foreground (type $type)")
        true
    } catch (e: Exception) {
        // ForegroundServiceStartNotAllowedException / SecurityException: e.g. the
        // microphone type requested while Trace isn't on screen.
        Log.e(TAG, "Couldn't go foreground", e)
        ErrorLog.caught(ErrorLog.Feature.FOREGROUND, e)
        false
    }

    private fun channel(): String {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            // LOW: shown in the shade and status bar, no sound or pop-up.
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Conversations", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Recording and transcribing conversations"
                },
            )
        }
        return CHANNEL
    }

    private fun openScreen(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, ConversationModeActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun recordingNotification(stopping: Boolean = false): Notification {
        val startedAt = (conversations.recording.value as? ConversationRecording.Active)?.startedAt ?: System.currentTimeMillis()
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ConversationService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, channel())
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(if (stopping) "Saving conversation…" else "Recording conversation")
            .setContentText("Trace is using the microphone")
            // A running clock drawn by the system: no updates needed every second.
            .setWhen(startedAt)
            .setUsesChronometer(!stopping)
            .setShowWhen(true)
            .setOngoing(true)
            .setContentIntent(openScreen())
            .apply { if (!stopping) addAction(R.drawable.ic_stop, "Stop", stop) }
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun workNotification(text: String): Notification =
        NotificationCompat.Builder(this, channel())
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Trace")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openScreen())
            .build()

    /**
     * A fixed text, never the error's own message: notifications show on the lock screen,
     * and the message can quote the file's name. Tapping opens Conversation mode, which
     * says why (behind the app lock). DECISIONS.md #203.
     */
    private fun notifyImportFailed() {
        getSystemService(NotificationManager::class.java).notify(
            FAILED_ID,
            NotificationCompat.Builder(this, channel())
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("Couldn't import that audio file")
                .setContentText("Open Trace to see why")
                .setContentIntent(openScreen())
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun percent(p: Float?) = p?.let { "${(it * 100).roundToInt()}%" } ?: ""

    /** "Trace dev" (debuggable) vs the real Trace, the same test AppLock uses. */
    private fun isDebugBuild() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    // ---------------------------------------------------------------- wake lock ----

    /** Each call starts the time limit again: after a 3-hour recording, its transcription needs hours of its own. */
    private fun acquireWakeLock() {
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Trace:conversation")
            .apply { setReferenceCounted(false) } // one release ends it, however often it was started
            .also { wakeLock = it }
        lock.acquire(WAKE_LOCK_TIMEOUT_MS) // a safety limit, in case we never release it
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    companion object {
        private const val TAG = "Trace"
        const val ACTION_RECORD = "app.trace.android.conversation.RECORD"
        const val ACTION_STOP = "app.trace.android.conversation.STOP"
        const val ACTION_IMPORT = "app.trace.android.conversation.IMPORT"
        const val ACTION_PROCESS = "app.trace.android.conversation.PROCESS"

        /** Recording type for RECORD and IMPORT: a ConversationLanguage code; absent = Hindi. */
        const val EXTRA_LANGUAGE = "app.trace.android.conversation.LANGUAGE"
        private const val CHANNEL = "conversations"
        private const val NOTIFICATION_ID = 1001
        private const val FAILED_ID = 1002
        private const val WAKE_LOCK_TIMEOUT_MS = 4 * 60 * 60 * 1000L
    }
}

/** The `files/` folder of the speaker voiceprint (see VoiceprintStore). */
internal fun speakerDir(filesDir: File) = File(filesDir, "speaker")
