package app.trace.android.correction

import app.trace.android.correction.WordAlign.Op
import app.trace.android.data.ConversationSegment
import app.trace.android.data.Fix

/**
 * The rules behind correcting a transcript line (decisions 162–164).
 * Pure Kotlin, no Android: LineCorrectionTest.
 *
 * - [learned]: after you save a corrected line, what to remember. The old
 *   and new line are lined up word by word ([WordAlign]); each small run of
 *   changed words (1–3 words on each side) becomes a candidate "X → Y".
 * - [applyFixes]: puts your fix list into a line the model wrote.
 * - [changedRanges]: which words of a corrected line differ from what the
 *   model wrote, so the screen can mark them.
 */
object LineCorrection {

    /** One thing learned from a correction: the model's words, yours, and whether they're everyday words. */
    data class Learned(val fromText: String, val toText: String, val fromKey: String, val common: Boolean)

    /** Runs longer than this aren't learned: that's a rewrite, not a mishearing to remember. */
    const val MAX_RUN_WORDS = 3

    /**
     * What to learn from changing [before] (the line as shown, Roman) into
     * [after] (your correction). Left out on purpose:
     * - words you only deleted or only added (nothing was misheard as something);
     * - anything with a digit (numbers, times and amounts are never auto-changed: decision 164);
     * - "[unclear]";
     * - runs longer than [MAX_RUN_WORDS] words on either side.
     * The same "X → Y" appears once even if you fixed it several times in the line.
     */
    fun learned(before: String, after: String): List<Learned> {
        val from = WordAlign.words(before)
        val to = WordAlign.words(after)
        val steps = WordAlign.align(from, to)
        val out = LinkedHashMap<String, Learned>()
        var i = 0
        while (i < steps.size) {
            if (steps[i].op == Op.SAME || steps[i].op == Op.UNCLEAR) { i++; continue }
            val run = ArrayList<WordAlign.Step>()
            while (i < steps.size && steps[i].op != Op.SAME && steps[i].op != Op.UNCLEAR) run += steps[i++]
            for ((fromWords, toWords) in pairsOf(run, from, to)) {
                if (fromWords.isEmpty() || toWords.isEmpty()) continue
                if (fromWords.size > MAX_RUN_WORDS || toWords.size > MAX_RUN_WORDS) continue
                if ((fromWords + toWords).any { w -> w.any(Char::isDigit) }) continue
                val fromKey = fromWords.joinToString(" ") { WordAlign.key(it) }
                if (fromKey.isBlank()) continue
                out.putIfAbsent(fromKey, Learned(fromWords.joinToString(" "), toWords.joinToString(" "), fromKey, fromWords.all { isCommon(WordAlign.key(it)) }))
            }
        }
        return out.values.toList()
    }

    /**
     * What one run of changed words teaches (decision 172). If you added a
     * word the model left out anywhere in the run, nothing: Trace can't tell
     * which word was misheard as which ("taim" → "time peak" had taught
     * "taim → time peak", and every "taim" got a "peak"). Otherwise the run is
     * one mishearing, learned whole ("la sande" → "Sunday").
     */
    private fun pairsOf(run: List<WordAlign.Step>, from: List<String>, to: List<String>): List<Pair<List<String>, List<String>>> {
        if (run.any { it.op == Op.ADDED }) return emptyList()
        return listOf(run.filter { it.from >= 0 }.map { from[it.from] } to run.filter { it.to >= 0 }.map { to[it.to] })
    }

    /**
     * Everyday words that the fix list never changes on its own, only after
     * "Always fix this" (decision 164): "hai" misheard as "ho" in one line
     * doesn't mean every "ho" is wrong. Short words (1–2 letters) count too.
     * Time words and other everyday words are here since "subah" (morning),
     * corrected once to a name, became an automatic fix (decision 246).
     */
    fun isCommon(key: String): Boolean = key.length <= 2 || key in COMMON || WordAlign.key(key).let { it.length <= 2 || it in COMMON }

