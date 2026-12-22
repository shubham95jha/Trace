package bench

import app.trace.ai.summary.TextGenerator
import app.trace.ai.triage.Addressee
import app.trace.ai.triage.MessageTriage
import app.trace.ai.triage.TriageLabel
import app.trace.ai.triage.TriageMessage
import app.trace.ai.triage.TriagePrompt
import app.trace.android.watcher.RequestDetector
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.File
import kotlinx.coroutines.runBlocking

/**
 * The watcher's AI filter (decisions 680-689) measured on a SYNTHETIC test set
 * (triage-cases/messages.tsv): the rule-based detector alone against Gemma 4 E2B sorting the messages
 * with the app's own MessageTriage code, in three set-ups:
 *  - all:   Gemma reads every message (would need the watcher to keep all messages for a while);
 *  - rules: Gemma reads only what the rules caught (today's inbox; Gemma can only remove false alarms);
 *  - loose: Gemma reads what scores ≥ 1 point (a looser first pass, kept as "maybe").
 *
 *     run --args="triage <model> <messages.tsv> <out.txt> [all,rules,loose] [owner|-]"
 *
 * owner "-" = no name in the prompt. Prints precision / recall of "for you" and the time per message.
 */
@OptIn(ExperimentalApi::class)
fun triageBench(args: List<String>) = runBlocking {
    require(args.size >= 3) { "triage <model> <messages.tsv> <out.txt> [modes] [owner|-]" }
    val (modelPath, inPath, outPath) = args
    val modes = args.getOrElse(3) { "all,rules,loose" }.split(',')
    val owner = args.getOrElse(4) { "Aman" }.takeIf { it != "-" }
    val cases = File(inPath).readLines(Charsets.UTF_8).filter { it.isNotBlank() && !it.startsWith("#") }.mapIndexed { i, line ->
        val c = line.split('\t')
        Case(TriageMessage(i.toLong() + 1, c[1], c[2], c[0] == "g", c[4], receivedAt = i.toLong()), c[3] == "Y")
    }
    val gold = cases.associate { it.msg.id to it.forYou }
    val out = File(outPath).apply { writeText("") }
    println("Test set: ${cases.size} messages, ${cases.count { it.forYou }} for you; owner in prompt: ${owner ?: "(none)"}")

    // The rules alone.
    val rules = cases.filter { RequestDetector.detect(it.msg.text) != null }.map { it.msg.id }.toSet()
    report("rules alone", gold, rules, out)
    // The fixed checks that run before Gemma in the app (decision 683): adverts/OTPs and "Ritu, can you…" in groups.
    val members = cases.groupBy { it.msg.isGroup to it.msg.chat }.mapValues { (_, c) -> Addressee.memberNames(c.map { it.msg.sender }) }
    val elsewhere = cases.filter { c ->
        RequestDetector.score(c.msg.text) == null && c.msg.text.trim().length >= 3 ||
            Addressee.toSomeoneElse(c.msg.text, c.msg.isGroup, owner, members.getValue(c.msg.isGroup to c.msg.chat))
    }.map { it.msg.id }.toSet()
    report("rules + addressee check", gold, rules - elsewhere, out)
    val loosePass = cases.filter { (RequestDetector.score(it.msg.text)?.score ?: -9) >= 1 }.map { it.msg.id }.toSet()
    report("loose rules (≥1 point) alone", gold, loosePass, out)

    ExperimentalFlags.enableBenchmark = true
    val cache = File(System.getProperty("java.io.tmpdir"), "sumbench-cache").apply { mkdirs() }
    val engine = Engine(EngineConfig(modelPath = File(modelPath).absolutePath, backend = Backend.CPU(), maxNumTokens = 4096, cacheDir = cache.absolutePath))
    engine.initialize()
    try {
        for (mode in modes) {
            val input = when (mode) {
                "all" -> cases.map { it.msg }
                "rules" -> cases.filter { it.msg.id in rules }.map { it.msg }
                "loose" -> cases.filter { it.msg.id in loosePass }.map { it.msg }
                else -> error("mode $mode")
            }
            var calls = 0; var ms = 0L; var prefill = 0; var decode = 0
            val generator = TextGenerator { system, user ->
                val count = user.lines().count { Regex("^\\d+\\. ").containsMatchIn(it) }
                val conv = engine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(system),
                        samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = 0.2),
                        thinkingConfig = ThinkingConfig(enableThinking = false),
                        maxOutputToken = System.getenv("TRIAGE_CAP")?.toInt() ?: TriagePrompt.maxOutputTokens(count),
                    ),
                )
                println("  $mode sending call ${calls + 1}: $count messages")
                val raw = StringBuilder()
                val t0 = System.currentTimeMillis()
                try {
                    conv.sendMessageAsync(user).collect { m -> raw.append(m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }) }
                    runCatching { conv.getBenchmarkInfo() }.getOrNull()?.let { prefill += it.lastPrefillTokenCount; decode += it.lastDecodeTokenCount }
                } finally {
                    conv.close()
                }
                val took = System.currentTimeMillis() - t0
                calls++; ms += took
                out.appendText("----- $mode call $calls ($count messages, $took ms)\n$user\n>>>\n$raw\n")
                println("  $mode call $calls: $count messages, $took ms")
                raw.toString()
            }
            val results = MessageTriage(generator, System.getenv("TRIAGE_BATCH")?.toInt() ?: app.trace.ai.triage.TriageBatcher.MAX_ITEMS, echo = System.getenv("TRIAGE_ECHO") == "1").triage(input, owner)
            val forYou = results.filter { it.label == TriageLabel.FOR_YOU }.map { it.id }.toSet()
            val undecided = input.size - results.size
            out.appendText("=== $mode verdicts\n")
            results.forEach { r ->
                val c = cases.first { it.msg.id == r.id }
                val mark = if ((r.label == TriageLabel.FOR_YOU) == c.forYou) "ok " else "ERR"
                out.appendText("$mark ${r.id} gold=${if (c.forYou) "Y" else "N"} ${r.label} | ${c.msg.chat}/${c.msg.sender}: ${c.msg.text} | ${r.reason} | ${r.todo ?: ""}\n")
            }
            // Undecided messages stay visible in the app, so they count as "for you".
            val shown = forYou + input.map { it.id }.filter { id -> results.none { it.id == id } }
            report("gemma on $mode (${input.size} read, $undecided undecided)", gold, shown, out)
            report("gemma on $mode + addressee check", gold, shown - elsewhere, out)
            if (mode == "all") report("rules OR gemma on all, + addressee check", gold, (shown + rules) - elsewhere, out)
            val perMsg = ms.toDouble() / input.size
            // Phone estimate from the phone's measured E2B speeds (GPU: reading ≥ 150 tok/s, writing ~14 tok/s).
            val phone = (prefill / 150.0 + decode / 14.0) / input.size
            val line = "  time: $calls calls, ${"%.2f".format(perMsg / 1000)} s per message on this PC; tokens read $prefill, written $decode; " +
                "phone estimate ≤ ${"%.2f".format(phone)} s per message"
            println(line); out.appendText(line + "\n")
            val todos = results.count { it.label == TriageLabel.FOR_YOU && it.todo != null }
            val l2 = "  to-dos written for $todos of ${forYou.size} 'for you' items"
            println(l2); out.appendText(l2 + "\n")
        }
    } finally {
        engine.close()
    }
    println("details -> $outPath")
}

private data class Case(val msg: TriageMessage, val forYou: Boolean)

private fun report(name: String, gold: Map<Long, Boolean>, predicted: Set<Long>, out: File) {
    fun stats(ids: Collection<Long>): String {
        val tp = ids.count { gold[it] == true && it in predicted }
        val fp = ids.count { gold[it] == false && it in predicted }
        val fn = ids.count { gold[it] == true && it !in predicted }
        val p = if (tp + fp == 0) 0.0 else tp * 100.0 / (tp + fp)
        val r = if (tp + fn == 0) 0.0 else tp * 100.0 / (tp + fn)
        val f = if (p + r == 0.0) 0.0 else 2 * p * r / (p + r)
        return "precision ${"%.0f".format(p)} % ($tp/${tp + fp}), recall ${"%.0f".format(r)} % ($tp/${tp + fn}), F1 ${"%.0f".format(f)}"
    }
    val line = "$name: ${stats(gold.keys)}"
    println(line); out.appendText(line + "\n")
}
