package app.trace.android.ai

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Word matches first, "Related" when the meaning model is ready, and nothing moves (decision 893). */
class SearchStepsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun end() = scope.cancel()

    private fun note(id: Long) = Note(id = id, text = "note $id", createdAt = id, type = NoteType.TEXT)
    private fun notes(vararg ids: Long) = ids.map(::note)
    private fun ids(r: NoteResults) = r.notes.map { it.id }

    @Test
    fun `a slow model shows the word matches first, then Related below them`() = runBlocking {
        val results = SearchSteps.results(
            flowOf(notes(1, 2, 3)), scope,
            wordsOnly = { NoteResults(it) },
            // The model would put note 3 first and found 9 by meaning.
            full = { delay(200); NoteResults(notes(3, 1, 2, 9), relatedIds = setOf(9)) },
            patienceMs = 20,
        ).toList()
        assertEquals(listOf(listOf(1L, 2L, 3L), listOf(1L, 2L, 3L, 9L)), results.map(::ids))
        assertEquals(setOf(9L), results.last().relatedIds)
    }

    @Test
    fun `a loaded model gives one list, in its own order`() = runBlocking {
        val results = SearchSteps.results(flowOf(notes(1, 2)), scope, { NoteResults(it) }, { NoteResults(notes(2, 1)) }, patienceMs = 5_000).toList()
        assertEquals(listOf(listOf(2L, 1L)), results.map(::ids))
    }

    @Test
    fun `a note changed during the search keeps the order too`() = runBlocking {
        val hits = MutableStateFlow(notes(1, 2))
        val results = SearchSteps.results(
            hits, scope, { NoteResults(it) },
            full = { list -> delay(60); NoteResults(list.reversed()) },
            patienceMs = 5,
        )
        val seen = mutableListOf<List<Long>>()
        withTimeout(5_000) {
            results.take(3).collect {
                seen += ids(it)
                if (seen.size == 2) hits.value = notes(5, 1, 2) // a new match
            }
        }
        assertEquals(listOf(listOf(1L, 2L), listOf(1L, 2L), listOf(1L, 2L, 5L)), seen)
    }

    @Test
    fun `a newer search doesn't wait for the model to finish with the old one`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val searches = flow { emit(1L); started.await(); emit(2L) }
        val begun = System.nanoTime()
        val shown = mutableListOf<Long>()
        withTimeout(5_000) {
            searches.collectLatest { id ->
                SearchSteps.results(
                    flowOf(notes(id)), scope, { NoteResults(it) },
                    // Native code can't be interrupted: Thread.sleep, like loading the model.
                    full = { if (id == 1L) { started.complete(Unit); Thread.sleep(2_000) }; NoteResults(it) },
                    patienceMs = 5_000,
                ).collect { shown += ids(it) }
            }
        }
        assertEquals(listOf(2L), shown)
        assertTrue("waited for the old search", (System.nanoTime() - begun) / 1_000_000 < 1_500)
    }
}
