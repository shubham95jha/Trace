package app.trace.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex

/**
 * The native model work in Trace's process, kept apart and named (decisions 552–554).
 *
 * On 16 Dec Android killed Trace with signal 6 (a native abort) while it was summarizing a conversation
 * and indexing notes. Gemma (LiteRT-LM) and EmbeddingGemma (also LiteRT-LM) are separate engines, and the
 * indexer only paused *between* notes while Gemma ran, so a note's chunks could still be embedded while
 * Gemma loaded or generated. Whether that caused the abort can't be proven from the log, so:
 * - [heavy] is held while Gemma loads or generates and while the indexer embeds a chunk, so the two never
 *   run native code at the same time;
 * - [steps] says which native step is running, for the error log: the next abort says "loading Gemma on
 *   the GPU" or "Gemma generating" instead of only "summarizing".
 *
 * Lock order (no deadlock): LiteRtLlm's generation lock, then [heavy], then an engine's own mutex.
 */
object NativeModels {
    /** Held around native work that must not overlap another model's. Not re-entrant. */
    val heavy = Mutex()

    enum class Step(val phrase: String) {
        GEMMA_LOADING_GPU("loading Gemma on the GPU"),
        GEMMA_LOADING_CPU("loading Gemma on the CPU"),
        GEMMA_GENERATING("Gemma generating"),
        GEMMA_CLOSING("closing Gemma"),
        EMBEDDER_LOADING("loading the search model"),
    }

    private val running = MutableStateFlow<Map<Step, Int>>(emptyMap())

    /** The native steps running now. */
    val steps: StateFlow<Map<Step, Int>> = running.asStateFlow()

    inline fun <T> during(step: Step, block: () -> T): T {
        begin(step)
        try {
            return block()
        } finally {
            end(step)
        }
    }

    fun begin(step: Step) = running.update { it + (step to (it[step] ?: 0) + 1) }

    fun end(step: Step) = running.update {
        val left = (it[step] ?: 0) - 1
        if (left <= 0) it - step else it + (step to left)
    }
}
