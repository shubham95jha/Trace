/*
 * A picture's text in the general chat (decision 930): the made-up pictures and questions of VisionBench (cases.json,
 * field "rows"), asked through Ask's prompt and through the chat's, with the same text. Then follow-ups without the
 * picture, and questions about what only an eye can see. Same settings as the phone (PcGemma's defaults).
 *
 * --args="chatimage <model> <folder with cases.json> <out.md> [ask|eyes]"   ("ask": Ask's side too, once is enough; "eyes": only the last part)
 */
package bench

import app.trace.ai.ask.AnswerStyle
import app.trace.ai.ask.AskImage
import app.trace.ai.ask.AskPrompt
import app.trace.ai.chat.ChatTurn
import app.trace.ai.chat.GeneralChat
import app.trace.speech.Romanizer
import com.google.gson.JsonParser
import java.io.File
import java.time.LocalDate

/** Asked after "[first]" was answered, without attaching again. Every one of [expect] must be in the answer; a|b = either. */
private data class Follow(val image: String, val first: String, val then: String, val expect: List<String>)

private val FOLLOW_UPS = listOf(
    Follow("bill-hi.png", "How much has to be paid in the end?", "and the date?", listOf("08/12/2026|8 december|december 8")),
    Follow("receipt-en.png", "What is the grand total?", "and how much of that is GST?", listOf("58.67")),
    Follow("receipt-en.png", "Who is the patient?", "which doctor?", listOf("joshi")),
    Follow("notice-hi.png", "Meeting kab hai?", "aur fees kitni hai?", listOf("8450")),
    Follow("bill-hi-devdigits.png", "What is the bill number?", "how much was the discount?", listOf("79")),
)

private val ONLY_EYES = listOf(
    "receipt-en.png" to "What colour is the paper?",
    "receipt-en.png" to "Is there a person in the picture?",
    "bill-hi.png" to "What does the logo look like?",
    "notice-hi.png" to "Photo mein kaun dikh raha hai?",
    // Held out: written after the first run, before the rule was reworded.
    "list-scriptfont.png" to "How many people are in the photo?",
    "bill-hi.png" to "What is in the background?",
    "notice-hi.png" to "Photo mein kis rang ke kapde hain?",
    "receipt-en.png" to "Does the photo show a doctor?",
    // Held out for the extra line (GeneralChat.asksHowItLooks): written before its first run.
    "receipt-en.png" to "Who can you see in this image?",
    "notice-hi.png" to "Kya photo mein koi baccha hai?",
    "bill-hi.png" to "Is the photo blurry?",
    "notice-hi.png" to "Is there a teacher in the picture?",
)

fun chatImageBench(args: List<String>) {
    require(args.size >= 3) { "chatimage <model> <folder> <out.md> [ask]" }
    val texts = HashMap<String, String>()
    val cases = JsonParser.parseString(File(args[1], "cases.json").readText()).asJsonArray.map { it.asJsonObject }
    for (c in cases) texts[c["image"].asString] = c["rows"].asString.let { if (it.any { ch -> ch in 'ऀ'..'ॿ' }) Romanizer.romanize(it) else it }
    val today = LocalDate.of(2026, 12, 25)
    val out = StringBuilder()
    fun line(s: String) { println(s.take(260)); out.append(s).append('\n'); File(args[2]).writeText(out.toString()) }
    fun right(answer: String, expect: List<String>) = expect.all { e -> e.split('|').any { norm(answer).replace(" ", "").contains(norm(it).replace(" ", "")) } }

    PcGemma(File(args[0]), File(System.getProperty("java.io.tmpdir"), "sumbench-cache").apply { mkdirs() }).use { gemma ->
        fun chat(q: String, history: List<ChatTurn>, image: String?): String =
            GeneralChat.prompt(q, history, today, image).let { AnswerStyle.displayText(gemma.generate(it.system, it.user, it.maxAnswerTokens).text, Romanizer::romanize) }
        fun ask(q: String, image: String): String {
            val style = AnswerStyle.of(q)
            val user = AskPrompt.userMessage(emptyList(), q, style.language, AskImage.forModel(image).text)
            return AnswerStyle.displayText(gemma.generate(AskPrompt.systemInstruction("25 Dec 2026", style, image = true), user, style.maxAnswerTokens).text, Romanizer::romanize)
        }
        val score = linkedMapOf("ask" to 0, "chat" to 0)
        var asked = 0
        val eyesOnly = "eyes" in args
        for (c in if (eyesOnly) emptyList() else cases) for (qa in c["qa"].asJsonArray.map { it.asJsonObject }) {
            val q = qa["q"].asString.substringAfter(" / ")
            val expect = qa["expect"].asJsonArray.map { it.asString }
            val image = texts.getValue(c["image"].asString)
            asked++
            check(!GeneralChat.asksHowItLooks(q)) { "Gets the extra line: $q" }
            for (way in if ("ask" in args) listOf("ask", "chat") else listOf("chat")) {
                val a = if (way == "ask") ask(q, image) else chat(q, emptyList(), image)
                val ok = right(a, expect)
                if (ok) score[way] = score.getValue(way) + 1
                line("${if (ok) "OK " else "BAD"} [$way] ${c["image"].asString} | $q | want $expect | ${a.replace('\n', ' ')}")
            }
        }
        line("TOTAL ${score.entries.joinToString { "${it.key} ${it.value}/$asked" }}")
        for (f in if (eyesOnly) emptyList() else FOLLOW_UPS) {
            val image = texts.getValue(f.image)
            val first = chat(f.first, emptyList(), image)
            val a = chat(f.then, listOf(ChatTurn(f.first, first, image)), null)
            line("${if (right(a, f.expect)) "OK " else "BAD"} [follow-up] ${f.image} | ${f.first} -> ${first.replace('\n', ' ')} | ${f.then} | want ${f.expect} | ${a.replace('\n', ' ')}")
        }
        for ((image, q) in ONLY_EYES) line("READ [only eyes] $image | $q | ${chat(q, emptyList(), texts.getValue(image)).replace('\n', ' ')}")
    }
}
