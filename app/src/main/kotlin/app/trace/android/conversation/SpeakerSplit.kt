package app.trace.android.conversation

import app.trace.android.correction.WordAlign
import app.trace.android.data.ConversationSegment

/**
 * Splitting a corrected line at speaker markers (decisions 630-639). Pure Kotlin, no Android: SpeakerSplitTest.
 *
 * You correct "me:- kya ye sab? haa ye sab kuch…" to
 * "me:- kya ye sab? preeti bhabhi:- haa ye sab kuch…": the line becomes two lines, "kya ye sab?" said by Me and
 * "haa ye sab kuch…" said by Preeti Bhabhi.
 *
 * - [parse] finds the markers and cuts the text into [Piece]s.
 * - [resolve] matches a typed name to a speaker loosely (Roman spellings, Devanagari).
 * - [share] gives each piece its part of the model's words and of the line's time, so ▶ plays about the right part.
 */
object SpeakerSplit {

    /** One part of a marked line: who said it ([name] as typed; null = text before the first marker) and what. */
    data class Piece(val name: String?, val text: String)

    /** One new line's share of the old one: the model's words (and their scores), and its stretch of the recording. */
    data class Share(val modelText: String, val scores: List<Float>?, val startMs: Long, val endMs: Long)

    /**
     * The pieces of [line]. A marker is a name followed by ":-" (also ":–", ":—", spaces allowed), or by a plain ":"
     * when the name is one of [known] (speakers here, "Me", people) and starts the line or a sentence, so an
     * ordinary colon ("time 10:30", "usne kaha: chalo") never splits a line. With no marker: one piece, name null.
     *
     * Which words before ":-" are the name: the longest [known] name (up to 4 words) ending there; else the words
     * after a punctuation mark, if at most 2 ("ok. Rohit Sharma:-"); else the last word, with the word before it
     * when the last one is a relation word ("vikas bhaiya", "preeti bhabhi").
     */
    fun parse(line: String, known: Collection<String> = emptyList()): List<Piece> {
        val knownKeys = known.map(::nameKey).filter { it.isNotEmpty() }.toSet()
        data class Marker(val nameStart: Int, val name: String, val end: Int)
        val markers = ArrayList<Marker>()
        var segStart = 0
        for (c in line.indices) {
            if (line[c] != ':' || c < segStart) continue
            var j = c + 1
            while (j < line.length && line[j] == ' ') j++
            val strong = j < line.length && line[j] in DASHES
            if (strong) {
                // ":-)" and ":-(" are smileys, not markers.
                if (j + 1 < line.length && line[j + 1] in SMILEY) continue
                j++
            } else {
                // "10:30": a time.
                if (c > 0 && line[c - 1].isDigit() && c + 1 < line.length && line[c + 1].isDigit()) continue
            }
            while (j < line.length && line[j].isWhitespace()) j++
            val before = line.substring(segStart, c)
            val words = WORD.findAll(before).toList()
            if (words.isEmpty()) continue
            // The known name ending here, longest first.
            var nameFrom = -1
            for (k in minOf(MAX_NAME_WORDS, words.size) downTo 1) {
                val tail = words.subList(words.size - k, words.size)
                if (tail.joinToString(" ") { WordAlign.key(it.value) } in knownKeys) { nameFrom = words.size - k; break }
            }
            if (!strong) {
                if (nameFrom < 0) continue
                // A plain colon only after a name that starts the line or a sentence.
                val lead = before.substring(0, words[nameFrom].range.first).trimEnd()
                if (lead.isNotEmpty() && lead.last() !in BOUNDARY) continue
            } else if (nameFrom < 0) {
                val lastBoundary = before.indexOfLast { it in BOUNDARY }
                val sinceBoundary = if (lastBoundary < 0) -1 else words.indexOfFirst { it.range.first > lastBoundary }
                val count = words.size - sinceBoundary
                nameFrom = when {
                    sinceBoundary >= 0 && count in 1..2 -> sinceBoundary
                    words.size >= 2 && WordAlign.key(words.last().value) in RELATION_KEYS -> words.size - 2
                    else -> words.size - 1
                }
                if (words.subList(nameFrom, words.size).any { w -> w.value.any(Char::isDigit) }) continue
            }
            val start = segStart + words[nameFrom].range.first
            val name = words.subList(nameFrom, words.size).joinToString(" ") { it.value }
            markers += Marker(start, name, j)
            segStart = j
        }
        if (markers.isEmpty()) return listOf(Piece(null, line.trim()))
        val out = ArrayList<Piece>()
        line.substring(0, markers[0].nameStart).trim().takeIf { hasWords(it) }?.let { out += Piece(null, it) }
        markers.forEachIndexed { i, m ->
            val end = if (i + 1 < markers.size) markers[i + 1].nameStart else line.length
            val text = if (m.end <= end) line.substring(m.end, end).trim() else ""
            if (hasWords(text)) out += Piece(m.name, text)
        }
        return out.ifEmpty { listOf(Piece(null, line.trim())) }
    }

    /** Whether [line] has a speaker marker that changes who said (part of) it. */
    fun isMarked(line: String, known: Collection<String> = emptyList()): Boolean = parse(line, known).any { it.name != null }

