/*
 * Gemma clean-up of a transcript, measured on the PC (decision 167, clean-up experiment): does Gemma 4 E2B fix speech-recognition
 * mistakes in Trace's conversation lines, or invent new ones? Reads a transcript file of "[mm:ss] Speaker: text"
 * lines (e.g. local-audio/.../trace-model.md from scripts/corrections-export.py), asks Gemma to correct one line at a
 * time with the lines around it as context, and writes the same format for tools/transcript-score.
 *
 * PRIVATE INPUT: this is the one bench mode that reads personal transcripts. Input and output stay in local-audio/
 * (gitignored); nothing leaves the PC (LiteRT-LM runs on the CPU, no network).
 *
 * Run: ./gradlew -p tools/summary-bench run -Porg.gradle.java.installations.paths=<jdk-25> \
 *        --args="cleanup <model> <in.md> <out.md>"
 */
package bench

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.File

object CleanupPrompt {
    val SYSTEM = """
        You correct speech-recognition mistakes in a transcript of a family conversation in Hindi (with some English words).
        The recognizer sometimes writes a wrong word that sounds similar to what was said, or writes an English word in a strange spelling.
        Rules:
        - Change a word only when it is clearly a mis-hearing, judging by the meaning of the conversation. If unsure, keep it.
        - Do not add, remove or reorder words. Keep about the same number of words.
        - Keep names, numbers, times and amounts exactly as written.
        - Keep the same script as the line (Devanagari stays Devanagari); English words may be written in English letters.
        - Answer with the corrected line only: no speaker name, no time, no explanation.
    """.trimIndent()

    fun user(before: List<String>, line: String, after: List<String>): String = buildString {
        if (before.isNotEmpty()) { appendLine("Earlier lines (context only):"); before.forEach { appendLine(it) }; appendLine() }
        if (after.isNotEmpty()) { appendLine("Next line (context only):"); after.forEach { appendLine(it) }; appendLine() }
        appendLine("Line to correct:")
        append(line)
    }
}

private val TURN = Regex("""^(\[[0-9:]+]\s*[^:]+:\s)(.*)$""")

fun cleanupBench(args: List<String>) {
    require(args.size == 3) { "cleanup <model> <in.md> <out.md>" }
    val (modelPath, inPath, outPath) = args
    val lines = File(inPath).readLines().filter { it.isNotBlank() }
    val parsed = lines.map { l -> TURN.find(l)?.let { it.groupValues[1] to it.groupValues[2] } ?: ("" to l) }
    val cache = File(System.getProperty("java.io.tmpdir"), "sumbench-cache").apply { mkdirs() }
    val engine = Engine(EngineConfig(modelPath = File(modelPath).absolutePath, backend = Backend.CPU(), maxNumTokens = 4096, cacheDir = cache.absolutePath))
    engine.initialize()
    val out = File(outPath)
    out.writeText("")
    val started = System.currentTimeMillis()
    var changedLines = 0
    try {
        parsed.forEachIndexed { i, (head, text) ->
            val before = parsed.subList(maxOf(0, i - 2), i).map { it.second }
            val after = parsed.subList(i + 1, minOf(parsed.size, i + 2)).map { it.second }
            val conversation = engine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(CleanupPrompt.SYSTEM),
                    samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0), // greedy: the same answer every run
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                    maxOutputToken = 1024,
                ),
            )
            val raw = StringBuilder()
            val t0 = System.currentTimeMillis()
            try {
                kotlinx.coroutines.runBlocking {
                    conversation.sendMessageAsync(CleanupPrompt.user(before, text, after)).collect { m ->
                        raw.append(m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text })
                    }
                }
            } finally {
                conversation.close()
            }
            // One line back: a reply with line breaks or a "Speaker:" prefix is flattened; an empty reply keeps the line.
            val fixed = raw.toString().trim().lines().joinToString(" ").replace(TURN, "$2").trim().ifEmpty { text }
            if (fixed != text.trim()) changedLines++
            out.appendText("$head$fixed\n")
            // Counts only on the console: the text is private.
            println("line ${i + 1}/${parsed.size}: ${text.split(Regex("\\s+")).size} -> ${fixed.split(Regex("\\s+")).size} words, ${System.currentTimeMillis() - t0} ms")
        }
    } finally {
        engine.close()
    }
    println("done: $changedLines of ${parsed.size} lines changed in ${(System.currentTimeMillis() - started) / 1000} s -> $outPath")
}
