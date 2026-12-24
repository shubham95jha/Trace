package app.trace.android.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What a screen shows about loading Gemma: since when it loads (null = it doesn't), and why the last try failed. */
data class GemmaLoading(val since: Long? = null, val error: Throwable? = null)

/**
 * Loads Gemma for one screen (Ask, the chat) and remembers how it went (decision 896). A failed load used to leave its
 * red message on the screen for good, and "Try again" did nothing once a question had loaded Gemma after all.
 * Pure Kotlin: GemmaLoaderTest.
 */
class GemmaLoader(
    /** The app's scope: leaving the screen doesn't break off a load half-way. */
    private val scope: CoroutineScope,
    private val isLoaded: () -> Boolean,
    private val load: suspend () -> Unit,
    private val clock: () -> Long,
    private val onFailed: (Throwable) -> Unit = {},
) {
    private val _state = MutableStateFlow(GemmaLoading())
    val state: StateFlow<GemmaLoading> = _state.asStateFlow()

    private var running: Deferred<Throwable?>? = null

    /**
     * Starts loading, unless Gemma is loaded or already loading. Await the result to know when it's done: null = loaded,
     * otherwise what went wrong. Every new try clears the old error. Called on the main thread.
     */
    fun start(): Deferred<Throwable?> {
        running?.takeIf { it.isActive }?.let { return it }
        if (isLoaded()) {
            _state.value = GemmaLoading()
            return CompletableDeferred(value = null)
        }
        _state.value = GemmaLoading(since = clock())
        return scope.async {
            val error = try {
                load()
                null
            } catch (c: CancellationException) {
                _state.value = GemmaLoading()
                throw c
            } catch (t: Throwable) {
                onFailed(t)
                t
            }
            _state.value = GemmaLoading(error = error)
            error
        }.also { running = it }
    }

    /** Someone else already says what went wrong (the question that failed): no second red line. */
    fun clearError() {
        if (_state.value.error != null) _state.value = GemmaLoading()
    }
}
