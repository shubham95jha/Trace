package app.trace.android.data

/**
 * Notes deleted together, with everything the database deleted along with them (a conversation's
 * lines and its correction history): what "Undo" puts back after deleting several notes at once
 * (decision 336). Kept in memory only, for as long as the snackbar offers Undo.
 */
data class DeletedNotes(
    val notes: List<Note>,
    val segments: List<ConversationSegment>,
    val correctionEvents: List<CorrectionEvent>,
    /** Speakers' names and voiceprints, and ★ moments (database version 12, decision 390). */
    val speakers: List<ConversationSpeaker> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    /** Images attached to text notes (database version 14, decision 624). */
    val images: List<NoteImage> = emptyList(),
) {
    val count: Int get() = notes.size
}
