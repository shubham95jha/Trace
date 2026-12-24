package app.trace.speech

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One recognised piece of speech, with the speaker as its own window numbered them (null: nobody known). */
internal data class Piece(
    val start: Double,
    val end: Double,
    val speaker: WindowSpeaker?,
    val text: String,
    val scores: List<Float>? = null,
)

/** Everything one 10-minute window gives. Nothing else is carried from window to window, so this is all [KeptWindows] keeps. */
internal class WindowResult(
    val pieces: List<Piece>,
    /** One voiceprint per window-speaker. The order matters: linking goes through them in it. */
    val prints: Map<WindowSpeaker, FloatArray>,
    val firstHeard: Map<WindowSpeaker, Double>,
)

/**
 * The part of [ConversationTranscriber] around its models: goes through the windows, starts after the ones [kept] from
 * an interrupted run, keeps each new one as soon as it's done, and links the speakers of all of them at the end
 * (decision 860). Separate, so a test can run it with a made-up [window] instead of the models.
 */
internal suspend fun transcribeWindows(
    windows: Int,
    kept: KeptWindows?,
    me: FloatArray?,
    window: suspend (Int) -> WindowResult,
): List<LabelledSegment> {
    val results = kept?.load().orEmpty().take(windows).toMutableList()
    for (w in results.size until windows) {
        currentCoroutineContext().ensureActive()
        val result = window(w)
        kept?.add(w, result)
        results += result
    }
    return linkWindows(results, me)
}

/** Joins the windows' speakers into the conversation's speakers, and the pieces into its lines. */
internal fun linkWindows(results: List<WindowResult>, me: FloatArray?): List<LabelledSegment> {
    val prints = linkedMapOf<WindowSpeaker, FloatArray>()
    val firstHeard = hashMapOf<WindowSpeaker, Double>()
    for (r in results) {
        prints += r.prints
        firstHeard += r.firstHeard
    }
    val labels = SpeakerLabels.link(prints, firstHeard, me, knownDifferent = ConversationTranscriber::separatedByDiarization)
    val labelled = results.flatMap { it.pieces }
        .map { LabelledSegment(it.start, it.end, it.speaker?.let(labels::get) ?: SpeakerLabels.UNKNOWN, it.text, it.scores) }
    // Each final speaker's typical voiceprint, for folding the tiny ones into the main ones.
    val speakerPrints = prints.entries
        .groupBy({ labels.getValue(it.key) }, { it.value })
        .mapValues { (_, list) -> SpeakerLabels.centroid(list) }
    return SpeakerLabels.merge(SpeakerLabels.foldMinor(labelled, speakerPrints))
}
