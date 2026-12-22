package app.trace.ai

import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.InputData
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What a text is, for EmbeddingGemma's required task prefixes (semantic-search.md §2). */
enum class EmbedKind(val prefix: String) {
    /** A note (or a piece of one) being stored. */
    DOCUMENT("task: search result | text: "),

    /** What the user typed into search or Ask. */
    QUERY("task: search query | text: "),
}

/** Turns text into normalised vectors. An interface so tests and the bench can swap it. */
interface Embedder {
    /** Identifies the model; stored next to every vector (AiModel.versionTag). */
    val modelTag: String

    suspend fun embed(text: String, kind: EmbedKind): FloatArray
}

/**
 * [inner], but each call waits while Gemma loads or generates ([NativeModels.heavy], decision 552). For the
 * background indexer: it may wait. Searches and Ask's question embed without it, so a search stays quick
 * while a summary is being written.
 */
class ExclusiveEmbedder(private val inner: Embedder) : Embedder {
    override val modelTag: String get() = inner.modelTag

    override suspend fun embed(text: String, kind: EmbedKind): FloatArray =
        NativeModels.heavy.withLock { inner.embed(text, kind) }
}

/**
 * EmbeddingGemma 2 through LiteRT-LM's EmbeddingEngine.
 *
 * - Loaded on first use (a fraction of a second, measured in semantic-search.md),
 *   closed again after [idleCloseMs] without use, so its ~200 MB are only held
 *   while searching or indexing.
 * - One call at a time (Mutex): the engine isn't documented as thread-safe.
 * - CPU backend by default: for short texts the GPU's start-up cost outweighs its
 *   speed (decision 99, measured on the Pixel 9).
 */
class LiteRtEmbedder(
    private val modelFile: File,
    override val modelTag: String,
    private val scope: CoroutineScope,
    private val cacheDir: File? = null,
    private val useGpu: Boolean = false,
    private val idleCloseMs: Long = 60_000,
) : Embedder {

    private val mutex = Mutex()
    private var engine: EmbeddingEngine? = null
    private var idleJob: Job? = null

    /** Milliseconds the last load took (for the bench); 0 = not loaded yet. */
    @Volatile var lastLoadMs: Long = 0
        private set

    override suspend fun embed(text: String, kind: EmbedKind): FloatArray = withContext(Dispatchers.Default) {
        mutex.withLock {
            idleJob?.cancel()
            val e = engine ?: load().also { engine = it }
            try {
                val input = listOf(InputData.Text(kind.prefix + text.trim()))
                val raw = e.computeEmbedding(input, EmbeddingOptions(normalize = true)).embedding
                Vectors.normalize(raw) // already normalised by the engine; cheap insurance against rounding
            } finally {
                scheduleClose()
            }
        }
    }

    /** Closes the engine now (e.g. before the big Ask model loads). */
    suspend fun close() = mutex.withLock {
        idleJob?.cancel()
        engine?.close()
        engine = null
    }

    private fun load(): EmbeddingEngine {
        val started = SystemClock.elapsedRealtime()
        val backend = if (useGpu) Backend.GPU() else Backend.CPU()
        val config = EmbeddingEngineConfig(modelPath = modelFile.absolutePath, backend = backend, cacheDir = cacheDir?.absolutePath)
        val e = EmbeddingEngine(config)
        NativeModels.during(NativeModels.Step.EMBEDDER_LOADING) { e.initialize() }
        lastLoadMs = SystemClock.elapsedRealtime() - started
        Log.i(TAG, "Embedding model loaded in $lastLoadMs ms (${if (useGpu) "GPU" else "CPU"})")
        return e
    }

    private fun scheduleClose() {
        idleJob = scope.launch {
            delay(idleCloseMs)
            mutex.withLock {
                engine?.close()
                engine = null
                Log.i(TAG, "Embedding model closed after ${idleCloseMs / 1000} s idle")
            }
        }
    }

    private companion object {
        const val TAG = "TraceAi"
    }
}
