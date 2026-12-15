package app.trace.android.correction

import app.trace.android.data.ConversationSegment
import app.trace.android.data.CorrectionEvent
import app.trace.android.data.Fix
import app.trace.android.data.TestDatabase
import app.trace.speech.HindiText
import app.trace.speech.Romanizer
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * A measurement, not a check (decisions 510–512): in a copy of a real trace.db, every place where a fix in your
 * fix list would change a word the model wrote, judged against the lines you corrected yourself:
 * - **right**: your line has the fix's words there;
 * - **wrong**: your line kept the model's word there ("paas", near, turned into "purse");
 * - **other**: you wrote something else there (both were wrong);
 * - **unjudged**: a line you didn't correct.
 * The line(s) a fix was learned from don't count: there it is right by construction.
 *
 * Counted for today's rule and for the rule of decision 510 ([LineCorrection.applies] with [FixContext]). Skipped
 * unless TRACE_FIX_CONTEXT_DB names a folder with trace.db and TRACE_FIX_CONTEXT_OUT a folder for the private
 * lists (words of your conversations: never committed, local-audio/). TRACE_FIX_CONTEXT_CHECKED ("12:0-420000")
 * names a stretch you checked line by line, where an uncorrected line counts as right as the model wrote it.
 *
 *     TRACE_FIX_CONTEXT_DB=.../local-audio/trace-dev-db-backup-2026-12-15-before-v12 \
 *     TRACE_FIX_CONTEXT_OUT=.../local-audio/fix-context-2026-12-16 TRACE_FIX_CONTEXT_CHECKED=12:0-420000 \
 *       ./gradlew --offline :app:testDebugUnitTest --tests '*FixContextReport*'
 */
class FixContextReport {

    @Test
    fun fixContext() {
        val folder = System.getenv("TRACE_FIX_CONTEXT_DB")
        val outDir = System.getenv("TRACE_FIX_CONTEXT_OUT")
        assumeTrue("TRACE_FIX_CONTEXT_DB / TRACE_FIX_CONTEXT_OUT not set", !folder.isNullOrBlank() && !outDir.isNullOrBlank())
        val work = Files.createTempDirectory("fix-context").toFile()
        try {
            for (name in listOf("trace.db", "trace.db-wal", "trace.db-shm")) File(folder!!, name).takeIf { it.isFile }?.copyTo(File(work, name))
            TestDatabase("jdbc:sqlite:" + File(work, "trace.db").absolutePath.replace(File.separatorChar, '/')).use { db ->
                report(db, File(outDir!!), System.getenv("TRACE_FIX_CONTEXT_CHECKED"))
            }
        } finally {
            work.deleteRecursively()
        }
    }

    private enum class Verdict { RIGHT, WRONG, OTHER, UNJUDGED, LEARNED_HERE }

    private class Firing(val fix: Fix, val seg: ConversationSegment, val at: Int, val len: Int, val verdict: Verdict, val snippet: String, val truth: String)

