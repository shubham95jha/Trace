/*
 * The capture test (decisions 710-719): does what you capture come back through search?
 *
 * Two modes, both over the synthetic set in scripts/capture-test (no user data):
 *
 *   captureindex <embedding.litertlm> <export.json>
 *       Fills export.json's "chunks" the way the phone's NoteIndexer does: Chunker.chunk over each note's
 *       searchableText (text, title, image text, summary), each piece embedded as a DOCUMENT. Then asktest
 *       can run on it like on a real DB export.
 *
 *   capturesearch <embedding.litertlm> <export.json> <testset.json> <out.jsonl>
 *       The notes screen's search for each question's "search" words, as the app runs it:
 *       KeywordSearch.words -> NoteMatcher's rule (every word, as typed or by LooseRoman key, in
 *       text + title + image text + summary), newest first -> HybridSearch (AskRetrieval.keywordRanking,
 *       the vector index with the short-chunk bar, RRF, SearchTiers). One record per question with where each
 *       expected note lands: in the final list, in the keyword hits, in the meaning hits.
 *
 * NoteMatcher and HybridSearch themselves use Android's Note and Log, so their few lines of logic are repeated
 * here (marked); everything they call is the app's own code.
 */
package bench

import app.trace.ai.Chunker
import app.trace.ai.Rrf
import app.trace.ai.SearchTiers
import app.trace.ai.SearchTuning
import app.trace.ai.VectorIndex
import app.trace.ai.Vectors
import app.trace.ai.ask.AskRetrieval
import app.trace.ai.ask.RetrievalNote
import app.trace.android.search.KeywordSearch
import app.trace.android.search.LooseRoman
import app.trace.android.search.TaskMatcher
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.util.Base64

fun captureIndexBench(args: List<String>) {
    require(args.size == 2) { "captureindex <embedding> <export.json>" }
    val (embedFile, exportFile) = args.map(::File)
    val root = JsonParser.parseString(exportFile.readText()).asJsonObject
    val export = NotesExport.read(exportFile)
    val cache = File(System.getProperty("java.io.tmpdir"), "sumbench-cache").apply { mkdirs() }
    // INDEX_MISSING=1: keep the phone's vectors of notes that have some; embed only the others (decision 744).
    val keep = System.getenv("INDEX_MISSING") == "1"
    val chunks = if (keep) root.getAsJsonArray("chunks") else JsonArray()
    PcEmbedder(embedFile, cache).use { embedder ->
        for (note in export.notes) {
            if (note.transcriptPending || (keep && export.index.chunksOf(note.id).isNotEmpty())) continue
            val text = note.searchableText
            if (text.isBlank()) continue
            for (c in Chunker.chunk(text, Chunker.DEFAULT_MAX_TOKENS)) {
                val v = embedder.document(c.textOf(text))
                chunks.add(JsonObject().apply {
                    addProperty("noteId", note.id); addProperty("ordinal", c.ordinal)
                    addProperty("start", c.start); addProperty("end", c.end); addProperty("model", "embeddinggemma-2")
                    addProperty("vector", Base64.getEncoder().encodeToString(Vectors.toBytes(v)))
                })
            }
        }
    }
    root.add("chunks", chunks)
    exportFile.writeText(GsonBuilder().disableHtmlEscaping().create().toJson(root))
    println("Indexed ${export.notes.size} notes, ${chunks.size()} chunks")
}

fun captureSearchBench(args: List<String>) {
    require(args.size == 4) { "capturesearch <embedding> <export.json> <testset.json> <out.jsonl>" }
    val (embedFile, exportFile, testFile, outFile) = args.map(::File)
    val export = NotesExport.read(exportFile)
    val newestFirst = export.notes.filter { !it.transcriptPending }.sortedWith(compareByDescending<ExportedNote> { it.createdAt }.thenByDescending { it.id })
    // NoteMatcher.searchedText: text, title, attached images' text, summary.
    val searched = newestFirst.associate { it.id to (it.text + " " + it.title.orEmpty() + " " + it.imageText.orEmpty() + " " + it.summary.orEmpty()) }
    val looseKeys = searched.mapValues { LooseRoman.key(it.value).key }
    val gson = GsonBuilder().disableHtmlEscaping().create()
    val cache = File(System.getProperty("java.io.tmpdir"), "sumbench-cache").apply { mkdirs() }
    PcEmbedder(embedFile, cache).use { embedder ->
        outFile.bufferedWriter().use { out ->
            for (q in JsonParser.parseString(testFile.readText()).asJsonObject.getAsJsonArray("questions").map { it.asJsonObject }) {
                val query = q["search"]?.takeIf { !it.isJsonNull }?.asString ?: continue
                val words = KeywordSearch.words(query)
                // NoteMatcher.search: every word, as typed (ignoring case) or by its loose Roman key.
                val looseWords = words.map { LooseRoman.key(it).key }
                val keywordHits = newestFirst.filter { n ->
                    words.indices.all { i ->
                        searched[n.id]!!.contains(words[i], ignoreCase = true) ||
                            (looseWords[i].isNotBlank() && looseKeys[n.id]!!.contains(looseWords[i]))
                    }
                }.map { it.id }
                // HybridSearch.search, without a filter.
                val vector = embedder.query(query)
                val meaning = VectorIndex.notesOf(
                    export.index.search(vector, SearchTuning.VECTOR_DEPTH, SearchTuning.SIMILARITY_FLOOR, SearchTuning.RELATIVE_WINDOW, shortChunk = SearchTuning.SHORT_CHUNK_BAR),
                )
                val byId = export.notes.associateBy { it.id }
                val keywordRanked = AskRetrieval.keywordRanking(keywordHits.map { RetrievalNote(it, byId[it]!!.searchableText, byId[it]!!.createdAt, "") }, words.map { it.lowercase() })
                val keywordIds = keywordRanked + keywordHits.filter { it !in keywordRanked }
                val tiers = SearchTiers.split(Rrf.fuse(listOf(keywordIds, meaning)).map { it.id }, keywordIds)
                val shown = tiers.exact + tiers.related
                // Diagnostics: the best similarity of each expected note, floor or not.
                val expected = q.getAsJsonArray("expected_notes").map { it.asLong }
                val best = expected.associateWith { id -> export.index.chunksOf(id).maxOfOrNull { Vectors.dot(vector, it.vector) } }
                val record = JsonObject()
                record.addProperty("id", q["id"].asString)
                record.addProperty("search", query)
                record.add("shown", gson.toJsonTree(shown))
                // The "Tasks" group above the notes (decision 736), by index: tasks have ids 1..N in the synthetic set.
                val taskHits = TaskMatcher.search(export.tasks.withIndex().toList(), words, { it.value.title }, { it.value.done }).map { it.index + 1 }
                record.add("tasks", gson.toJsonTree(taskHits.take(TaskMatcher.MAX_SHOWN)))
                record.addProperty("exact_count", tiers.exact.size)
                record.add("keyword", gson.toJsonTree(keywordIds))
                record.add("meaning", gson.toJsonTree(meaning))
                record.add("best_similarity", gson.toJsonTree(best.mapKeys { it.key.toString() }))
                out.write(gson.toJson(record)); out.newLine()
                val ranks = expected.map { e -> shown.indexOf(e).let { if (it < 0) "-" else (it + 1).toString() } }
                println("[${q["id"].asString}] \"$query\": keyword ${keywordIds.size}, meaning ${meaning.size}, expected at ${ranks.joinToString(",")}")
            }
        }
    }
}
