package app.trace.android.ui

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.voice.formatDuration
import app.trace.speech.ConversationLanguage

/**
 * The words the list shows for a note. Text notes show their text; voice
 * notes show their transcript, or a placeholder while it isn't ready yet.
 */
fun cardText(note: Note): String = when {
    note.transcriptPending -> "Transcript pending…"
    note.type == NoteType.SCREENSHOT && note.text.isBlank() -> "No text found in this image"
    else -> note.text
}

/** A conversation's English summary for its card, or null (none yet, nothing to summarise, other kinds of note). */
fun cardSummary(note: Note): String? =
    note.summary?.takeIf { it.isNotBlank() && note.type == NoteType.CONVERSATION && !note.transcriptPending }

/** The small line under a note: "Voice 0:42 · 5 Dec 2026, 10:15 · edited", "Screenshot · Chrome · …". */
fun cardDetails(note: Note): String = buildList {
    if (note.type == NoteType.VOICE) add("Voice ${formatDuration(note.audioDurationMs ?: 0)}")
    if (note.type == NoteType.CONVERSATION) add("${conversationName(note)} ${formatDuration(note.audioDurationMs ?: 0)}")
    if (note.type == NoteType.SCREENSHOT) add(note.sourceApp?.let { "Screenshot · $it" } ?: "Screenshot")
    add(formatDateTime(note.createdAt))
    if (note.editedAt != null) add("edited")
}.joinToString(" · ")

/**
 * What a conversation is called in the list, its title bar and its share heading:
 * "English meeting" for English recordings, plain "Conversation" for Hindi ones and
 * those from before the choice existed (#107).
 */
fun conversationName(note: Note): String =
    if (ConversationLanguage.fromCode(note.language) == ConversationLanguage.ENGLISH) ConversationLanguage.ENGLISH.label
    else "Conversation"