    /**
     * Whether a fix's words ([fromText], as the model wrote them) are all
     * everyday words. Keyed afresh through the loose-spelling folding, not
     * from the fix's stored key: a fix saved by an older build has an older
     * key ("taim" from before "ai" = "e"), so "taaim → time peak" wasn't
     * flagged while "subah → subash" was (decision 325).
     */
    fun isEveryday(fromText: String): Boolean = WordAlign.words(fromText).let { w -> w.isNotEmpty() && w.all { isCommon(WordAlign.key(it)) } }

    private val COMMON: Set<String> = """
        hai hain ho hoon tha thi the ka ki ke ko se mein main mai ne par pe toh bhi hi na nahi nahin mat
        kya kyun kyon kaise kab kahan kaha kaun koi kuch sab sabhi bahut aur ya ek do teen char paanch
        yeh ye vo woh wo is us iske uske iska uska iski uski isko usko isme usme inhe unhe un in
        mera meri mere tera teri tere apna apni apne tum tu aap hum mujhe tumhe humein unko
        abhi ab phir fir bas haan han ji accha acha theek thik kar karo karna kiya kiye karte karta karti
        wala wali wale vaala vaali vaale raha rahi rahe gaya gayi gaye jaa ja aa aaya aayi de le lo diya liya
        hua hui hue hoga hogi honge sakta sakti sakte chahiye matlab yaar jo jab tab agar lekin magar bhai
        dekh dekho bol bolo bata batao chal chalo
        subah shaam raat din kal aaj parson time taim baje ghanta ghante minute saal mahina hafta
        ghar kaam baat log khana khaana paani paise paisa cheez sath saath andar bahar upar neeche
        pehle pahle baad jaldi dheere sahi galat bada badi chhota chhoti naya nayi purana sabse zyada jyada kam thoda
        bahut bohot khud sirf wahi vahi yahan yaha vahan waha aise aisa aisi waise jaise kitna kitne kitni itna itne utna
        kyunki kyuki isliye
    """.trim().split(Regex("\\s+")).map { WordAlign.key(it) }.toSet()

    /**
     * A fix's key, worked out from its words ([Fix.fromText]) with today's
     * spelling folding, not the key stored when it was saved: a fix saved by
     * an older build would otherwise match nothing (decision 326).
     */
    fun keyOf(fix: Fix): String = WordAlign.words(fix.fromText).joinToString(" ") { WordAlign.key(it) }

    /**
     * An automatic fix on everyday words ("subah → subash") waits until you
     * confirm it with "Always fix this", which lists every line it changes
     * first (decisions 246, 326). Since decision 246 new corrections of
     * everyday words are only suggestions, so this holds older automatic fixes.
     */
    fun paused(fix: Fix): Boolean = fix.mode == Fix.AUTO && isEveryday(fix.fromText)

    /**
     * Whether [l] only puts back what a fix in [fixes] changed: the fix list wrote "purse" for the model's "paas" and
     * you changed it back (decision 513). That's an undo of the fix, not a new mishearing "purse → paas" to learn.
     */
    fun undoes(l: Learned, fixes: List<Fix>): Boolean {
        val to = WordAlign.words(l.toText).joinToString(" ") { WordAlign.key(it) }
        return fixes.any { f -> f.applies && keyOf(f) == to && WordAlign.words(f.toText).joinToString(" ") { WordAlign.key(it) } == l.fromKey }
    }

    /** Whether [fix] changes lines now: Always, or automatic and not [paused]. */
    fun applies(fix: Fix): Boolean = fix.applies && !paused(fix)

