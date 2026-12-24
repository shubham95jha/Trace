/*
 * The Ask baseline on a real test set (decisions 490-499): today's Ask pipeline, run on the PC over a COPY of
 * the user's notes. Same retrieval (AskRetrieval + the phone's search vectors + EmbeddingGemma 2 for the
 * question), same prompt (AskPrompt, AnswerStyle), same model and sampler, same answer checks (NumberCheck,
 * Citations) as AskViewModel. Only the backend differs: the PC's CPU instead of the phone's GPU.
 *
 * Input and output hold the user's notes: keep both under local-audio/ (gitignored). The console prints only
 * ids, counts and timings.
 *
 * Run (Git Bash, repo root):
 *   ./gradlew --offline -p tools/summary-bench run "-Porg.gradle.java.installations.paths=<jdk-25>" \
 *     --args="asktest <gemma.litertlm> <embeddinggemma.litertlm> <export.json> <testset.json> <out.jsonl> [app|oracle] [ids,…]"
 *
 * - export.json: scripts/ask-lab/export_db.py on a DB copy.
 * - app: today's pipeline (since decisions 520–525: the question's filter, counts and sums in code, romanized
 *   keywords, the prompt-size guard; baseline-app.jsonl holds the run before them). oracle: retrieval limited to the question's expected notes, as "Ask about these"
 *   (decision 467) does with a scope: what Ask would answer if retrieval (or a filter) found the right notes.
 *   retrieve / retrieve-oracle: the same retrieval with no Gemma call (seconds, not minutes), to see the exact
 *   pieces Gemma reads. Every record carries each source's text (private).
 */
package bench

import app.trace.ai.ChunkHit
import app.trace.ai.IndexedChunk
import app.trace.ai.SearchTuning
import app.trace.ai.VectorIndex
import app.trace.ai.Vectors
import app.trace.ai.ask.AnswerStyle
import app.trace.ai.ask.AskPrompt
import app.trace.ai.ask.AskRetrieval
import app.trace.ai.ask.AskSource
import app.trace.ai.ask.Citations
import app.trace.ai.ask.CodeAnswers
import app.trace.ai.ask.MoneyLines
import app.trace.ai.ask.NumberCheck
import app.trace.ai.ask.PersonName
import app.trace.ai.ask.PlannedTask
import app.trace.ai.ask.PromptTokens
import app.trace.ai.ask.QuestionFilters
import app.trace.ai.ask.RetrievalNote
import app.trace.ai.ask.TaskLists
import app.trace.ai.ask.AskedBefore
import app.trace.ai.ask.FollowUps
import app.trace.ai.ask.TaskSources
import app.trace.android.search.LooseRoman
import app.trace.speech.Romanizer
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.InputData
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import kotlinx.coroutines.runBlocking

/** A note from export_db.py, with the app's Note.textWithImage and searchableText rules (decisions 370, 621). */
data class ExportedNote(
    val id: Long, val text: String, val createdAt: Long, val type: String, val summary: String?,
    val imageText: String?, val transcriptPending: Boolean, val language: String?, val title: String? = null,
) {
    /** Note.textWithImage: the text, then "Title: …", then the attached images' text (decision 621). */
    val textWithImage: String get() = listOfNotNull(
        text.takeIf { it.isNotBlank() },
        title?.trim()?.takeIf { it.isNotEmpty() }?.let { "Title: $it" },
        imageText?.takeIf { it.isNotBlank() }?.let { "Text in the attached image: $it" },
    ).joinToString("\n\n")
    /** Note.searchableText: what the search vectors are made from. */
    val searchableText: String get() = if (summary.isNullOrBlank()) textWithImage else "$textWithImage\n\nSummary: $summary"
    /** AskViewModel.kindOf. */
    val kind: String get() = when (type) {
        "TEXT" -> "text"; "VOICE" -> "voice note"; "CONVERSATION" -> "conversation"; else -> type.lowercase()
    }
    /** AskViewModel.summaryForAsk: only a conversation's summary. */
    val summaryForAsk: String? get() = summary.takeIf { type == "CONVERSATION" }
}

