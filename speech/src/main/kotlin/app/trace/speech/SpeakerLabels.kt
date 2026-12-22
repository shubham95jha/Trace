package app.trace.speech

import kotlin.math.sqrt

/**
 * The pure-Kotlin half of speaker labelling: no models, no Android, so every
 * rule here is unit-tested on the PC (SpeakerLabelsTest). The model half is in
 * [ConversationTranscriber].
 *
 * How a conversation gets its labels (DECISIONS.md #60):
 *  1. The recording is handled in windows of 10 minutes. In each window,
 *     sherpa-onnx's speaker diarization says "speaker 0 talks 0:03-0:09,
 *     speaker 1 talks 0:09-0:15, ...". Those numbers only mean something inside
 *     that window: speaker 0 of window 2 may be speaker 1 of window 1.
 *  2. Each window's speaker gets one voiceprint (embedding) from up to 30 s of
 *     their audio. [link] groups voiceprints that point the same way (cosine
 *     similarity), so the same person gets the same label across windows.
 *  3. The group closest to your enrolled voiceprint, if close enough, is "Me".
 *     The others are numbered 1, 2, 3 in the order they are first heard.
 */
object SpeakerLabels {

    /** Speaker number of your own voice (shown as "Me"). */
    const val ME = 0

    /** No speaker could be worked out for this piece (shown as "?"). */
    const val UNKNOWN = -1

    /**
     * Two window-speakers (from different windows) whose voiceprints are at
     * least this similar are the same person. Measured on the PC with the real
     * models on a public 5-voice clip: one voice's 3 s vs its own 9 s scored
     * 0.85; different voices scored 0.10-0.33, except one pair of similar voices
     * at 0.69. Hence 0.6, plus the rule that speakers diarization separated
     * inside one window are never joined. Tune on the phone if people merge or split.
     *
     * Kept at 0.6 when diarization's own threshold was loosened to 0.9 for room
     * audio: that one clusters short, noisy per-segment voiceprints, while these
     * are averages over up to 30 s per window-speaker, which hold up much better
     * in far-field audio. Lowering this would merge the similar-voice pair (0.69)
     * class of mistakes. Lower it only if one person still shows up as several
     * speakers across windows (DECISIONS.md #60).
     */
    const val LINK_THRESHOLD = 0.6f

    /** A group at least this similar to your enrolled voiceprint is "Me". */
    const val ME_THRESHOLD = 0.5f

    /**
     * A speaker who talks less than this in the whole conversation is a "minor"
     * speaker (see [foldMinor])... DECISIONS.md #74.
     */
    const val MIN_TALK_SECONDS = 20.0

    /** ...or less than this share of all talk, whichever is smaller (so short recordings keep their real speakers). */
    const val MIN_TALK_SHARE = 0.1

    /**
     * In long recordings the bar rises to this share of all talk, at most
     * [LONG_TALK_CAP_SECONDS] (see [mainSpeakerCutoff]). With diarization at 0.8,
     * the 42-min car recording had two fragments of 25 and 30 s split off a main
     * speaker; 2 % (45 s there) folds them back, and a 3-min recording is not
     * affected at all (2 % = 4 s, below the 20 s bar). DECISIONS.md #216.
     */
    const val LONG_TALK_SHARE = 0.02

    /**
     * Shortest stretch a speech piece is cut into at a speaker change (seconds).
     * Replayed on three recordings: 0.5-1.5 s all give the right speakers; at 2 s the
     * friend's replies are swallowed again. 1 s is in the middle. DECISIONS.md #221.
     */
    const val MIN_SPEAKER_RUN = 1.0

    /** The long-recording bar never exceeds 1 minute, so a quiet participant in a 3-hour meeting still counts. */
    const val LONG_TALK_CAP_SECONDS = 60.0

    /**
     * A minor speaker joins the most similar main speaker if their voiceprints
     * are at least this similar; otherwise they become "?". Different people
     * scored 0.10-0.33 on the clean PC clip and 0.25-0.40 in the 42-min car
     * recording, so 0.5 keeps a margin above both; below the 0.6 needed to link
     * window-speakers, because a minor speaker's few seconds give a noisier
     * voiceprint. In the car recording the minor speakers scored 0.61-0.80 (a
     * main speaker heard briefly) or 0.30 (someone else: "?"). DECISIONS.md #131.
     */
    const val FOLD_THRESHOLD = 0.5f