    private fun report(db: TestDatabase, out: File, checked: String?) {
        out.mkdirs()
        val fixes = db.rows("fixes").map {
            Fix(
                id = it["id"] as Long, fromKey = it["fromKey"] as String, fromText = it["fromText"] as String, toText = it["toText"] as String,
                mode = it["mode"] as String, timesSeen = (it["timesSeen"] as Long).toInt(), createdAt = it["createdAt"] as Long,
            )
        }
        val segments = db.rows("conversation_segments").map {
            ConversationSegment(
                id = it["id"] as Long, noteId = it["noteId"] as Long, startMs = it["startMs"] as Long, endMs = it["endMs"] as Long,
                speaker = (it["speaker"] as Long).toInt(), text = it["text"] as String,
                correctedText = it["correctedText"] as String?, correctedBy = (it["correctedBy"] as Long?)?.toInt(),
            )
        }
        val events = db.rows("correction_events").map {
            CorrectionEvent(
                id = it["id"] as Long, noteId = it["noteId"] as Long, startMs = it["startMs"] as Long, endMs = it["endMs"] as Long,
                modelText = it["modelText"] as String, beforeText = it["beforeText"] as String, afterText = it["afterText"] as String,
                createdAt = it["createdAt"] as Long,
            )
        }
        val model = segments.associate { it.id to Romanizer.romanize(HindiText.format(it.text)) }
        val (checkedNote, checkedRange) = checked?.split(':')?.let { (n, r) -> n.toLong() to r.split('-').let { (a, b) -> a.toLong()..b.toLong() } } ?: (-1L to LongRange.EMPTY)
        // What you said on a line, where we know it: your correction, or the model's words on a line you checked and left.
        val truth = segments.mapNotNull { s ->
            when {
                s.correctedBy == ConversationSegment.BY_YOU && s.correctedText != null -> s.id to s.correctedText!!
                s.noteId == checkedNote && s.startMs in checkedRange && s.correctedBy == null -> s.id to model.getValue(s.id)
                else -> null
            }
        }.toMap()
        val evidence = FixContext.from(events, segments, fixes, ::romanOf)
        fun learnedHere(f: Fix, s: ConversationSegment) = evidence.learnedOn(f).any { e -> e.noteId == s.noteId && e.startMs < s.endMs && s.startMs < e.endMs }

        // Every place each fix would fire, alone, on the model's words.
        val firings = ArrayList<Firing>()
        for (s in segments) {
            val words = WordAlign.words(model.getValue(s.id))
            val keys = words.map(WordAlign::key)
            val yours = truth[s.id]
            val steps = yours?.let { WordAlign.align(words, WordAlign.words(it)) }
            val yourWords = yours?.let { WordAlign.words(it) }
            for (f in fixes) {
                val fk = LineCorrection.keyOf(f).split(' ').filter { it.isNotEmpty() }
                if (fk.isEmpty()) continue
                for (i in 0..keys.size - fk.size) {
                    if (keys.subList(i, i + fk.size) != fk) continue
                    if (words.subList(i, i + fk.size).any { w -> w.any(Char::isDigit) }) continue
                    val snippet = words.subList(maxOf(0, i - 3), minOf(words.size, i + fk.size + 3)).joinToString(" ")
                    val verdict: Verdict
                    var told = ""
                    if (learnedHere(f, s)) verdict = Verdict.LEARNED_HERE
                    else if (steps == null) verdict = Verdict.UNJUDGED
                    else {
                        // Your words lined up with the model's words i until i+n (and any you added between them).
                        val range = i until i + fk.size
                        fun covers(st: WordAlign.Step) = st.from >= 0 && st.from <= range.last && st.fromEnd >= range.first
                        val first = steps.indexOfFirst(::covers)
                        val last = steps.indexOfLast(::covers)
                        val mine = if (first < 0) emptyList() else steps.subList(first, last + 1).filter { it.to >= 0 }.map { yourWords!![it.to] }
                        told = mine.joinToString(" ")
                        val mineKey = mine.joinToString("") { WordAlign.key(it) }
                        val toKey = WordAlign.words(f.toText).joinToString("") { WordAlign.key(it) }
                        val modelKey = fk.joinToString("")
                        verdict = when {
                            mineKey == modelKey -> Verdict.WRONG
                            mineKey == toKey -> Verdict.RIGHT
                            mineKey.isNotEmpty() && WordAlign.near(mineKey, toKey) && !WordAlign.near(mineKey, modelKey) -> Verdict.RIGHT
                            mineKey.isNotEmpty() && WordAlign.near(mineKey, modelKey) -> Verdict.WRONG
                            else -> Verdict.OTHER
                        }
                    }
                    firings += Firing(f, s, i, fk.size, verdict, snippet, told)
                }
            }
        }

        fun count(rule: (Firing) -> Boolean): Map<Verdict, Int> = firings.filter(rule).groupingBy { it.verdict }.eachCount()
        fun line(name: String, rule: (Firing) -> Boolean): String {
            val c = count(rule)
            val sel = firings.filter(rule)
            return "%-44s right %3d  wrong %3d  other %3d | unjudged %4d (lines %d, conversations %d) | where learned %d".format(
                name, c[Verdict.RIGHT] ?: 0, c[Verdict.WRONG] ?: 0, c[Verdict.OTHER] ?: 0, c[Verdict.UNJUDGED] ?: 0,
                sel.filter { it.verdict == Verdict.UNJUDGED }.map { it.seg.id }.distinct().size,
                sel.filter { it.verdict == Verdict.UNJUDGED }.map { it.seg.noteId }.distinct().size, c[Verdict.LEARNED_HERE] ?: 0,
            )
        }
        // Today's rule and the new one, fix by fix at each place (no longest-match competition between fixes).
        val today: (Firing) -> Boolean = { LineCorrection.applies(it.fix) }
        val new: (Firing) -> Boolean = { evidence.appliesAt(it.fix, WordAlign.words(model.getValue(it.seg.id)), it.at, exceptLine = it.seg.id) }
        val summary = buildString {
            appendLine("Fix list on real transcripts: ${fixes.size} fixes (${fixes.groupingBy { it.mode }.eachCount()}), ${segments.size} lines in " +
                "${segments.map { it.noteId }.distinct().size} conversations, ${truth.size} lines where we know what was said, ${events.size} corrections in the history.")
            appendLine("Each place a fix would change the model's words, judged against your own lines (decision 510; counts only):")
            appendLine(line("today: automatic + always", today))
            appendLine(line("  automatic one-word only", { today(it) && it.fix.mode == Fix.AUTO && it.len == 1 }))
            appendLine(line("  automatic 2-3 words", { today(it) && it.fix.mode == Fix.AUTO && it.len > 1 }))
            appendLine(line("  always", { today(it) && it.fix.mode == Fix.ALWAYS }))
            appendLine(line("new rule (decision 510)", new))
            appendLine(line("  automatic one-word only", { new(it) && it.fix.mode == Fix.AUTO && it.len == 1 }))
            appendLine(line("stopped by the new rule", { today(it) && !new(it) }))
            appendLine(line("started by the new rule", { !today(it) && new(it) }))
            appendLine(line("variant: one-word automatic only if seen 2+", { today(it) && (it.fix.mode != Fix.AUTO || it.len > 1 || it.fix.timesSeen >= 2) }))
            appendLine(line("variant: one-word automatic never (suggest)", { today(it) && (it.fix.mode != Fix.AUTO || it.len > 1) }))
            appendLine(line("variant: one-word automatic only in context", { today(it) && (it.fix.mode != Fix.AUTO || it.len > 1 || evidence.inContext(it.fix, WordAlign.words(model.getValue(it.seg.id)), it.at)) }))
            val moved = fixes.filter { !LineCorrection.paused(it) && evidence.onlyInContext(it) }
            appendLine("Fixes the new rule applies only in context (My fixes says so; paused everyday fixes not counted): ${moved.size}, by mode " +
                "${moved.groupingBy { it.mode }.eachCount()}; real word because you kept it ${moved.count { evidence.keptByYou(it) > 0 }}, " +
                "because the model writes it in ${FixContext.REAL_WORD_LINES}+ other lines ${moved.count { evidence.otherLines(it) >= FixContext.REAL_WORD_LINES }}; " +
                "with no context left (changes nothing now): ${moved.count { evidence.contextOf(it).isEmpty() }}.")
        }
        File(out, "summary.txt").writeText(summary)
        File(out, "firings.tsv").writeText(buildString {
            appendLine("fixId\tmode\twords\ttimesSeen\teveryday\tkeptByYou\totherLines\tcontext\tinContext\ttoday\tnew\tleft\tright\tleftEveryday\trightEveryday\tverdict\tnoteId\tlineId\tat\tfrom\tto\tyours\tsnippet")
            for (f in firings) {
                val w = WordAlign.words(model.getValue(f.seg.id))
                appendLine(listOf(
                    f.fix.id, f.fix.mode, f.len, f.fix.timesSeen, LineCorrection.isEveryday(f.fix.fromText), evidence.keptByYou(f.fix), evidence.otherLines(f.fix),
                    evidence.contextOf(f.fix).joinToString(","), evidence.inContext(f.fix, w, f.at), today(f), new(f),
                    w.getOrNull(f.at - 1)?.let(WordAlign::key) ?: "", w.getOrNull(f.at + f.len)?.let(WordAlign::key) ?: "",
                    w.getOrNull(f.at - 1)?.let { LineCorrection.isCommon(WordAlign.key(it)) } ?: false,
                    w.getOrNull(f.at + f.len)?.let { LineCorrection.isCommon(WordAlign.key(it)) } ?: false, f.verdict, f.seg.noteId, f.seg.id, f.at,
                    f.fix.fromText, f.fix.toText, f.truth, f.snippet,
                ).joinToString("\t"))
            }
        })
        println(summary)
    }

    private fun romanOf(modelText: String) = Romanizer.romanize(HindiText.format(modelText))
}
