package app.trace.android.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the real search SQL against Android's own SQLite, on the phone:
 * `./gradlew connectedDebugAndroidTest` with the phone plugged in.
 * (The PC's JVM has no Android SQLite, so this can't be a plain unit test.)
 *
 * Uses a throw-away in-memory database: it never touches Trace dev's notes,
 * and it disappears when the test ends.
 *
 * NOT RUN YET: written while the phone was unplugged (2026-12-05).
 */
@RunWith(AndroidJUnit4::class)
class NoteSearchTest {

    private lateinit var db: TraceDatabase // lateinit: assigned in setUp(), before any test
    private lateinit var repository: NoteRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TraceDatabase::class.java)
            .build()
        repository = NoteRepository(db.noteDao(), CoroutineScope(Dispatchers.IO))
        runBlocking {
            // createdAt = 1..n, so "newest first" = reverse of this list.
            listOf(
                "Doodh lana hai",                    // 1
                "Kal meeting at 10, laptop le jaana", // 2
                "दूध और ब्रेड लाना है",                  // 3
                "किताबें वापस करनी हैं",                 // 4
                "Discount 50% on books",              // 5
                "file_name.txt bhejna",               // 6
                "path C:\\Users\\notes",              // 7
                "filename without underscore",        // 8
                "500 rupees diye",                    // 9
            ).forEachIndexed { i, text ->
                db.noteDao().insert(Note(text = text, createdAt = i + 1L, type = NoteType.TEXT))
            }
        }
    }

    @After
    fun tearDown() = db.close()

    /** The texts of the notes a search returns, in the order returned. */
    private fun search(vararg words: String): List<String> = runBlocking {
        repository.search(words.toList()).first().map { it.text }
    }

    @Test
    fun latinIsCaseInsensitive() {
        assertEquals(listOf("Doodh lana hai"), search("DOODH"))
    }

    @Test
    fun allWordsMustMatchInAnyOrder() {
        assertEquals(listOf("Kal meeting at 10, laptop le jaana"), search("laptop", "kal"))
        assertEquals(emptyList<String>(), search("laptop", "doodh"))
    }

    @Test
    fun matchesInsideWords() {
        assertEquals(listOf("Kal meeting at 10, laptop le jaana"), search("eetin"))
    }

    @Test
    fun devanagariMatches() {
        assertEquals(listOf("दूध और ब्रेड लाना है"), search("दूध"))
        assertEquals(listOf("किताबें वापस करनी हैं"), search("किताब")) // prefix of a longer word
        assertEquals(listOf("दूध और ब्रेड लाना है"), search("ब्रेड", "दूध"))
    }

    @Test
    fun percentIsLiteral() {
        assertEquals(listOf("Discount 50% on books"), search("50%"))
        // A bare % must not match everything.
        assertEquals(listOf("Discount 50% on books"), search("%"))
    }

    @Test
    fun underscoreIsLiteral() {
        // Unescaped, "_" would match any one character, so "file_name" would also find "filename".
        assertEquals(listOf("file_name.txt bhejna"), search("file_name"))
    }

    @Test
    fun backslashIsLiteral() {
        assertEquals(listOf("path C:\\Users\\notes"), search("C:\\Users"))
    }

    @Test
    fun newestFirst() {
        assertEquals(listOf("500 rupees diye", "Discount 50% on books"), search("50"))
    }

    @Test
    fun noWordsMeansEveryNote() {
        assertEquals(9, search().size)
    }

    @Test
    fun searchSeesNewNotes() = runBlocking {
        val flow = repository.search(listOf("chai"))
        assertEquals(0, flow.first().size)
        repository.addText("Chai peeni hai")
        assertEquals(listOf("Chai peeni hai"), flow.first().map { it.text })
    }
}
