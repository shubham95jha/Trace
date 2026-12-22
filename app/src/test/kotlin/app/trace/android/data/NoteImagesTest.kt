package app.trace.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** NoteImages' rules (decisions 624, 626) and NoteTitle's (decision 620). */
class NoteImagesTest {

    private fun image(id: Long, position: Int) = NoteImage(id = id, noteId = 1, position = position, file = "f$id", hash = null, text = null, addedAt = 0)

    @Test
    fun combinedText_oneImageAsItIs_severalNumbered_blankSkippedButCounted() {
        assertNull(NoteImages.combinedText(emptyList()))
        assertNull(NoteImages.combinedText(listOf(null, "  ")))
        assertEquals("Bay 41", NoteImages.combinedText(listOf(" Bay 41 ")))
        assertEquals("Image 1: Hotel\n\nImage 3: Taxi", NoteImages.combinedText(listOf("Hotel", null, "Taxi")))
    }

    @Test
    fun moved_swapsNeighbours_staysInsideTheList_andRenumbers() {
        val list = listOf(image(10, 0), image(11, 1), image(12, 2))
        assertEquals(listOf(12L, 10L, 11L), NoteImages.moved(NoteImages.moved(list, 12, -1), 12, -1).map { it.id })
        assertEquals(listOf(10L, 11L, 12L), NoteImages.moved(list, 10, -1).map { it.id }) // already first
        assertEquals(listOf(10L, 11L, 12L), NoteImages.moved(list, 12, +1).map { it.id }) // already last
        assertEquals(listOf(11L, 10L, 12L), NoteImages.moved(list, 10, +1).map { it.id })
        assertEquals(listOf(0, 1, 2), NoteImages.moved(list, 10, +1).map { it.position })
        // Gaps and ties in positions (after a removal) come out as 0, 1, 2 in a stable order.
        assertEquals(listOf(0, 1), NoteImages.renumbered(listOf(image(1, 3), image(2, 7))).map { it.position })
        assertEquals(listOf(5L, 6L), NoteImages.moved(listOf(image(6, 4), image(5, 4)), 99, 1).map { it.id })
    }

    @Test
    fun title_isOneTrimmedLine_blankIsNone() {
        assertNull(NoteTitle.clean(null))
        assertNull(NoteTitle.clean(" \n\t "))
        assertEquals("Goa trip बिल", NoteTitle.clean("  Goa\ntrip   बिल "))
        assertEquals(NoteTitle.MAX, NoteTitle.clean("x".repeat(500))!!.length)
    }

    @Test
    fun textWithImage_putsTitleAndImageTextAfterTheTypedText() {
        val note = Note(text = "Bills", createdAt = 1, type = NoteType.TEXT, title = "Goa", imageText = "Image 1: Hotel")
        assertEquals("Bills\n\nTitle: Goa\n\nText in the attached image: Image 1: Hotel", note.textWithImage)
        assertEquals("Title: Goa", note.copy(text = "", imageText = null).textWithImage)
        assertEquals("Bills", note.copy(title = "", imageText = null).textWithImage)
    }
}
