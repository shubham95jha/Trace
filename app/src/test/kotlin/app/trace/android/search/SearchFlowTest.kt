package app.trace.android.search

import java.util.Collections
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * When the notes screen's search runs (decision 322): once typing pauses, never once per letter, and a
 * newer search cancels an older one. Real (short) delays with runBlocking; the typed letters arrive
 * back to back, far inside the pause, so the timing can't make these tests flaky.
 */
class SearchFlowTest {

    // A thread-safe list: the searches run on a background thread (Dispatchers.Default).
    private val searchedFor: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())

    private fun recordingSearch(words: List<String>) = flowOf(words).also { searchedFor += words }

    @Test
    fun typingAWordRunsOneSearchForTheWholeWord() = runBlocking {
        val typing = flow {
            for (text in listOf("t", "ta", "tam", "tama", "tamat", "tamata", "tamatar")) emit(text)
            delay(PAUSE_MS * 3)
        }
        val results = withTimeout(TIMEOUT_MS) { SearchFlow.latest(SearchFlow.words(typing, PAUSE_MS), ::recordingSearch).toList() }
        assertEquals(listOf(listOf("tamatar")), results)
        assertEquals(listOf(listOf("tamatar")), searchedFor.toList())
    }

    @Test
    fun aNewSearchCancelsTheOneStillRunning() = runBlocking {
        val typing = flow {
            emit("milk")
            delay(PAUSE_MS * 4) // the search for "milk" starts and is still busy...
            emit("milk bread") // ...when this one arrives
            delay(PAUSE_MS * 4)
        }
        val results = withTimeout(TIMEOUT_MS) {
            SearchFlow.latest(SearchFlow.words(typing, PAUSE_MS)) { words ->
                searchedFor += words
                flow {
                    if (words == listOf("milk")) delay(60_000) // a slow search that never finishes by itself
                    emit(words)
                }
            }.toList()
        }
        // Both searches started, but only the newest one's results ever arrived.
        assertEquals(listOf(listOf("milk"), listOf("milk", "bread")), searchedFor.toList())
        assertEquals(listOf(listOf("milk", "bread")), results)
    }

    @Test
    fun aTrailingSpaceStartsNoNewSearch() = runBlocking {
        val typing = flow {
            emit("milk")
            delay(PAUSE_MS * 4)
            emit("milk ")
            delay(PAUSE_MS * 4)
        }
        withTimeout(TIMEOUT_MS) { SearchFlow.latest(SearchFlow.words(typing, PAUSE_MS), ::recordingSearch).toList() }
        assertEquals(listOf(listOf("milk")), searchedFor.toList())
    }

    @Test
    fun emptyingTheBoxShowsEveryNoteAtOnce() = runBlocking {
        val typing = flow {
            emit("milk")
            emit("") // cleared before the (long) pause is over
            delay(60_000)
        }
        // No words = every note, without waiting for the pause.
        val first = withTimeout(TIMEOUT_MS) { SearchFlow.latest(SearchFlow.words(typing, 30_000), ::recordingSearch).first() }
        assertEquals(emptyList<String>(), first)
    }

    private companion object {
        const val PAUSE_MS = 50L
        const val TIMEOUT_MS = 5_000L
    }
}