/** [tasks]: the app's Tasks (DB v15, decision 670) as AskViewModel hands them to CodeAnswers; empty in older exports. */
class NotesExport(val notes: List<ExportedNote>, val index: VectorIndex, val tasks: List<PlannedTask> = emptyList()) {
    companion object {
        fun read(file: File): NotesExport {
            val root = JsonParser.parseString(file.readText()).asJsonObject
            fun JsonObject.str(k: String) = get(k)?.takeIf { !it.isJsonNull }?.asString
            val notes = root.getAsJsonArray("notes").map { e ->
                val o = e.asJsonObject
                ExportedNote(
                    o["id"].asLong, o.str("text").orEmpty(), o["createdAt"].asLong, o.str("type") ?: "TEXT",
                    o.str("summary"), o.str("imageText"), o["transcriptPending"]?.asBoolean ?: false, o.str("language"), o.str("title"),
                )
            }
            val index = VectorIndex()
            root.getAsJsonArray("chunks").map { it.asJsonObject }.groupBy { it["noteId"].asLong }.forEach { (id, cs) ->
                index.put(id, cs.map { c ->
                    IndexedChunk(id, c["ordinal"].asInt, c["start"].asInt, c["end"].asInt, Vectors.fromBytes(Base64.getDecoder().decode(c["vector"].asString)))
                })
            }
            val tasks = root.getAsJsonArray("tasks")?.map { it.asJsonObject }?.map { t ->
                PlannedTask(
                    t.str("title").orEmpty(), t.str("dueDay")?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() },
                    t["done"]?.asBoolean ?: false, t["noteId"]?.takeIf { !it.isJsonNull }?.asLong, t.str("lineText"),
                    t["remindAt"]?.takeIf { !it.isJsonNull }?.asLong?.let { ms -> Instant.ofEpochMilli(ms).atZone(ZoneId.of("Asia/Kolkata")).toLocalDateTime() },
                )
            }.orEmpty()
            return NotesExport(notes, index, tasks)
        }
    }
}

/** EmbeddingGemma 2 on the PC, as LiteRtEmbedder does it (QUERY prefix, normalised). */
class PcEmbedder(model: File, cache: File) : AutoCloseable {
    private val engine = EmbeddingEngine(EmbeddingEngineConfig(modelPath = model.absolutePath, backend = Backend.CPU(), cacheDir = cache.absolutePath)).also { it.initialize() }
    fun query(text: String): FloatArray = embed("task: search query | text: " + text.trim())
    fun document(text: String): FloatArray = embed("task: search result | text: " + text.trim())
    private fun embed(input: String) = Vectors.normalize(engine.computeEmbedding(listOf(InputData.Text(input)), EmbeddingOptions(normalize = true)).embedding)
    override fun close() = engine.close()
}

/** Ask's retrieval exactly as AskViewModel.retrieve, over the exported notes. */
class PcAskRetrieval(private val export: NotesExport, private val embedder: PcEmbedder, private val zone: ZoneId) {
    private val promptDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    fun formatDate(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).format(promptDate)

