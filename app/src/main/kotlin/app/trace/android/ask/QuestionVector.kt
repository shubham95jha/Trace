package app.trace.android.ask

import kotlinx.coroutines.CancellationException

/**
 * A question's meaning as numbers, worked out once per question, or null when there is none: the search model isn't
 * imported ([embed] is null), or it failed. Then Ask goes on with word matches, as the search does (decision 893);
 * [failed] says so. Before, a broken search model made every question fail.
 */
class QuestionVector(private val embed: (suspend () -> FloatArray)?, private val onFailed: (Throwable) -> Unit) {
    private var asked = false
    private var vector: FloatArray? = null

    /** The model is there but didn't work: the screen says that only words were used. */
    var failed = false
        private set

    suspend fun get(): FloatArray? {
        if (asked || embed == null) return vector
        try {
            vector = embed.invoke()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            failed = true
            onFailed(t)
        }
        asked = true
        return vector
    }
}
