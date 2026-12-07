package score

import app.trace.android.correction.WordAlign
import app.trace.android.correction.WordAlign.Op
import java.io.File

/*
 * "Breakdown" mode: every word error of one engine against your corrections, one per row, for sorting by type
 * (dropped / names / wrong / spelling / extra) by hand or with a label file. Same alignment as the score (the whole
 * stretch at once), so the rows add up to the score's error count.
 *
 *   breakdown <reference.md> <engine.md> <out.tsv> [labels.tsv] [same.tsv]
 *
 * same.tsv ("engineWord<TAB>yourWord" lines): words that are the SAME word written differently (Devanagari vs Roman
 * for an English word, a number written as a word vs digits, a stray vowel mark). The engine's word is read as yours
 * before aligning (your words too, so a word you spell two ways matches either), so these stop counting as errors and stop pulling the alignment off track. The difference between
 * the error count without and with this list is the "spelling/script" share of the score.
 *
 * Without labels: writes the rows (PRIVATE: your words, with a few words of your text around each).
 * With labels ("engineWord<TAB>yourWord<TAB>type" lines, "*" matches any word; first match wins): also prints
 * counts per type and each type's share of the word error rate. Output contains personal speech: local-audio/ only.
 */

class ErrorRow(val op: Op, val line: Int, val hyp: String, val ref: String, val context: String)

fun errorRows(reference: List<Turn>, engine: List<Turn>, same: Map<String, String> = emptyMap()): Pair<List<ErrorRow>, Int> {
    val refWords = ArrayList<String>(); val refLine = ArrayList<Int>()
    reference.forEachIndexed { i, t -> WordAlign.words(t.text).forEach { refWords += it; refLine += i } }
    val hypWords = ArrayList<String>(); val hypLine = ArrayList<Int>()
    engine.forEachIndexed { i, t -> WordAlign.words(t.text).forEach { hypWords += same[it] ?: it; hypLine += i } }
    fun around(to: Int) = refWords.subList(maxOf(0, to - 3), minOf(refWords.size, to + 4)).joinToString(" ")
    val rows = ArrayList<ErrorRow>()
    var lastTo = 0
    // Your words go through the same list, so one word you spell two ways ("aur" and "or") matches either.
    for (s in WordAlign.align(hypWords, refWords.map { same[it] ?: it })) {
        if (s.to >= 0) lastTo = s.to
        when (s.op) {
            Op.NEAR, Op.CHANGED -> rows += ErrorRow(s.op, refLine[s.to], hypWords[s.from], refWords[s.to], around(s.to))
            Op.ADDED -> rows += ErrorRow(s.op, refLine[s.to], "", refWords[s.to], around(s.to))
            Op.LEFT_OUT -> rows += ErrorRow(s.op, refLine.getOrElse(lastTo) { 0 }, hypWords[s.from], "", around(lastTo)) // your line nearby: the engine may have more lines
            else -> {}
        }
    }
    return rows to refWords.count { !it.equals(WordAlign.UNCLEAR, true) }
}

fun breakdownMain(args: List<String>) {
    require(args.size >= 3) { "breakdown <reference.md> <engine.md> <out.tsv> [labels.tsv]" }
    val reference = parseTurns(File(args[0]).readText())
    val engine = parseTurns(File(args[1]).readText())
    val same = args.getOrNull(4)?.let { File(it).readLines() }.orEmpty()
        .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('	') }.filter { it.size >= 2 }
        .associate { it[0].trim() to it[1].trim() }
    if (same.isNotEmpty()) println("Without the same-word list: ${errorRows(reference, engine).first.size} errors")
    val (rows, words) = errorRows(reference, engine, same)
    val labels = args.getOrNull(3)?.let { File(it).readLines() }.orEmpty()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { it.split('\t') }.filter { it.size >= 3 }
        .map { Triple(it[0].trim(), it[1].trim(), it[2].trim()) }
    fun matches(pattern: String, word: String) = pattern == "*" || WordAlign.key(pattern) == WordAlign.key(word) || pattern == word
    fun typeOf(r: ErrorRow): String {
        labels.firstOrNull { (h, f, _) -> matches(h, r.hyp.ifEmpty { "-" }) && matches(f, r.ref.ifEmpty { "-" }) }?.let { return it.third }
        return when (r.op) { Op.ADDED -> "dropped"; Op.LEFT_OUT -> "extra"; else -> "wrong" }
    }
    File(args[2]).writeText(buildString {
        appendLine("line\ttime\tspeaker\top\tengine\tyours\ttype\tyour text around it")
        for (r in rows) {
            val t = reference[r.line]
            appendLine("${r.line + 1}\t${t.startS?.let(::clock) ?: ""}\t${t.speaker ?: ""}\t${r.op}\t${r.hyp}\t${r.ref}\t${typeOf(r)}\t${r.context}")
        }
    })
    println("${rows.size} errors over $words of your words (WER %.1f %%) -> ${args[2]}".format(100.0 * rows.size / words))
    if (labels.isNotEmpty()) {
        val byType = rows.groupingBy(::typeOf).eachCount().entries.sortedByDescending { it.value }
        for ((type, n) in byType) println("%-10s %4d  %5.1f %% of errors  %4.1f WER points".format(type, n, 100.0 * n / rows.size, 100.0 * n / words))
    }
}