    fun retrieve(
        question: String, tokenBudget: Int, allowed: Set<Long>? = null,
        words: List<String> = AskRetrieval.keywords(question, Romanizer::romanize), first: List<Long> = emptyList(),
    ): Pair<List<AskSource>, List<ChunkHit>> {
        val notes = export.notes.filter { !it.transcriptPending && it.textWithImage.isNotBlank() && (allowed == null || it.id in allowed) }
        val retrievalNotes = notes.map { RetrievalNote(it.id, it.textWithImage, it.createdAt, it.kind, it.summaryForAsk) }
        val queryVector = embedder.query(question)
        val hits = export.index.search(queryVector, SearchTuning.VECTOR_DEPTH * (if (allowed == null) 1 else 4), SearchTuning.SIMILARITY_FLOOR, SearchTuning.RELATIVE_WINDOW)
            .let { all -> if (allowed == null) all else all.filter { it.noteId in allowed }.take(SearchTuning.VECTOR_DEPTH) }
        val chunkScores: (Long) -> List<ChunkHit> = { id ->
            export.index.chunksOf(id).map { c -> ChunkHit(id, c.ordinal, c.start, c.end, Vectors.dot(queryVector, c.vector)) }
        }
        BenchSelect.Flags.from(System.getenv("ASK_SELECT"))?.let { flags ->
            val sources = BenchSelect.select(
                retrievalNotes.associateBy { it.id }, hits, FollowUps.first(first, AskRetrieval.keywordRanking(retrievalNotes, words), retrievalNotes.map { it.id }.toSet()), words, ::formatDate,
                System.getenv("ASK_MAX_SOURCES")?.toInt() ?: AskRetrieval.MAX_SOURCES, System.getenv("ASK_BUDGET")?.toInt() ?: tokenBudget,
                chunkScores, { id, ordinal -> export.index.chunksOf(id).firstOrNull { it.ordinal == ordinal }?.vector }, flags,
            )
            return sources to hits
        }
        val sources = AskRetrieval.select(
            notes = retrievalNotes.associateBy { it.id },
            vectorHits = hits,
            keywordRanking = AskRetrieval.keywordRanking(retrievalNotes, words),
            keywords = words,
            formatDate = ::formatDate,
            // Retrieval experiments (decision 491): ASK_MAX_SOURCES and ASK_BUDGET override the app's 6 notes and budget.
            maxSources = System.getenv("ASK_MAX_SOURCES")?.toInt() ?: AskRetrieval.MAX_SOURCES,
            tokenBudget = System.getenv("ASK_BUDGET")?.toInt() ?: tokenBudget,
            chunkScores = chunkScores,
            listRows = System.getenv("ASK_ROWS") != "0", // decision 532; ASK_ROWS=0 = the old selection
        )
        return sources to hits
    }
}

/** Gemma 4 E2B as LlmEngine.generate runs it for Ask (sampler, no thinking, answer cap). */
@OptIn(ExperimentalApi::class)
class PcGemma(model: File, cache: File, maxTokens: Int = 4096) : AutoCloseable {
    val engine = Engine(EngineConfig(modelPath = model.absolutePath, backend = Backend.CPU(), maxNumTokens = maxTokens, cacheDir = cache.absolutePath))

    init {
        @OptIn(ExperimentalApi::class)
        com.google.ai.edge.litertlm.ExperimentalFlags.enableBenchmark = true
        val started = System.currentTimeMillis()
        engine.initialize()
        println("model ${model.name} loaded in ${(System.currentTimeMillis() - started) / 1000.0} s")
    }

    data class Result(
        val text: String,
        val prefillTokens: Int?,
        val decodeTokens: Int?,
        val ms: Long,
        val error: String? = null,
        val prefillPerSecond: Double? = null,
        val decodePerSecond: Double? = null,
    )

    fun generate(system: String, user: String, maxOutputTokens: Int?, sampler: SamplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = 0.2)): Result {
        val started = System.currentTimeMillis()
        val conversation = engine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(system),
                samplerConfig = sampler,
                thinkingConfig = ThinkingConfig(enableThinking = false),
                maxOutputToken = maxOutputTokens,
            ),
        )
        return try {
            val raw = StringBuilder()
            runBlocking {
                conversation.sendMessageAsync(user).collect { m ->
                    raw.append(m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text })
                }
            }
            val b = runCatching { conversation.getBenchmarkInfo() }.getOrNull()
            Result(
                raw.toString(), b?.lastPrefillTokenCount, b?.lastDecodeTokenCount, System.currentTimeMillis() - started,
                prefillPerSecond = b?.lastPrefillTokensPerSecond, decodePerSecond = b?.lastDecodeTokensPerSecond,
            )
        } catch (t: Throwable) {
            Result("", null, null, System.currentTimeMillis() - started, t.message ?: t.javaClass.simpleName)
        } finally {
            conversation.close()
        }
    }

    override fun close() = engine.close()
}

