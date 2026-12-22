package app.trace.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** NoteRepository's rules for screenshot notes, against an in-memory stand-in for the database. */
class ScreenshotNoteRepositoryTest {

    private val dao = FakeNoteDao()
    private val repo = NoteRepository(dao, CoroutineScope(Dispatchers.Unconfined))

    @Test
    fun addScreenshot_storesImageHashAppAndTrimmedText() = runBlocking {
        val note = repo.addScreenshot("shot-1.webp", "ab12", "  OTP 4821 \n", createdAt = 5, sourceApp = "Chrome")
        val saved = dao.notes.getValue(note.id)
        assertEquals(NoteType.SCREENSHOT, saved.type)
        assertEquals("OTP 4821", saved.text)
        assertEquals("shot-1.webp", saved.imageFile)
        assertEquals("Chrome", saved.sourceApp)
        assertTrue(repo.hasImageHash("ab12"))
        assertFalse(repo.hasImageHash("cd34"))
        assertEquals(setOf("shot-1.webp"), repo.allImageFiles())
    }

    /** Decision 370: an image on a text note keeps its text apart, never counts as an imported screenshot, and comes off. */
    @Test
    fun attachedImage_staysApartFromTheTypedText_andCanBeRemoved() = runBlocking {
        val id = dao.insert(Note(text = "Parking today", createdAt = 1, type = NoteType.TEXT))
        assertTrue(repo.attachImage(id, "note-1.webp", "ab12", "  Level B2 bay 41 \n"))
        val withImage = dao.notes.getValue(id)
        assertEquals("Parking today", withImage.text)
        assertEquals("Level B2 bay 41", withImage.imageText)
        assertTrue(withImage.hasAttachedImage)
        assertEquals("Parking today\n\nText in the attached image: Level B2 bay 41", withImage.searchableText)
        // The same picture can still be imported as a screenshot note of its own.
        assertFalse(repo.hasImageHash("ab12"))
        assertEquals(setOf("note-1.webp"), repo.allImageFiles())
        // Emptying the typed text keeps the note: the image is still there.
        assertEquals(NoteRepository.EditResult.SAVED, repo.saveEdit(withImage, ""))
        assertEquals("note-1.webp", dao.notes.getValue(id).imageFile)

        repo.removeImage(id, dao.imagesOfNote(id).single().id)
        val removed = dao.notes.getValue(id)
        assertEquals(null, removed.imageFile)
        assertEquals(null, removed.imageHash)
        assertEquals(null, removed.imageText)
        assertFalse(removed.hasAttachedImage)
        assertEquals(emptySet<String>(), repo.allImageFiles()) // the file goes at the next start
    }

    /** Decision 624: several images per note, each with its own text, in order; the note's columns follow. */
    @Test
    fun severalImages_keepTheirOwnText_inOrder_andTheNoteShowsTheFirst() = runBlocking {
        val id = dao.insert(Note(text = "Trip bills", createdAt = 1, type = NoteType.TEXT))
        repo.attachImage(id, "note-a.webp", "aa", "Hotel ₹4,200")
        repo.attachImage(id, "note-b.webp", "bb", "  ")
        repo.attachImage(id, "note-c.webp", "cc", "Taxi ₹650")
        val images = dao.imagesOfNote(id)
        assertEquals(listOf("note-a.webp", "note-b.webp", "note-c.webp"), images.map { it.file })
        assertEquals(listOf(0, 1, 2), images.map { it.position })
        assertEquals(listOf("Hotel ₹4,200", null, "Taxi ₹650"), images.map { it.text })
        val note = dao.notes.getValue(id)
        assertEquals("Trip bills", note.text) // never touched
        assertEquals("note-a.webp", note.imageFile)
        assertEquals("Image 1: Hotel ₹4,200\n\nImage 3: Taxi ₹650", note.imageText)
        assertTrue(note.searchableText.contains("Taxi ₹650"))
        assertEquals(setOf("note-a.webp", "note-b.webp", "note-c.webp"), repo.allImageFiles())

        // Taxi moves up twice: first now. Up at the top does nothing.
        val taxi = images[2].id
        repo.moveImage(id, taxi, -1)
        repo.moveImage(id, taxi, -1)
        repo.moveImage(id, taxi, -1)
        assertEquals(listOf("note-c.webp", "note-a.webp", "note-b.webp"), dao.imagesOfNote(id).map { it.file })
        assertEquals("note-c.webp", dao.notes.getValue(id).imageFile)
        assertEquals("Image 1: Taxi ₹650\n\nImage 2: Hotel ₹4,200", dao.notes.getValue(id).imageText)

        // Removing the middle one closes the gap.
        repo.removeImage(id, images[0].id)
        assertEquals(listOf("note-c.webp" to 0, "note-b.webp" to 1), dao.imagesOfNote(id).map { it.file to it.position })
        assertEquals("Image 1: Taxi ₹650", dao.notes.getValue(id).imageText)
    }