    /**
     * The fix list redone over one conversation's lines from the model's words
     * ([roman]): (line id, new text or null, who changed it) for each line whose
     * fix-list text changes. Lines you corrected yourself are never in it, nor are lines you said are right ([checked]).
     */
    fun fixListChanges(
        segments: List<ConversationSegment>,
        fixes: List<Fix>,
        context: FixContext = FixContext.NONE,
        checked: Set<Long> = emptySet(),
        roman: (ConversationSegment) -> String,
    ): List<Triple<Long, String?, Int?>> =
        segments.filter { it.correctedBy != ConversationSegment.BY_YOU && it.id !in checked }.mapNotNull { s ->
            val fixed = applyFixes(roman(s), fixes, context, s.id)
            if (fixed == s.correctedText) null else Triple(s.id, fixed, fixed?.let { ConversationSegment.BY_FIX_LIST })
        }

    /**
     * [line] with your fix list applied: wherever 1–3 words in a row have the
     * loose key ([keyOf]) of a fix that [applies], they're replaced by its words.
     * Longer fixes win over shorter ones at the same place. Returns null when
     * nothing changed. Words with digits are never touched.
     *
     * With [context] (decision 510), a one-word automatic fix on a real word
     * changes it only next to a word it was learned with ([FixContext]);
     * [lineId] is this line, left out of the evidence about itself.
     */
    fun applyFixes(line: String, fixes: List<Fix>, context: FixContext = FixContext.NONE, lineId: Long? = null): String? {
        val active = fixes.filter(::applies).map { keyOf(it) to it }.filter { it.first.isNotBlank() }.toMap()
        if (active.isEmpty()) return null
        val longest = active.keys.maxOf { it.count { c -> c == ' ' } + 1 }.coerceAtMost(MAX_RUN_WORDS)
        val matches = WORD.findAll(line).toList()
        val keys = matches.map { WordAlign.key(it.value) }
        val words = matches.map { it.value }
        val out = StringBuilder()
        var copiedTo = 0
        var i = 0
        var changed = false
        while (i < matches.size) {
            var hit: Fix? = null
            var len = 0
            for (n in minOf(longest, matches.size - i) downTo 1) {
                val span = matches.subList(i, i + n)
                if (span.any { m -> m.value.any(Char::isDigit) }) continue
                val fix = active[keys.subList(i, i + n).joinToString(" ")] ?: continue
                if (!context.appliesAt(fix, words, i, lineId)) continue
                hit = fix; len = n; break
            }
            if (hit == null) { i++; continue }
            val start = matches[i].range.first
            val end = matches[i + len - 1].range.last + 1
            out.append(line, copiedTo, start).append(hit.toText)
            copiedTo = end
            changed = changed || line.substring(start, end) != hit.toText
            i += len
        }
        if (!changed) return null
        out.append(line, copiedTo, line.length)
        return out.toString()
    }

    /**
     * Character ranges of the words in [corrected] that aren't the same as in
     * [modelLine] (the model's words, Roman or Devanagari), for marking them on screen.
     */
    fun changedRanges(modelLine: String, corrected: String): List<IntRange> {
        val toMatches = WORD.findAll(corrected).toList()
        val steps = WordAlign.align(WordAlign.words(modelLine), toMatches.map { it.value })
        return steps.filter { it.to >= 0 && it.op != Op.SAME }.map { toMatches[it.to].range }
    }

    // ---- Long turns in the Correct box (decision 169) ----

    /** A piece of a long line: at most about this many words, so each box stays short. */
    const val PIECE_WORDS = 25

    /**
     * Cuts a long line into pieces at sentence ends (". ", "? ", "! ", "। ")
     * with at most about [maxWords] words each; a single sentence longer than
     * that is cut at [maxWords] words. A short line is one piece. Joining the
     * pieces with spaces gives the line back (spacing tidied).
     */
    fun pieces(line: String, maxWords: Int = PIECE_WORDS): List<String> {
        val sentences = SENTENCE_END.split(line.trim()).map { it.trim() }.filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        var current = ArrayList<String>()
        fun flush() { if (current.isNotEmpty()) { out += current.joinToString(" "); current = ArrayList() } }
        for (sentence in sentences) {
            val words = sentence.split(SPACES)
            if (current.isNotEmpty() && current.size + words.size > maxWords) flush()
            words.chunked(maxWords).forEach { chunk ->
                if (current.size + chunk.size > maxWords) flush()
                current.addAll(chunk)
            }
        }
        flush()
        return out.ifEmpty { listOf(line.trim()) }
    }

