package app.trace.android.ui

import app.trace.android.conversation.ConversationSummaryText
import app.trace.android.conversation.ConversationText
import app.trace.android.data.ConversationSegment
import app.trace.android.data.NoteType
import app.trace.speech.ConversationLanguage
import app.trace.speech.SpeakerLabels

/**
 * What Share hands to another app (DECISIONS.md #116, #117, #210–#214): a short
 * English "Context:" block first, so the AI app you share with (Claude, ChatGPT…)
 * knows what it is reading without you explaining; then the content; then an
 * empty "Ask:" line, where the cursor usually lands, for your question.
 *
 * Pure Kotlin (dates come in already formatted): tested in ShareTextTest.
 */
object ShareText {

    /** The last line: type your question after it. */
    const val ASK_LINE = "Ask:"

    /**
     * A conversation: context, the summary (if any), the transcript with your
     * corrections and corrected speakers (always: decision 211), in Roman letters
     * when [roman] (the screen's toggle), else as the model wrote it (Devanagari).
     *
     * [recordedAt] e.g. "5 Dec 2026, 10:15"; [length] e.g. "42:10".
     */
    fun conversation(
        segments: List<ConversationSegment>,
        summary: String?,
        language: ConversationLanguage,
        recordedAt: String,
        length: String,
        roman: Boolean,
        fallbackText: String,
        names: Map<Int, String> = emptyMap(),
    ): String = withAskLine(conversationBody(segments, summary, language, recordedAt, length, roman, fallbackText, names))

    /** [conversation] without the "Ask:" line: one part of [many]. */
    fun conversationBody(
        segments: List<ConversationSegment>,
        summary: String?,
        language: ConversationLanguage,
        recordedAt: String,
        length: String,
        roman: Boolean,
        fallbackText: String,
        names: Map<Int, String> = emptyMap(),
    ): String {
        val english = language == ConversationLanguage.ENGLISH
        val speakers = segments.map { ConversationText.speakerOf(it) }.toSet()
        // Speakers you named (decision 393) are shown by name; only unnamed ones need the "Speaker 1" line.
        val others = speakers.any { it != SpeakerLabels.ME && it != SpeakerLabels.UNKNOWN && it !in names }
        val unsure = SpeakerLabels.UNKNOWN in speakers
        val corrected = segments.count { it.correctedText != null }
        val hasSummary = !summary.isNullOrBlank()

        val context = buildList {
            add(
                "Context: a recording of a real conversation, made on my phone " +
                    (if (english) "(an English meeting)" else "(Hindi/Hinglish, maybe with some English)") +
                    " and transcribed on the phone by offline speech recognition (my notes app, Trace). " +
                    "Recorded $recordedAt, $length long. Speakers: ${ConversationText.speakersLine(segments)}.",
            )
            add(
                buildString {
                    append("\"Me\" is me, the person sharing this.")
                    if (others) append(" \"Speaker 1\", \"Speaker 2\"… are the other people (their names aren't known to the app).")
                    if (unsure) append(" \"?\" means the app wasn't sure who spoke.")
                },
            )
            add(
                buildString {
                    append("The transcript has speech-recognition mistakes (wrong or missing words, sometimes the wrong speaker)")
                    append(if (corrected > 0) "; I corrected ${if (corrected == 1) "1 line" else "$corrected lines"} by hand." else ".")
                    if (!english) append(if (roman) " Hindi is written in Roman letters." else " Hindi is in Devanagari; corrected lines are in Roman letters.")
                },
            )
            if (hasSummary) add("The summary was written on my phone by a small AI model (Gemma 4 E2B) and can be wrong; the transcript is the source.")
        }

        val body = buildString {
            context.forEach { append(it).append('\n') }
            append('\n')
            if (hasSummary) append("Summary:\n").append(summary).append("\n\nTranscript:\n")
            if (segments.isEmpty()) {
                append(fallbackText)
            } else {
                segments.forEach {
                    append('[').append(ConversationText.clock(it.startMs)).append("] ")
                    append(ConversationText.speakerName(ConversationText.speakerOf(it), names)).append(": ")
                    // exact = false: your corrections, never the raw model text.
                    append(ConversationText.lineText(it, roman = roman, exact = false).replace('\n', ' '))
                    append('\n')
                }
            }
        }.trimEnd()
        return body
    }

    /**
     * A note: a one- or two-line context ([createdAt]/[editedAt] formatted;
     * what kind of note, so the AI knows a voice note may have recognition
     * mistakes and a screenshot's text came from OCR), then [text].
     */
    fun note(text: String, type: NoteType, createdAt: String, editedAt: String?, sourceApp: String?, title: String? = null): String =
        withAskLine(noteBody(text, type, createdAt, editedAt, sourceApp, title))

    /** [note] without the "Ask:" line: one part of [many]. */
    fun noteBody(text: String, type: NoteType, createdAt: String, editedAt: String?, sourceApp: String?, title: String? = null): String {
        val context = buildString {
            append("Context: a note from my personal notes app (Trace), written $createdAt")
            if (editedAt != null) append(", edited $editedAt")
            append('.')
            when (type) {
                NoteType.VOICE -> append(" I dictated it; offline speech recognition wrote it down, so some words may be wrong.")
                NoteType.SCREENSHOT -> append(
                    " It's the text read (OCR) from a screenshot" + (sourceApp?.let { " taken in $it" } ?: "") +
                        ", so the layout is lost and some characters may be wrong.",
                )
                else -> Unit
            }
        }
        // A title of its own goes on a line above the text (decision 621), as "Title: …" so it reads as one.
        val heading = title?.trim()?.takeIf { it.isNotEmpty() }?.let { "Title: $it\n\n" }.orEmpty()
        return "$context\n\n$heading${text.trim()}"
    }

    /** Line between two notes in [many]. */
    const val SEPARATOR = "\n\n-----\n\n"

    /**
     * Several ticked notes shared together (decision 642): one line saying how many there are, then each
     * note's own share text ([noteBody], [conversationBody]: its own context lines, then its content),
     * in the order given (the list's order), separated by a dashed line, then one empty "Ask:" line.
     * One note alone is shared exactly as its own Share would.
     * If the whole is too long for an Intent, the end is cut (the last notes), never the "Ask:" line.
     */
    fun many(parts: List<String>): String {
        if (parts.size == 1) return withAskLine(parts.single())
        val head = "Context: ${parts.size} notes from my personal notes app (Trace), shared together. " +
            "Each starts with its own short context."
        return withAskLine(head + SEPARATOR + parts.joinToString(SEPARATOR))
    }

    /** [body], cut to fit an Intent if needed, then the empty "Ask:" line (never cut off). */
    private fun withAskLine(body: String): String =
        ConversationSummaryText.cutForSharing(body, ConversationSummaryText.MAX_SHARE_CHARS - 100) + "\n\n" + ASK_LINE + " "
}
