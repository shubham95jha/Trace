package bench

import app.trace.ai.summary.TodoFilter
import app.trace.ai.summary.TodoPrompt
import app.trace.android.watcher.RequestDetector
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
 * "Suggested reminders" (decisions 380-384): runs TodoPrompt + TodoFilter (the app's own code) on
 * conversation summaries with the real Gemma, [runs] times each with the app's sampler, and writes every
 * raw answer and every kept item to [out] for hand-labelling. Also writes what the watcher's rule-based
 * detector would find in the same summary lines, as the no-model baseline.
 *
 * Input: summaries separated by lines "===== <id>". PRIVATE when they come from real conversations: keep
 * the input and output under local-audio/ (gitignored), print only counts here.
 *
 *     run --args="todos <model> <summaries.txt> <out.txt> [runs]"
 */
fun todoBench(args: List<String>) = runBlocking {
    require(args.size >= 3) { "todos <model> <summaries.txt> <out.txt> [runs]" }
    val (modelPath, inPath, outPath) = args
    val runs = args.getOrElse(3) { "3" }.toInt()
    val summaries = File(inPath).readText().split(Regex("(?m)^===== ")).filter { it.isNotBlank() }.map {
        it.substringBefore('\n').trim() to it.substringAfter('\n').trim()
    }
    val cache = File(System.getProperty("java.io.tmpdir"), "sumbench-cache").apply { mkdirs() }
    val engine = Engine(EngineConfig(modelPath = File(modelPath).absolutePath, backend = Backend.CPU(), maxNumTokens = 4096, cacheDir = cache.absolutePath))
    engine.initialize()
    val out = File(outPath).apply { writeText("") }
    try {
        for ((id, summary) in summaries) {
            out.appendText("##### $id\n")
            val rules = summary.lines().map { it.removePrefix("- ").trim() }.filter { it.isNotEmpty() && RequestDetector.detect(it) != null }
            out.appendText("RULES (${rules.size}):\n" + rules.joinToString("") { "  r: $it\n" })
            repeat(runs) { run ->
                val conversation = engine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(TodoPrompt.SYSTEM),
                        samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = 0.2),
                        thinkingConfig = ThinkingConfig(enableThinking = false),
                        maxOutputToken = 300,
                    ),
                )
                val raw = StringBuilder()
                val t0 = System.currentTimeMillis()
                try {
                    conversation.sendMessageAsync(TodoPrompt.message(summary)).collect { m ->
                        raw.append(m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text })
                    }
                } finally {
                    conversation.close()
                }
                val parsed = TodoPrompt.parse(raw.toString())
                val kept = TodoFilter.keep(parsed, summary)
                out.appendText("RUN ${run + 1} (${System.currentTimeMillis() - t0} ms)\n")
                parsed.forEach { p -> out.appendText(if (TodoFilter.keep(listOf(p), summary).isEmpty()) "  dropped: $p\n" else "  raw: $p\n") }
                kept.forEach { out.appendText("  KEPT: $it\n") }
                println("summary $id run ${run + 1}: ${parsed.size} raw, ${kept.size} kept, ${System.currentTimeMillis() - t0} ms")
            }
        }
    } finally {
        engine.close()
    }
    println("done -> $outPath")
}
