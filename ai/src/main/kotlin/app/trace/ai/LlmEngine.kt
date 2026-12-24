package app.trace.ai

import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.BenchmarkInfo
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Which processor ran the model. */
enum class LlmBackend { GPU, CPU }

/** Measured while answering: shown in the bench and logged. */
data class GenerationStats(
    val timeToFirstTokenMs: Long,
    val totalMs: Long,
    val chars: Int,
    /** From LiteRT-LM's own counters when benchmarking is on; null otherwise. */
    val prefillTokens: Int? = null,
    val prefillTokensPerSecond: Double? = null,
    val decodeTokens: Int? = null,
    val decodeTokensPerSecond: Double? = null,
)

/**
 * Gemma 4 E2B through LiteRT-LM (decision 53/100). The one heavy model
 * (decision 56/107): ~1–2 GB in memory while loaded, so it is loaded only while
 * the Ask screen is open and closed when it goes away.
 *
 * Each question is a fresh [Conversation] (no chat history, ask.md §3): old
 * answers can't leak into new ones, and the prompt stays small.
 */
@OptIn(ExperimentalApi::class) // getBenchmarkInfo(): LiteRT-LM marks its speed counters experimental
class LiteRtLlm(
    private val modelFile: File,
    private val cacheDir: File?,
    /** Context size in tokens: prompt + answer. ask.md: under 3,000 needed, so 4,096. */
    private val maxTokens: Int = 4096,
    /**
     * Turn on LiteRT-LM's token counters (prefill/decode counts and speeds in the log). Off by
     * default; Trace dev turns it on, so phone QA sees real prompt sizes (without it they log null).
     */
    private val countTokens: Boolean = false,
) {
    private val mutex = Mutex()
    private val generationLock = Mutex()
    private var engine: Engine? = null
    private var activeConversation: Conversation? = null

    private val _backend = MutableStateFlow<LlmBackend?>(null)

    /** null = not loaded. */
    val backend: StateFlow<LlmBackend?> = _backend.asStateFlow()

    @Volatile var lastLoadMs: Long = 0
        private set

    @Volatile var lastStats: GenerationStats? = null
        private set

    /** The reason the GPU didn't start, if it didn't (for the bench / logs). */
    @Volatile var gpuError: String? = null
        private set

    val isLoaded: Boolean get() = engine != null

    /**
     * Loads the model if it isn't yet: GPU first, CPU if the GPU backend fails
     * ([preferGpu] false = CPU only). Takes seconds; call it early (when the Ask
     * screen opens) so the wait overlaps with typing.
     *
     * [stillWanted] is asked once it's this load's turn, which can be long after the call (another model was working).
     * If not, the load is cancelled instead of taking 3 GB for nobody.
     */
    suspend fun load(preferGpu: Boolean = true, stillWanted: () -> Boolean = { true }): LlmBackend = withContext(Dispatchers.Default) {
        mutex.withLock { engine?.let { return@withContext _backend.value!! } }
        // Loading is native work that must not overlap the search model's (decision 552).
        NativeModels.heavy.withLock { mutex.withLock {
            engine?.let { return@withLock _backend.value!! }
            if (!stillWanted()) throw CancellationException("Nobody waits for Gemma any more")
            val started = SystemClock.elapsedRealtime()
            var chosen = LlmBackend.CPU
            val e = if (preferGpu) {
                try {
                    NativeModels.during(NativeModels.Step.GEMMA_LOADING_GPU) { newEngine(Backend.GPU()) }.also { chosen = LlmBackend.GPU }
                } catch (t: Throwable) {
                    gpuError = t.message ?: t.javaClass.simpleName
                    Log.w(TAG, "GPU backend failed, using the CPU: $gpuError")
                    NativeModels.during(NativeModels.Step.GEMMA_LOADING_CPU) { newEngine(Backend.CPU()) }
                }
            } else {
                NativeModels.during(NativeModels.Step.GEMMA_LOADING_CPU) { newEngine(Backend.CPU()) }
            }
            engine = e
            lastLoadMs = SystemClock.elapsedRealtime() - started
            _backend.value = chosen
            Log.i(TAG, "Gemma loaded in $lastLoadMs ms on $chosen")
            chosen
        } }
    }

    private fun newEngine(backend: Backend): Engine {
        if (countTokens) com.google.ai.edge.litertlm.ExperimentalFlags.enableBenchmark = true
        val gpu = backend is Backend.GPU
        val config = EngineConfig(
            modelPath = modelFile.absolutePath,
            backend = backend,
            maxNumTokens = maxTokens,
            cacheDir = (if (gpu) gpuCache() else cacheDir)?.absolutePath,
            // Full precision on the GPU: its default (half precision) garbles digits in long prompts, "Rs 6,8,5000"
            // for 6,850 (decision 805). On the CPU the library's default is right.
            activationDataType = if (gpu) ActivationDataType.FLOAT32 else null,
        )
        return Engine(config).also { it.initialize() }
    }

    /**
     * The GPU's compiled files, in a folder of their own: files made for half precision must not be reused. Those
     * (about 800 MB, made by Trace before decision 805) are deleted.
     */
    private fun gpuCache(): File? {
        val dir = cacheDir ?: return null
        dir.listFiles().orEmpty().filter { it.isFile && it.name.startsWith(modelFile.name) && "_mldrift_" in it.name }.forEach { it.delete() }
        return File(dir, "gpu-f32").apply { mkdirs() }
    }

    /**
     * Streams the answer to [userMessage] under [systemInstruction], piece by
     * piece (each emitted string is new text to append). Loads the model first
     * if needed. Cancel the collecting coroutine to stop early.
     *
     * Sampling (ask.md §3): temperature 0.2, top-K 10: faithful reading, not
     * creativity. "Thinking" mode off: it would spend seconds on hidden text.
     *
     * [maxOutputTokens] caps the answer (null = up to the end of the context window);
     * Ask sets it so prompt + answer stay inside the 4,096-token context (decision 142).
     *
     * [onTurn] is called when the waiting is over: Gemma is loaded, nothing else is being written, and it starts
     * reading this prompt (decision 894).
     */
    fun generate(
        systemInstruction: String,
        userMessage: String,
        preferGpu: Boolean = true,
        maxOutputTokens: Int? = null,
        onTurn: () -> Unit = {},
    ): Flow<String> = flow {
        // One answer at a time: Ask and a background conversation summary share this
        // engine (decision 111); the second waits for the first instead of running
        // two native sessions side by side.
        // Emoji outside Unicode's basic plane abort LiteRT-LM 0.20.1 (decisions 685, 720): every prompt, from
        // every feature, is made safe here. Only this copy changes, never the user's notes.
        generationLock.withLock {
            generateNow(GemmaText.forPrompt(systemInstruction), GemmaText.forPrompt(userMessage), preferGpu, maxOutputTokens, onTurn)
        }
    }.flowOn(Dispatchers.Default)

    private suspend fun kotlinx.coroutines.flow.FlowCollector<String>.generateNow(systemInstruction: String, userMessage: String, preferGpu: Boolean, maxOutputTokens: Int?, onTurn: () -> Unit) {
        load(preferGpu)
        // The indexer's embedding waits while Gemma generates (decision 552).
        NativeModels.heavy.withLock {
            onTurn()
            NativeModels.during(NativeModels.Step.GEMMA_GENERATING) { generateLoaded(systemInstruction, userMessage, maxOutputTokens) }
        }
    }

    private suspend fun kotlinx.coroutines.flow.FlowCollector<String>.generateLoaded(systemInstruction: String, userMessage: String, maxOutputTokens: Int?) {
        val conversation = mutex.withLock {
            val e = engine ?: error("Model closed while starting")
            e.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(systemInstruction),
                    samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = 0.2),
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                    maxOutputToken = maxOutputTokens,
                ),
            ).also { activeConversation = it }
        }
        val started = SystemClock.elapsedRealtime()
        var firstTokenAt = 0L
        var chars = 0
        var finished = false
        try {
            conversation.sendMessageAsync(userMessage).collect { message ->
                val piece = textOf(message)
                if (piece.isNotEmpty()) {
                    if (firstTokenAt == 0L) firstTokenAt = SystemClock.elapsedRealtime()
                    chars += piece.length
                    emit(piece)
                }
            }
            val bench = runCatching<BenchmarkInfo> { conversation.getBenchmarkInfo() }.getOrNull()
            lastStats = GenerationStats(
                timeToFirstTokenMs = if (firstTokenAt == 0L) -1 else firstTokenAt - started,
                totalMs = SystemClock.elapsedRealtime() - started,
                chars = chars,
                prefillTokens = bench?.lastPrefillTokenCount,
                prefillTokensPerSecond = bench?.lastPrefillTokensPerSecond,
                decodeTokens = bench?.lastDecodeTokenCount,
                decodeTokensPerSecond = bench?.lastDecodeTokensPerSecond,
            )
            // Real token counts (our estimates are rough): phone QA reads them from logcat.
            lastStats?.let { s ->
                Log.i(TAG, "Generated in ${s.totalMs} ms: prefill ${s.prefillTokens} tok @ ${s.prefillTokensPerSecond?.toInt()} tok/s, decode ${s.decodeTokens} tok @ ${s.decodeTokensPerSecond?.toInt()} tok/s, first token ${s.timeToFirstTokenMs} ms")
            }
            finished = true
        } finally {
            // Stopped early (screen closed, new question): stop the native generation
            // before freeing the conversation. NonCancellable: this clean-up must run
            // even though the coroutine is being cancelled.
            if (!finished) runCatching { conversation.cancelProcess() }
            withContext(NonCancellable) {
                mutex.withLock {
                    activeConversation = null
                    runCatching { conversation.close() }
                }
            }
        }
    }

    /**
     * Frees the model's memory. The next [generate] loads it again.
     *
     * A generation still running is told to stop, and the engine is closed only after it has finished and
     * closed its conversation (decision 553). Before, leaving Ask mid-answer could close the engine while
     * its conversation was still decoding: native code then works on freed memory, which aborts the app.
     *
     * [stillWanted] is asked again once it's this close's turn, which can be long after the call (a load was running):
     * if you came back meanwhile, Gemma stays.
     */
    suspend fun close(stillWanted: () -> Boolean = { false }) = withContext(Dispatchers.Default + NonCancellable) {
        if (!stillWanted()) activeConversation?.let { runCatching { it.cancelProcess() } }
        generationLock.withLock {
            NativeModels.heavy.withLock {
                mutex.withLock {
                    if (engine != null && !stillWanted()) {
                        NativeModels.during(NativeModels.Step.GEMMA_CLOSING) { engine?.close() }
                        engine = null
                        _backend.value = null
                        Log.i(TAG, "Gemma closed")
                    }
                }
            }
        }
    }

    private fun textOf(message: Message): String =
        message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }

    private companion object {
        const val TAG = "TraceAi"
    }
}
