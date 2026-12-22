package app.trace.android.export

import app.trace.android.data.Note
import app.trace.android.data.NoteImage
import app.trace.android.data.NoteType
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownExportTest {
    private val exportedAt = ZonedDateTime.of(2026, 12, 5, 10, 0, 0, 0, ZoneOffset.ofHoursMinutes(5, 30))
    private val at = exportedAt.toInstant().toEpochMilli()

    @Test
    fun voiceNotesAreMarkedWithTheirLength() {
        val note = Note(id = 1, text = "kal meeting hai", createdAt = at, type = NoteType.VOICE, audioFile = "voice-1.wav", audioDurationMs = 42_000)
        val md = MarkdownExport.render(listOf(note), exportedAt)
        assertTrue(md, md.contains("## 2026-12-05 10:00 · voice note 0:42\n\nkal meeting hai\n"))
    }

    @Test
    fun pendingTranscriptsSaySo() {
        val note = Note(id = 1, text = "", createdAt = at, type = NoteType.VOICE, audioDurationMs = 5_000, transcriptPending = true)
        val md = MarkdownExport.render(listOf(note), exportedAt)
        assertTrue(md, md.contains("_(transcript not ready yet)_"))
    }

    @Test
    fun screenshotsSaySoWithTheirAppAndText() {
        val note = Note(id = 1, text = "OTP 4821", createdAt = at, type = NoteType.SCREENSHOT, imageFile = "shot.webp", sourceApp = "Chrome")
        val md = MarkdownExport.render(listOf(note), exportedAt)
        assertTrue(md, md.contains("## 2026-12-05 10:00 · screenshot from Chrome\n\nOTP 4821\n"))
    }

    /** Decision 370: the typed text, then the attached image's name and the text read in it, apart. */
    @Test
    fun attachedImageIsNamed_withItsTextApart() {
        val note = Note(
            id = 1, text = "Parking today", createdAt = at, type = NoteType.TEXT,
            imageFile = "note-20261205-100000-ab12cd34.webp", imageHash = "ab12", imageText = "Level B2\nBay 41",
        )
        val md = MarkdownExport.render(listOf(note), exportedAt)
        assertTrue(md, md.contains(
            "## 2026-12-05 10:00\n\nParking today\n\n_Attached image: note-20261205-100000-ab12cd34.webp (kept in Trace and its encrypted backup)._\n\n" +
                "**Text in the image** (read on the phone):\n\nLevel B2  \nBay 41\n",
        ))
    }

    @Test
    fun screenshotsWithoutTextSaySo() {
        val note = Note(id = 1, text = "", createdAt = at, type = NoteType.SCREENSHOT, imageFile = "shot.webp")
        val md = MarkdownExport.render(listOf(note), exportedAt)
        assertTrue(md, md.contains("## 2026-12-05 10:00 · screenshot\n\n_(no text found in the image)_"))
    }

    @Test
    fun conversationsShowTheirSummaryAboveTheTranscript() {
        val note = Note(
            id = 1, text = "[0:05] Me: kal meeting hai.", createdAt = at, type = NoteType.CONVERSATION, audioDurationMs = 65_000,
            summary = "They planned a meeting.\n\n- Tomorrow at 10",
        )
        val md = MarkdownExport.render(listOf(note), exportedAt)
        assertTrue(
            md,
            md.contains(
                "## 2026-12-05 10:00 · conversation 1:05\n\n**Summary** (written on the phone by Gemma):\n\n" +
                    "They planned a meeting.\n\n- Tomorrow at 10\n\n**Transcript:**\n\n[0:05] Me: kal meeting hai.\n",
            ),
        )
        // No summary yet, or nothing to summarise: just the transcript, as before.
        for (summary in listOf(null, "")) {
            val plain = MarkdownExport.render(listOf(note.copy(summary = summary)), exportedAt)
            assertTrue(plain, plain.contains("conversation 1:05\n\n[0:05] Me: kal meeting hai.\n") && "Summary" !in plain)
        }
    }

    /** #191: the recording type (schema v7) reaches the export; Hindi and older conversations read as before. */
    @Test
    fun englishMeetingsAreNamedSo() {
        val note = Note(
            id = 1, text = "[0:00] Me: Let's ship on Monday.", createdAt = at, type = NoteType.CONVERSATION,
            audioDurationMs = 49_000, language = "en",
        )
        val md = MarkdownExport.render(listOf(note), exportedAt)
        assertTrue(md, md.contains("## 2026-12-05 10:00 · English meeting 0:49\n\n[0:00] Me: Let's ship on Monday.\n"))
        for (hindi in listOf(null, "hi")) {
            val plain = MarkdownExport.render(listOf(note.copy(language = hindi)), exportedAt)
            assertTrue(plain, plain.contains("## 2026-12-05 10:00 · conversation 0:49\n"))
        }
    }

    @Test
    fun textNotesAreUnchanged() {
        val md = MarkdownExport.render(listOf(Note(id = 1, text = "milk\neggs", createdAt = at, type = NoteType.TEXT)), exportedAt)
        assertTrue(md, md.contains("## 2026-12-05 10:00\n\nmilk  \neggs\n"))
    }

    /** Decisions 621, 624: the title in bold above the text; each attached image with its own text, numbered. */
    @Test
    fun titleAndSeveralImages_areExportedApartFromTheText() {
        val note = Note(id = 7, text = "Goa bills", createdAt = at, type = NoteType.TEXT, title = "Goa *trip*", imageFile = "a.webp")
        val images = listOf(
            NoteImage(id = 1, noteId = 7, position = 0, file = "a.webp", hash = null, text = "Hotel ₹4,200", addedAt = 1),
            NoteImage(id = 2, noteId = 7, position = 1, file = "b.webp", hash = null, text = null, addedAt = 2),
        )
        val md = MarkdownExport.render(listOf(note), exportedAt, mapOf(7L to images))
        assertTrue(md, md.contains("## 2026-12-05 10:00\n\n**Goa \\*trip\\***\n\nGoa bills\n"))
        assertTrue(md, md.contains("_Attached image 1: a.webp (kept in Trace and its encrypted backup)._\n\n**Text in the image 1** (read on the phone):\n\nHotel ₹4,200"))
        assertTrue(md, md.contains("_Attached image 2: b.webp"))
        assertTrue(md, !md.contains("Text in the image 2"))
    }

    /** Decision 673: tasks after the notes, open first with day and reminder, then done ones with when. */
    @Test
    fun tasksSection_afterTheNotes() {
        val note = Note(id = 1, text = "milk", createdAt = at, type = NoteType.TEXT)
        val tasks = listOf(
            app.trace.android.data.Task(title = "Call bank", done = true, doneAt = at, createdAt = at, updatedAt = at),
            app.trace.android.data.Task(title = "Get drive", dueDay = "2026-12-06", remindAt = at + 3_600_000, createdAt = at, updatedAt = at),
            app.trace.android.data.Task(title = "Someday", createdAt = at + 1, updatedAt = at),
        )
        val md = MarkdownExport.render(listOf(note), exportedAt, tasks = tasks)
        assertTrue(md, md.endsWith(
            "milk\n\n---\n\n## Tasks\n\n- [ ] Get drive (due 2026-12-06, ⏰ 2026-12-05 11:00)\n- [ ] Someday\n" +
                "- [x] Call bank (done 2026-12-05 10:00)\n",
        ))
        assertTrue(!MarkdownExport.render(listOf(note), exportedAt).contains("## Tasks"))
    }
}
