package app.trace.android.search

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * When the notes screen's search runs (decision 322). Two steps, kept apart from the ViewModel so a
 * plain JVM test can check them (SearchFlowTest):
 *
 * 1. [words]: what's typed becomes search words only once typing pauses.
 * 2. [latest]: each new set of words starts its search on a background thread and cancels the one
 *    before, so a slow search for "tam" never shows up after you've typed "tamatar".
 *
 * Typing itself never waits for either: the box shows the text straight from the ViewModel.
 */
object SearchFlow {

    /**
     * The search words (KeywordSearch.words) of the latest text in [queries], once it has stayed the same
     * for [delayMs]. Each keystroke only splits the text into words, which is cheap.
     *
     * - distinctUntilChanged: a change that leaves the words the same (a trailing space) starts nothing.
     * - An empty box, or a closed search (null), has no words and applies at once: every note again.
     *
     * @OptIn: debounce with a per-value delay is marked "preview" API by the coroutines library (it may
     * still change in a future version); the annotation says we accept that. The build fails without it.
     */
    @OptIn(FlowPreview::class)
    fun words(queries: Flow<String?>, delayMs: Long): Flow<List<String>> = queries
        .map { KeywordSearch.words(it.orEmpty()) } // orEmpty(): null becomes ""
        .distinctUntilChanged()
        .debounce { words -> if (words.isEmpty()) 0L else delayMs }

    /**
     * Runs [search] for each new list of [words] and gives its results.
     *
     * - flatMapLatest: new words cancel the search still running for the old ones (and stop listening to
     *   its database updates), so only the newest search's results ever arrive.
     * - flowOn(Dispatchers.Default): the whole search (matching, the meaning model, ranking) runs on a
     *   background thread, never on the main thread that draws the screen and the keyboard's text.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun <R> latest(words: Flow<List<String>>, search: (List<String>) -> Flow<R>): Flow<R> =
        words.flatMapLatest { search(it).flowOn(Dispatchers.Default) }
}
