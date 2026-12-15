package score

import app.trace.android.correction.WordAlign
import app.trace.android.correction.WordAlign.Op
import java.io.File

/**
 * transcript-score: counts a transcript's mistakes against your hand-corrected
 * excerpt (decision 160). See README.md. Output contains personal speech:
 * write it into local-audio/ only.
 */

/** One line of a transcript: when it starts (seconds, null if the file has no times), who, what. */
data class Turn(val startS: Int?, val speaker: String?, val text: String)

// "[01:02] Speaker 2: text", "[0:01:02] text", "[1:02] Me: text". The label is optional (Google's lines have none).
private val TIMED = Regex("""^\s*\[(?:(\d+):)?(\d{1,2}):(\d{2})]\s*(?:(Me|Speaker\s*\d+|\?|[A-Za-z][\w ]{0,15}?)\s*:\s)?(.*)$""")
// A turn split by hand without a time: "Speaker 1: text".
private val LABELLED = Regex("""^\s*(Me|Speaker\s*\d+|\?)\s*:\s*(.*)$""")

/**
 * Reads turns from text. Lines that start with [mm:ss] begin a turn; a
 * "Speaker: text" line without a time is a hand-split turn at the previous
 * time; anything before the first turn (headers, rules) is ignored, and other
 * lines after a turn continue it. With [plain], the whole text is one untimed turn.
 */
fun parseTurns(text: String, plain: Boolean = false): List<Turn> {
    if (plain) return listOf(Turn(null, null, text.lines().filterNot { it.startsWith("#") }.joinToString(" ")))
    val turns = ArrayList<Turn>()
    for (raw in text.lines()) {
        val line = raw.trim()
        if (line.isEmpty()) continue
        val t = TIMED.matchEntire(line)
        if (t != null) {
            val (h, m, s) = Triple(t.groupValues[1], t.groupValues[2], t.groupValues[3])
            val start = (h.toIntOrNull() ?: 0) * 3600 + m.toInt() * 60 + s.toInt()
            turns += Turn(start, t.groupValues[4].ifBlank { null }?.trim(), t.groupValues[5])
            continue
        }
        if (turns.isEmpty()) continue
        val l = LABELLED.matchEntire(line)
        if (l != null) turns += Turn(turns.last().startS, l.groupValues[1], l.groupValues[2])
        else turns[turns.lastIndex] = turns.last().let { it.copy(text = it.text + " " + line) }
    }
    return turns
}

