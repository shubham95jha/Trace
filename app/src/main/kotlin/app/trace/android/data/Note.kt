package app.trace.android.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Where a note came from. Room stores it as its name ("TEXT"), not its
 * position, so new kinds (VOICE, SCREENSHOT, CONVERSATION) can be added
 * later without a database migration.
 */
enum class NoteType {
    TEXT,
    /** Recorded in the app (Note mode); text = transcript, audio in [Note.audioFile]. */
    VOICE,
    /**
     * A recorded or imported conversation (Conversation mode, database version 4).
     * Audio in [Note.audioFile]; who said what in the `conversation_segments` table;
     * text = the whole transcript in Roman letters with speaker names, so keyword
     * search and the Markdown export work on it like on any note.
     */
    CONVERSATION,
    /**
     * A screenshot or other image (database version 5). The image is in
     * `files/screenshots/` ([Note.imageFile]); text = the words read from it
     * on the phone (OCR), editable like a text note. May be empty.
     */
    SCREENSHOT,
}

/**
 * One note = one row in the "notes" table.
 *
 * `data class` makes Kotlin generate equals(), hashCode(), toString() and
 * copy() from the constructor parameters: the Java POJO boilerplate, for free.
 * `val` = read-only property (like a final field with a getter).
 *
 * The index on createdAt keeps "newest first" fast as the table grows.
 */
@Entity(tableName = "notes", indices = [Index("createdAt"), Index("imageHash")])
data class Note(
    // 0 means "not saved yet"; SQLite assigns the real id on insert.
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    // Milliseconds since 1 Jan 1970 UTC. A plain number sorts correctly and
    // is turned into "4 Dec 2026, 10:15" only when shown on screen.
    val createdAt: Long,
    val type: NoteType,
    // When the text was last changed; null = never edited.
    // Added in database version 2 (see TraceDatabase). The default value
    // means existing code that builds a Note without it still compiles.
    val editedAt: Long? = null,
    // ---- Added in database version 3, for voice notes (all empty for text notes) ----
    // Name of the recording inside the app's private `files/voice/` folder, e.g.
    // "20261205-101512-3f2a.wav". Only the name, never a full path: the app's
    // folder path can differ between phones, and a backup restored elsewhere
    // must still find its audio.
    val audioFile: String? = null,
    // Length of the recording in milliseconds (shown as "0:42" on the card).
    val audioDurationMs: Long? = null,
    // true = the audio is saved but has no transcript yet: it's waiting for the
    // speech model (not imported yet, or busy with an earlier note). The text is
    // then empty. Kept in the database, so a transcription cut short by the app
    // closing simply runs again on the next start.
    // @ColumnInfo(defaultValue) = the SQL default, which the migration needs:
    // existing rows get 0 (false) when the column is added.
    @ColumnInfo(defaultValue = "0") val transcriptPending: Boolean = false,
    // ---- Added in database version 5, for screenshot notes (all null for other notes) ----
    // Name of the image inside the app's private `files/screenshots/` folder, e.g.
    // "shot-1733450130000-3f2a9c1e.webp". A name, never a path (same reason as audioFile).
    val imageFile: String? = null,
    // SHA-256 of the ORIGINAL image's bytes (before Trace shrank it), as 64 hex
    // digits. Recognises the same screenshot when it comes in a second time (auto-import
    // and the photo picker hand out different links to one file). Indexed for that look-up.
    // Not UNIQUE on purpose: a restore may legitimately bring back an older copy (DECISIONS.md #41).
    val imageHash: String? = null,
    // The app the screenshot was taken in, when the file name says so
    // ("Screenshot_20261206-011530_Chrome.png" -> "Chrome"); else null.
    val sourceApp: String? = null,
    // ---- Added in database version 6 (DECISIONS.md #110) ----
    // A conversation's English summary, written on the phone by Gemma after the
    // transcript (conversation/Conversations.kt). null = not written yet (Gemma not
    // imported, or still to do); "" = nothing to summarise (too short, no speech).
    // Always null for other kinds of note.
    val summary: String? = null,
    // ---- Added in database version 7 (DECISIONS.md #146) ----
    // A conversation's recording type: which speech model writes it. "en" = English
    // meeting (Hinglish Swift); null or "hi" = Hindi conversation (IndicConformer),
    // which every conversation from before version 7 is. A short code (see
    // ConversationLanguage) rather than an enum name, so labels can change freely.
    // Always null for other kinds of note.
    val language: String? = null,
    // ---- Added in database version 10 (Decision 335) ----
    // When the note was pinned to the top of the home list (epoch ms), or null when
    // it isn't pinned. A time rather than a true/false, so the pinned notes keep the
    // order they were pinned in (newest pin first) without another column.
    val pinnedAt: Long? = null,
    // ---- Added in database version 11 (Decision 370) ----
    // The text the phone read (OCR) in an image ATTACHED to a text note: the image is in
    // [imageFile] (same folder as screenshots), its hash in [imageHash]. Kept apart from
    // [text], which stays exactly what you typed; search and Ask read both. null = no image,
    // or no words in it. Always null for screenshot notes, whose [text] IS the image's text.
    val imageText: String? = null,
    // ---- Added in database version 14 (Decision 620) ----
    // The note's own title, typed by you (like Google Keep's title line), or null = no title: the list then
    // shows the first line as before. "" only on a screenshot whose Gemma title you cleared (decision 622):
    // "no title, and don't show Gemma's either". Kept apart from [text], so the body is never changed by it.
    val title: String? = null,
)

/** The title you gave the note, or null when it has none (decision 620). */
val Note.ownTitle: String?
    get() = title?.trim()?.takeIf { it.isNotEmpty() }

/** Rules for a typed title (decision 620): one line, trimmed, at most [MAX] characters; blank = no title. */
object NoteTitle {
    const val MAX = 200

    fun clean(typed: String?): String? =
        typed?.replace(Regex("\\s+"), " ")?.trim()?.take(MAX)?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * True for a text note with at least one image attached (decision 370). A screenshot note's image is the
 * note itself; an attached image is an extra on a note you typed. Since version 14 a note can hold several
 * (the `note_images` table, decision 624); [Note.imageFile] is then the first one, kept up to date by NoteDao.
 */
val Note.hasAttachedImage: Boolean
    get() = type != NoteType.SCREENSHOT && imageFile != null

/**
 * The note's text, then its title, then the text read in its attached images, if any (decisions 370, 621).
 * Ask reads this. Title and image text go AFTER the text, so positions inside the text stay the same as in
 * [Note.text]. [Note.imageText] holds every image's text (NoteImages.combinedText), each image's apart.
 */
val Note.textWithImage: String
    get() = listOfNotNull(
        text.takeIf { it.isNotBlank() },
        ownTitle?.let { "Title: $it" },
        imageText?.takeIf { it.isNotBlank() }?.let { "Text in the attached image: $it" },
    ).joinToString("\n\n")

/**
 * The text that search reads: the note's text, the text in its attached image, then its summary if it
 * has one. Both go AFTER the text, so positions inside the text (search highlights, Ask's excerpts) are
 * the same as in [Note.text].
 */
val Note.searchableText: String
    get() = if (summary.isNullOrBlank()) textWithImage else "$textWithImage\n\nSummary: $summary"
