package app.trace.android.correction

import app.trace.android.data.ConversationSegment
import app.trace.android.data.Fix
import app.trace.android.data.TestDatabase
import app.trace.speech.HindiText
import app.trace.speech.Romanizer
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * A measurement, not a check (decision 326): in a copy of a real trace.db, which fixes have a stored key that today's
 * keying of their words no longer gives ("stale": saved by an older build), and how many lines each would change if
 * it were keyed afresh. Skipped unless TRACE_FIX_KEYS_DB names a folder with trace.db and TRACE_FIX_KEYS_OUT a folder
 * for the private list (fix words and counts; never committed: local-audio/). Prints counts only.
 *
 *     TRACE_FIX_KEYS_DB=.../local-audio/trace-dev-db-backup-2026-12-08-late TRACE_FIX_KEYS_OUT=.../local-audio/fix-keys-2026-12-09 \
 *       ./gradlew --offline :app:testDebugUnitTest --tests '*FixKeysReport*'
 */
class FixKeysReport {

    @Test
    fun staleFixKeys() {
        val folder = System.getenv("TRACE_FIX_KEYS_DB")
        val outDir = System.getenv("TRACE_FIX_KEYS_OUT")
        assumeTrue("TRACE_FIX_KEYS_DB / TRACE_FIX_KEYS_OUT not set", !folder.isNullOrBlank() && !outDir.isNullOrBlank())
        val work = Files.createTempDirectory("fix-keys").toFile()
        try {
            for (name in listOf("trace.db", "trace.db-wal", "trace.db-shm")) File(folder!!, name).takeIf { it.isFile }?.copyTo(File(work, name))
            TestDatabase("jdbc:sqlite:" + File(work, "trace.db").absolutePath.replace(File.separatorChar, '/')).use { db -> report(db, File(outDir!!)) }
        } finally {
            work.deleteRecursively()
        }
    }

