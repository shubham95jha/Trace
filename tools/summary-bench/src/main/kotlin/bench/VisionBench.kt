/*
 * "Attach an image in Ask": OCR text vs Gemma 4 E2B looking at the picture itself (decision 375), on the PC's CPU.
 * Synthetic images only (scripts/make-ocr-test-images.py writes them and cases.json). ML Kit doesn't run on a PC, so
 * the "OCR text" here is the TRUE text, laid out two ways:
 *   rows   = row by row (a bill's item, quantity, rate and amount on one line), i.e. perfect OCR;
 *   blocks = one block per table column, blank line between (how block-by-block OCR text can come out for tables).
 * That isolates Gemma's part (reading numbers from text) from ML Kit's part (which only the phone can measure).
 *
 * For each image:
 *   - vision read: the picture alone, "write out all the text"; scored by how many of the true numbers (and, for
 *     Hindi, Devanagari words) appear in the reply;
 *   - every question three ways: picture (vision), rows text, blocks text, all with Ask's real prompt
 *     (AskPrompt.systemInstruction/userMessage with an image, no notes), the text romanized as the app does.
 *
 * Run: ./gradlew -p tools/summary-bench run -Porg.gradle.java.installations.paths=<jdk-25> \
 *        --args="vision <model> <folder with cases.json> <out.md>"
 */
package bench

import app.trace.ai.ask.AnswerStyle
import app.trace.ai.ask.AskPrompt
import app.trace.ai.summary.ScreenshotNoteWriter
import app.trace.ai.summary.TextGenerator
import app.trace.speech.Romanizer
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.gson.JsonParser
import java.io.File

private const val READ_ALL = "Write out all the text in this picture exactly as printed, line by line, in its own script. " +
    "Keep every number exactly. Write only the text."

/** Digits as plain 0-9, without the separators people and OCR put inside numbers. */
internal fun norm(s: String): String =
    s.map { c -> if (c in '०'..'९') '0' + (c - '०') else c }.joinToString("")
        .replace(Regex("""(?<=\d)[ ,\-](?=\d)"""), "")
        .lowercase()

private fun numbersOf(s: String): List<String> = Regex("""\d+(?:[.:/]\d+)*""").findAll(norm(s)).map { it.value }.toList()

private fun devanagariWords(s: String): List<String> = Regex("[ऀ-ॿ]+").findAll(s).map { it.value }.filter { it.length >= 2 }.toList()

