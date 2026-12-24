package app.trace.speech

import java.io.Closeable
import java.io.File

/** What the app uses of [ConversationTranscriber]. An interface, so tests of the queue run without the models. */
interface ConversationEngine : Closeable {
    val language: ConversationLanguage

    /**
     * Transcribes [wav]. [me] = your enrolled voiceprint (null: nobody is "Me").
     * [onProgress] gets 0..1. Cancelling the coroutine stops after the current piece.
     *
     * [keep]: a private file for the windows finished so far. If it holds some of this same recording from an
     * interrupted run, this one goes on after them (decision 860). The caller deletes it once the transcript is saved.
     *
     * [pause] is called between pieces. While it waits, so does the transcription, with nothing lost (decision 861).
     */
    suspend fun transcribe(
        wav: File,
        me: FloatArray?,
        keep: File? = null,
        pause: suspend () -> Unit = {},
        onProgress: (Float) -> Unit = {},
    ): ConversationTranscript

    /**
     * One voiceprint per speaker of a finished transcript (decision 395), for "Sounds like …?":
     * [lines] = (start s, end s, speaker) as shown, after your corrections. "Me" and "?" are skipped.
     * Uses this engine's already loaded voiceprint model.
     */
    suspend fun speakerPrints(wav: File, lines: List<Triple<Double, Double, Int>>): Map<Int, FloatArray>
}
