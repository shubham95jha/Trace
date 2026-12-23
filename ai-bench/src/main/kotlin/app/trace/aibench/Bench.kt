package app.trace.aibench

import android.content.Context
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import app.trace.ai.AiModel
import app.trace.ai.AiModels
import app.trace.ai.ChunkHit
import app.trace.ai.Chunker
import app.trace.ai.EmbedKind
import app.trace.ai.IndexedChunk
import app.trace.ai.LiteRtEmbedder
import app.trace.ai.LiteRtLlm
import app.trace.ai.Rrf
import app.trace.ai.VectorIndex
import app.trace.ai.Vectors
import app.trace.ai.GemmaText
import app.trace.ai.ask.AnswerStyle
import app.trace.ai.ask.AskPrompt
import app.trace.ai.ask.AskRetrieval
import app.trace.ai.ask.Citations
import app.trace.ai.ask.QuestionLanguage
import app.trace.ai.ask.RetrievalNote
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import org.json.JSONObject

/**
 * The measurements (semantic-search.md / ask.md "What to measure"). Everything is
 * logged with tag AiBench and appended to a report file in the app's external
 * files folder, which the PC pulls with adb.
 *
 * Models: pushed by adb to <external files>/models/<file>, then copied once into
 * the app's internal storage with SHA-256 checked while copying, exactly like
 * Trace's import (so this also measures the import speed).
 */
class Bench(private val context: Context, private val scope: CoroutineScope, private val log: (String) -> Unit) {

    private val modelsIn = File(context.getExternalFilesDir(null), "models")
    private val modelsDir = File(context.filesDir, "models")
    private val cacheDir = File(context.cacheDir, "litertlm").apply { mkdirs() }
    private val today = LocalDate.now()
    private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    private fun dateOf(daysAgo: Int) = today.minusDays(daysAgo.toLong()).format(dateFormat)

