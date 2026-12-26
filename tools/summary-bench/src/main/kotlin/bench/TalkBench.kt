package bench

import app.trace.ai.Chunker
import app.trace.ai.summary.ConversationSummaryWriter
import app.trace.ai.summary.SummaryTurn
import app.trace.ai.summary.TextGenerator
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.File
import kotlinx.coroutines.runBlocking

/**
 * Summaries of whole conversations by the real Gemma, one file per conversation and variant (decisions 955-964).
 * Scoring: scripts/summary-test/. Input lines: "[mm:ss] Speaker: text". Prints only counts: the input may be private.
 *
 *     run --args="talks <model> <in folder> <out folder> <variant,variant> [ids|all] [seed]"
 *
 * Writes <out>/<variant>/NN.txt (the summary), NN.log (every prompt answer) and adds a line to <out>/runs.tsv.
 * A summary that is already there is skipped, so a stopped run goes on where it was.
 */
fun talkBench(args: List<String>) = runBlocking {
    require(args.size >= 4) { "talks <model> <in folder> <out folder> <variants> [ids|all] [seed]" }
    val (modelPath, inPath, outPath, variantList) = args
    val ids = args.getOrElse(4) { "all" }.split(",")
    val seed = args.getOrElse(5) { "0" }.toInt()
    val variants = variantList.split(",").onEach { require(it.removeSuffix(THINK) in TalkVariants.all) { "no variant $it" } }
    val files = File(inPath).listFiles().orEmpty().filter { it.extension == "txt" && (ids == listOf("all") || it.nameWithoutExtension in ids) }.sorted()
    require(files.isNotEmpty()) { "no conversations in ${File(inPath).absolutePath}" }
    val cache = File(System.getProperty("java.io.tmpdir"), "sumbench-cache").apply { mkdirs() }
    val engine = Engine(EngineConfig(modelPath = File(modelPath).absolutePath, backend = Backend.CPU(), maxNumTokens = 4096, cacheDir = cache.absolutePath))
    engine.initialize()
    val runs = File(outPath).apply { mkdirs() }.resolve("runs.tsv")
    try {
        for (name in variants) for (file in files) {
            val id = file.nameWithoutExtension
            val target = File(outPath, "$name/$id.txt")
            if (target.exists()) continue
            target.parentFile.mkdirs()
            val log = StringBuilder()
            var calls = 0
            val generator = TextGenerator { system, user ->
                calls++
                val conversation = engine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(system),
                        samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = 0.2, seed = seed),
                        thinkingConfig = ThinkingConfig(enableThinking = name.endsWith(THINK)),
                    ),
                )
                val out = StringBuilder()
                try {
                    conversation.sendMessageAsync(user).collect { m -> out.append(m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }) }
                } finally {
                    conversation.close()
                }
                log.append("---- call $calls (~${Chunker.estimateTokens(system) + Chunker.estimateTokens(user)} tokens in) ----\n$out\n")
                out.toString()
            }
            val t0 = System.currentTimeMillis()
            val summary = runCatching { TalkVariants.all.getValue(name.removeSuffix(THINK))(generator, readTalk(file)) }
                .onFailure { log.append("FAILED: $it\n") }.getOrNull().orEmpty()
            val seconds = (System.currentTimeMillis() - t0) / 1000
            File(outPath, "$name/$id.log").writeText(log.toString())
            target.writeText(summary)
            runs.appendText("$name\t$id\t$calls\t$seconds\t${summary.length}\n")
            println("$name $id: $calls calls, $seconds s, ${summary.length} letters")
        }
    } finally {
        engine.close()
    }
}

/** "app-think": the same variant with Gemma thinking before it answers. */
private const val THINK = "-think"

private val talkLine = Regex("""^\[[\d:]+] ([^:]+): (.*)$""")

/** "A" and "B" (the true transcripts) become "Speaker 1" and "Speaker 2", as Trace would call them. */
fun readTalk(file: File): List<SummaryTurn> = file.readLines().mapNotNull { talkLine.find(it) }.map { m ->
    val who = when (m.groupValues[1]) { "A" -> "Speaker 1"; "B" -> "Speaker 2"; else -> m.groupValues[1] }
    SummaryTurn(who, m.groupValues[2].replace("(unclear)", ""))
}

object TalkVariants {
    val all: Map<String, suspend (TextGenerator, List<SummaryTurn>) -> String?> = mapOf(
        "app" to { g, turns -> ConversationSummaryWriter(g).summarize(turns) }, // what the app does now
        "understand" to { g, turns -> TalkPrompts.once(g, turns, TalkPrompts.UNDERSTANDING) },
        "plus" to { g, turns -> TalkPrompts.once(g, turns, TalkPrompts.PLUS) },
        "facts" to TalkPrompts::facts,
        "proved" to TalkPrompts::proved,
        "twice" to TalkPrompts::twice,
        "small" to { g, turns -> TalkParts.write(g, turns, partTokens = 1_200, ask = false) },
        "ask" to { g, turns -> TalkParts.write(g, turns, partTokens = 2_500, ask = true) },
        "example" to { g, turns -> TalkParts.write(g, turns, partTokens = 1_200, ask = true, example = true) },
        "small-ask" to { g, turns -> TalkParts.write(g, turns, partTokens = 1_200, ask = true) },
    )
}
