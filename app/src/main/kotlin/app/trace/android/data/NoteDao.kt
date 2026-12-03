package app.trace.android.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * DAO = Data Access Object: the list of database operations the app may do.
 * We only write the interface; Room generates the implementation at build
 * time and checks the SQL against the Note table. A typo in a column name
 * fails the build, not the app.
 */
@Dao
interface NoteDao {

    /**
     * All notes, newest first (id breaks ties within the same millisecond).
     *
     * Returns a Flow: a stream that emits the full list now, and again every
     * time the table changes. The screen never has to "refresh"; saving a note
     * makes the list update by itself.
     */
    @Query("SELECT * FROM notes ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<Note>>

    /**
     * `suspend` marks a function that can pause without blocking the thread
     * it was called from. Room runs the insert on a background thread and
     * resumes the caller when it's done. Returns the new row's id.
     */
    @Insert
    suspend fun insert(note: Note): Long
}
