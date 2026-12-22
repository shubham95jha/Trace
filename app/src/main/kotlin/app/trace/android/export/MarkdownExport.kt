package app.trace.android.export

import app.trace.android.checklist.Checklist
import app.trace.android.data.Note
import app.trace.android.data.NoteImage
import app.trace.android.data.Task
import app.trace.android.data.ownTitle
import app.trace.android.data.NoteType
import app.trace.android.data.hasAttachedImage
import app.trace.android.ui.conversationName
import app.trace.android.voice.formatDuration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Turns notes into one Markdown document. Pure function: no files, no
 * database, no Android. The notes screen writes the result to the file the
 * user picked.
 *
 * `object` = a class with exactly one instance, created on first use.
 * Called as MarkdownExport.render(...), like a Java class with static methods.
 *
 * Output, oldest note first:
 *
 *     # Trace notes
 *
 *     Exported 2026-12-04 10:15 (UTC+05:30) · 3 notes, oldest first.
 *
 *     ---
 *
 *     ## 2026-12-01 09:12
 *
 *     First line of a note
 *     second line
 *
 *     ---
 *
 *     ## 2026-12-04 10:15 · edited 2026-12-04 11:02
 *     ...
 */
object MarkdownExport {

    // Year-first numeric dates: unambiguous in every country and they sort correctly.
    private val dateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val utcOffset = DateTimeFormatter.ofPattern("xxx") // "+05:30"

    /**
     * [images]: each text note's attached images in order (database version 14, decision 624), by note id.
     * A note missing there that still has an image the old way is written from its own columns.
     */
    fun render(
        notes: List<Note>,
        exportedAt: ZonedDateTime,
        images: Map<Long, List<NoteImage>> = emptyMap(),
        tasks: List<Task> = emptyList(),
    ): String = buildString {
        // buildString { } hands us a StringBuilder (as `this`) and returns its
        // text at the end, so appendLine(...) here means this.appendLine(...).
        val count = if (notes.size == 1) "1 note" else "${notes.size} notes"
        appendLine("# Trace notes")
        appendLine()
        appendLine("Exported ${exportedAt.format(dateTime)} (UTC${exportedAt.format(utcOffset)}) · $count, oldest first.")

        for (note in notes) {
            // Blank line before "---" matters: directly under a line of text,
            // Markdown would read "---" as "make the line above a heading".
            appendLine()
            appendLine("---")
            appendLine()
            append("## ").append(format(note.createdAt, exportedAt.zone))
            // `?.let { }` runs the block only if editedAt is not null;
            // inside, `it` is the (non-null) value.
            note.editedAt?.let { append(" · edited ").append(format(it, exportedAt.zone)) }
            // Voice notes: say so, with the length. The audio itself isn't exported
            // (a Markdown file can't hold it); the encrypted backup will carry it.
            if (note.type == NoteType.VOICE) append(" · voice note ").append(formatDuration(note.audioDurationMs ?: 0))
            // An English recording is "English meeting" here too, as on its card and in Share (#107, #191).
            if (note.type == NoteType.CONVERSATION) {
                val name = conversationName(note).takeUnless { it == "Conversation" } ?: "conversation"
                append(" · ").append(name).append(' ').append(formatDuration(note.audioDurationMs ?: 0))
            }
            // Screenshots: the recognised text only; the image stays in Trace (and its encrypted backup).
            if (note.type == NoteType.SCREENSHOT) append(" · screenshot").append(note.sourceApp?.let { " from $it" } ?: "")
            appendLine()
            appendLine()
            // A title of your own (decision 621), in bold above the text, as a title line.
            note.ownTitle?.let {
                appendLine("**${it.replace("*", "\\*")}**")
                appendLine()
            }
            // A conversation's English summary, above its transcript (DECISIONS.md #115).
            val summary = note.summary
            if (note.type == NoteType.CONVERSATION && !note.transcriptPending && !summary.isNullOrBlank()) {
                appendLine("**Summary** (written on the phone by Gemma):")
                appendLine()
                appendLine(keepLineBreaks(summary))
                appendLine()
                appendLine("**Transcript:**")
                appendLine()
            }
            // A screenshot's title and key details by Gemma (decision 376), above the text read in it.
            if (note.type == NoteType.SCREENSHOT && !summary.isNullOrBlank()) {
                if (note.title == null) appendLine("**Gemma's title:** ${summary.lineSequence().first().trim()}")
                summary.lines().drop(1).map { it.trim() }.filter { it.startsWith("- ") }.forEach { appendLine(it) }
                appendLine()
                appendLine("**Text in the image:**")
                appendLine()
            }
            appendLine(
                when {
                    note.transcriptPending -> "_(transcript not ready yet)_"
                    note.type == NoteType.SCREENSHOT && note.text.isBlank() -> "_(no text found in the image)_"
                    // "[ ] milk" lines become "- [ ] milk", a checklist in Markdown apps (decision 334).
                    else -> keepLineBreaks(Checklist.toMarkdown(note.text))
                },
            )
            // Images attached to a text note (decisions 370, 624): each named, and the text read in it under its
            // own label, apart from what was typed. The pictures stay in Trace and its encrypted backup.
            val attached = images[note.id].orEmpty().map { it.file to it.text }.ifEmpty {
                if (note.hasAttachedImage) listOf(note.imageFile!! to note.imageText) else emptyList()
            }
            attached.forEachIndexed { i, (file, imageText) ->
                val which = if (attached.size > 1) " ${i + 1}" else ""
                appendLine()
                appendLine("_Attached image$which: $file (kept in Trace and its encrypted backup)._")
                if (!imageText.isNullOrBlank()) {
                    appendLine()
                    appendLine("**Text in the image$which** (read on the phone):")
                    appendLine()
                    appendLine(keepLineBreaks(imageText))
                }
            }
        }
        appendTasks(tasks, exportedAt.zone)
    }

