package app.trace.android.conversation

import app.trace.ai.summary.SummaryTurn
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
        else segments.joinToString("\n") { "[${clock(it.startMs)}] ${SpeakerLabels.name(speakerOf(it))}: ${romanLine(it)}" }

    /** Who said it as shown: your "Who said this?" choice, else the model's label (decision 174). */
    fun speakerOf(s: ConversationSegment): Int = s.correctedSpeaker ?: s.speaker

    /**
     * One turn in Roman letters as you'd read it: your correction if there is
     * one (decision 161), else the tidied model text romanized. This is also
     * what the "Correct" box starts with.
     */
    fun romanLine(s: ConversationSegment): String = s.correctedText ?: Romanizer.romanize(HindiText.format(s.text))

    /**
     * What the conversation screen shows for one turn: with [exact], the
     * model's own words (what it heard); otherwise a correction if there is one
     * (always Roman: that's how you type), else [displayText].
     */
    fun lineText(s: ConversationSegment, roman: Boolean, exact: Boolean): String =
        if (!exact && s.correctedText != null) s.correctedText else displayText(s.text, roman = roman, exact = exact)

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

    /** "3 speakers" / "Me and 1 other" / "Only me" for the conversation's header (#107). */
    fun speakersLine(segments: List<ConversationSegment>): String {
        val speakers = segments.map { speakerOf(it) }.filter { it != SpeakerLabels.UNKNOWN }.toSet()
        val others = speakers.count { it != SpeakerLabels.ME }
        return when {
            speakers.isEmpty() -> "No speakers"
            SpeakerLabels.ME in speakers -> when (others) {
                0 -> "Only me"
                1 -> "Me and 1 other"
                else -> "Me and $others others"
            }
            else -> if (others == 1) "1 speaker" else "$others speakers"
        }
    }
}

/**
 * Writes an English summary of a conversation (the hook from DECISIONS.md #65,
 * filled in #111). The real one is ai/GemmaSummarizer.kt: Gemma 4 E2B through
 * the `:ai` module's ConversationSummaryWriter (chunk, then merge). Stored in
 * the note's `summary` column (database version 6).
 */
interface ConversationSummarizer {
    /** Whether a summary can be written right now (the Gemma model is imported). */
    fun isAvailable(): Boolean

    /**
     * An English summary of [segments], or null if none could be made (the model
     * is missing or failed; tried again at the next start). [onProgress] 0..1.
     */
    suspend fun summarize(segments: List<ConversationSegment>, onProgress: (Float) -> Unit = {}): String?
}

/** No model: no summary (tests, and an app built without AI). */
object NoSummary : ConversationSummarizer {
    override fun isAvailable() = false
    override suspend fun summarize(segments: List<ConversationSegment>, onProgress: (Float) -> Unit): String? = null
}

/** Pure text rules for summaries and sharing (no Android: ConversationTextTest). */
object ConversationSummaryText {

    /**
     * What Gemma reads: one turn per segment, speaker by name, the tidied
     * Devanagari text ([HindiText.format]). Devanagari, not the Roman letters of
     * the note's text: romanising loses information (DECISIONS.md #113).
     * An unrecognised speaker ("?") becomes "Someone".
     */
    fun turns(segments: List<ConversationSegment>): List<SummaryTurn> = segments.map {
        SummaryTurn(
            speaker = if (ConversationText.speakerOf(it) == SpeakerLabels.UNKNOWN) "Someone" else SpeakerLabels.name(ConversationText.speakerOf(it)),
            // A corrected line (decision 161) is in Roman letters; Gemma reads it as it is.
            text = it.correctedText ?: HindiText.format(it.text),
        )
    }

    /**
     * The text handed to another app by Share (DECISIONS.md #117): a heading,
     * the summary when there is one, then the transcript in the script the
     * screen is showing ([roman], [exact] as on screen), one turn per line.
     * Cut at [MAX_SHARE_CHARS] (Android can't pass more through an Intent).
     */
    fun shareText(
        segments: List<ConversationSegment>,
        summary: String?,
        heading: String,
        fallbackText: String,
        roman: Boolean,
        exact: Boolean,
    ): String {
        val text = buildString {
            append(heading).append("\n\n")
            if (!summary.isNullOrBlank()) {
                append("Summary (English, written on my phone by Gemma):\n").append(summary).append("\n\n")
                append("Transcript (speech recognition, may contain mistakes):\n")
            }
            if (segments.isEmpty()) {
                append(fallbackText)
            } else {
                segments.forEach {
                    append('[').append(ConversationText.clock(it.startMs)).append("] ")
                    append(SpeakerLabels.name(ConversationText.speakerOf(it))).append(": ")
                    append(ConversationText.lineText(it, roman = roman, exact = exact).replace('\n', ' '))
                    append('\n')
                }
            }
        }.trimEnd()
        return cutForSharing(text)
    }

    /**
     * An Intent's extras travel through a ~1 MB buffer shared by everything in
     * flight; a bigger text crashes the share with TransactionTooLargeException.
     * 200,000 characters (~400 KB) is about 3 hours of talk.
     */
    const val MAX_SHARE_CHARS = 200_000

    fun cutForSharing(text: String): String =
        if (text.length <= MAX_SHARE_CHARS) text
        else text.take(MAX_SHARE_CHARS).substringBeforeLast('\n') + "\n\n(Cut here: too long to share at once.)"
}
