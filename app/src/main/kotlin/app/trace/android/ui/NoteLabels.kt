package app.trace.android.ui

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.voice.formatDuration

/**
 * The words the list shows for a note. Text notes show their text; voice
 * notes show their transcript, or a placeholder while it isn't ready yet.
 */
fun cardText(note: Note): String = if (note.transcriptPending) "Transcript pending…" else note.text

/** The small line under a note: "Voice 0:42 · 5 Dec 2026, 10:15 · edited". */
fun cardDetails(note: Note): String = buildList {
    if (note.type == NoteType.VOICE) add("Voice ${formatDuration(note.audioDurationMs ?: 0)}")
    if (note.type == NoteType.CONVERSATION) add("Conversation ${formatDuration(note.audioDurationMs ?: 0)}")
    add(formatDateTime(note.createdAt))
    if (note.editedAt != null) add("edited")
}.joinToString(" · ")
