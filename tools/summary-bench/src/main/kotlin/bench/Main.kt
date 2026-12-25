/*
 * Measures the conversation summariser on the PC with the real Gemma 4 E2B model,
 * through LiteRT-LM's desktop build (CPU). Synthetic Hindi only: never personal
 * recordings. How to run: tools/summary-bench/README.md.
 */
package bench

import app.trace.ai.Chunker
import app.trace.ai.summary.ConversationSummaryWriter
import app.trace.ai.summary.SummaryChunks
import app.trace.ai.summary.SummaryTurn
import app.trace.ai.summary.TextGenerator
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.runBlocking

/** Synthetic Hindi conversation (no real recordings): six topics with facts, padded with small talk. */
object Synthetic {
    val topics: List<List<String>> = listOf(
        listOf(
            "दीदी की शादी की तारीख चौदह फरवरी पक्की हो गई है",
            "हॉल शगुन बैंक्वेट में बुक किया है वो स्टेशन रोड पर है",
            "मैंने कल पचास हज़ार रुपए एडवांस दे दिए हैं",
            "पूरा खर्चा लगभग दो लाख रुपए आएगा खाने के साथ",
            "मेहमान करीब तीन सौ लोग होंगे दोनों तरफ से मिलाकर",
            "कार्ड छपवाने का काम तुम देख लेना अगले हफ्ते तक",
            "हलवाई वही वाला रखेंगे जो पिछली बार मौसी के यहाँ था",
            "मेहंदी तेरह फरवरी की शाम को घर पर ही होगी",
        ),
        listOf(
            "मामा जी शनिवार को आ रहे हैं शाम छह बजे की ट्रेन से",
            "पुणे स्टेशन पर उनको लेने जाना पड़ेगा",
            "रवि तुम गाड़ी लेकर चले जाना मैं ऑफिस में रहूँगा",
            "ठीक है मैं पाँच बजे निकल जाऊँगा ट्रैफिक बहुत होता है",
            "वो दो हफ्ते रुकेंगे ऊपर वाला कमरा साफ करवा देना",
            "उनको शुगर है तो खाने में मीठा कम रखना",
        ),
        listOf(
            "मम्मी का डॉक्टर वाला अपॉइंटमेंट मंगलवार सुबह ग्यारह बजे का है",
            "डॉक्टर मेहता के क्लिनिक में जाना है",
            "मैं ले जाऊँगा मम्मी को मंगलवार को छुट्टी ले लूँगा",
            "पिछली रिपोर्ट साथ ले जाना मत भूलना",
            "ब्लड टेस्ट खाली पेट करवाना है तो सुबह कुछ खाना नहीं",
        ),
        listOf(
            "गाड़ी की सर्विस गुरुवार को करवानी है",
            "ब्रेक में आवाज़ आ रही है वो भी दिखा देना",
            "सर्विस सेंटर वाले ने चार हज़ार पाँच सौ बताया है",
            "गाड़ी सुबह नौ बजे छोड़नी है शाम तक मिल जाएगी",
        ),
        listOf(
            "आरव की स्कूल फीस बत्तीस हज़ार रुपए है",
            "दस तारीख से पहले जमा करनी है वरना लेट फीस लगेगी",
            "रवि तुम ऑनलाइन ट्रांसफर कर देना मैं तुम्हें पैसे भेज दूँगा",
            "बस का पैसा अलग से देना है तीन हज़ार",
            "पेरेंट टीचर मीटिंग अगले शनिवार को है",
        ),
        listOf(
            "मेरे प्रोजेक्ट की डेडलाइन इस शुक्रवार को है",
            "अगले महीने शायद बैंगलोर जाना पड़े एक हफ्ते के लिए",
            "मैनेजर ने कहा है कि क्लाइंट से मिलना ज़रूरी है",
            "अगर गया तो शादी की तैयारी तुमको संभालनी पड़ेगी",
        ),
    )

    val filler = listOf(
        "हाँ हाँ ठीक है", "अच्छा सुनो", "मतलब देखो बात ये है कि", "हम्म", "हाँ वो तो है", "चाय पियोगे",
        "अरे यार बहुत काम है आजकल", "बारिश भी बहुत हो रही है", "हाँ बिल्कुल सही बोल रहे हो",
        "मैं सोच रहा था कि", "पता नहीं कैसे होगा सब", "चलो देखते हैं", "एक मिनट फोन आ रहा है", "हाँ बोलो",
        "वो भी करना पड़ेगा", "अरे वो तो मैं भूल ही गया था", "सही है सही है", "और बताओ क्या चल रहा है",
        "कल रात नींद नहीं आई", "मम्मी ने खाना बना लिया क्या", "ठीक है फिर ऐसा ही करते हैं", "नहीं नहीं ऐसा नहीं",
    )

    /** ~[words] words: each topic gets an equal share, facts mixed with small talk and repeated now and then. */
    fun conversation(words: Int, seed: Int = 7): List<SummaryTurn> {
        val rnd = Random(seed)
        val turns = mutableListOf<SummaryTurn>()
        val perTopic = words / topics.size
        var speaker = 0
        for (facts in topics) {
            var count = 0
            var i = 0
            while (count < perTopic) {
                val parts = buildList {
                    repeat(rnd.nextInt(1, 4)) { add(filler[rnd.nextInt(filler.size)]) }
                    add(facts[i % facts.size])
                    if (rnd.nextBoolean()) add(filler[rnd.nextInt(filler.size)])
                }
                i++
                val text = parts.joinToString(" ")
                turns += SummaryTurn(if (speaker % 2 == 0) "Me" else "Speaker 1", text)
                speaker++
                count += text.split(" ").size
            }
        }
        return turns
    }
}

