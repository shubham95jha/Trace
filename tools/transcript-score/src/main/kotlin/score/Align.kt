package score

import app.trace.android.correction.WordAlign
import app.trace.android.correction.WordAlign.Op
import java.io.File

/*
 * "Align" mode (decisions 500-509, scripts/transcript-eval): word-by-word verdicts for one or more engines, so a
 * script can join them with things the model knows about each word (its confidence) and score many variants in one run.
 *
 *   align <reference.md> <mm:ss-mm:ss | all> <out dir> <Name>=<words.tsv> ...
 *
 * words.tsv: one model word per line, "id<TAB>startSeconds<TAB>word". startSeconds is the start of the line (turn) the
 * word belongs to; with a range, only words whose line starts inside it are scored, and only your lines that start
 * inside it, exactly like the main mode's @range. Each word goes through WordAlign.words (punctuation dropped; a
 * word the regex splits gives several tokens with the same id).
 *
 * Writes <out dir>/<Name>.align.tsv:
 *   H<TAB>id<TAB>token<TAB>op<TAB>your word<TAB>your word's index   one row per model token: SAME, NEAR, CHANGED, EXTRA (index -1), UNCLEAR
 *   M<TAB>id<TAB><TAB>MISSED<TAB>your word<TAB>index                a word of yours the model didn't write; id = the model token before it (-1 at the start)
 * and prints "Name  ref N  same S  near n  changed c  missed m  extra e  WER x %" per engine.
 * The counts are the main mode's (same alignment, same WER). Output contains personal speech: local-audio/ only.
 */
fun alignMain(args: List<String>) {
    require(args.size >= 4) { "align <reference.md> <mm:ss-mm:ss|all> <out dir> <Name>=<words.tsv> ..." }
    val reference = readReference(File(args[0]))
    val range = if (args[1] == "all") null else args[1].split('-').let { Range(parseClock(it[0]), parseClock(it[1])) }
    val outDir = File(args[2]).apply { mkdirs() }
    val refWords = reference.filter { range?.has(it.startS) ?: true }.flatMap { WordAlign.words(it.text) }
    for (spec in args.drop(3)) {
        val name = spec.substringBefore('=')
        val ids = ArrayList<Int>()
        val hyp = ArrayList<String>()
        for (line in File(spec.substringAfter('=')).readLines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val parts = line.split('\t')
            if (parts.size < 3) continue
            val start = parts[1].toDouble().toInt()
            if (range != null && !range.has(start)) continue
            for (w in WordAlign.words(parts[2])) { ids += parts[0].toInt(); hyp += w }
        }
        val c = Counts(refWords = refWords.count { !it.equals(WordAlign.UNCLEAR, true) })
        var lastId = -1
        val out = StringBuilder()
        for (s in WordAlign.align(hyp, refWords)) {
            when (s.op) {
                Op.SAME -> { c.same++; lastId = ids[s.from]; out.append("H\t${ids[s.from]}\t${hyp[s.from]}\tSAME\t${refWords[s.to]}\t${s.to}\n") }
                Op.NEAR -> { c.near++; lastId = ids[s.from]; out.append("H\t${ids[s.from]}\t${hyp[s.from]}\tNEAR\t${refWords[s.to]}\t${s.to}\n") }
                Op.CHANGED -> { c.changed++; lastId = ids[s.from]; out.append("H\t${ids[s.from]}\t${hyp[s.from]}\tCHANGED\t${refWords[s.to]}\t${s.to}\n") }
                Op.LEFT_OUT -> { c.added++; lastId = ids[s.from]; out.append("H\t${ids[s.from]}\t${hyp[s.from]}\tEXTRA\t\t-1\n") }
                Op.ADDED -> { c.leftOut++; out.append("M\t$lastId\t\tMISSED\t${refWords[s.to]}\t${s.to}\n") }
                Op.UNCLEAR -> {
                    c.unclear++
                    if (s.from >= 0) for (i in s.from..s.fromEnd) { lastId = ids[i]; out.append("H\t${ids[i]}\t${hyp[i]}\tUNCLEAR\t\t${s.to}\n") }
                    else out.append("M\t$lastId\t\tUNCLEAR\t${refWords[s.to]}\t${s.to}\n")
                }
            }
        }
        File(outDir, "$name.align.tsv").writeText(out.toString())
        println("%-24s ref %d  same %d  near %d  changed %d  missed %d  extra %d  WER %.2f %%".format(
            name, c.refWords, c.same, c.near, c.changed, c.leftOut, c.added, c.wer()))
    }
}
