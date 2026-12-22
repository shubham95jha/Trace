package app.trace.android.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One image attached to a text note (database version 14, decision 624). A note can hold several; they
 * show in [position] order (0 first). Before version 14 a note held one, in `notes.imageFile` /
 * `notes.imageText`; TraceDatabase.ADOPT_ATTACHED_IMAGES_SQL moves those into this table.
 *
 * - [file]: the image's name in the app's private `files/screenshots/` folder (a name, never a path,
 *   like Note.imageFile), so backups restore it on another phone.
 * - [hash]: SHA-256 of the original picture's bytes; null for images adopted from a note that had none.
 * - [text]: what the phone read in it (OCR), or null when it found no words. Never mixed into the note's
 *   own text (the user asked for that, 22 Dec): the note shows it folded under the image.
 *
 * CASCADE: deleting the note deletes its rows here (the files go at the next start's clean-up).
 */
@Entity(
    tableName = "note_images",
    foreignKeys = [ForeignKey(entity = Note::class, parentColumns = ["id"], childColumns = ["noteId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("noteId")],
)
data class NoteImage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val noteId: Long,
    val position: Int,
    val file: String,
    val hash: String?,
    val text: String?,
    /** When it was attached, ms since 1970 UTC. */
    val addedAt: Long,
)

/** Pure rules about a note's images, shared by NoteDao and the tests. */
object NoteImages {

    /**
     * The text of all a note's images, as one string for `notes.imageText` (which search, Ask and the
     * export read): one image's text as it is; with several, "Image 2: …" in front of each, so Ask can say
     * which picture a number came from. Images without words are skipped but keep their number. null = none.
     */
    fun combinedText(texts: List<String?>): String? {
        val numbered = texts.mapIndexedNotNull { i, t -> t?.trim()?.takeIf { it.isNotEmpty() }?.let { i + 1 to it } }
        if (numbered.isEmpty()) return null
        if (texts.size == 1) return numbered.single().second
        return numbered.joinToString("\n\n") { (n, t) -> "Image $n: $t" }
    }

    /** [images] with the one [imageId] moved [by] places (-1 = up/left, +1 = down/right), renumbered 0, 1, 2… */
    fun moved(images: List<NoteImage>, imageId: Long, by: Int): List<NoteImage> {
        val list = images.sortedWith(compareBy({ it.position }, { it.id })).toMutableList()
        val from = list.indexOfFirst { it.id == imageId }
        if (from < 0) return renumbered(list)
        val to = (from + by).coerceIn(0, list.lastIndex)
        list.add(to, list.removeAt(from))
        return renumbered(list)
    }

    /** Positions 0, 1, 2… in list order. */
    fun renumbered(images: List<NoteImage>): List<NoteImage> = images.mapIndexed { i, image -> image.copy(position = i) }
}