    /**
     * Where each piece probably is in the recording: the line's time shared out
     * by letters (the recognizer gives no word times), widened by [padMs] on
     * each side so the words are inside. A guess, so the screen says "about".
     */
    fun pieceTimes(pieces: List<String>, startMs: Long, endMs: Long, padMs: Long = 1_500): List<LongRange> {
        val total = pieces.sumOf { it.length }.coerceAtLeast(1)
        val span = (endMs - startMs).coerceAtLeast(0)
        var done = 0
        return pieces.map { p ->
            val from = startMs + span * done / total
            done += p.length
            val to = startMs + span * done / total
            (from - padMs).coerceAtLeast(startMs)..(to + padMs).coerceAtMost(endMs)
        }
    }

    // ---- Keeping your corrections when a recording is transcribed again (decision 168) ----

    /** A new line takes an old correction only if they cover nearly the same stretch of the recording. */
    const val SAME_STRETCH = 0.8

    /**
     * Puts your corrections from the [old] transcript on the [new] one of the
     * same recording ("Transcribe again", new speaker labels). A correction
     * says what was said in that stretch of audio, so it goes where that
     * stretch is now:
     * - **Same line** (decision 168): the new line covering nearly the same
     *   stretch (overlap at least [SAME_STRETCH] of the longer) takes it, and
     *   your "Who said this?" too.
     * - **Split** (decision 247): the old line now is two or more new lines,
     *   each lying inside it. Your corrected words are shared out by lining
     *   them up with the new lines' words ([splitAcross]). Speakers don't move:
     *   a split usually means two people.
     * - **Merged**: two or more old lines (at least one corrected) now are one
     *   new line. It gets the old lines' texts joined, yours where you
     *   corrected, otherwise the old line as shown ([roman]).
     * - **Speakers split by you** (decision 634), checked first: when the old
     *   lines inside one new line are said by different speakers and you chose
     *   at least one of them (you split a line with "name:-", or "Who said
     *   this?"), the new line is cut again where the old lines were, each part
     *   with its old text and speaker, instead of being merged under one.
     * Anything else stays in the correction history, and the conversation
     * screen shows it as not placed (decision 247): never dropped silently.
     *
     * [speakerMap]: old speaker number -> new number for named speakers
     * (SpeakerNames.carryOver, decision 392), so a line you gave to "Preeti
     * Bhabhi" stays hers when the new run numbers her differently (decision 635).
     * Returns the new lines (more than [new] when some were cut again) and how
     * many corrections couldn't be placed.
     */
    fun carryOver(
        old: List<ConversationSegment>,
        new: List<ConversationSegment>,
        roman: (ConversationSegment) -> String = { it.correctedText ?: it.text },
        speakerMap: Map<Int, Int> = emptyMap(),
    ): Pair<List<ConversationSegment>, Int> {
        val all = old.filter { (it.correctedBy == ConversationSegment.BY_YOU && it.correctedText != null) || it.correctedSpeaker != null }
        if (all.isEmpty()) return new to 0
        val out = new.toMutableList()
        val taken = HashSet<Int>()
        // Speakers split by you (decision 634), first: otherwise the longest part would take the whole new line as
        // "the same line" and the others would be left over.
        val recut = HashMap<Int, List<ConversationSegment>>()
        val handled = HashSet<ConversationSegment>()
        for (i in out.indices) {
            val group = old.filter { it !in handled && inside(it, out[i]) }.sortedBy { it.startMs }
            if (group.size < 2 || group.none { it.isYours() } || group.none { it.correctedSpeaker != null }) continue
            if (group.map(::shownSpeaker).distinct().size < 2) continue
            if (group.sumOf { overlap(it, out[i]) } < SAME_STRETCH * length(out[i])) continue
            recut[i] = recut(out[i], group, roman, speakerMap)
            taken += i
            handled += group
        }
        val yours = all.filter { it !in handled }
        val waiting = ArrayList<ConversationSegment>()
        for (o in yours) {
            val match = out.indices.filter { it !in taken }.maxByOrNull { overlap(o, out[it]) }
                ?.takeIf { sameStretch(o, out[it]) }
            if (match == null) { waiting += o; continue }
            taken += match
            var line = out[match]
            if (o.isYours()) {
                line = line.copy(correctedText = o.correctedText, correctedBy = ConversationSegment.BY_YOU)
            }
            // Your "Who said this?" (decision 174). Speaker numbers are only names for voices within one run,
            // so a number moves only if the model gave both lines the same label; "Me" (0) always moves.
            val speaker = o.correctedSpeaker
            val moved = when {
                speaker == null -> null
                speaker == ME -> ME
                else -> speakerMap[speaker] ?: speaker.takeIf { o.speaker == line.speaker }
            }
            if (moved != null) {
                line = line.copy(correctedSpeaker = moved.takeIf { it != line.speaker })
            }
            out[match] = line
        }
        // Split: the old line's stretch is now cut into new lines that each lie inside it.
        for (o in waiting.filter { it.isYours() }) {
            val parts = out.indices.filter { it !in taken && inside(out[it], o) }
            if (parts.size < 2 || parts.sumOf { overlap(o, out[it]) } < SAME_STRETCH * length(o)) continue
            splitAcross(o.correctedText!!, parts.map { roman(out[it]) }).forEachIndexed { k, text ->
                if (text != null) out[parts[k]] = out[parts[k]].copy(correctedText = text, correctedBy = ConversationSegment.BY_YOU)
                taken += parts[k]
            }
            waiting.remove(o)
        }
        // Merged: old lines that each lie inside one new line, together covering it.
        for (i in out.indices.filter { it !in taken }) {
            val group = old.filter { inside(it, out[i]) }.sortedBy { it.startMs }
            if (group.size < 2 || group.none { it in waiting && it.isYours() }) continue
            if (group.sumOf { overlap(it, out[i]) } < SAME_STRETCH * length(out[i])) continue
            val text = group.joinToString(" ") { if (it.isYours()) it.correctedText!! else roman(it) }.trim()
            out[i] = out[i].copy(correctedText = text, correctedBy = ConversationSegment.BY_YOU)
            taken += i
            waiting.removeAll(group.toSet())
        }
        // Speaker-only choices that found no line are minor (the new run labels voices itself): not counted.
        val lines = if (recut.isEmpty()) out else out.flatMapIndexed { i, s -> recut[i] ?: listOf(s) }
        return lines to waiting.count { it.isYours() }
    }

