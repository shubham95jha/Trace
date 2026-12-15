/*
 * Real Gemma token counts of the user's notes (decision 525), to calibrate Ask's prompt-size estimate.
 * LiteRT-LM 0.20.1 has no tokenizer call: the only real count is the prefill count after a message is sent.
 * So each note (romanized, as Gemma reads it) is sent alone with a 1-token answer cap, and the prefill count
 * minus the chat template's own tokens is its size. The output holds only counts, no text, but it is about
 * the user's notes: keep it under local-audio/.
 *
 * Run (Git Bash, repo root):
 *   ./gradlew --offline -p tools/summary-bench run "-Porg.gradle.java.installations.paths=<jdk-25>" \
 *     --args="tokens <gemma.litertlm> <export.json> <out.jsonl>"
 */
package bench

import app.trace.ai.Chunker
import app.trace.speech.Romanizer
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import java.io.File

fun tokenBench(args: List<String>) {
    require(args.size >= 3) { "tokens <gemma> <export.json> <out.jsonl>" }
    val (gemmaFile, exportFile, outFile) = args.take(3).map(::File)
    val export = NotesExport.read(exportFile)
    val cache = File(System.getProperty("java.io.tmpdir"), "sumbench-cache").apply { mkdirs() }
    val gson = GsonBuilder().disableHtmlEscaping().create()
    PcGemma(gemmaFile, cache).use { gemma ->
        fun prefill(text: String): Int? = gemma.generate("", text, 1).prefillTokens
        // The template around a user message, measured with a one-token message ("a").
        val overhead = (prefill("a") ?: error("no prefill count")) - 1
        println("template overhead $overhead tokens")
        outFile.bufferedWriter().use { out ->
            for (note in export.notes) {
                val texts = listOfNotNull(note.textWithImage, note.summaryForAsk).filter { it.isNotBlank() }
                for ((part, text) in texts.flatMap { slices(it) }.withIndex()) {
                    val roman = if (text.any { it in 'ऀ'..'ॿ' }) Romanizer.romanize(text) else text
                    val real = prefill(roman)?.minus(overhead) ?: continue
                    val r = JsonObject()
                    r.addProperty("noteId", note.id)
                    r.addProperty("kind", note.kind)
                    r.addProperty("part", part)
                    r.addProperty("real", real)
                    r.addProperty("estimate", Chunker.estimateTokens(roman))
                    r.addProperty("chars", roman.length)
                    r.addProperty("letters", roman.count { it.code < 128 && it.isLetter() })
                    r.addProperty("digits", roman.count { it in '0'..'9' })
                    r.addProperty("punct", roman.count { it.code < 128 && !it.isLetterOrDigit() && !it.isWhitespace() })
                    r.addProperty("spaces", roman.count { it.isWhitespace() })
                    r.addProperty("newlines", roman.count { it == '\n' })
                    r.addProperty("other", roman.count { it.code >= 128 && !it.isWhitespace() })
                    r.addProperty("words", roman.split(Regex("\\s+")).count { it.isNotEmpty() })
                    out.write(gson.toJson(r)); out.newLine(); out.flush()
                    println("note ${note.id} part $part: real $real, estimate ${Chunker.estimateTokens(roman)}")
                }
            }
        }
    }
}

/** Pieces of at most ~3,000 characters, cut at line ends, so each fits the 4,096-token context alone. */
private fun slices(text: String): List<String> {
    if (text.length <= 3000) return listOf(text)
    val out = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        var end = minOf(text.length, start + 3000)
        if (end < text.length) text.lastIndexOf('\n', end).takeIf { it > start + 500 }?.let { end = it + 1 }
        out += text.substring(start, end)
        start = end
    }
    return out
}
