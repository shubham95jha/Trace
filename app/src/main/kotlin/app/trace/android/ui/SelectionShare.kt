package app.trace.android.ui

import android.content.Context
import app.trace.android.TraceApplication
import app.trace.android.data.Note
import app.trace.android.data.NoteTitle
import app.trace.android.data.NoteType
import app.trace.android.ui.detail.DetailText
import app.trace.android.data.textWithImage
import app.trace.android.voice.formatDuration
import app.trace.speech.ConversationLanguage
import kotlinx.coroutines.flow.first

/**
 * The text Share sends for several ticked notes (decision 642): each note exactly as its own Share
 * would write it (ShareText.noteBody / conversationBody), joined by ShareText.many.
 *
 * A conversation gets its summary and its transcript with your corrections and speakers' names, in the
 * letters the model wrote (Devanagari), as the conversation screen's Share does before you switch it to
 * Roman letters. A conversation still being transcribed has no lines yet: its note text stands in.
 *
 * `suspend`: reading a conversation's lines and names is a database read, done off the main thread.
 */
suspend fun selectionShareText(context: Context, notes: List<Note>): String {
    val conversations = (context.applicationContext as TraceApplication).conversations
    val parts = notes.map { note ->
        if (note.type == NoteType.CONVERSATION) {
            ShareText.conversationBody(
                segments = conversations.observeSegments(note.id).first(),
                summary = note.summary,
                language = ConversationLanguage.fromCode(note.language),
                recordedAt = formatDateTime(note.createdAt),
                length = formatDuration(note.audioDurationMs ?: 0),
                roman = false,
                fallbackText = note.text,
                names = conversations.namesOf(note.id),
            )
        } else {
            noteShareBody(note)
        }
    }
    return ShareText.many(parts)
}

/** One note that isn't a conversation, as it's shared with others. */
internal fun noteShareBody(note: Note): String = ShareText.noteBody(
    // An attached image's text too, so an image-only note isn't blank. Without the title, which has its own line.
    text = note.copy(title = null).textWithImage,
    title = NoteTitle.clean(note.title) ?: DetailText.screenshotTitle(note), // decision 621
    type = note.type,
    createdAt = formatDateTime(note.createdAt),
    editedAt = note.editedAt?.let(::formatDateTime),
    sourceApp = note.sourceApp,
)