    /**
     * [line] (from the new run) cut again into one part per old line of [group] (decision 634): each part starts
     * where its old line started (the first at [line]'s start, the last ending at its end), takes the share of the new
     * model words that lines up with the old line's text, and keeps the old text (yours, or as shown: [roman]) and
     * speaker. A named speaker moves to their new number ([speakerMap]); "Me" stays "Me"; a speaker the model gave
     * the old line itself becomes the new line's label.
     */
    private fun recut(
        line: ConversationSegment,
        group: List<ConversationSegment>,
        roman: (ConversationSegment) -> String,
        speakerMap: Map<Int, Int>,
    ): List<ConversationSegment> {
        val texts = group.map { if (it.isYours()) it.correctedText!! else roman(it) }
        val shares = app.trace.android.conversation.SpeakerSplit.share(line.text, app.trace.android.conversation.UnsureWords.decode(line.wordScores), texts, line.startMs, line.endMs)
        val starts = group.mapIndexed { k, o -> if (k == 0) line.startMs else o.startMs.coerceIn(line.startMs, line.endMs) }
        return group.mapIndexed { k, o ->
            val shown = shownSpeaker(o)
            val speaker = when {
                shown == ME -> ME
                o.correctedSpeaker == null -> line.speaker
                else -> speakerMap[shown] ?: shown
            }
            line.copy(
                id = 0,
                startMs = starts[k],
                endMs = if (k == group.lastIndex) line.endMs else maxOf(starts[k], starts[k + 1]),
                text = shares[k].modelText,
                wordScores = shares[k].scores?.let(app.trace.android.conversation.UnsureWords::encode),
                correctedText = if (o.isYours()) o.correctedText else null,
                correctedBy = if (o.isYours()) ConversationSegment.BY_YOU else null,
                correctedSpeaker = speaker.takeIf { it != line.speaker },
            )
        }
    }

