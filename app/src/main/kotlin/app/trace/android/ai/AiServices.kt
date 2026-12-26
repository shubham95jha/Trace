package app.trace.android.ai

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import app.trace.ai.AiModelFiles
import app.trace.ai.AiModels
import app.trace.ai.ExclusiveEmbedder
import app.trace.ai.IndexProgress
import app.trace.ai.IndexableNote
import app.trace.ai.LiteRtEmbedder
import app.trace.ai.LiteRtLlm
import app.trace.ai.NoteIndexer
import app.trace.ai.VectorIndex
import app.trace.ai.db.VectorDatabase
import app.trace.android.TraceApplication
import app.trace.android.conversation.ConversationRecording
import app.trace.android.conversation.ConversationWork
import app.trace.android.data.Note
import app.trace.android.data.NoteRepository
import app.trace.android.data.searchableText
import app.trace.android.errors.ErrorLog
import app.trace.android.voice.TranscriptionQueue
import java.io.File
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch

/**
 * Trace's AI pieces, created once in TraceApplication (decision 98):
 * the embedding model, the vectors database and in-memory index, the indexer
 * that keeps them in step with the notes, and Gemma for Ask.
 *
 * Everything here is optional: with no model imported, search is keyword-only
 * and the Ask screen explains how to import Gemma.
 */