@OptIn(ExperimentalApi::class)
fun main(args: Array<String>) {
    if (args.firstOrNull() == "ask") return askBench(args.drop(1)) // Ask replays: AskBench.kt
    if (args.firstOrNull() == "loops") return loopsBench(args.drop(1)) // open loops: OpenLoopsBench.kt (private input)
    if (args.firstOrNull() == "digest") return digestBench(args.drop(1)) // daily digest: DigestBench.kt (private input)
    if (args.firstOrNull() == "todos") return todoBench(args.drop(1)) // suggested reminders: TodoBench.kt (private input)
    if (args.firstOrNull() == "vision") return visionBench(args.drop(1)) // OCR text vs Gemma vision: VisionBench.kt
    if (args.firstOrNull() == "chatimage") return chatImageBench(args.drop(1)) // a picture's text in the chat: ChatImageBench.kt
    if (args.firstOrNull() == "cleanup") return cleanupBench(args.drop(1)) // transcript clean-up: CleanupBench.kt (private input)
    if (args.firstOrNull() == "captureindex") return captureIndexBench(args.drop(1)) // capture test: CaptureTestBench.kt
    if (args.firstOrNull() == "capturesearch") return captureSearchBench(args.drop(1))
    if (args.firstOrNull() == "asktest") return askTestBench(args.drop(1)) // Ask on a real test set: AskTestBench.kt (private input)
    if (args.firstOrNull() == "assist") return assistBench(args.drop(1)) // assistant commands, routing, general knowledge: AssistantBench.kt
    if (args.firstOrNull() == "tokens") return tokenBench(args.drop(1)) // real Gemma token counts of notes: TokenBench.kt (private input)
    if (args.firstOrNull() == "emoji") return emojiBench(args.drop(1)) // decision 720: emoji crash and its guard
    if (args.firstOrNull() == "triage") return triageBench(args.drop(1)) // watcher AI filter on synthetic messages: TriageBench.kt
    if (args.firstOrNull() == "cards") return cardsBench(args.drop(1)) // memory cards from typed notes and corrected lines: CardsBench.kt (private input)
    if (args.firstOrNull() == "talks") return talkBench(args.drop(1)) // summaries of whole conversations: TalkBench.kt
    summaryBench(args)
}

@OptIn(ExperimentalApi::class)
fun summaryBench(args: Array<String>) = runBlocking {
    val model = File(args.getOrElse(0) { "../../local-models/gemma-4-E2B-it.litertlm" })
    val words = args.getOrElse(1) { "8000" }.toInt()
    val chunkTokens = args.getOrElse(2) { ConversationSummaryWriter.DEFAULT_CHUNK_TOKENS.toString() }.toInt()
    val turns = Synthetic.conversation(words)
    val lines = SummaryChunks.lines(turns)
    val chunks = SummaryChunks.pack(lines, chunkTokens)
    val totalWords = turns.sumOf { it.text.split(" ").size }
    println("Conversation: $totalWords words, ${turns.size} turns, estimated ${lines.sumOf { Chunker.estimateTokens(SummaryChunks.format(it)) }} tokens, ${chunks.size} chunks of ≤ $chunkTokens")

    val cache = File(System.getProperty("java.io.tmpdir"), "sumbench-cache").apply { mkdirs() }
    val t0 = System.currentTimeMillis()
    val engine = Engine(EngineConfig(modelPath = model.absolutePath, backend = Backend.CPU(), maxNumTokens = 4096, cacheDir = cache.absolutePath))
    engine.initialize()
    println("Loaded in ${System.currentTimeMillis() - t0} ms (CPU)")

    var call = 0
    val generator = TextGenerator { system, user ->
        call++
        val conversation = engine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(system),
                samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = 0.2),
                thinkingConfig = ThinkingConfig(enableThinking = false),
            ),
        )
        val started = System.currentTimeMillis()
        val out = StringBuilder()
        try {
            conversation.sendMessageAsync(user).collect { m -> out.append(m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }) }
            val b = runCatching { conversation.getBenchmarkInfo() }.getOrNull()
            println(
                "call $call: ${System.currentTimeMillis() - started} ms; estimated input ${Chunker.estimateTokens(system) + Chunker.estimateTokens(user)} tok; " +
                    "real prefill ${b?.lastPrefillTokenCount} tok @ ${b?.lastPrefillTokensPerSecond?.toInt()} tok/s; decode ${b?.lastDecodeTokenCount} tok @ ${b?.lastDecodeTokensPerSecond?.toInt()} tok/s",
            )
        } finally {
            conversation.close()
        }
        println("---- output $call ----\n$out\n")
        out.toString()
    }

    val started = System.currentTimeMillis()
    val summary = ConversationSummaryWriter(generator, chunkTokens).summarize(turns)
    println("==== SUMMARY (${(System.currentTimeMillis() - started) / 1000} s, $call calls) ====\n$summary")
    engine.close()
}
