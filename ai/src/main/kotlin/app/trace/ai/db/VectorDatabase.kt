package app.trace.ai.db

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction

/**
 * One piece of a note with its vector (semantic-search.md §7, moved to its own
 * database by decision 102).
 *
 * No foreign key to `notes`: that table lives in another database (trace.db).
 * Instead, the indexer compares this table with the notes list after every
 * change and removes rows of deleted or edited notes.
 */
@Entity(tableName = "chunks", indices = [Index("noteId")])
data class ChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val noteId: Long,
    /** 0, 1, 2… within the note. */
    val ordinal: Int,
    /** The chunk is note.text.substring(startChar, endChar): the text itself isn't copied here. */
    val startChar: Int,
    val endChar: Int,
    /** 768 float32 numbers, little-endian, normalised (3,072 bytes). */
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val embedding: ByteArray,
    /** Which model made it (AiModel.versionTag), e.g. "embeddinggemma-2-text@2d079ee2f6f0". */
    val model: String,
    /**
     * A 64-bit fingerprint of the note's text when this chunk was made. If the
     * note's text changes (an edit, a transcript arriving), the fingerprint no
     * longer matches and the note is embedded again (decision 102).
     */
    val textHash: Long,
)

/** The few columns the indexer needs to decide what is up to date. */
data class NoteVersion(val noteId: Long, val textHash: Long, val model: String)

@Dao
interface ChunkDao {
    @Query("SELECT * FROM chunks")
    suspend fun all(): List<ChunkEntity>

    @Query("SELECT DISTINCT noteId, textHash, model FROM chunks")
    suspend fun versions(): List<NoteVersion>

    @Query("DELETE FROM chunks WHERE noteId = :noteId")
    suspend fun deleteNote(noteId: Long)

    @Query("DELETE FROM chunks WHERE noteId IN (:noteIds)")
    suspend fun deleteNotes(noteIds: List<Long>)

    @Insert
    suspend fun insert(chunks: List<ChunkEntity>)

    /** Swaps a note's chunks in one step: search never sees half old, half new. */
    @Transaction
    suspend fun replace(noteId: Long, chunks: List<ChunkEntity>) {
        deleteNote(noteId)
        insert(chunks)
    }

    @Query("DELETE FROM chunks")
    suspend fun clear()
}

/**
 * vectors.db: search vectors, kept apart from trace.db (decision 102).
 *
 * - Everything in it can be recomputed from the notes, so it is NOT in Trace's
 *   encrypted backup: after a restore the indexer simply rebuilds it.
 * - Keeping it out of trace.db means the notes database's schema (and its
 *   migrations, owned by other work) doesn't change for search.
 * - If its schema ever changes, the plan is to delete the file and rebuild it
 *   (it is a cache), written as explicit code, never Room's
 *   fallbackToDestructiveMigration (a project-wide rule).
 */
@Database(entities = [ChunkEntity::class], version = 1, exportSchema = true)
abstract class VectorDatabase : RoomDatabase() {
    abstract fun chunkDao(): ChunkDao

    companion object {
        const val FILE_NAME = "vectors.db"

        fun create(context: Context): VectorDatabase =
            Room.databaseBuilder(context, VectorDatabase::class.java, FILE_NAME).build()
    }
}