    private fun report(db: TestDatabase, out: File) {
        out.mkdirs()
        val fixes = db.rows("fixes").map {
            Fix(
                id = it["id"] as Long, fromKey = it["fromKey"] as String, fromText = it["fromText"] as String, toText = it["toText"] as String,
                mode = it["mode"] as String, timesSeen = (it["timesSeen"] as Long).toInt(), createdAt = it["createdAt"] as Long,
            )
        }
        fun today(f: Fix) = WordAlign.words(f.fromText).joinToString(" ") { WordAlign.key(it) }
        val stale = fixes.filter { it.fromKey != today(it) }
        val segments = db.rows("conversation_segments").map {
            ConversationSegment(
                id = it["id"] as Long, noteId = it["noteId"] as Long, startMs = it["startMs"] as Long, endMs = it["endMs"] as Long,
                speaker = (it["speaker"] as Long).toInt(), text = it["text"] as String,
                correctedText = it["correctedText"] as String?, correctedBy = (it["correctedBy"] as Long?)?.toInt(),
            )
        }
        val model = segments.associate { it.id to Romanizer.romanize(HindiText.format(it.text)) }
        val conversations = segments.map { it.noteId }.distinct().size

        data class Hit(val fix: Fix, val lines: Int, val notes: Int, val manual: Int, val everyday: Boolean)
        val hits = stale.map { f ->
            val probe = listOf(f.copy(fromKey = today(f), mode = Fix.ALWAYS))
            val hit = segments.filter { LineCorrection.applyFixes(model.getValue(it.id), probe) != null }
            Hit(f, hit.size, hit.map { it.noteId }.distinct().size, hit.count { it.correctedBy == ConversationSegment.BY_YOU }, LineCorrection.isEveryday(f.fromText))
        }
        // Net effect if every stale fix were re-keyed with its mode as it is (only automatic ones change lines):
        // lines whose fix-list text would change, leaving out the lines you corrected yourself (never touched).
        val rekeyed = fixes.map { if (it in stale) it.copy(fromKey = today(it)) else it }
        val changed = segments.filter { it.correctedBy != ConversationSegment.BY_YOU }
            .filter { LineCorrection.applyFixes(model.getValue(it.id), fixes) != LineCorrection.applyFixes(model.getValue(it.id), rekeyed) }

        // The proposal (decision 326): every fix keyed from its words at use time, and automatic fixes on everyday words
        // not applied until you choose "Always fix this". Lines that change against today, your own lines left out.
        val proposal = fixes.map { f -> f.copy(fromKey = today(f), mode = if (f.mode == Fix.AUTO && LineCorrection.isEveryday(f.fromText)) Fix.SUGGEST else f.mode) }
        val notYours = segments.filter { it.correctedBy != ConversationSegment.BY_YOU }
        fun diff(a: List<Fix>, b: List<Fix>) = notYours.filter { LineCorrection.applyFixes(model.getValue(it.id), a) != LineCorrection.applyFixes(model.getValue(it.id), b) }
        val proposed = diff(fixes, proposal)
        val everydayAutoNow = fixes.filter { it.mode == Fix.AUTO && LineCorrection.isEveryday(it.fromText) && it !in stale }
        val summary = buildString {
            appendLine("Fix keys in ${fixes.size} fixes, ${segments.size} lines in $conversations conversations (decision 326; counts only).")
            appendLine("(a) stale (stored key != today's keying of the words): ${stale.size}; by mode: " +
                stale.groupingBy { it.mode }.eachCount().entries.joinToString { "${it.key} ${it.value}" })
            appendLine("(b) lines they'd match if re-keyed (each alone, any mode): ${hits.sumOf { it.lines }} line-matches; " +
                "${hits.count { it.lines > 0 }} of ${stale.size} stale fixes match anything; " +
                "automatic ones only (AUTO/ALWAYS): ${hits.filter { it.fix.applies }.sumOf { it.lines }} line-matches.")
            appendLine("    Net, all stale fixes re-keyed with their modes as they are: ${changed.size} lines change in ${changed.map { it.noteId }.distinct().size} conversations (your own corrections left out).")
            appendLine("(c) everyday-word stale fixes: ${hits.count { it.everyday }} (automatic: ${hits.count { it.everyday && it.fix.applies }}), " +
                "${hits.filter { it.everyday && it.fix.applies }.sumOf { it.lines }} line-matches among the automatic ones.")
            appendLine("Proposal (keyed from the words at use time; automatic everyday-word fixes wait for Always): ${proposed.size} lines change in ${proposed.map { it.noteId }.distinct().size} conversations; " +
                "of these, lines where a current everyday-word automatic fix stops: ${notYours.count { s -> s in proposed && everydayAutoNow.any { LineCorrection.applyFixes(model.getValue(s.id), listOf(it.copy(fromKey = today(it)))) != null } }}. " +
                "Everyday-word automatic fixes that are NOT stale (would wait for Always): ${everydayAutoNow.size}.")
            appendLine("Always fixes on everyday words (they keep applying: Always is the confirmation): ${fixes.count { it.mode == Fix.ALWAYS && LineCorrection.isEveryday(it.fromText) }}.")
            appendLine("(d) of the line-matches, lines you corrected by hand: ${hits.sumOf { it.manual }} (applyFixes skips them: Conversations.applyFixes filters correctedBy != BY_YOU).")
        }
        File(out, "summary.txt").writeText(summary)
        File(out, "stale-fixes.tsv").writeText(buildString {
            appendLine("id\tmode\teveryday\tstoredKey\ttodayKey\tfrom\tto\tlines\tconversations\tyourLines")
            for (f in fixes.filter { it.mode == Fix.ALWAYS && LineCorrection.isEveryday(it.fromText) }) appendLine("${f.id}	ALWAYS everyday (keeps applying)	true	${f.fromKey}	${today(f)}	${f.fromText}	${f.toText}			")
            for (f in everydayAutoNow) appendLine("${f.id}	AUTO (not stale, would wait for Always)	true	${f.fromKey}	${today(f)}	${f.fromText}	${f.toText}			")
            for (h in hits.sortedByDescending { it.lines }) {
                appendLine("${h.fix.id}\t${h.fix.mode}\t${h.everyday}\t${h.fix.fromKey}\t${today(h.fix)}\t${h.fix.fromText}\t${h.fix.toText}\t${h.lines}\t${h.notes}\t${h.manual}")
            }
        })
        println(summary)
    }
}