fun askTestBench(args: List<String>) {
    require(args.size >= 5) { "asktest <gemma> <embedding> <export.json> <testset.json> <out.jsonl> [app|oracle] [ids]" }
    val (gemmaFile, embedFile, exportFile, testFile, outFile) = args.take(5).map(::File)
    val variant = args.getOrElse(5) { "app" }
    val only = args.getOrNull(6)?.split(',')?.map { it.trim() }?.toSet()
    val zone = ZoneId.of("Asia/Kolkata")
    val test = JsonParser.parseString(testFile.readText()).asJsonObject
    // A test set from feedback_to_testset.py has no top-level "now", only each question's own (decision 714).
    val now = test["now"]?.asString?.let { ZonedDateTime.parse(it).withZoneSameInstant(zone) } ?: ZonedDateTime.now(zone)
    val today = now.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
    val export = NotesExport.read(exportFile)
    val cache = File(System.getProperty("java.io.tmpdir"), "sumbench-cache").apply { mkdirs() }
    println("Notes ${export.notes.size}, indexed ${export.index.noteCount()} (${export.index.chunkCount()} chunks); today = $today; variant = $variant")

    val gson: Gson = GsonBuilder().disableHtmlEscaping().create()
    PcEmbedder(embedFile, cache).use { embedder ->
        // Sanity check: the PC's EmbeddingGemma must give the phone's vectors (same model, same prefix).
        val probe = export.notes.firstOrNull { export.index.chunksOf(it.id).isNotEmpty() && it.summaryForAsk == null && it.textWithImage.length in 40..2000 }
        if (probe != null) {
            val c = export.index.chunksOf(probe.id).first()
            val sim = Vectors.dot(embedder.document(probe.searchableText.substring(c.start, c.end)), c.vector)
            println("Vector check: note ${probe.id} chunk 0, PC vs phone cosine = ${"%.4f".format(Locale.ENGLISH, sim)}")
        }
        val retrieval = PcAskRetrieval(export, embedder, zone)
        // Memory cards (decisions 590-599, bench only): ASK_CARDS=<cards.jsonl>, ASK_CARDS_MODE=add|first (CardsBench.kt).
        val cardsMode = System.getenv("ASK_CARDS_MODE") ?: "add"
        val deck = System.getenv("ASK_CARDS")?.let { CardDeck(File(it), embedder, export.notes.associateBy { n -> n.id }, retrieval::formatDate) }
        if (deck != null) println("Cards ${deck.cards.size} (mode $cardsMode)")
        // ASK_REUSE=<earlier out.jsonl,…> (decision 739): a question whose prompt is exactly the earlier one gets the
        // earlier answer. The bench is deterministic, so only changed prompts need Gemma. Any of the files may have it.
        val earlier = System.getenv("ASK_REUSE")?.split(',')?.flatMap { f -> File(f).readLines().filter { it.isNotBlank() } }
            ?.map { JsonParser.parseString(it).asJsonObject }?.filter { it.has("raw") && !it.has("error") }?.groupBy { it["id"].asString }.orEmpty()
        // ASK_PEOPLE=Papa,Mummy: the app's People list, which the export doesn't hold (speaker-name experiment, decision 743).
        val people = System.getenv("ASK_PEOPLE")?.split(',')?.mapIndexed { i, n -> PersonName(i + 1L, n.trim()) }.orEmpty()
        val scoped = variant == "oracle" || variant == "retrieve-oracle"
        val generate = !variant.startsWith("retrieve")
        (if (generate) PcGemma(gemmaFile, cache) else null).use { gemma ->
            outFile.bufferedWriter().use { out ->
                for (q in test.getAsJsonArray("questions").map { it.asJsonObject }) {
                    val id = q["id"].asString
                    if (only != null && id !in only) continue
                    val question = q["question"].asString
                    // A question from a rating (decision 585) keeps the time it was asked: "aaj" means that day.
                    val now = q["now"]?.asString?.let { ZonedDateTime.parse(it).withZoneSameInstant(zone) } ?: now
                    val today = now.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
                    val expected = q.getAsJsonArray("expected_notes").map { it.asLong }.toSet()
                    if (scoped && expected.isEmpty()) continue
                    val style = AnswerStyle.of(question)
                    // Follow-ups (decision 898): "after" holds the questions before this one, as on the Ask screen.
                    val asked = q.getAsJsonArray("after")?.map { it.asJsonObject }.orEmpty().map { a ->
                        AskedBefore(a["question"].asString, a["full"]?.asString ?: a["question"].asString, a["answer"].asString, a.getAsJsonArray("notes").map { it.asLong }, a["counted"]?.asBoolean ?: false)
                    }
                    val follow = if (System.getenv("ASK_FOLLOW") == "0") null else FollowUps.of(question, asked)
                    val full = follow?.full ?: question
                    val record = JsonObject()
                    record.addProperty("id", id)
                    record.addProperty("variant", variant)
                    record.addProperty("question", question)
                    record.addProperty("looks_like_follow_up", FollowUps.isOne(question))
                    if (follow != null) record.addProperty("full", full)
                    record.addProperty("language", style.language.name)
                    record.addProperty("detailed", style.detailed)
                    val system = AskPrompt.systemInstruction(today, style)
                    fun modelText(text: String) = TaskLists.ticksForModel(text, full).let { t -> if (t.any { it in 'ऀ'..'ॿ' }) Romanizer.romanize(t) else t }
                    var stateTasks = emptyList<PlannedTask>() // decision 742, as AskViewModel
                    fun stateHint() = if (stateTasks.isEmpty()) null else System.getenv("HINT") ?: TaskSources.STATE_HINT
                    fun userMessage(sources: List<AskSource>) = AskPrompt.userMessage(TaskSources.forGemma(sources, stateTasks.isNotEmpty()).map { it.copy(text = modelText(it.text)) }, question, style.language, hint = stateHint(), earlier = follow?.earlier.orEmpty())
                    // AskViewModel.answer since decisions 520–525: the question's filter (no People list in this DB copy),
                    // then counts and sums by code, then retrieval in the filtered notes with the prompt-size guard.
                    val candidates = export.notes.filter { !it.transcriptPending }.map { RetrievalNote(it.id, it.textWithImage, it.createdAt, it.kind, it.summaryForAsk) }
                    val filter = QuestionFilters.parse(full, now.toLocalDate(), people, Romanizer::romanize)
                    if (filter.active) record.add("filter", gson.toJsonTree(filter.chips().map { it.second }))
                    val code = if (scoped) null else CodeAnswers.answer(full, filter, candidates, zone, retrieval::formatDate, style.language, Romanizer::romanize, now.toLocalDate(), tasks = System.getenv("ASK_TASKS") != "0", planned = export.tasks)
                    if (code != null) {
                        val checked = Citations.check(code.text, code.sources.size)
                        record.addProperty("code", code.kind.name)
                        record.add("sources", gson.toJsonTree(code.sources.map { mapOf("n" to it.number, "noteId" to it.noteId, "date" to it.date, "kind" to it.kind, "chars" to it.text.length, "text" to it.text) }))
                        record.addProperty("gate", false)
                        record.addProperty("shown", checked.text)
                        record.add("cited", gson.toJsonTree(checked.cited.mapNotNull { n -> code.sources.getOrNull(n - 1)?.noteId }))
                        out.write(gson.toJson(record)); out.newLine(); out.flush()
                        println("[$id] code ${code.kind}: ${code.sources.size} notes")
                        continue
                    }
                    val matching = if (filter.active && !scoped) candidates.filter { filter.matches(it, zone) && it.text.isNotBlank() }.map { it.id }.toSet() else null
                    val dropped = matching != null && matching.isEmpty()
                    if (dropped) record.addProperty("filter_dropped", true)
                    val allowed = if (scoped) expected else if (matching == null || dropped) null else matching
                    val words = AskRetrieval.keywords(full, Romanizer::romanize) - QuestionFilters.filterWords(full, filter)
                    record.add("keywords", gson.toJsonTree(words))
                    val queryVector = deck?.let { embedder.query(question) }
                    val matchingTasks = if (scoped || System.getenv("ASK_TASK_SOURCE") == "0") emptyList() else TaskSources.match(full, export.tasks, Romanizer::romanize) { LooseRoman.key(it).key }
                    if (TaskSources.stateByCode(full, matchingTasks)) stateTasks = matchingTasks
                    val (sources, hits) = PromptTokens.fit<Pair<List<AskSource>, List<ChunkHit>>>(style.noteBudget, system, style.maxAnswerTokens, { userMessage(it.first) }) { b ->
                        when {
                            deck == null -> retrieval.retrieve(full, b, allowed, words, follow?.noteIds.orEmpty()).let { (s, h) -> (s + listOfNotNull(TaskSources.source(s.size + 1, matchingTasks))) to h }
                            cardsMode == "first" -> {
                                // The best cards of all (allowed) notes first, then today's retrieval in the rest of the budget.
                                val groups = deck.pick(deck.ranked(queryVector!!, words, allowed), minOf(CardDeck.capFor(style), b / 2))
                                val cardSources = deck.sources(groups, 1)
                                val (s, h) = retrieval.retrieve(question, b - deck.cost(groups), allowed, words)
                                (cardSources + s.map { it.copy(number = it.number + cardSources.size) }) to h
                            }
                            else -> {
                                // Today's sources, then the cards of the notes they came from (best first), citing those notes.
                                val (s, h) = retrieval.retrieve(question, b, allowed, words)
                                val ids = s.map { it.noteId }.distinct()
                                val order = deck.ranked(queryVector!!, words, ids.toSet()) + ids.flatMap { deck.ofNote(it) }
                                (s + deck.sources(deck.pick(order, CardDeck.capFor(style), ids), s.size + 1)) to h
                            }
                        }
                    }
                    if (deck != null) {
                        val cardSources = sources.filter { it.kind.startsWith("key facts") }
                        record.addProperty("cards_mode", cardsMode)
                        record.addProperty("card_sources", cardSources.size)
                        record.addProperty("card_count", cardSources.sumOf { s -> s.text.split(" • ").size })
                        record.addProperty("card_tokens", cardSources.sumOf { PromptTokens.estimate(it.text) })
                    }
                    record.add("vector_notes", gson.toJsonTree(VectorIndex.notesOf(hits).take(10)))
                    record.add("sources", gson.toJsonTree(sources.map { mapOf("n" to it.number, "noteId" to it.noteId, "date" to it.date, "kind" to it.kind, "chars" to it.text.length, "text" to it.text) }))
                    if (sources.isEmpty()) {
                        // The gate: no model call (AskViewModel).
                        record.addProperty("gate", true)
                        record.addProperty("shown", "I couldn't find anything about that in your notes.")
                        out.write(gson.toJson(record)); out.newLine(); out.flush()
                        println("[$id] gate: no sources")
                        continue
                    }
                    val forModel = TaskSources.forGemma(sources, stateTasks.isNotEmpty()).map { it.copy(text = modelText(it.text)) }
                    if (forModel.isEmpty()) {
                        record.addProperty("code", "TASK_STATE")
                        record.addProperty("shown", TaskSources.withState("", stateTasks, sources.last().number, style.language))
                        out.write(gson.toJson(record)); out.newLine(); out.flush()
                        println("[$id] task state only")
                        continue
                    }
                    val userNow = userMessage(sources)
                    // Records from before decision 744 don't hold the instruction: ASK_REUSE_SYSTEM=old says it hasn't changed since.
                    val oldSystem = if (System.getenv("ASK_REUSE_SYSTEM") == "old") system else null
                    val before = earlier[id]?.firstOrNull { e ->
                        // A record without its prompt (before decision 739) is never reused: rebuilding it with today's
                        // AskPrompt would hide exactly the changes being measured (decision 744).
                        e["question"].asString == question && e["user"]?.asString == userNow && (e["system"]?.asString ?: oldSystem) == system
                    }
                    record.addProperty("user", userNow)
                    record.addProperty("system", system)
                    if (earlier.isNotEmpty()) record.addProperty("prompt_changed", before == null)
                    if (gemma == null) {
                        if (before != null) record.addProperty("shown", before["shown"].asString)
                        out.write(gson.toJson(record)); out.newLine(); out.flush()
                        println("[$id] sources ${sources.size} (expected found ${expected.count { e -> sources.any { it.noteId == e } }}/${expected.size})")
                        continue
                    }
                    val user = AskPrompt.userMessage(forModel, question, style.language, hint = stateHint(), earlier = follow?.earlier.orEmpty())
                    record.addProperty("estimate_tokens", PromptTokens.prompt(system, user))
                    val result = before?.let { PcGemma.Result(it["raw"].asString, it["prefill_tokens"]?.asInt, it["decode_tokens"]?.asInt, 0) }
                        ?: gemma.generate(system, user, style.maxAnswerTokens)
                    val shown = AnswerStyle.displayText(result.text, Romanizer::romanize)
                    val bySource = sources.zip(forModel).associate { (s, m) -> s.number to listOf(s.text, m.text, s.date) }
                    val numbers = NumberCheck.check(shown, bySource, listOf(today, question))
                    val checked = Citations.check(if (stateTasks.isEmpty()) numbers.text else TaskSources.withState(numbers.text, stateTasks, sources.last().number, style.language), sources.size)
                    record.addProperty("gate", false)
                    record.addProperty("raw", result.text)
                    record.addProperty("shown", checked.text)
                    record.add("cited", gson.toJsonTree(checked.cited.mapNotNull { n -> sources.getOrNull(n - 1)?.noteId }))
                    record.addProperty("not_found", checked.notFound)
                    record.addProperty("uncited", checked.uncited)
                    record.add("repaired", gson.toJsonTree(numbers.repaired.map { "${it.first}->${it.second}" }))
                    record.add("unverified", gson.toJsonTree(numbers.unverified))
                    MoneyLines.sevenNotice(checked.text, forModel)?.let { record.addProperty("notice", it) }
                    record.addProperty("prefill_tokens", result.prefillTokens)
                    record.addProperty("decode_tokens", result.decodeTokens)
                    record.addProperty("ms", result.ms)
                    result.prefillPerSecond?.let { record.addProperty("prefill_tps", Math.round(it * 10) / 10.0) }
                    result.decodePerSecond?.let { record.addProperty("decode_tps", Math.round(it * 10) / 10.0) }
                    result.error?.let { record.addProperty("error", it) }
                    out.write(gson.toJson(record)); out.newLine(); out.flush()
                    val got = sources.map { it.noteId }.toSet()
                    println("[$id] sources ${sources.size} (expected found ${expected.count { it in got }}/${expected.size}), prefill ${result.prefillTokens}, decode ${result.decodeTokens}, ${result.ms / 1000.0} s${result.error?.let { " ERROR $it" } ?: ""}")
                }
            }
        }
    }
}