    /**
     * Tasks (decision 673), after the notes: open ones first, then done ones, each a Markdown checklist line with
     * its day, its reminder, or when it was done. Nothing when there are no tasks.
     */
    private fun StringBuilder.appendTasks(tasks: List<Task>, zone: ZoneId) {
        if (tasks.isEmpty()) return
        appendLine()
        appendLine("---")
        appendLine()
        appendLine("## Tasks")
        appendLine()
        for (task in tasks.sortedWith(compareBy<Task> { it.done }.thenBy { it.dueDay ?: "9999" }.thenBy { it.createdAt })) {
            val details = buildList {
                task.dueDay?.let { add("due $it") }
                if (!task.done) task.remindAt?.let { add("⏰ " + format(it, zone)) }
                if (task.done) task.doneAt?.let { add("done " + format(it, zone)) }
            }
            append("- [").append(if (task.done) "x" else " ").append("] ").append(task.title.replace("\n", " "))
            if (details.isNotEmpty()) append(" (").append(details.joinToString(", ")).append(")")
            appendLine()
        }
    }

    private fun format(epochMillis: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone).format(dateTime)

    /**
     * In Markdown, lines that follow each other directly are joined into one
     * paragraph: a shopping list typed line by line would show up as
     * "milk eggs atta". Two spaces at the end of a line keep the line break.
     * They're invisible in a text editor and change nothing else.
     */
    private fun keepLineBreaks(text: String): String {
        val lines = text.lines() // also turns Windows "\r\n" line ends into plain lines
        return lines.mapIndexed { index, line ->
            val next = lines.getOrNull(index + 1)
            // A checklist item is its own line already; two spaces would add a stray line break inside it.
            if (line.isNotBlank() && next != null && next.isNotBlank() && !Checklist.isMarkdownItem(line)) "$line  " else line
        }.joinToString("\n")
    }
}
