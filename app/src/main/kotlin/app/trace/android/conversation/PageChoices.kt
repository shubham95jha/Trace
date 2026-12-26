package app.trace.android.conversation

import android.content.Context

/** Small choices of the conversation page, kept in Trace's private preferences (decisions 913, 914). */
class PageChoices(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("conversation_page", Context.MODE_PRIVATE)

    /** Hindi conversations open in Roman letters: the last choice you made with the button. */
    var roman: Boolean
        get() = prefs.getBoolean(ROMAN, false)
        set(value) = prefs.edit().putBoolean(ROMAN, value).apply()

    /** Where in the recording you chose to begin correcting ("Correct from here on"); 0 = at the start. */
    fun correctFrom(noteId: Long): Long = prefs.getLong(FROM + noteId, 0)

    fun setCorrectFrom(noteId: Long, ms: Long) {
        prefs.edit().apply { if (ms > 0) putLong(FROM + noteId, ms) else remove(FROM + noteId) }.apply()
    }

    private companion object {
        const val ROMAN = "roman"
        const val FROM = "correct_from_"
    }
}