/**
 * Bench-only variants of AskRetrieval.select, to measure what would put the answer's piece in front of Gemma
 * (decision 491). Not app code. ASK_SELECT picks the flags, e.g. "nosum,global,dedupe":
 * - nosum:  a conversation's summary is added only when no transcript piece of it matched (the app adds the top 2
 *           notes' summaries, up to 500 tokens each, before any second piece);
 * - global: the budget left after round 1 goes to the best remaining pieces of ALL chosen notes, best first
 *           (the app fills it note by note, so the first long conversation takes everything);
 * - dedupe: a note whose best piece is ≥ 0.95 similar to an already chosen note's best piece is skipped
 *           (the same recording imported twice).
 */
object BenchSelect {
    data class Flags(val summaries: Boolean, val global: Boolean, val dedupe: Boolean) {
        companion object {
            fun from(s: String?): Flags? = s?.split(',')?.map { it.trim() }?.toSet()?.let { f ->
                Flags(summaries = "nosum" !in f, global = "global" in f, dedupe = "dedupe" in f)
            }
        }
    }

    private class Pick(val note: RetrievalNote, val pieces: List<AskRetrieval.Piece>) {
        val ranges = mutableListOf<IntRange>()
        val taken = mutableSetOf<AskRetrieval.Piece>()
        var summary: String? = null
        fun text(): String {
            val merged = AskRetrieval.mergeRanges(ranges, note.text.length)
            val excerpts = merged.joinToString(" … ") { note.text.substring(it.first, it.last + 1).trim() }
            return when {
                summary == null -> excerpts
                excerpts.isEmpty() -> "${AskRetrieval.OVERVIEW} $summary"
                else -> "${AskRetrieval.OVERVIEW} $summary — ${AskRetrieval.TRANSCRIPT} $excerpts"
            }
        }
        fun cost() = app.trace.ai.Chunker.estimateTokens(text())
        fun ranges() = AskRetrieval.mergeRanges(ranges, note.text.length)
    }