/** The "text" values in a review-sync.py pull JSON, decoded (no JSON library: a small string reader). */
fun jsonTexts(json: String): List<String> {
    val out = ArrayList<String>()
    val key = Regex(""""text"\s*:\s*"""")
    for (m in key.findAll(json)) {
        val sb = StringBuilder()
        var i = m.range.last + 1
        while (i < json.length && json[i] != '"') {
            val c = json[i]
            if (c == '\\' && i + 1 < json.length) {
                when (val e = json[i + 1]) {
                    'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> {}
                    'u' -> { sb.append(json.substring(i + 2, i + 6).toInt(16).toChar()); i += 4 }
                    else -> sb.append(e)
                }
                i += 2
            } else { sb.append(c); i++ }
        }
        out += sb.toString()
    }
    return out
}

/**
 * Your corrected reference, from any of: a pull JSON (only notes tagged
 * #correct), a folder of .txt notes, or one .md/.txt file. Turns are sorted by time.
 */
fun readReference(path: File): List<Turn> {
    val texts: List<String> = when {
        path.isDirectory -> path.listFiles { f -> f.extension in setOf("txt", "md") }!!.sortedBy { it.name }.map { it.readText() }
        path.extension == "json" -> jsonTexts(path.readText())
        else -> listOf(path.readText())
    }
    val tagged = texts.filter { Regex("""(?<![\w#])#correct(?!\w)""", RegexOption.IGNORE_CASE).containsMatchIn(it) }
    val use = if (path.extension == "json" || path.isDirectory) tagged else texts
    return use.flatMap { parseTurns(it) }.sortedBy { it.startS ?: 0 }
}

data class Range(val fromS: Int, val toS: Int) {
    fun has(s: Int?) = s == null || (s >= fromS && s < toS)
    override fun toString() = "${clock(fromS)}–${clock(toS)}"
}

fun clock(s: Int) = "%02d:%02d".format(s / 60, s % 60)

fun parseClock(t: String): Int {
    val p = t.split(":").map { it.toInt() }
    return p.fold(0) { acc, v -> acc * 60 + v }
}

data class Counts(var refWords: Int = 0, var same: Int = 0, var near: Int = 0, var changed: Int = 0, var leftOut: Int = 0, var added: Int = 0, var unclear: Int = 0) {
    val errors get() = near + changed + leftOut + added
    fun wer() = if (refWords == 0) 0.0 else 100.0 * errors / refWords
    fun werNearFixed() = if (refWords == 0) 0.0 else 100.0 * (changed + leftOut + added) / refWords
}

/** [right]: for each of your words, whether this engine wrote it (same word or same loose spelling). */
class Scored(val name: String, val range: Range, val counts: Counts, val pairs: Map<String, Int>, val right: BooleanArray = BooleanArray(0))

/** Scores [hyp] words against [ref] words: "from" = the engine's words, "to" = yours. */
fun score(name: String, range: Range, hypWords: List<String>, refWords: List<String>): Scored {
    val steps = WordAlign.align(hypWords, refWords)
    val c = Counts(refWords = refWords.count { !it.equals(WordAlign.UNCLEAR, true) })
    val pairs = HashMap<String, Int>()
    val right = BooleanArray(refWords.size)
    for (s in steps) {
        when (s.op) {
            Op.SAME -> { c.same++; if (s.to >= 0) right[s.to] = true }
            Op.NEAR -> { c.near++; pairs.merge("~ ${hypWords[s.from]} → ${refWords[s.to]}", 1, Int::plus) }
            Op.CHANGED -> { c.changed++; pairs.merge("${hypWords[s.from]} → ${refWords[s.to]}", 1, Int::plus) }
            Op.LEFT_OUT -> { c.added++; pairs.merge("+ extra: ${hypWords[s.from]}", 1, Int::plus) }
            Op.ADDED -> { c.leftOut++; pairs.merge("- missed: ${refWords[s.to]}", 1, Int::plus) }
            Op.UNCLEAR -> c.unclear++
        }
    }
    return Scored(name, range, c, pairs, right)
}

fun main(args: Array<String>) {
    if (args.firstOrNull() == "suggest") return suggestMain(args.drop(1)) // approve/decline measurement: Suggest.kt
    if (args.firstOrNull() == "breakdown") return breakdownMain(args.drop(1)) // errors by type: Breakdown.kt
    if (args.firstOrNull() == "align") return alignMain(args.drop(1)) // word-by-word verdicts for scripts: Align.kt
    if (args.size < 3) {
        System.err.println(
            """
            usage: transcript-score <reference> <out.md> <Name>=<file>[@mm:ss-mm:ss][:plain] ...
              reference: review-sync pull JSON, folder of #correct .txt notes, or one .md/.txt file
              Each engine's file: [mm:ss]/[h:mm:ss] lines (Trace excerpt, Google probe), or :plain for untimed text
              (Pixel Recorder). @range limits both the engine's lines and the reference to that stretch.
            """.trimIndent(),
        )
        kotlin.system.exitProcess(2)
    }
    val reference = readReference(File(args[0]))
    require(reference.isNotEmpty()) { "No reference turns found in ${args[0]} (need [mm:ss] lines, in #correct notes for JSON/folders)" }
    val out = File(args[1])
    val refEnd = (reference.last().startS ?: 0) + 60
    val results = ArrayList<Scored>()
    val speakerLines = ArrayList<String>()
    for (spec in args.drop(2)) {
        val plain = spec.endsWith(":plain")
        val s = spec.removeSuffix(":plain")
        val name = s.substringBefore('=')
        val rest = s.substringAfter('=')
        val file = File(rest.substringBefore('@'))
        val range = if ('@' in rest) rest.substringAfter('@').split('-').let { Range(parseClock(it[0]), parseClock(it[1])) } else Range(0, refEnd)
        val hypTurns = parseTurns(file.readText(), plain).filter { range.has(it.startS) }
        val refTurns = reference.filter { range.has(it.startS) }
        val sc = score(name, range, hypTurns.flatMap { WordAlign.words(it.text) }, refTurns.flatMap { WordAlign.words(it.text) })
        results += sc
        // Speaker labels: only engines whose lines carry them (Trace), matched to your turns by start time.
        if (hypTurns.any { it.speaker != null }) {
            var agree = 0; var differ = 0; var unmatched = 0
            val diffs = ArrayList<String>()
            for (r in refTurns) {
                val h = hypTurns.firstOrNull { it.startS == r.startS && it.speaker != null }
                when {
                    h == null || r.speaker == null -> unmatched++
                    norm(h.speaker!!) == norm(r.speaker) -> agree++
                    else -> { differ++; diffs += "[${clock(r.startS ?: 0)}] ${h.speaker} → ${r.speaker}" }
                }
            }
            speakerLines += "- **$name:** $agree of ${refTurns.size} turns keep their speaker, $differ changed, $unmatched without a match " +
                "(split by hand or no time)." + if (diffs.isNotEmpty()) " Changed: " + diffs.joinToString("; ") else ""
        }
    }
    out.writeText(report(args[0], reference, results, speakerLines) + versus(results))
    println("written $out")
    for (r in results) println("%-10s %s  WER %.1f%%  (near-misses fixed: %.1f%%)".format(r.name, r.range, r.counts.wer(), r.counts.werNearFixed()))
}

private fun norm(label: String) = label.lowercase().replace(" ", "")

/**
 * Each later engine against the first one on the same stretch (decision 167, clean-up experiment): how many of your
 * words it got right that the first got wrong ("fixed"), and the reverse ("broke"), plus extra
 * words. The clean-up pass bar is at least 3 fixed per broken word.
 */
fun versus(results: List<Scored>): String = buildString {
    val base = results.firstOrNull() ?: return@buildString
    val others = results.drop(1).filter { it.range == base.range && it.right.size == base.right.size }
    if (others.isEmpty()) return@buildString
    appendLine()
    appendLine("## Against ${base.name} (same stretch)")
    for (o in others) {
        val fixed = base.right.indices.count { !base.right[it] && o.right[it] }
        val broke = base.right.indices.count { base.right[it] && !o.right[it] }
        val ratio = if (broke == 0) "no word broken" else "%.1f fixed per broken word".format(fixed.toDouble() / broke)
        appendLine("- **${o.name}:** fixed $fixed, broke $broke ($ratio); extra words ${base.counts.added} → ${o.counts.added}; " +
            "WER %.1f %% → %.1f %%.".format(base.counts.wer(), o.counts.wer()))
    }
}

fun report(refPath: String, reference: List<Turn>, results: List<Scored>, speakerLines: List<String>): String = buildString {
    appendLine("# Transcript scores against your corrections (PRIVATE: stays in local-audio/)")
    appendLine()
    appendLine("Reference: `${File(refPath).name}`, ${reference.size} turns, ${reference.sumOf { t -> WordAlign.words(t.text).count { !it.equals(WordAlign.UNCLEAR, true) } }} words.")
    appendLine("Made by `tools/transcript-score` (decision 160). Words compared by loose Roman key; a near-miss is a word")
    appendLine("one small spelling step from yours (seet/sheet). \"[unclear]\" in your text is not counted either way.")
    appendLine()
    appendLine("| Engine | Stretch | Your words | Right | Near-miss | Wrong word | Missed | Extra | Word error rate | WER if near-misses were fixed |")
    appendLine("|---|---|---|---|---|---|---|---|---|---|")
    for (r in results) {
        val c = r.counts
        appendLine("| ${r.name} | ${r.range} | ${c.refWords} | ${c.same} | ${c.near} | ${c.changed} | ${c.leftOut} | ${c.added} | %.1f %% | %.1f %% |".format(c.wer(), c.werNearFixed()))
    }
    appendLine()
    appendLine("Word error rate = (near-misses + wrong + missed + extra) ÷ your words. Lower is better; it can pass 100 %.")
    if (speakerLines.isNotEmpty()) {
        appendLine()
        appendLine("## Speaker labels")
        speakerLines.forEach { appendLine(it) }
    }
    for (r in results) {
        appendLine()
        appendLine("## ${r.name}: most common mistakes (engine → you)")
        r.pairs.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(60).forEach {
            appendLine("- ${it.key}" + if (it.value > 1) " ×${it.value}" else "")
        }
    }
}
