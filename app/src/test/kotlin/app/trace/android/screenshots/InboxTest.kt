package app.trace.android.screenshots

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxTest {

    private val dir: File = Files.createTempDirectory("inbox").toFile()
    private val inbox = Inbox(dir)

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun add(bytes: ByteArray, meta: Inbox.Meta = Inbox.Meta(1, null), known: Set<String> = emptySet()) =
        runBlocking { inbox.add(ByteArrayInputStream(bytes), meta) { it in known } }

    private fun sha(bytes: ByteArray) = ScreenshotRules.hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    @Test
    fun addedImageIsNamedByItsSha256_withItsDetails() {
        val bytes = "png bytes".toByteArray()
        val result = add(bytes, Inbox.Meta(1733450130000, "Chrome"))
        assertEquals(Inbox.AddResult.Added(sha(bytes)), result)
        val entry = inbox.entries().single()
        assertEquals(sha(bytes), entry.hash)
        assertEquals(Inbox.Meta(1733450130000, "Chrome"), entry.meta)
        assertTrue(entry.image.readBytes().contentEquals(bytes))
        assertEquals(setOf("${sha(bytes)}.img", "${sha(bytes)}.meta"), dir.list()!!.toSet()) // no temp file left
    }

    @Test
    fun sameImageTwice_isOneEntry() {
        val bytes = "same".toByteArray()
        add(bytes)
        assertEquals(Inbox.AddResult.Duplicate, add(bytes, Inbox.Meta(99, "Other")))
        assertEquals(1, inbox.count())
        assertEquals(1L, inbox.entries().single().meta.takenAt) // the first one's details are kept
    }

    @Test
    fun imageANoteAlreadyHas_isNotKept() {
        val bytes = "already a note".toByteArray()
        assertEquals(Inbox.AddResult.Duplicate, add(bytes, known = setOf(sha(bytes))))
        assertEquals(0, dir.list()!!.size)
    }

    @Test
    fun differentImagesAreSeparate_oldestFirst() {
        add("b".toByteArray(), Inbox.Meta(20, null))
        add("a".toByteArray(), Inbox.Meta(10, null))
        assertEquals(listOf(10L, 20L), inbox.entries().map { it.meta.takenAt })
    }

    @Test
    fun nonAsciiAppNamesSurvive() {
        add("x".toByteArray(), Inbox.Meta(1, "व्हाट्सऐप"))
        assertEquals("व्हाट्सऐप", inbox.entries().single().meta.sourceApp)
    }

    @Test
    fun removeDeletesBothFiles() {
        add("x".toByteArray())
        inbox.remove(inbox.entries().single())
        assertEquals(0, dir.list()!!.size)
    }

    @Test
    fun leftoversOfACrashAreCleaned_waitingImagesStay() {
        add("keep".toByteArray())
        File(dir, "in-123.part").writeText("cut off")
        File(dir, "abc.meta").writeText("takenAt=1") // its image is gone
        inbox.cleanLeftovers()
        assertEquals(1, inbox.count())
        assertFalse(File(dir, "in-123.part").exists())
        assertFalse(File(dir, "abc.meta").exists())
    }

    @Test
    fun missingMetaFallsBackToTheFileDate() {
        add("x".toByteArray())
        val entry = inbox.entries().single()
        File(dir, "${entry.hash}.meta").delete()
        entry.image.setLastModified(1_700_000_000_000)
        assertEquals(Inbox.Meta(1_700_000_000_000, null), inbox.entries().single().meta)
    }
}