    /** Copies the model in (hash checked) if it isn't there yet; returns the internal file. */
    fun install(model: AiModel): File {
        val target = File(File(modelsDir, model.folder), model.fileName)
        if (target.length() == model.sizeBytes) return target
        val source = File(modelsIn, model.fileName)
        check(source.length() == model.sizeBytes) { "Push ${model.fileName} to $source first (has ${source.length()} bytes)" }
        target.parentFile!!.mkdirs()
        val started = SystemClock.elapsedRealtime()
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(source).use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    output.write(buffer, 0, n)
                }
                output.fd.sync()
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        val ms = SystemClock.elapsedRealtime() - started
        log("import ${model.fileName}: ${ms} ms (${"%.0f".format(model.sizeBytes / 1e6 / (ms / 1000.0))} MB/s), sha256 ok=${hash == model.sha256}")
        check(hash == model.sha256) { "Hash mismatch: $hash" }
        source.delete() // frees the pushed copy
        return target
    }

    suspend fun embeddings(useGpu: Boolean) {
        log("== Embeddings (${if (useGpu) "GPU" else "CPU"}) · thermal ${thermal()}")
        val file = install(AiModels.embeddingGemma2Text)
        val embedder = LiteRtEmbedder(file, AiModels.embeddingGemma2Text.versionTag, scope, cacheDir, useGpu, idleCloseMs = 600_000)

        // Load + first call.
        var t = SystemClock.elapsedRealtime()
        val first = embedder.embed("hello", EmbedKind.QUERY)
        log("load+first embed: ${SystemClock.elapsedRealtime() - t} ms (load ${embedder.lastLoadMs} ms), dims=${first.size}, ${mem()}")

        // Speed per chunk: short, ~200-token, Devanagari.
        val samples = mapOf(
            "short EN (~8 tok)" to "Buy milk and eggs on the way home.",
            "short Hinglish (~20 tok)" to BenchData.notes[0].text,
            "Devanagari (~40 tok)" to BenchData.notes[4].text,
            "~200 tok EN" to BenchData.notes.first { it.id == 26L }.text, // the long parenting note
        )
        for ((label, text) in samples) {
            val times = (1..5).map {
                val s = SystemClock.elapsedRealtime()
                embedder.embed(text, EmbedKind.DOCUMENT)
                SystemClock.elapsedRealtime() - s
            }
            log("embed $label: est ${Chunker.estimateTokens(text)} tok, ms ${times.joinToString()} (median ${times.sorted()[2]})")
        }

        // Index the synthetic notes.
        val index = VectorIndex()
        t = SystemClock.elapsedRealtime()
        var chunkCount = 0
        for (n in BenchData.notes) {
            val chunks = Chunker.chunk(n.text)
            index.put(n.id, chunks.map { c -> IndexedChunk(n.id, c.ordinal, c.start, c.end, embedder.embed(c.textOf(n.text), EmbedKind.DOCUMENT)) })
            chunkCount += chunks.size
        }
        val indexMs = SystemClock.elapsedRealtime() - t
        log("indexed ${BenchData.notes.size} notes / $chunkCount chunks in $indexMs ms (${indexMs / chunkCount} ms per chunk), ${mem()}")

        // Quality: top-5 hits for vector, keyword and hybrid.
        val retrievalNotes = BenchData.notes.map { RetrievalNote(it.id, it.text, -it.daysAgo.toLong(), it.kind) }
        var vecHit = 0
        var kwHit = 0
        var hybHit = 0
        var judged = 0
        for (q in BenchData.queries) {
            val qv = embedder.embed(q.text, EmbedKind.QUERY)
            val all = index.search(qv, 50, floor = -1f)
            val vecNotes = VectorIndex.notesOf(all).take(5)
            val kw = AskRetrieval.keywordRanking(retrievalNotes, AskRetrieval.keywords(q.text))
            val floored = VectorIndex.notesOf(
                index.search(qv, 30, FLOOR, app.trace.ai.SearchTuning.RELATIVE_WINDOW, app.trace.ai.SearchTuning.SHORT_CHUNK_BAR),
            )
            // The same without the short-note bar (decision 136), to see what it removed.
            val unbarred = VectorIndex.notesOf(index.search(qv, 30, FLOOR, app.trace.ai.SearchTuning.RELATIVE_WINDOW))
            val hybrid = Rrf.fuse(listOf(kw.take(30), floored.take(30))).map { it.id }.take(5)
            val top = all.distinctBy { it.noteId }.take(3).joinToString { "#${it.noteId}=${"%.3f".format(it.score)}" }
            val relevantScores = q.relevant.joinToString { id -> "#$id=${"%.3f".format(all.firstOrNull { it.noteId == id }?.score ?: Float.NaN)}" }
            if (q.relevant.isNotEmpty()) {
                judged++
                if (vecNotes.any { it in q.relevant }) vecHit++
                if (kw.take(5).any { it in q.relevant }) kwHit++
                if (hybrid.any { it in q.relevant }) hybHit++
            }
            log("q [${q.language}] \"${q.text}\": kept ${floored.size} vec ${vecNotes} kw ${kw.take(5)} hybrid ${hybrid} | top $top | relevant $relevantScores")
            val shortScores = listOf(27L, 28L, 29L).joinToString { id -> "#$id=${"%.3f".format(all.firstOrNull { it.noteId == id }?.score ?: Float.NaN)}" }
            log("   short notes $shortScores | bar removed ${unbarred - floored.toSet()} | kept-rank of relevant ${q.relevant.map { floored.indexOf(it) + 1 }}")
            // Score spread over every note (best chunk per note): how far do hits stand out?
            val perNote = all.distinctBy { it.noteId }.map { it.score }
            val mean = perNote.average()
            val sd = kotlin.math.sqrt(perNote.sumOf { (it - mean) * (it - mean) } / perNote.size)
            val z = all.distinctBy { it.noteId }.take(3).joinToString { "#${it.noteId} z=${"%.2f".format((it.score - mean) / sd)}" }
            val gap = if (perNote.size > 1) perNote[0] - perNote[1] else 0f
            log("   spread: mean ${"%.3f".format(mean)} sd ${"%.3f".format(sd)} top-gap ${"%.3f".format(gap)} | $z")
        }
        log("top-5 hit rate over $judged queries: vector $vecHit, keyword $kwHit, hybrid $hybHit (floor $FLOOR)")

        // Brute-force search speed at larger sizes (random unit vectors, 768 dims).
        for (n in listOf(1_000, 10_000, 50_000)) {
            val big = VectorIndex()
            val rnd = Random(42)
            var id = 0L
            repeat(n) { big.put(id++, listOf(IndexedChunk(id, 0, 0, 1, Vectors.normalize(FloatArray(first.size) { rnd.nextFloat() - 0.5f })))) }
            val q = Vectors.normalize(FloatArray(first.size) { rnd.nextFloat() - 0.5f })
            big.search(q, 30, 0.3f) // warm-up
            val times = (1..5).map { val s = SystemClock.elapsedRealtime(); big.search(q, 30, -1f); SystemClock.elapsedRealtime() - s }
            log("search over $n chunks: ms ${times.joinToString()}")
        }
        log("after: ${mem()} · thermal ${thermal()}")
        embedder.close()
    }

    suspend fun ask(preferGpu: Boolean, questions: List<BenchData.Question> = BenchData.questions) {
        log("== Ask (${if (preferGpu) "GPU preferred" else "CPU"}) · thermal ${thermal()}")
        // 1. Retrieval with the embedding model, which is then closed before Gemma loads (one heavy model at a time).
        val embedFile = install(AiModels.embeddingGemma2Text)
        val embedder = LiteRtEmbedder(embedFile, AiModels.embeddingGemma2Text.versionTag, scope, cacheDir, useGpu = false, idleCloseMs = 600_000)
        val index = VectorIndex()
        for (n in BenchData.notes) {
            index.put(n.id, Chunker.chunk(n.text).map { c -> IndexedChunk(n.id, c.ordinal, c.start, c.end, embedder.embed(c.textOf(n.text), EmbedKind.DOCUMENT)) })
        }
        val notes = BenchData.notes.associate { it.id to RetrievalNote(it.id, it.text, -it.daysAgo.toLong(), it.kind) }
        val daysAgo = BenchData.notes.associate { -it.daysAgo.toLong() to it.daysAgo }
        val prepared = questions.map { q ->
            val hits: List<ChunkHit> = index.search(embedder.embed(q.text, EmbedKind.QUERY), 30, FLOOR, app.trace.ai.SearchTuning.RELATIVE_WINDOW)
            val words = AskRetrieval.keywords(q.text)
            val sources = AskRetrieval.select(notes, hits, AskRetrieval.keywordRanking(notes.values.toList(), words), words, { dateOf(daysAgo.getValue(it)) })
            q to sources
        }
        embedder.close()

        // 2. Gemma. LiteRT-LM's own speed counters (prefill/decode tokens per second) are off unless asked for.
        @OptIn(com.google.ai.edge.litertlm.ExperimentalApi::class)
        com.google.ai.edge.litertlm.ExperimentalFlags.enableBenchmark = true
        val llm = LiteRtLlm(install(AiModels.gemma4E2B), cacheDir)
        val t = SystemClock.elapsedRealtime()
        val backend = llm.load(preferGpu)
        log("Gemma load: ${SystemClock.elapsedRealtime() - t} ms on $backend${llm.gpuError?.let { " (GPU failed: $it)" } ?: ""}, ${mem()}")
        val cacheFiles = cacheDir.listFiles().orEmpty().joinToString { "${it.name}=${it.length() / 1_000_000} MB" }
        log("cache dir: $cacheFiles")
        val system = AskPrompt.systemInstruction(today.format(dateFormat))
        for ((q, sources) in prepared) {
            log("Q [${q.language}] ${q.text} → sources ${sources.map { "[${it.number}]=#${it.noteId}" }}")
            if (sources.isEmpty()) {
                log("  gate: nothing relevant, model not called")
                continue
            }
            val answer = StringBuilder()
            val pieces = mutableListOf<String>()
            llm.generate(system, AskPrompt.userMessage(sources, q.text), preferGpu).collect { answer.append(it); if (pieces.size < 5) pieces += it }
            val checked = Citations.check(answer.toString(), sources.size)
            val citedNotes = checked.cited.map { n -> sources[n - 1].noteId }
            val s = llm.lastStats
            log("  A: ${answer.toString().replace('\n', ' ')}")
            log("  first pieces: ${pieces.joinToString(" | ") { "'$it'" }}")
            log("  cited notes $citedNotes (expected ${q.expect}), notFound=${checked.notFound}, uncited=${checked.uncited}")
            log("  ttft ${s?.timeToFirstTokenMs} ms, total ${s?.totalMs} ms, prefill ${s?.prefillTokens} tok @ ${s?.prefillTokensPerSecond?.let { "%.0f".format(it) }} tok/s, decode ${s?.decodeTokens} tok @ ${s?.decodeTokensPerSecond?.let { "%.1f".format(it) }} tok/s · ${mem()} · thermal ${thermal()}")
        }
        llm.close()
        log("after close: ${mem()}")
    }

    /**
     * Replays prompts saved by the PC bench on this phone, to compare the phone's answers with the PC's.
     * In: <external files>/prompts.jsonl, one {"id","today","language","detailed","user"} per line.
     * Out: answers-<config>.jsonl. [config] = "gpu" (how Trace runs Gemma) or "cpu", plus any of "-f32" / "-f16"
     * (how precisely it calculates; without it, the library's default) and "-greedy" (always the likeliest word).
     */
    @OptIn(com.google.ai.edge.litertlm.ExperimentalApi::class)
    suspend fun prompts(config: String, limit: Int) {
        val dir = context.getExternalFilesDir(null)!!
        val lines = File(dir, "prompts.jsonl").readLines().filter { it.isNotBlank() }.take(limit)
        val parts = config.split('-')
        val type = when {
            "f32" in parts -> ActivationDataType.FLOAT32
            "f16" in parts -> ActivationDataType.FLOAT16
            else -> null
        }
        val sampler = if ("greedy" in parts) SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0) else SamplerConfig(topK = 10, topP = 0.95, temperature = 0.2)
        log("== ${lines.size} prompts · $config · ${mem()} · thermal ${thermal()}")
        com.google.ai.edge.litertlm.ExperimentalFlags.enableBenchmark = true
        val started = SystemClock.elapsedRealtime()
        // Its own compiled-shader cache per config, so one precision never reads the other's files.
        val cache = File(context.cacheDir, "litertlm-$config").apply { mkdirs() }
        val engine = Engine(
            EngineConfig(
                modelPath = install(AiModels.gemma4E2B).absolutePath,
                backend = if ("gpu" in parts) Backend.GPU() else Backend.CPU(),
                maxNumTokens = 4096,
                cacheDir = cache.absolutePath,
                activationDataType = type,
            ),
        )
        engine.initialize()
        log("loaded in ${SystemClock.elapsedRealtime() - started} ms · ${mem()}")
        val out = File(dir, "answers-$config.jsonl").apply { delete() }
        for (line in lines) {
            val q = JSONObject(line)
            val style = AnswerStyle(QuestionLanguage.valueOf(q.getString("language")), q.getBoolean("detailed"))
            val system = GemmaText.forPrompt(AskPrompt.systemInstruction(q.getString("today"), style))
            val conversation = engine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(system),
                    samplerConfig = sampler,
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                    maxOutputToken = style.maxAnswerTokens,
                ),
            )
            val t = SystemClock.elapsedRealtime()
            val answer = StringBuilder()
            try {
                conversation.sendMessageAsync(GemmaText.forPrompt(q.getString("user"))).collect { m ->
                    answer.append(m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text })
                }
                val b = runCatching { conversation.getBenchmarkInfo() }.getOrNull()
                out.appendText(
                    JSONObject().put("id", q.getString("id")).put("raw", answer.toString()).put("ms", SystemClock.elapsedRealtime() - t)
                        .put("prefill_tokens", b?.lastPrefillTokenCount).put("decode_tokens", b?.lastDecodeTokenCount)
                        .put("decode_tps", b?.lastDecodeTokensPerSecond).put("thermal", thermal()).toString() + "\n",
                )
            } finally {
                conversation.close()
            }
        }
        log("all in ${(SystemClock.elapsedRealtime() - started) / 1000} s · ${mem()} · thermal ${thermal()}")
        engine.close()
    }

    private fun mem(): String {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        val hwm = File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmHWM") }?.substringAfter(':')?.trim()
        return "PSS ${info.totalPss / 1024} MB, peak RSS $hwm"
    }

    private fun thermal(): Int = context.getSystemService(PowerManager::class.java).currentThermalStatus

    companion object {
        /** Similarity floor for vector hits (decision 99; start value from semantic-search.md §6, tuned here). */
        const val FLOOR = app.trace.ai.SearchTuning.SIMILARITY_FLOOR
        const val TAG = "AiBench"

        fun logLine(line: String) = Log.i(TAG, line)
    }
}