class AiServices(
    private val context: Context,
    private val appScope: CoroutineScope,
    private val notes: NoteRepository,
    modelsRoot: File,
) {
    val files = AiModelFiles(modelsRoot)
    private val cacheDir = File(context.cacheDir, "litertlm").apply { mkdirs() }

    private val database: VectorDatabase by lazy { VectorDatabase.create(context) }
    val index = VectorIndex()
    private val indexer: NoteIndexer by lazy { NoteIndexer(database.chunkDao(), index) }

    /** Bumped when models are imported, so availability is checked again. */
    private val modelsVersion = MutableStateFlow(0)

    private val _embedder = MutableStateFlow<LiteRtEmbedder?>(null)

    /** The embedding model, or null while it isn't imported. */
    val embedder: StateFlow<LiteRtEmbedder?> = _embedder.asStateFlow()

    private val _llmInstalled = MutableStateFlow(false)
    val llmInstalled: StateFlow<Boolean> = _llmInstalled.asStateFlow()

    /** Gemma (created on first use; loading the model itself happens in [LiteRtLlm.load]). */
    val llm: LiteRtLlm by lazy {
        // Trace dev (debug or fast build) logs real token counts for phone QA; the release app doesn't.
        val dev = context.packageName.endsWith(".debug")
        LiteRtLlm(files.fileOf(AiModels.gemma4E2B), cacheDir, countTokens = dev)
    }

    /**
     * true while Gemma is answering: the indexer waits meanwhile, so the two
     * models never compete for the processor (decision 102).
     */
    val answering = MutableStateFlow(false)

    /** true while Gemma writes part of a conversation summary: the indexer waits then too. */
    val summarizing = MutableStateFlow(false)

    /** Who holds Gemma (the Ask screen, a summary being written); see [acquireGemma]. */
    private val gemmaUsers = GemmaUsers(appScope, isLow = ::memoryLow) { stillWanted -> llm.close(stillWanted) }

    private val onScreen = OnScreen()

    /** Whether one of Trace's screens is visible. */
    val visible: StateFlow<Boolean> get() = onScreen.visible

    private fun memory(): ActivityManager.MemoryInfo? = context.getSystemService(ActivityManager::class.java)
        ?.let { m -> ActivityManager.MemoryInfo().also(m::getMemoryInfo) }

    /** Android's own bar for "low": it is about to close apps in the background. */
    private fun memoryLow(): Boolean = memory()?.lowMemory == true

    /** Asked before work that nobody waits for (summaries, titles, digest, sorting messages) loads Gemma: [GemmaRoom]. */
    fun roomForGemma(): Boolean = roomForGemma(GemmaRoom.NEEDED_BYTES)

    /** The summary job's own, lower limit, only while the phone is plugged in with its screen off (decision 958). */
    fun roomForGemmaAtRest(): Boolean = atRest() && roomForGemma(GemmaRoom.NEEDED_AT_REST_BYTES).also {
        if (it) Log.i(TAG, "Gemma may load at rest: ${(memory()?.availMem ?: 0) / (1024 * 1024)} MB free")
    }

    private fun roomForGemma(needed: Long): Boolean {
        val m = memory() ?: return true
        return GemmaRoom.enough(m.availMem, m.lowMemory, visible.value, llm.isLoaded, needed).also {
            if (!it) Log.i(TAG, "Gemma waits: ${m.availMem / (1024 * 1024)} MB free of ${needed / (1024 * 1024)}, low = ${m.lowMemory}")
        }
    }

    /** Plugged in, not "charging": a full battery, or one Android holds at 80 %, isn't charging. */
    private fun atRest(): Boolean {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0 &&
            !context.getSystemService(PowerManager::class.java).isInteractive
    }

    /** Loads Gemma for a screen that holds it. Not when the screen was left while the load still waited for its turn (decision 899). */
    suspend fun loadGemma() = llm.load(stillWanted = gemmaUsers::inUse)

    /**
     * Says "I need Gemma": it stays loaded until every holder has called
     * [releaseGemma]. Before summaries (decision 111), the Ask screen closed Gemma
     * when it left; now a summary running in the background keeps it alive, and
     * the last of the two to finish frees the memory.
     */
    fun acquireGemma() = gemmaUsers.acquire()

    /** [keep]: you may be back in a moment, so Gemma stays loaded for a minute if nothing else needs the memory (decision 891). */
    suspend fun releaseGemma(keep: Boolean = false) = gemmaUsers.release(keep)

    /** Gemma's minute after Ask: only while Trace is visible, and never beside a recording or the speech models. */
    private fun followRoomForGemma(app: TraceApplication) {
        app.registerActivityLifecycleCallbacks(onScreen)
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            // Every level counts: "screen hidden" too, Gemma has nothing to do there.
            override fun onTrimMemory(level: Int) = gemmaUsers.onLowMemory()
            @Deprecated("Android calls onTrimMemory now") override fun onLowMemory() = gemmaUsers.onLowMemory()
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        })
        appScope.launch {
            combine(onScreen.visible, app.conversations.recording, app.conversations.work, app.transcription.status) { visible, recording, work, voice ->
                visible && recording !is ConversationRecording.Active && work.phase !in SPEECH_WORK && voice != TranscriptionQueue.Status.WORKING
            }.distinctUntilChanged().collect(gemmaUsers::setMayKeep)
        }
    }

    /** Runs [block] with Gemma held (loaded on first use inside it), and lets go afterwards. */
    suspend fun <T> withGemma(block: suspend (LiteRtLlm) -> T): T {
        acquireGemma()
        try {
            return block(llm)
        } finally {
            // NonCancellable: the release must happen even when the work was cancelled.
            withContext(NonCancellable) { releaseGemma() }
        }
    }

    private val _progress = MutableStateFlow(IndexProgress())
    val progress: StateFlow<IndexProgress> = _progress.asStateFlow()

    /**
     * Every note, newest first, kept current (for the indexer, hybrid search and Ask).
     * null until the database has answered once: an empty list would mean "every
     * note was deleted" and make the indexer drop all vectors.
     */
    val allNotes: StateFlow<List<Note>?> = notes.observeAll()
        .stateIn(appScope, SharingStarted.Eagerly, null)

    /** Starts watching the notes and indexing them whenever the embedding model is present. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        (context as? TraceApplication)?.let(::followRoomForGemma)
        appScope.launch {
            modelsVersion.collect { refreshModels() }
        }
        appScope.launch {
            // collectLatest: a newer notes list cancels the sync still running for an
            // older one; the new run picks up where it stopped (each note is saved whole).
            embedder.flatMapLatest { e -> if (e == null) flowOf(null) else allNotes.filterNotNull().map { e to it } }
                .collectLatest { pair ->
                    val (e, list) = pair ?: return@collectLatest
                    try {
                        val job = appScope.launch { indexer.progress.collect { _progress.value = it } }
                        try {
                            indexer.sync(
                                // searchableText: a conversation's summary is found by meaning too (decision 115).
                                notes = list.filter { !it.transcriptPending }.map { IndexableNote(it.id, it.searchableText, it.createdAt) },
                                // Never at the same time as Gemma's native work (decision 552).
                                embedder = ExclusiveEmbedder(e),
                                beforeEachNote = { combine(answering, summarizing) { a, s -> a || s }.first { !it } },
                            )
                        } finally {
                            job.cancel()
                            // The collector may be cancelled before it saw the last value ("1 of 1"),
                            // which left "Indexing… 0 of 1" on screen for good: copy the final state over.
                            _progress.value = indexer.progress.value
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        // A model that won't load must not crash Trace: search stays keyword-only.
                        Log.e(TAG, "Indexing failed", t)
                        ErrorLog.caught(ErrorLog.Feature.EMBEDDING, t)
                        _progress.value = IndexProgress() // not "indexing" forever after a failure
                    }
                }
        }
    }

    /** Called by the models screen after an import. */
    fun modelsChanged() {
        modelsVersion.value++
    }

    private fun refreshModels() {
        val embedding = AiModels.embeddingGemma2Text
        if (files.isInstalled(embedding)) {
            if (_embedder.value == null) {
                _embedder.value = LiteRtEmbedder(files.fileOf(embedding), embedding.versionTag, appScope, cacheDir)
            }
        } else {
            _embedder.value = null
        }
        _llmInstalled.value = files.isInstalled(AiModels.gemma4E2B)
    }

    /** How many notes are searchable by meaning right now (for status lines). */
    fun indexedNotes(): Int = index.noteCount()

    /** Combined availability for screens: (embedding model present, Gemma present). */
    val availability: StateFlow<Pair<Boolean, Boolean>> = combine(embedder, llmInstalled) { e, l -> (e != null) to l }
        .stateIn(appScope, SharingStarted.Eagerly, false to false)

    private companion object {
        const val TAG = "TraceAi"

        /** A conversation being decoded or written down: the speech models need the memory. */
        val SPEECH_WORK = setOf(ConversationWork.Phase.IMPORTING, ConversationWork.Phase.LOADING_MODELS, ConversationWork.Phase.TRANSCRIBING)
    }
}