    private fun shownSpeaker(s: ConversationSegment) = s.correctedSpeaker ?: s.speaker

    /**
     * Shares out [corrected] (your words for a stretch) across [pieces] (the
     * words of the lines that stretch is now cut into, in order) by lining up
     * your words with theirs (WordAlign). A word of yours that lines up with
     * nothing goes to the piece before it. Null for a piece that gets no words.
     */
    fun splitAcross(corrected: String, pieces: List<String>): List<String?> {
        val from = ArrayList<String>()
        val pieceOf = ArrayList<Int>()
        pieces.forEachIndexed { k, p -> WordAlign.words(p).forEach { from += it; pieceOf += k } }
        val to = corrected.trim().split(SPACES).filter { it.isNotEmpty() }
        val shares = List(pieces.size) { ArrayList<String>() }
        if (pieces.isEmpty()) return emptyList()
        // Words of yours are lined up by WordAlign on its own word list; map each back to its place in [to].
        val toWords = to.map { WordAlign.words(it).joinToString(" ").ifEmpty { it } }
        var current = 0
        for (step in WordAlign.align(from, toWords)) {
            if (step.from >= 0) current = pieceOf[step.from]
            if (step.to >= 0) shares[current] += to[step.to]
        }
        return shares.map { it.takeIf { w -> w.isNotEmpty() }?.joinToString(" ") }
    }

    /** Whether you corrected [s]'s words yourself. */
    fun correctedByYou(s: ConversationSegment): Boolean = s.correctedBy == ConversationSegment.BY_YOU && s.correctedText != null

    private fun ConversationSegment.isYours() = correctedByYou(this)

    private fun length(s: ConversationSegment) = (s.endMs - s.startMs).coerceAtLeast(0)

    /** [a] lies inside [b]: at least [SAME_STRETCH] of [a]'s time is within [b]. */
    private fun inside(a: ConversationSegment, b: ConversationSegment) = length(a) > 0 && overlap(a, b) >= SAME_STRETCH * length(a)

    private const val ME = 0

    private fun overlap(a: ConversationSegment, b: ConversationSegment): Long =
        (minOf(a.endMs, b.endMs) - maxOf(a.startMs, b.startMs)).coerceAtLeast(0)

    private fun sameStretch(a: ConversationSegment, b: ConversationSegment) = sameStretch(a.startMs, a.endMs, b.startMs, b.endMs)

    /**
     * Whether two parts of a recording are nearly the same one: they share [SAME_STRETCH] of the longer. A line without
     * any length (one word at the very moment somebody else's begins) is the same as itself.
     */
    fun sameStretch(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Boolean {
        if (aStart == bStart && aEnd == bEnd) return true
        val longer = maxOf(aEnd - aStart, bEnd - bStart)
        return longer > 0 && minOf(aEnd, bEnd) - maxOf(aStart, bStart) >= SAME_STRETCH * longer
    }

    private val SENTENCE_END = Regex("""(?<=[.?!।])\s+""")
    private val SPACES = Regex("""\s+""")

    // The same word pattern as WordAlign.words, with positions.
    private val WORD = Regex("""\[unclear]|[\p{L}\p{M}\p{N}']+""", RegexOption.IGNORE_CASE)
}
