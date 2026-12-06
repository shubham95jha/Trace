package app.trace.speech

/**
 * Which speech model writes a conversation's words. Chosen by a button before
 * recording or importing, never guessed from the audio (DECISIONS.md #6, #145).
 *
 *  - [HINDI] "Hindi conversation": IndicConformer, Devanagari (family talk, almost
 *    all Hindi). The default, and what every conversation recorded before the
 *    choice existed is.
 *  - [ENGLISH] "English meeting": Hinglish Swift (Whisper), Roman letters with
 *    punctuation (office talk, meetings, talking to yourself in English). It
 *    copes with some Hindi mixed in; IndicConformer can't write English at all.
 *
 * Speaker labels, "Me" and the summary work the same for both.
 *
 * [code] is what the database and file names store: short, and never renamed.
 */
enum class ConversationLanguage(val code: String, val label: String) {
    HINDI("hi", "Hindi conversation"),
    ENGLISH("en", "English meeting");

    companion object {
        /** null (conversations from before the choice existed) and unknown codes are Hindi. */
        fun fromCode(code: String?): ConversationLanguage = entries.firstOrNull { it.code == code } ?: HINDI
    }
}