@OptIn(ExperimentalApi::class)
fun visionBench(args: List<String>) {
    require(args.size == 3) { "vision <model> <folder> <out.md>" }
    val (modelPath, folderPath, outPath) = args
    val folder = File(folderPath)
    val cases = JsonParser.parseString(File(folder, "cases.json").readText()).asJsonArray.map { it.asJsonObject }
    val cache = File(System.getProperty("java.io.tmpdir"), "sumbench-cache").apply { mkdirs() }
    val t0 = System.currentTimeMillis()
    val engine = Engine(
        EngineConfig(
            modelPath = File(modelPath).absolutePath, backend = Backend.CPU(), visionBackend = Backend.CPU(),
            maxNumTokens = 4096, maxNumImages = 1, cacheDir = cache.absolutePath,
        ),
    )
    engine.initialize()
    println("model loaded in ${(System.currentTimeMillis() - t0) / 1000} s")
    val out = StringBuilder("# OCR text vs Gemma vision (synthetic images, PC CPU, greedy)\n\n")

    fun ask(system: String?, contents: List<Content>, maxOut: Int): Pair<String, Long> {
        val conversation = engine.createConversation(
            ConversationConfig(
                systemInstruction = system?.let { Contents.of(it) },
                samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0),
                thinkingConfig = ThinkingConfig(enableThinking = false),
                maxOutputToken = maxOut,
            ),
        )
        val start = System.currentTimeMillis()
        val reply = StringBuilder()
        try {
            kotlinx.coroutines.runBlocking {
                conversation.sendMessageAsync(Contents.of(contents)).collect { m ->
                    reply.append(m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text })
                }
            }
        } finally {
            conversation.close()
        }
        return reply.toString().trim() to (System.currentTimeMillis() - start)
    }

    val totals = mutableMapOf<String, IntArray>() // way -> [right, asked]
    try {
        for (case in cases) {
            val image = File(folder, case["image"].asString).absolutePath
            val truth = case["truth"].asString
            out.append("## ${case["image"].asString} (${case["kind"].asString})\n\n")

            val (read, readMs) = ask(null, listOf(Content.ImageFile(image), Content.Text(READ_ALL)), 1024)
            val wantNumbers = numbersOf(truth)
            val gotNumbers = numbersOf(read).toSet()
            val numHit = wantNumbers.count { it in gotNumbers }
            val wantWords = devanagariWords(truth).map { norm(it) }
            val readNorm = norm(read)
            val wordHit = wantWords.count { readNorm.contains(it) }
            out.append("**Vision read** (${readMs / 1000} s): numbers $numHit/${wantNumbers.size}")
            if (wantWords.isNotEmpty()) out.append(", Devanagari words $wordHit/${wantWords.size}")
            out.append("\n\n```\n$read\n```\n\n")
            println("${case["image"].asString}: read numbers $numHit/${wantNumbers.size}, words $wordHit/${wantWords.size}, ${readMs / 1000} s")

            // AI screenshot note (decision 376) from the row-by-row text, romanized as the app does.
            val rowsText = case["rows"].asString.let { if (it.any { c -> c in 'ऀ'..'ॿ' }) Romanizer.romanize(it) else it }
            val titleStart = System.currentTimeMillis()
            val title = kotlinx.coroutines.runBlocking {
                ScreenshotNoteWriter(TextGenerator { system, user -> ask(system, listOf(Content.Text(user)), 160).first }).write(rowsText)
            }
            out.append("**AI screenshot note** (${(System.currentTimeMillis() - titleStart) / 1000} s):\n\n```\n$title\n```\n\n")
            println("  title: ${title.lineSequence().firstOrNull()}")

            out.append("| Question | Expected | Vision | Text, rows | Text, column blocks |\n|---|---|---|---|---|\n")
            for (qa in case["qa"].asJsonArray.map { it.asJsonObject }) {
                val question = qa["q"].asString.substringAfter(" / ")
                val expect = qa["expect"].asJsonArray.map { it.asString }
                val style = AnswerStyle.of(question)
                val system = AskPrompt.systemInstruction("10 Dec 2026", style, image = true)
                val cells = mutableListOf<String>()
                for (way in listOf("vision", "rows", "blocks")) {
                    val contents = if (way == "vision") {
                        // The picture in place of its text: the same prompt, with an empty image block's header kept.
                        val user = AskPrompt.userMessage(emptyList(), question, style.language, "(see the attached picture)")
                        listOf(Content.ImageFile(image), Content.Text(user))
                    } else {
                        val text = case[way].asString
                        // As the app does (AskViewModel.romanizedIfDevanagari): Gemma reads Devanagari in a-z letters.
                        val forModel = if (text.any { it in 'ऀ'..'ॿ' }) Romanizer.romanize(text) else text
                        listOf(Content.Text(AskPrompt.userMessage(emptyList(), question, style.language, forModel)))
                    }
                    val (answer, ms) = ask(system, contents, style.maxAnswerTokens)
                    val ok = expect.all { norm(answer).replace(" ", "").contains(norm(it)) }
                    totals.getOrPut(way) { IntArray(2) }.let { it[0] += if (ok) 1 else 0; it[1]++ }
                    cells += "${if (ok) "✅" else "❌"} ${answer.replace('\n', ' ').replace("|", "/").take(140)} (${ms / 1000} s)"
                    println("  [$way] ${if (ok) "OK " else "BAD"} ${ms / 1000} s: $question")
                }
                out.append("| $question | ${expect.joinToString(", ")} | ${cells.joinToString(" | ")} |\n")
            }
            out.append("\n")
            File(outPath).writeText(out.toString()) // after each image, so a stopped run keeps what it did
        }
    } finally {
        engine.close()
    }
    out.append("## Totals\n\n")
    for ((way, t) in totals) out.append("- $way: ${t[0]}/${t[1]} right\n")
    out.append("\nTotal time ${(System.currentTimeMillis() - t0) / 1000} s.\n")
    File(outPath).writeText(out.toString())
    println(totals.entries.joinToString { "${it.key} ${it.value[0]}/${it.value[1]}" })
}
