package app.trace.android.conversation

import app.trace.android.data.ConversationSegment
import app.trace.speech.LabelledSegment
import app.trace.speech.HindiText
import app.trace.speech.Romanizer
import app.trace.speech.SpeakerLabels
import kotlin.math.roundToLong

/**
 * Pure text rules for conversations (no Android: ConversationTextTest).
 */
object ConversationText {

    /** Note text when the recording held no speech the model could write. */
    const val NO_SPEECH = "(No speech heard in this conversation)"
    const val FAILED_PREFIX = "(Couldn't transcribe this conversation:"

    /**
     * The note's text: the whole conversation, one line per turn, in Roman
     * letters (you search with an English keyboard), e.g.
     *
     *     [0:05] Me: kal meeting hai
     *     [0:09] Speaker 1: theek hai
     *
     * Keyword search, the list card and the Markdown export all read this.
     */
    fun noteText(segments: List<ConversationSegment>): String =
        if (segments.isEmpty()) NO_SPEECH
        else segments.joinToString("\n") { "[${clock(it.startMs)}] ${SpeakerLabels.name(it.speaker)}: ${Romanizer.romanize(HindiText.format(it.text))}" }

    /**
     * What the conversation screen shows for one turn: the tidied text
     * ([HindiText.format]: sentence breaks, digits for times and money), or with
     * [exact] the model's own words as stored, one piece per line. [roman]:
     * in Roman letters instead of Devanagari.
     */
    fun displayText(stored: String, roman: Boolean, exact: Boolean): String {
        val text = if (exact) stored else HindiText.format(stored)
        return if (roman) Romanizer.romanize(text) else text
    }

    /** The transcriber's result (seconds) as rows for the database (milliseconds). */
    fun toRows(segments: List<LabelledSegment>): List<ConversationSegment> = segments.map {
        ConversationSegment(
            noteId = 0, // filled in when stored
            startMs = (it.start * 1000).roundToLong(),
            endMs = (it.end * 1000).roundToLong(),
            speaker = it.speaker,
            text = it.text,
        )
    }

    /** 65_000 -> "1:05", 3_725_000 -> "1:02:05": where in the recording a turn starts. */
    fun clock(ms: Long): String {
        val total = ms.coerceAtLeast(0) / 1000
        val h = total / 3600
        val m = total % 3600 / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /** The segment playing at [positionMs], for highlighting while the recording plays. */
    fun segmentAt(segments: List<ConversationSegment>, positionMs: Long): ConversationSegment? =
        segments.lastOrNull { it.startMs <= positionMs }?.takeIf { positionMs <= it.endMs + 1_500 }

    /** "3 speakers" / "Me and 1 other" for the conversation's header. */
    fun speakersLine(segments: List<ConversationSegment>): String {
        val speakers = segments.map { it.speaker }.filter { it != SpeakerLabels.UNKNOWN }.toSet()
        val others = speakers.count { it != SpeakerLabels.ME }
        return when {
            speakers.isEmpty() -> "No speakers"
            SpeakerLabels.ME in speakers -> if (others == 1) "Me and 1 other" else "Me and $others others"
            else -> if (others == 1) "1 speaker" else "$others speakers"
        }
    }
}

/**
 * The hook for an English summary of each conversation (DECISIONS.md #68).
 *
 * A summary needs an on-device LLM (Gemma, DECISIONS.md #53), which isn't in
 * Trace yet, so the only implementation is [NoSummary]. When the LLM arrives:
 * implement this in the `:ai` module, pass it to ConversationQueue instead of
 * NoSummary, and give the result a home (a `summary` column, which is a schema
 * change: the next free database version).
 */
fun interface ConversationSummarizer {
    /** An English summary of [segments], or null if none can be made. */
    suspend fun summarize(segments: List<ConversationSegment>): String?
}

/** No LLM yet: no summary. */
object NoSummary : ConversationSummarizer {
    override suspend fun summarize(segments: List<ConversationSegment>): String? = null
}
