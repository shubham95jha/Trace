package bench

import app.trace.ai.GemmaText
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.InputData
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.File
import kotlinx.coroutines.runBlocking

/**
 * Decision 720: does a prompt with emoji abort LiteRT-LM, and does GemmaText.forPrompt (the guard every app
 * prompt now goes through) prevent it? A crash kills the process, so run ONE case per process:
 *
 *     run --args="emoji <gemma|embedding model> <gen|embed> <raw|guarded> <text>"
 *
 * Prints "OK: <reply>" when the call returns; a crash shows as a non-zero exit with no OK line.
 */
fun emojiBench(args: List<String>) = runBlocking {
    require(args.size >= 4) { "emoji <model> <gen|embed> <raw|guarded> <text>" }
    val (modelPath, what, how) = args
    // "@file" reads the text from a UTF-8 file: the Windows command line turns emoji into "?".
    val raw = args.drop(3).joinToString(" ").let { if (it.startsWith("@")) File(it.drop(1)).readText(Charsets.UTF_8).trim() else it }
    val text = if (how == "guarded") GemmaText.forPrompt(raw) else raw
    println("Sending (${text.codePoints().toArray().joinToString(" ") { "U+%04X".format(it) }.take(300)})")
    val cache = File(System.getProperty("java.io.tmpdir"), "trace-emoji-bench").apply { mkdirs() }
    if (what == "embed") {
        val e = EmbeddingEngine(EmbeddingEngineConfig(modelPath = File(modelPath).absolutePath, backend = Backend.CPU(), cacheDir = cache.absolutePath))
        e.initialize()
        val v = e.computeEmbedding(listOf(InputData.Text("task: search result | text: $text")), EmbeddingOptions(normalize = true)).embedding
        println("OK: vector of ${v.size}")
        e.close()
        return@runBlocking
    }
    val engine = Engine(EngineConfig(modelPath = File(modelPath).absolutePath, backend = Backend.CPU(), maxNumTokens = 1024, cacheDir = cache.absolutePath))
    engine.initialize()
    val conversation = engine.createConversation(
        ConversationConfig(
            systemInstruction = Contents.of(GemmaText.forPrompt("Answer in one short sentence.")),
            samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0),
            thinkingConfig = ThinkingConfig(enableThinking = false),
            maxOutputToken = 24,
        ),
    )
    val out = StringBuilder()
    conversation.sendMessageAsync("What is this message about? $text").collect { m -> out.append(m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }) }
    println("OK: " + out.toString().replace('\n', ' '))
    conversation.close()
    engine.close()
}
