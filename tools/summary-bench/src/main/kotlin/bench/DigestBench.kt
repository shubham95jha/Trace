package bench

import app.trace.ai.summary.DigestItem
import app.trace.ai.summary.DigestWriter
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
 * The daily digest (decisions 386-387) with the real Gemma: DigestWriter (the app's code) on one day's items.
 * Input: blocks "=== <time> | <kind>" followed by the item's text. PRIVATE when from real notes: keep input
 * and output under local-audio/.
 *
 *     run --args="digest <model> <items.txt> <out.txt>"
 */
fun digestBench(args: List<String>) = runBlocking {
    require(args.size == 3) { "digest <model> <items.txt> <out.txt>" }
    val (modelPath, inPath, outPath) = args
    val items = File(inPath).readText().split(Regex("(?m)^=== ")).filter { it.isNotBlank() }.map {
        val head = it.substringBefore('\n')
        DigestItem(head.substringBefore('|').trim(), head.substringAfter('|').trim(), it.substringAfter('\n').trim())
    }
    val cache = File(System.getProperty("java.io.tmpdir"), "sumbench-cache").apply { mkdirs() }
    val engine = Engine(EngineConfig(modelPath = File(modelPath).absolutePath, backend = Backend.CPU(), maxNumTokens = 4096, cacheDir = cache.absolutePath))
    engine.initialize()
    try {
        val generator = TextGenerator { system, user ->
            val conversation = engine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(system),
                    samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = 0.2),
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                    maxOutputToken = 450,
                ),
            )
            val out = StringBuilder()
            try {
                conversation.sendMessageAsync(user).collect { m -> out.append(m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }) }
            } finally {
                conversation.close()
            }
            out.toString()
        }
        val t0 = System.currentTimeMillis()
        val digest = DigestWriter(generator).daily("Tuesday 9 December 2026", items)
        File(outPath).writeText("${items.size} items, ${System.currentTimeMillis() - t0} ms\n\n$digest\n")
        println("digest: ${items.size} items, ${digest?.length} chars, ${System.currentTimeMillis() - t0} ms -> $outPath")
    } finally {
        engine.close()
    }
}