    /** Undo after deleting a note with images brings every image back, single delete and bulk delete alike. */
    @Test
    fun undoOfADelete_bringsTheImagesBack() = runBlocking {
        val id = dao.insert(Note(text = "Receipts", createdAt = 1, type = NoteType.TEXT))
        repo.attachImage(id, "note-a.webp", "aa", "one")
        repo.attachImage(id, "note-b.webp", "bb", "two")
        val note = dao.notes.getValue(id)
        repo.delete(note)
        assertTrue(dao.images.isEmpty()) // CASCADE
        repo.restore(note)
        assertEquals(listOf("note-a.webp", "note-b.webp"), dao.imagesOfNote(id).map { it.file })

        val deleted = repo.deleteMany(listOf(id))
        assertTrue(dao.images.isEmpty())
        repo.restoreMany(deleted)
        assertEquals(listOf("one", "two"), dao.imagesOfNote(id).map { it.text })
    }

    /** An image picked for a note deleted meanwhile isn't attached (and its file is cleaned up later). */
    @Test
    fun attachingToADeletedNote_doesNothing() = runBlocking {
        assertFalse(repo.attachImage(99, "note-x.webp", "xx", "text"))
        assertTrue(dao.images.isEmpty())
    }

    @Test
    fun attachingBlankText_storesNull_andScreenshotsCantTakeAnAttachedImage() = runBlocking {
        val id = dao.insert(Note(text = "Sky", createdAt = 1, type = NoteType.TEXT))
        repo.attachImage(id, "note-2.webp", "cd34", "   ")
        assertEquals(null, dao.notes.getValue(id).imageText)
        assertEquals("Sky", dao.notes.getValue(id).searchableText)
        val shot = repo.addScreenshot("shot-1.webp", "ef56", "OTP 4821", createdAt = 5, sourceApp = null)
        repo.attachImage(shot.id, "note-3.webp", "aa", "other")
        assertEquals("shot-1.webp", dao.notes.getValue(shot.id).imageFile)
        assertFalse(dao.notes.getValue(shot.id).hasAttachedImage)
    }

    @Test
    fun emptyingAScreenshotsText_keepsTheNote() = runBlocking {
        val note = repo.addScreenshot("shot-1.webp", "ab12", "some text", createdAt = 5, sourceApp = null)
        assertEquals(NoteRepository.EditResult.SAVED, repo.saveEdit(note, "   "))
        assertEquals("", dao.notes.getValue(note.id).text)
        assertEquals("shot-1.webp", dao.notes.getValue(note.id).imageFile)
    }

    @Test
    fun screenshotWithNoTextFound_openAndClose_changesNothing() = runBlocking {
        val note = repo.addScreenshot("shot-1.webp", "ab12", "", createdAt = 5, sourceApp = null)
        assertEquals(NoteRepository.EditResult.UNCHANGED, repo.saveEdit(note, ""))
        assertEquals(null, dao.notes.getValue(note.id).editedAt)
    }

    @Test
    fun emptyingATextNote_stillDeletesIt() = runBlocking {
        val note = repo.addText("milk")!!
        assertEquals(NoteRepository.EditResult.DELETED, repo.saveEdit(note, ""))
        assertTrue(dao.notes.isEmpty())
    }
}
