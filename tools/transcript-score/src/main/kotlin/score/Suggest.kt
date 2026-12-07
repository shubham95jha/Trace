package score

import app.trace.android.correction.WordAlign
import app.trace.android.correction.WordAlign.Op
import java.io.File

/*
 * "Suggest" mode (decision 167, approve/decline idea): if Gemma's changes were shown as suggestions you approve or
 * decline, how many would be right? Compares, line by line, the model's line, Gemma's line(s) and your corrected
 * line (files from scripts/corrections-export.py and the summary-bench cleanup mode: same lines, same order).
 *
 * A suggestion is one word-level edit from the model's line to Gemma's: a replaced word, a deleted word or an added
 * word. It is RIGHT when your correction did the same: the replacement is your word (same loose spelling), the
 * deleted word is one you removed, the added word is one you added. Words inside your "[unclear]" aren't judged.
 *
 *   suggest <reference.md> <model.md> <out.md> <run1.md> [run2.md ...]
 */

data class Edit(val kind: Char, val at: Int, val key: String) // kind: S replace, D delete, I insert (after model word `at`)

private class Truth(model: List<String>, ref: List<String>) {
    val refKeyAt = arrayOfNulls<String>(model.size) // the word you wrote for model word i (null: you removed it)
    val right = BooleanArray(model.size)            // model word i was already right
    val unjudged = BooleanArray(model.size)         // inside your [unclear]
    val missed = HashMap<String, Int>()              // words you added, by key
    var changes = 0                                  // your corrections in this line, in edits

    init {
        for (s in WordAlign.align(model, ref)) {
            when (s.op) {
                Op.SAME -> { right[s.from] = true; refKeyAt[s.from] = WordAlign.key(ref[s.to]) }
                Op.NEAR, Op.CHANGED -> { refKeyAt[s.from] = WordAlign.key(ref[s.to]); changes++ }
                Op.LEFT_OUT -> changes++
                Op.ADDED -> { missed.merge(WordAlign.key(ref[s.to]), 1, Int::plus); changes++ }
                Op.UNCLEAR -> for (i in s.from..s.fromEnd) if (i in unjudged.indices) unjudged[i] = true
            }
        }
    }
}

fun edits(model: List<String>, hyp: List<String>): List<Edit> {
    var last = -1
    val out = ArrayList<Edit>()
    for (s in WordAlign.align(model, hyp)) {
        when (s.op) {
            Op.SAME, Op.UNCLEAR -> last = maxOf(last, s.fromEnd)
            Op.NEAR, Op.CHANGED -> { out += Edit('S', s.from, WordAlign.key(hyp[s.to])); last = s.from }
            Op.LEFT_OUT -> { out += Edit('D', s.from, ""); last = s.from }
            Op.ADDED -> out += Edit('I', last, WordAlign.key(hyp[s.to]))
        }
    }
    return out
}

class Tally(val name: String) {
    var suggestions = 0; var right = 0; var unjudged = 0
    var linesTouched = 0; var linesAllRight = 0; var linesNoneRight = 0
    var userChanges = 0
    val precision get() = if (suggestions - unjudged == 0) 0.0 else 100.0 * right / (suggestions - unjudged)
    val recall get() = if (userChanges == 0) 0.0 else 100.0 * right / userChanges
    val linePrecision get() = if (linesTouched == 0) 0.0 else 100.0 * linesAllRight / linesTouched
}

private fun judge(t: Truth, line: List<Edit>, tally: Tally) {
    tally.userChanges += t.changes
    if (line.isEmpty()) return
    tally.linesTouched++
    val missed = HashMap(t.missed)
    var ok = 0; var judged = 0
    for (e in line) {
        if (e.kind != 'I' && e.at in t.unjudged.indices && t.unjudged[e.at]) { tally.unjudged++; tally.suggestions++; continue }
        judged++
        val right = when (e.kind) {
            'S' -> !t.right[e.at] && t.refKeyAt[e.at] == e.key
            'D' -> !t.right[e.at] && t.refKeyAt[e.at] == null
            else -> (missed[e.key] ?: 0) > 0 && run { missed.merge(e.key, -1, Int::plus); true }
        }
        tally.suggestions++
        if (right) { tally.right++; ok++ }
    }
    if (judged > 0 && ok == judged) tally.linesAllRight++
    if (ok == 0) tally.linesNoneRight++
}

private val HEAD = Regex("""^\s*\[[0-9:]+]\s*[^:]+:\s*""")
private fun body(line: String) = WordAlign.words(line.replace(HEAD, ""))
private fun lines(path: String) = File(path).readLines().filter { it.isNotBlank() }.map(::body)

fun suggestMain(args: List<String>) {
    require(args.size >= 4) { "suggest <reference.md> <model.md> <out.md> <run1.md> [run2.md ...]" }
    val ref = lines(args[0]); val model = lines(args[1]); val runs = args.drop(3).map { File(it).nameWithoutExtension to lines(it) }
    require(ref.size == model.size && runs.all { it.second.size == model.size }) { "files must have the same lines" }
    val truths = model.indices.map { Truth(model[it], ref[it]) }
    val perRun = runs.map { (name, hyp) -> name to model.indices.map { edits(model[it], hyp[it]) } }
    val tallies = ArrayList<Tally>()
    fun measure(name: String, chosen: List<List<Edit>>) {
        val t = Tally(name); model.indices.forEach { judge(truths[it], chosen[it], t) }; tallies += t
    }
    for ((name, e) in perRun) measure(name, e)
    val first = perRun.first()
    for (n in 1..3) measure("${first.first}, lines with ≤ $n change${if (n > 1) "s" else ""}", first.second.map { if (it.size <= n) it else emptyList() })
    if (perRun.size > 1) {
        // Agreement: only edits every run made (same kind, same place, same word).
        val agreed = model.indices.map { i -> perRun.map { it.second[i].toSet() }.reduce { a, b -> a intersect b }.toList() }
        measure("made by all ${perRun.size} runs", agreed)
        measure("made by all ${perRun.size} runs, lines with ≤ 2", agreed.map { if (it.size <= 2) it else emptyList() })
        // Majority: edits at least 2 runs made.
        if (perRun.size >= 3) {
            val majority = model.indices.map { i -> perRun.flatMap { it.second[i].toSet() }.groupingBy { it }.eachCount().filter { it.value >= 2 }.keys.toList() }
            measure("made by ≥ 2 of ${perRun.size} runs", majority)
        }
    }
    val report = buildString {
        appendLine("# Gemma as suggestions: precision and recall against your corrections (PRIVATE)")
        appendLine()
        appendLine("${model.size} lines. Your corrections in these lines: ${truths.sumOf { it.changes }} word edits, on ${truths.count { it.changes > 0 }} lines.")
        appendLine("Right = your correction made the same change (same loose spelling). Precision counts judged suggestions only.")
        appendLine()
        appendLine("| Variant | Suggestions | Right | Precision | Recall (of your edits) | Lines with a suggestion | Lines all right | Lines none right |")
        appendLine("|---|---|---|---|---|---|---|---|")
        for (t in tallies) appendLine("| ${t.name} | ${t.suggestions} | ${t.right} | %.0f %% | %.0f %% | ${t.linesTouched} of ${model.size} | ${t.linesAllRight} (%.0f %%) | ${t.linesNoneRight} |".format(t.precision, t.recall, t.linePrecision))
    }
    File(args[2]).writeText(report)
    println(report)
}
