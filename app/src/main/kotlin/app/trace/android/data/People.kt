package app.trace.android.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * A person you named in a conversation ("Papa"), database version 12 (decision 390).
 * One row per name: naming a speaker "Papa" in a second conversation links to the same
 * person. [nameKey] is the name folded for matching ([keyOf]), unique, so "papa" and
 * "Papa " are one person; [name] is spelled as you last typed it.
 *
 * "Me" is never a person here: it is speaker 0, your enrolled voice.
 */
@Entity(tableName = "people", indices = [Index(value = ["nameKey"], unique = true)])
data class Person(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val nameKey: String,
    val createdAt: Long,
) {
    companion object {
        /** "  Papa  ji " -> "papa ji": the form two names are compared in. */
        fun keyOf(name: String): String = name.trim().replace(Regex("\\s+"), " ").lowercase()

        /** The longest name accepted (a name, not a note). */
        const val MAX_NAME = 40
    }
}

/**
 * One speaker of one conversation (decision 390): who they are ([personId], null =
 * not named) and how they sound ([voiceprint], decision 395). [speaker] is the
 * conversation's speaker number (1, 2, ...), as in ConversationSegment.speaker.
 * Deleted with the conversation (CASCADE); a deleted person leaves the speaker unnamed.
 */
@Entity(
    tableName = "conversation_speakers",
    foreignKeys = [
        ForeignKey(entity = Note::class, parentColumns = ["id"], childColumns = ["noteId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Person::class, parentColumns = ["id"], childColumns = ["personId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index(value = ["noteId", "speaker"], unique = true), Index("personId")],
)
data class ConversationSpeaker(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val noteId: Long,
    val speaker: Int,
    val personId: Long? = null,
    /**
     * The speaker's voiceprint in this conversation (VoiceprintStore.encode: "TVP1" + floats),
     * from up to 30 s of their longest lines; null = not made yet. Only meaningful for the
     * model in [voiceprintModel] (decision 363): another model's voiceprint is never compared.
     */
    val voiceprint: ByteArray? = null,
    val voiceprintModel: String? = null,
    /** You answered "No" to "Sounds like …?" for this speaker: no more suggestions for it. */
    @ColumnInfo(defaultValue = "0") val suggestDismissed: Boolean = false,
)

/** A moment you marked with ★ while listening to a conversation (decision 396). */
@Entity(
    tableName = "bookmarks",
    foreignKeys = [ForeignKey(entity = Note::class, parentColumns = ["id"], childColumns = ["noteId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("noteId")],
)
data class Bookmark(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val noteId: Long,
    /** Where in the recording, ms from its start. */
    val atMs: Long,
    val createdAt: Long,
)

/** A speaker number and the name given to it. */
data class SpeakerName(val speaker: Int, val personId: Long, val name: String)

/** A person on the People list, with how many conversations they are named in. */
data class PersonSummary(val id: Long, val name: String, val conversations: Int, val lastAt: Long?)

/** How many lines a person says in one conversation. */
data class NoteLines(val noteId: Long, val lines: Int)

/** A named speaker's voiceprint, for "Sounds like …?" (decision 395). */
data class PersonPrint(val personId: Long, val noteId: Long, val voiceprint: ByteArray)

@Dao
interface PeopleDao {

    // ---- names in one conversation ----

    @Query(
        "SELECT cs.speaker AS speaker, p.id AS personId, p.name AS name FROM conversation_speakers cs " +
            "JOIN people p ON p.id = cs.personId WHERE cs.noteId = :noteId",
    )
    fun observeNames(noteId: Long): Flow<List<SpeakerName>>

    @Query(
        "SELECT cs.speaker AS speaker, p.id AS personId, p.name AS name FROM conversation_speakers cs " +
            "JOIN people p ON p.id = cs.personId WHERE cs.noteId = :noteId",
    )
    suspend fun names(noteId: Long): List<SpeakerName>

    @Query("SELECT * FROM conversation_speakers WHERE noteId = :noteId ORDER BY speaker")
    suspend fun speakers(noteId: Long): List<ConversationSpeaker>

    @Query("SELECT * FROM conversation_speakers WHERE noteId = :noteId ORDER BY speaker")
    fun observeSpeakers(noteId: Long): Flow<List<ConversationSpeaker>>

    @Query("SELECT * FROM conversation_speakers WHERE noteId = :noteId AND speaker = :speaker")
    suspend fun speaker(noteId: Long, speaker: Int): ConversationSpeaker?

    @Insert
    suspend fun insertSpeaker(row: ConversationSpeaker): Long

    @Query("UPDATE conversation_speakers SET personId = :personId WHERE noteId = :noteId AND speaker = :speaker")
    suspend fun updatePerson(noteId: Long, speaker: Int, personId: Long?)

    @Query("UPDATE conversation_speakers SET voiceprint = :voiceprint, voiceprintModel = :model WHERE noteId = :noteId AND speaker = :speaker")
    suspend fun updateVoiceprint(noteId: Long, speaker: Int, voiceprint: ByteArray?, model: String?)

    @Query("UPDATE conversation_speakers SET suggestDismissed = :dismissed WHERE noteId = :noteId AND speaker = :speaker")
    suspend fun setDismissed(noteId: Long, speaker: Int, dismissed: Boolean)

    @Query("DELETE FROM conversation_speakers WHERE noteId = :noteId")
    suspend fun deleteSpeakers(noteId: Long)

    /** Names [speaker] of [noteId] as [personId] (null = unnamed), adding its row if it has none. */
    @Transaction
    suspend fun setPerson(noteId: Long, speaker: Int, personId: Long?) {
        if (speaker(noteId, speaker) == null) insertSpeaker(ConversationSpeaker(noteId = noteId, speaker = speaker, personId = personId))
        else updatePerson(noteId, speaker, personId)
    }

    /** Stores a speaker's voiceprint, adding its row if it has none. */
    @Transaction
    suspend fun setVoiceprint(noteId: Long, speaker: Int, voiceprint: ByteArray?, model: String?) {
        if (speaker(noteId, speaker) == null) insertSpeaker(ConversationSpeaker(noteId = noteId, speaker = speaker, voiceprint = voiceprint, voiceprintModel = model))
        else updateVoiceprint(noteId, speaker, voiceprint, model)
    }

    /** After "Transcribe again": the conversation's speaker rows replaced by [rows] (names carried over, decision 392). */
    @Transaction
    suspend fun replaceSpeakers(noteId: Long, rows: List<ConversationSpeaker>) {
        deleteSpeakers(noteId)
        rows.forEach { insertSpeaker(it.copy(id = 0, noteId = noteId)) }
    }

    // ---- people ----

    @Query("SELECT * FROM people WHERE nameKey = :key")
    suspend fun personByKey(key: String): Person?

    @Query("SELECT * FROM people WHERE id = :id")
    suspend fun person(id: Long): Person?

    @Query("SELECT * FROM people WHERE id = :id")
    fun observePerson(id: Long): Flow<Person?>

    @Insert
    suspend fun insertPerson(person: Person): Long

    @Query("UPDATE people SET name = :name, nameKey = :key WHERE id = :id")
    suspend fun renamePerson(id: Long, name: String, key: String)

    /** The person called [name], made if there is none yet (decision 391). */
    @Transaction
    suspend fun personNamed(name: String, now: Long): Person {
        val key = Person.keyOf(name)
        personByKey(key)?.let { return it }
        val clean = name.trim().replace(Regex("\\s+"), " ")
        val id = insertPerson(Person(name = clean, nameKey = key, createdAt = now))
        return Person(id, clean, key, now)
    }

    /**
     * Everyone named in at least one conversation, A to Z. A person whose every name was
     * taken back stays in the table (reused if you type the name again) but isn't listed.
     */
    @Query(
        "SELECT p.id AS id, p.name AS name, COUNT(DISTINCT cs.noteId) AS conversations, MAX(n.createdAt) AS lastAt " +
            "FROM people p JOIN conversation_speakers cs ON cs.personId = p.id JOIN notes n ON n.id = cs.noteId " +
            "GROUP BY p.id ORDER BY p.name COLLATE NOCASE",
    )
    fun observePeople(): Flow<List<PersonSummary>>

    @Query(
        "SELECT p.id AS id, p.name AS name, COUNT(DISTINCT cs.noteId) AS conversations, MAX(n.createdAt) AS lastAt " +
            "FROM people p JOIN conversation_speakers cs ON cs.personId = p.id JOIN notes n ON n.id = cs.noteId " +
            "GROUP BY p.id ORDER BY p.name COLLATE NOCASE",
    )
    suspend fun people(): List<PersonSummary>

    /** A person's conversations, newest first. */
    @Query(
        "SELECT * FROM notes WHERE id IN (SELECT noteId FROM conversation_speakers WHERE personId = :personId) ORDER BY createdAt DESC",
    )
    fun observeConversationsOf(personId: Long): Flow<List<Note>>

    /** How many lines [personId] says in each of their conversations (after merges and "Who said this?"). */
    @Query(
        "SELECT s.noteId AS noteId, COUNT(*) AS lines FROM conversation_segments s JOIN conversation_speakers cs " +
            "ON cs.noteId = s.noteId AND cs.speaker = COALESCE(s.correctedSpeaker, s.speaker) WHERE cs.personId = :personId GROUP BY s.noteId",
    )
    fun observeLinesOf(personId: Long): Flow<List<NoteLines>>

    /** Ids of the conversations [personId] is named in. */
    @Query("SELECT DISTINCT noteId FROM conversation_speakers WHERE personId = :personId")
    suspend fun conversationIdsOf(personId: Long): List<Long>

    /**
     * Notes whose text or summary may mention [like] (a LIKE pattern), excluding the
     * person's own conversations. A loose first pass: the caller keeps only whole-word matches.
     */
    @Query(
        "SELECT * FROM notes WHERE (text LIKE :like ESCAPE '\\' OR summary LIKE :like ESCAPE '\\' OR imageText LIKE :like ESCAPE '\\') " +
            "AND id NOT IN (SELECT noteId FROM conversation_speakers WHERE personId = :personId) ORDER BY createdAt DESC LIMIT 200",
    )
    suspend fun notesLike(like: String, personId: Long): List<Note>

    /** Every named speaker's voiceprint made by [model], for the people's centroids (decision 395). */
    @Query(
        "SELECT personId, noteId, voiceprint FROM conversation_speakers " +
            "WHERE personId IS NOT NULL AND voiceprint IS NOT NULL AND voiceprintModel = :model",
    )
    suspend fun namedPrints(model: String): List<PersonPrint>

    @Query("SELECT * FROM conversation_segments WHERE noteId = :noteId ORDER BY startMs, id")
    suspend fun segmentsOf(noteId: Long): List<ConversationSegment>

    // ---- bookmarks (decision 396) ----

    @Query("SELECT * FROM bookmarks WHERE noteId = :noteId ORDER BY atMs, id")
    fun observeBookmarks(noteId: Long): Flow<List<Bookmark>>

    @Insert
    suspend fun insertBookmark(bookmark: Bookmark): Long

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteBookmark(id: Long)
}