    /** The line's words without the markers, as one line: what you said, for learning fixes. */
    fun withoutMarkers(pieces: List<Piece>): String = pieces.joinToString(" ") { it.text }

    /**
     * The candidate whose name matches [typed]: the same loose key (case, Roman spellings, Devanagari), else the same
     * number of words each a small spelling step apart ([WordAlign.near]), when only one candidate is that close.
     * "me" always matches the candidate named "Me".
     */
    fun <T> resolve(typed: String, candidates: List<Pair<String, T>>): T? {
        val key = nameKey(typed)
        if (key.isEmpty()) return null
        candidates.firstOrNull { nameKey(it.first) == key }?.let { return it.second }
        val words = key.split(' ')
        val near = candidates.filter { (name, _) ->
            val other = nameKey(name).split(' ')
            other.size == words.size && other.zip(words).all { (a, b) -> a.length >= 3 && b.length >= 3 && WordAlign.near(a, b) }
        }.distinctBy { it.second }
        return near.singleOrNull()?.second
    }

    /** A name's loose key: its words' WordAlign keys, joined by one space. */
    fun nameKey(name: String): String = WordAlign.words(name).joinToString(" ") { WordAlign.key(it) }.trim()

    /**
     * Each piece's part of a line: the model's words ([modelText], whitespace-separated like [scores]) lined up with
     * the pieces' words, and the line's time ([startMs]..[endMs]) shared out by how many model letters each piece
     * got (by the pieces' own letters when a piece got no model words). The recognizer keeps no word times, so this
     * is an estimate: good enough for ▶ to start near the right words.
     */
    fun share(modelText: String, scores: List<Float>?, pieces: List<String>, startMs: Long, endMs: Long): List<Share> {
        if (pieces.isEmpty()) return emptyList()
        val tokens = modelText.split(SPACES).filter { it.isNotEmpty() }
        val toWords = ArrayList<String>()
        val pieceOf = ArrayList<Int>()
        pieces.forEachIndexed { k, p -> WordAlign.words(p).forEach { toWords += it; pieceOf += k } }
        val owner = IntArray(tokens.size)
        var current = 0
        if (toWords.isNotEmpty()) {
            for (step in WordAlign.align(tokens, toWords)) {
                if (step.to >= 0) current = maxOf(current, pieceOf[step.to])
                if (step.from >= 0) for (f in step.from..maxOf(step.from, step.fromEnd)) owner[f] = current
            }
        }
        val tokensOf = List(pieces.size) { k -> tokens.indices.filter { owner[it] == k } }
        val modelLetters = tokensOf.map { ids -> ids.sumOf { tokens[it].length } }
        val weights = if (modelLetters.all { it > 0 }) modelLetters else pieces.map { it.length.coerceAtLeast(1) }
        val total = weights.sum().coerceAtLeast(1)
        val span = (endMs - startMs).coerceAtLeast(0)
        var done = 0L
        val okScores = scores?.takeIf { it.size == tokens.size }
        return pieces.indices.map { k ->
            val from = startMs + span * done / total
            done += weights[k]
            val to = if (k == pieces.lastIndex) endMs else startMs + span * done / total
            Share(
                modelText = tokensOf[k].joinToString(" ") { tokens[it] },
                scores = okScores?.let { s -> tokensOf[k].map { s[it] } }?.takeIf { it.isNotEmpty() },
                startMs = from,
                endMs = to,
            )
        }
    }

    /**
     * The new lines that replace [line] once it is split into [pieces] said by [speakers] (as shown, one per piece).
     * Every new line counts as corrected by you ([ConversationSegment.BY_YOU]), keeps the model's label in
     * [ConversationSegment.speaker] and your choice in [ConversationSegment.correctedSpeaker] (null when they're the
     * same, as everywhere), and gets its share of the model's words and time ([share]). Ids are 0 (new rows).
     */
    fun split(line: ConversationSegment, pieces: List<String>, speakers: List<Int>, scores: List<Float>?): List<ConversationSegment> =
        share(line.text, scores, pieces, line.startMs, line.endMs).mapIndexed { k, s ->
            line.copy(
                id = 0,
                startMs = s.startMs,
                endMs = s.endMs,
                text = s.modelText,
                wordScores = s.scores?.let(UnsureWords::encode),
                correctedText = pieces[k],
                correctedBy = ConversationSegment.BY_YOU,
                correctedSpeaker = speakers[k].takeIf { it != line.speaker },
            )
        }

    private fun hasWords(text: String) = WORD.containsMatchIn(text)

    const val MAX_NAME_WORDS = 4
    private const val DASHES = "-–—"
    private const val SMILEY = ")(/\\|[]{}"
    private const val BOUNDARY = ".?!।,;:\n"
    private val SPACES = Regex("""\s+""")
    private val WORD = Regex("""[\p{L}\p{M}\p{N}']+""")

    /** Words for relations and respect that come after a name ("vikas bhaiya", "sharma ji"). */
    private val RELATION_KEYS: Set<String> = """
        bhaiya bhaiyya bhaia bhai bhabhi bhabi didi di dii chacha chachi chachu mama mami mausi masi mausa bua fufa phupha
        nana nani dada dadi papa mummy mumy mummi mammi ji jee uncle aunty auntie anti sir madam beta jiju jija
    """.trim().split(Regex("\\s+")).map { WordAlign.key(it) }.toSet()
}