    /**
     * Two speakers that diarization separated inside the same window are still
     * joined if their voiceprints are at least this similar: diarization
     * sometimes splits one voice in two (near/far, noisy stretches). In the
     * 42-min car recording, same-window pairs were either different people
     * (0.25-0.40, and one pair of similar voices at 0.74 that diarization kept
     * apart at every threshold) or one person split (0.83-0.95). Below this, the
     * "same window = different people" rule still holds. DECISIONS.md #130.
     */
    const val SAME_PERSON_THRESHOLD = 0.8f

    /** Between two VAD pieces inside one block: they ended at a pause (see [merge]). */
    const val PIECE_BREAK = "\n"

    /** Label for the screen and the transcript: "Me", "Speaker 2", "?". */
    fun name(speaker: Int): String = when {
        speaker == ME -> "Me"
        speaker == UNKNOWN -> "?"
        else -> "Speaker $speaker"
    }

    /** Cosine similarity: 1 = same direction, 0 = unrelated, -1 = opposite. */
    fun cosine(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size) { "Voiceprints of different sizes: ${a.size} and ${b.size}" }
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        if (na == 0.0 || nb == 0.0) return 0f
        return (dot / (sqrt(na) * sqrt(nb))).toFloat()
    }

    /** The element-wise average of length-1 copies of [vectors]: a group's "typical" voiceprint. */
    fun centroid(vectors: List<FloatArray>): FloatArray {
        val out = FloatArray(vectors.first().size)
        for (v in vectors) {
            var norm = 0.0
            for (x in v) norm += x * x
            val scale = if (norm == 0.0) 0f else (1 / sqrt(norm)).toFloat()
            for (i in v.indices) out[i] += v[i] * scale
        }
        for (i in out.indices) out[i] /= vectors.size
        return out
    }

    /**
     * Groups voiceprints by agglomerative clustering with average linkage: start
     * with every voiceprint alone; repeatedly join the two groups whose members
     * are most similar on average, until no two groups reach [threshold].
     * Returns a group number (0, 1, ...) for each input, in input order.
     *
     * Average linkage, over "single" (joins if ANY pair is close: one noisy
     * voiceprint chains different people together) and "complete" (joins only
     * if EVERY pair is close: one noisy voiceprint splits a person in two).
     * The inputs are window-speakers, a few per 10 minutes, so the simple
     * O(n³) loop is instant.
     */
    fun cluster(
        embeddings: List<FloatArray>,
        threshold: Float,
        cannotLink: (Int, Int) -> Boolean = { _, _ -> false },
    ): IntArray {
        val n = embeddings.size
        val sim = Array(n) { i -> FloatArray(n) { j -> cosine(embeddings[i], embeddings[j]) } }
        val groups = MutableList(n) { mutableListOf(it) }
        while (groups.size > 1) {
            var best = -2f
            var bi = -1
            var bj = -1
            for (i in groups.indices) for (j in i + 1 until groups.size) {
                // [cannotLink]: two inputs known to be different people (e.g. two
                // speakers diarization told apart in the same window) never share a group.
                if (groups[i].any { a -> groups[j].any { b -> cannotLink(a, b) } }) continue
                var sum = 0f
                for (a in groups[i]) for (b in groups[j]) sum += sim[a][b]
                val avg = sum / (groups[i].size * groups[j].size)
                if (avg > best) {
                    best = avg
                    bi = i
                    bj = j
                }
            }
            if (best < threshold) break
            groups[bi].addAll(groups[bj])
            groups.removeAt(bj)
        }
        val out = IntArray(n)
        groups.forEachIndexed { g, members -> members.forEach { out[it] = g } }
        return out
    }

    /**
     * Gives every window-speaker its final label: [ME], or 1, 2, ... in the order
     * they are first heard ([firstHeard], seconds from the start).
     *
     * @param voiceprints one voiceprint per window-speaker that had enough audio
     * @param me your enrolled voiceprint, or null if you haven't enrolled (then nobody is "Me")
     * @param knownDifferent true for two window-speakers diarization told apart: they stay
     *   different people unless their voiceprints reach [samePersonThreshold]
     */
    fun <K> link(
        voiceprints: Map<K, FloatArray>,
        firstHeard: Map<K, Double>,
        me: FloatArray?,
        linkThreshold: Float = LINK_THRESHOLD,
        meThreshold: Float = ME_THRESHOLD,
        samePersonThreshold: Float = SAME_PERSON_THRESHOLD,
        knownDifferent: (K, K) -> Boolean = { _, _ -> false },
    ): Map<K, Int> {
        if (voiceprints.isEmpty()) return emptyMap()
        val keys = voiceprints.keys.toList()
        val embeddings = keys.map { voiceprints.getValue(it) }
        val groupOf = cluster(embeddings, linkThreshold) { a, b ->
            knownDifferent(keys[a], keys[b]) && cosine(embeddings[a], embeddings[b]) < samePersonThreshold
        }
        val groups = keys.indices.groupBy { groupOf[it] } // group number -> indices of its members

        // "Me" = the single group most like the enrolled voice, if it's close enough.
        val meGroup = me?.let { mine ->
            groups.mapValues { (_, members) -> cosine(centroid(members.map { voiceprints.getValue(keys[it]) }), mine) }
                .filterValues { it >= meThreshold }
                .maxByOrNull { it.value }?.key
        }

        // Everyone else: numbered by when they first speak.
        val others = groups.keys.filter { it != meGroup }
            .sortedBy { g -> groups.getValue(g).minOf { firstHeard[keys[it]] ?: Double.MAX_VALUE } }
        val number = others.withIndex().associate { (i, g) -> g to i + 1 }

        return keys.indices.associate { i ->
            val g = groupOf[i]
            keys[i] to (if (g == meGroup) ME else number.getValue(g))
        }
    }

    /**
     * Cleans up the long tail of tiny "speakers". On a real 42-minute family
     * recording, 4 people talked in 29, 29, 17 and 14 paragraphs, and 14 more
     * speaker numbers had 1-5 paragraphs each: the same people in noisy
     * moments, not new people.
     *
     * Every speaker (except [ME]) who talks less than [mainSpeakerCutoff] is folded into the main speaker whose voiceprint is
     * most similar, if at least [foldThreshold]; otherwise labelled [UNKNOWN] ("?"),
     * because a wrong name is worse than "?". The remaining speakers are then
     * numbered 1, 2, 3... again in the order they are first heard, with no gaps.
     * If nobody reaches the cutoff (a very short recording) nothing changes.
     *
     * @param segments labelled pieces, before [merge]
     * @param voiceprintOf each speaker's typical voiceprint (the [centroid] of their window-speakers)
     */
    fun foldMinor(
        segments: List<LabelledSegment>,
        voiceprintOf: Map<Int, FloatArray>,
        minTalkSeconds: Double = MIN_TALK_SECONDS,
        minShare: Double = MIN_TALK_SHARE,
        foldThreshold: Float = FOLD_THRESHOLD,
    ): List<LabelledSegment> {
        val talk = HashMap<Int, Double>()
        for (s in segments) if (s.speaker != UNKNOWN) talk[s.speaker] = (talk[s.speaker] ?: 0.0) + (s.end - s.start)
        val cutoff = mainSpeakerCutoff(talk.values.sum(), minTalkSeconds, minShare)
        val main = talk.filter { (speaker, seconds) -> speaker == ME || seconds >= cutoff }.keys
        if (main.none { it != ME }) return segments // nobody talks enough to count as a main speaker

        val newSpeaker = HashMap<Int, Int>()
        for (speaker in talk.keys - main) {
            val print = voiceprintOf[speaker]
            val nearest = print?.let { p ->
                main.mapNotNull { m -> voiceprintOf[m]?.let { m to cosine(p, it) } }.maxByOrNull { it.second }
            }
            newSpeaker[speaker] = if (nearest != null && nearest.second >= foldThreshold) nearest.first else UNKNOWN
        }
        val folded = segments.map { s -> newSpeaker[s.speaker]?.let { s.copy(speaker = it) } ?: s }

        // Renumber: 1, 2, 3... by first appearance, Me and "?" unchanged.
        val order = folded.sortedBy { it.start }.map { it.speaker }.filter { it != ME && it != UNKNOWN }.distinct()
        val number = order.withIndex().associate { (i, speaker) -> speaker to i + 1 }
        return folded.map { s -> number[s.speaker]?.let { s.copy(speaker = it) } ?: s }
    }

    /**
     * Seconds of talk a speaker needs to count as a main speaker, given all the
     * talk in the conversation ([totalTalk] seconds):
     *  - short recordings: [minShare] (10 %) of all talk, so a 3-min chat keeps both people;
     *  - otherwise [minTalkSeconds] (20 s)...
     *  - ...rising in long recordings to [longShare] (2 %) of all talk, at most [longCap] (60 s).
     * Examples: 3 min of talk -> 18 s; 10 min -> 20 s; 37 min -> 45 s; 2 h -> 60 s.
     */
    fun mainSpeakerCutoff(
        totalTalk: Double,
        minTalkSeconds: Double = MIN_TALK_SECONDS,
        minShare: Double = MIN_TALK_SHARE,
        longShare: Double = LONG_TALK_SHARE,
        longCap: Double = LONG_TALK_CAP_SECONDS,
    ): Double = minOf(minShare * totalTalk, maxOf(minTalkSeconds, minOf(longShare * totalTalk, longCap)))

    /**
     * Cuts a speech piece where diarization says the speaker changes, so a short
     * reply inside someone else's long piece keeps its own speaker. Without this
     * a whole piece (VAD makes them up to 20 s) went to whoever talked most in it:
     * in a 3-min English chat the friend's 12 replies (about 2 s each) all landed
     * inside the user's pieces and everything was "Me". DECISIONS.md #220.
     *
     * Returns the stretches with their speaker, in time order. A stretch shorter
     * than [minRun] seconds is joined to the one before it (or, at the start, the
     * one after), because a word or two is too little to recognise on its own and
     * diarization's boundaries are not that exact. Where no turn covers a moment,
     * the stretch before it continues. Empty if no turn overlaps the piece at all
     * (the caller then decides as before).
     */
    fun <K> splitAtSpeakerChanges(start: Double, end: Double, turns: List<Turn<K>>, minRun: Double = MIN_SPEAKER_RUN): List<Turn<K>> {
        val main = mostOverlap(start, end, turns) ?: return emptyList()
        val inside = turns.filter { minOf(end, it.end) > maxOf(start, it.start) }.sortedBy { it.start }
        if (inside.map { it.speaker }.distinct().size < 2) return listOf(Turn(start, end, main))

        // Elementary stretches between every turn edge; each gets the speaker of the
        // latest-starting turn that covers it.
        val points = (listOf(start, end) + inside.flatMap { listOf(it.start, it.end) }).filter { it in start..end }.distinct().sorted()
        val runs = mutableListOf<Turn<K>>()
        for ((a, b) in points.zipWithNext()) {
            val who = inside.lastOrNull { it.start <= a && it.end >= b }?.speaker
            val last = runs.lastOrNull()
            if (last != null && (who == null || who == last.speaker)) runs[runs.lastIndex] = last.copy(end = b)
            else runs += Turn(a, b, who ?: main)
        }
        // Too-short stretches join the one before.
        val out = mutableListOf<Turn<K>>()
        for (r in runs) {
            val last = out.lastOrNull()
            if (last != null && (r.end - r.start < minRun || r.speaker == last.speaker)) out[out.lastIndex] = last.copy(end = r.end)
            else out += r
        }
        if (out.size > 1 && out[0].end - out[0].start < minRun) {
            out[1] = out[1].copy(start = out[0].start)
            out.removeAt(0)
        }
        return out
    }

    /**
     * Joins a recogniser's tokens into words with the start time of each word's
     * first token. A token that starts with a space begins a new word (how
     * IndicConformer marks word starts).
     */
    fun wordsWithTimes(tokens: List<String>, times: List<Double>): List<Pair<Double, String>> {
        val words = mutableListOf<Pair<Double, StringBuilder>>()
        for ((token, time) in tokens.zip(times)) {
            if (words.isEmpty() || token.startsWith(" ")) words += time to StringBuilder(token) else words.last().second.append(token)
        }
        return words.map { (t, w) -> t to w.toString().trim() }.filter { it.second.isNotEmpty() }
    }

    /**
     * The text of each stretch in [runs]: every word goes to the stretch it starts
     * in ([words] times are seconds from [pieceStart]). Used instead of
     * recognising each stretch on its own, which lost words: on the car recording
     * that raised the word error rate by 1.6 points, this by none. DECISIONS.md #222.
     */
    fun <K> textByRun(words: List<Pair<Double, String>>, pieceStart: Double, runs: List<Turn<K>>): List<String> =
        itemsByRun(words, pieceStart, runs).map { it.joinToString(" ") }

    /** [textByRun]'s rule for anything timed: each item goes to the stretch its time falls in (word + score). */
    fun <K, T> itemsByRun(items: List<Pair<Double, T>>, pieceStart: Double, runs: List<Turn<K>>): List<List<T>> {
        val out = List(runs.size) { mutableListOf<T>() }
        for ((time, item) in items) out[runs.indexOfLast { it.start <= pieceStart + time }.coerceAtLeast(0)] += item
        return out
    }

    /**
     * Which diarization speaker talks most during [start]..[end] (seconds).
     * Null if no turn overlaps it at all. Same rule as the PC test (run_test.py).
     */
    fun <K> mostOverlap(start: Double, end: Double, turns: List<Turn<K>>): K? {
        val talk = HashMap<K, Double>()
        for (turn in turns) {
            val overlap = minOf(end, turn.end) - maxOf(start, turn.start)
            if (overlap > 0) talk[turn.speaker] = (talk[turn.speaker] ?: 0.0) + overlap
        }
        return talk.maxByOrNull { it.value }?.key
    }

    /** The speaker of the turn closest in time to [start]..[end], if within [maxGap] seconds. */
    fun <K> nearest(start: Double, end: Double, turns: List<Turn<K>>, maxGap: Double = 2.0): K? =
        turns.map { turn ->
            val gap = maxOf(turn.start - end, start - turn.end, 0.0)
            turn to gap
        }.filter { it.second <= maxGap }.minByOrNull { it.second }?.first?.speaker

    /**
     * Joins neighbouring pieces of the same speaker into one block, so the
     * conversation reads in turns, not in 2-second scraps. Pieces with no text
     * (the model heard nothing it could write) are dropped first. A block ends
     * when the speaker changes, the pause is longer than [maxGap] seconds, or it
     * would grow past [maxLength] seconds (so tapping a block to play it never
     * starts minutes before the line you wanted).
     *
     * Pieces are joined with [PIECE_BREAK] (a line break), not a space: each piece
     * ends at a pause the VAD heard, which is where [HindiText.format] puts a
     * sentence break. The stored text stays the model's exact words.
     */
    fun merge(segments: List<LabelledSegment>, maxGap: Double = 1.5, maxLength: Double = 60.0): List<LabelledSegment> {
        val out = mutableListOf<LabelledSegment>()
        for (s in segments.filter { it.text.isNotBlank() }.sortedBy { it.start }) {
            val last = out.lastOrNull()
            if (last != null && last.speaker == s.speaker && s.start - last.end <= maxGap && s.end - last.start <= maxLength) {
                out[out.lastIndex] = last.copy(
                    end = maxOf(last.end, s.end),
                    text = last.text + PIECE_BREAK + s.text.trim(),
                    // PIECE_BREAK is whitespace, so one score per word still lines up; any piece without scores
                    // leaves the whole line without (no underlines rather than misplaced ones).
                    scores = if (last.scores != null && s.scores != null) last.scores + s.scores else null,
                )
            } else {
                out += s.copy(text = s.text.trim())
            }
        }
        return out
    }
}

/** "Speaker [speaker] talks from [start] to [end] seconds" (one diarization result). */
data class Turn<K>(val start: Double, val end: Double, val speaker: K)

/** A window-speaker: speaker [id] as the diarization of window number [window] saw them. */
data class WindowSpeaker(val window: Int, val id: Int)

/** One stretch of a conversation: who, when (seconds from the start) and what. */
data class LabelledSegment(
    val start: Double,
    val end: Double,
    val speaker: Int,
    val text: String,
    /** One confidence (0..1) per whitespace-separated word of [text], or null (sherpa-onnx path). Decisions 540-549. */
    val scores: List<Float>? = null,
)
