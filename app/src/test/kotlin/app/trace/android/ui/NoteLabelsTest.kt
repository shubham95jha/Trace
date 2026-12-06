package app.trace.android.ui

import app.trace.android.data.Note
import app.trace.android.data.NoteType
import org.junit.Assert.assertEquals
import org.junit.Test

class NoteLabelsTest {

    private fun conversation(language: String?) =
        Note(text = "x", createdAt = 0, type = NoteType.CONVERSATION, audioDurationMs = 49_000, language = language)

    @Test
    fun englishRecordingsAreCalledEnglishMeeting() {
        // Found on the Pixel (#107): the title said "English meeting", the list card "Conversation 0:49".
        assertEquals("English meeting", conversationName(conversation("en")))
        assertEquals("Conversation", conversationName(conversation("hi")))
        assertEquals("Conversation", conversationName(conversation(null))) // from before the choice existed
    }
}