    private fun cutSummary(summary: String, budget: Int): String? {
        val s = summary.trim().replace('\n', ' ')
        var e = s.length
        while (e > 0 && app.trace.ai.Chunker.estimateTokens(s, 0, e) > budget) e = s.lastIndexOf(' ', e - 1).takeIf { it > 0 } ?: 0
        return if (e <= 0) null else s.substring(0, e).trim() + if (e < s.length) " …" else ""
    }

    fun select(
        notes: Map<Long, RetrievalNote>, vectorHits: List<ChunkHit>, keywordRanking: List<Long>, keywords: List<String>,
        formatDate: (Long) -> String, maxSources: Int, tokenBudget: Int, chunkScores: (Long) -> List<ChunkHit>,
        vectorOf: (Long, Int) -> FloatArray?, flags: Flags,
    ): List<AskSource> {
        val fused = app.trace.ai.Rrf.fuse(listOf(keywordRanking.take(AskRetrieval.KEYWORD_DEPTH), VectorIndex.notesOf(vectorHits)))
        val picks = mutableListOf<Pick>()
        val bestVectors = mutableListOf<FloatArray>()
        var left = tokenBudget
        for (f in fused) {
            if (picks.size >= maxSources || left < 30) break
            val note = notes[f.id] ?: continue
            val scored = chunkScores(note.id).ifEmpty { vectorHits.filter { it.noteId == note.id } }
            val pieces = AskRetrieval.pieces(note, scored, keywords)
            val best = pieces.firstOrNull()
            if (flags.dedupe && best != null) {
                val ordinal = scored.firstOrNull { it.start == best.range.first }?.ordinal
                val v = ordinal?.let { vectorOf(note.id, it) }
                if (v != null && bestVectors.any { Vectors.dot(it, v) >= 0.95f }) continue
                if (v != null) bestVectors += v
            }
            val pick = Pick(note, pieces)
            if (best != null) {
                pick.ranges += best.range
                if (pick.cost() > left) { pick.ranges.clear(); continue }
                pick.taken += best
            } else if (!note.summary.isNullOrBlank()) {
                pick.summary = cutSummary(note.summary, minOf(AskRetrieval.SUMMARY_MAX_TOKENS, left)) ?: continue
            } else continue
            left -= pick.cost()
            picks += pick
        }
        if (flags.summaries) {
            for (pick in picks.filter { !it.note.summary.isNullOrBlank() }.take(AskRetrieval.SUMMARY_NOTES)) {
                if (pick.summary != null || left < 30) continue
                val before = pick.cost()
                pick.summary = cutSummary(pick.note.summary!!, minOf(AskRetrieval.SUMMARY_MAX_TOKENS, left)) ?: continue
                left -= pick.cost() - before
            }
        }
        fun tryAdd(pick: Pick, piece: AskRetrieval.Piece) {
            val before = pick.cost()
            pick.ranges += piece.range
            val added = pick.cost() - before
            if (added > left) pick.ranges.removeAt(pick.ranges.lastIndex) else { pick.taken += piece; left -= added }
        }
        val candidates = picks.flatMap { pick ->
            val bestScore = pick.pieces.firstOrNull()?.score ?: return@flatMap emptyList()
            pick.pieces.filter { it !in pick.taken && (it.score >= bestScore - AskRetrieval.EXTRA_WINDOW || it.keywordHits > 0) }.map { pick to it }
        }
        val ordered = if (flags.global) candidates.sortedByDescending { (_, p) -> p.score + 0.02f * minOf(p.keywordHits, 3) } else candidates
        for ((pick, piece) in ordered) { if (left <= 0) break; tryAdd(pick, piece) }
        return picks.mapIndexed { i, p -> AskSource(i + 1, p.note.id, formatDate(p.note.createdAt), p.note.kind, p.text(), p.ranges()) }
    }
}
