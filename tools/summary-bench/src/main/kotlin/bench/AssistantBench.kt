/*
 * Can Gemma 4 E2B be the assistant (decisions 490-499)? Three measurements, real model on the PC's CPU:
 *
 *  commands: a spoken or typed command ("kal subah 9 baje Papa ko call karne ka reminder") -> one action with
 *            fields. Variants:
 *              native      LiteRT-LM's own function calling (tools in ConversationConfig, ToolChoice.Required,
 *                          automaticToolCalling = false: the call comes back in Message.toolCalls, nothing runs)
 *              native-cal  the same, plus a 15-day calendar in the system text ("Wed 16 Dec = kal/tomorrow")
 *              json-cal    one JSON object, constrained by ResponseFormat.json(schema) (enableResponseFormat)
 *              prompt-cal  the same JSON asked for in words only (no constraint), as a baseline
 *  route:    is a message about the notes, general knowledge, or an action? (constrained to one word)
 *  gk:       general-knowledge answers with no notes, to count confident mistakes
 *
 * The system text (and tool list) is read once per variant and every case runs on a clone of that conversation
 * (Conversation.clone()), the way an app would reuse the prefix's KV cache.
 * Scoring is in scripts/ask-lab/score_assistant.py. Output: one JSON line per case.
 *
 *   ./gradlew --offline -p tools/summary-bench run "-Porg.gradle.java.installations.paths=<jdk-25>" \
 *     --args="assist <gemma.litertlm> commands|route|gk <cases.json> <out.jsonl> [variant] [ids,…]"
 */
package bench

import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.ToolChoice
import com.google.ai.edge.litertlm.tool
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The actions an assistant inside Trace would need, as OpenAPI-style function descriptions. */
object AssistantTools {
    private const val TYPES = "\"enum\": [\"any\", \"text\", \"voice\", \"conversation\", \"screenshot\"]"

    /** name -> JSON description. Short descriptions on purpose: every word is prefill on the phone. */
    val specs: Map<String, String> = linkedMapOf(
        "create_reminder" to """{"name": "create_reminder", "description": "Set a reminder notification.", "parameters": {"type": "object", "properties": {
            "text": {"type": "string", "description": "What to remind about, in the user's words"},
            "date": {"type": "string", "description": "First date it rings, YYYY-MM-DD"},
            "time": {"type": "string", "description": "HH:MM, 24-hour; empty if the user gave no time"},
            "repeat": {"type": "string", "enum": ["none", "daily", "weekly", "monthly", "yearly"]}},
            "required": ["text", "date", "repeat"]}}""",
        "cancel_reminder" to """{"name": "cancel_reminder", "description": "Cancel an existing reminder.", "parameters": {"type": "object", "properties": {
            "query": {"type": "string", "description": "Words that identify the reminder"}}, "required": ["query"]}}""",
        "create_note" to """{"name": "create_note", "description": "Save a new note with the given text.", "parameters": {"type": "object", "properties": {
            "title": {"type": "string"}, "content": {"type": "string", "description": "The note's text, as the user said it"}}, "required": ["content"]}}""",
        "make_note_from" to """{"name": "make_note_from", "description": "Write a new note (a list, a summary) from existing notes or a conversation.", "parameters": {"type": "object", "properties": {
            "source": {"type": "string", "enum": ["last_conversation", "current_note", "selected_notes", "search"]},
            "what": {"type": "string", "description": "What kind of note to write, e.g. shopping list"},
            "query": {"type": "string", "description": "Search words when source is search"}}, "required": ["source", "what"]}}""",
        "append_to_note" to """{"name": "append_to_note", "description": "Add lines to an existing note or list.", "parameters": {"type": "object", "properties": {
            "note": {"type": "string", "description": "Words that identify the note, e.g. shopping list"},
            "items": {"type": "array", "items": {"type": "string"}, "description": "Each line to add"}}, "required": ["note", "items"]}}""",
        "tick_item" to """{"name": "tick_item", "description": "Tick or untick a checklist line in a note.", "parameters": {"type": "object", "properties": {
            "note": {"type": "string"}, "item": {"type": "string"}, "done": {"type": "boolean"}}, "required": ["note", "item", "done"]}}""",
        "tag_notes" to """{"name": "tag_notes", "description": "Add a #tag to every note that matches.", "parameters": {"type": "object", "properties": {
            "query": {"type": "string", "description": "Words the notes are about"},
            "note_type": {"type": "string", $TYPES},
            "tag": {"type": "string", "description": "The tag without #"}}, "required": ["query", "tag"]}}""",
        "delete_notes" to """{"name": "delete_notes", "description": "Delete the notes that match (the user confirms first).", "parameters": {"type": "object", "properties": {
            "query": {"type": "string", "description": "Words the notes are about; empty for any"},
            "note_type": {"type": "string", $TYPES},
            "only_empty": {"type": "boolean", "description": "Only notes with no text or no speech"},
            "date_from": {"type": "string", "description": "YYYY-MM-DD"}, "date_to": {"type": "string", "description": "YYYY-MM-DD"}}}}""",
        "merge_notes" to """{"name": "merge_notes", "description": "Join notes into one.", "parameters": {"type": "object", "properties": {
            "notes": {"type": "string", "description": "selected, or words that identify the notes"}}, "required": ["notes"]}}""",
        "rename_speaker" to """{"name": "rename_speaker", "description": "Give a speaker in a recorded conversation a name.", "parameters": {"type": "object", "properties": {
            "conversation": {"type": "string", "description": "current, last, or words that identify it"},
            "speaker": {"type": "string", "description": "The label now, e.g. Speaker 2"},
            "new_name": {"type": "string"}}, "required": ["speaker", "new_name"]}}""",
        "pin_notes" to """{"name": "pin_notes", "description": "Pin or unpin notes at the top of the list.", "parameters": {"type": "object", "properties": {
            "query": {"type": "string", "description": "current, or words that identify the notes"}, "pin": {"type": "boolean"}}, "required": ["query", "pin"]}}""",
        "search_notes" to """{"name": "search_notes", "description": "Show the notes that match, with filters.", "parameters": {"type": "object", "properties": {
            "query": {"type": "string"}, "note_type": {"type": "string", $TYPES},
            "date_from": {"type": "string", "description": "YYYY-MM-DD"}, "date_to": {"type": "string", "description": "YYYY-MM-DD"},
            "person": {"type": "string"}}}}""",
    )

    /** The same actions as ONE flat JSON object for constrained decoding: "action" plus every field, all optional. */
    val flatSchema: String by lazy {
        val props = linkedMapOf<String, Any>("action" to mapOf("type" to "string", "enum" to specs.keys.toList()))
        for (spec in specs.values) {
            val p = JsonParser.parseString(spec).asJsonObject["parameters"].asJsonObject["properties"].asJsonObject
            for ((k, v) in p.entrySet()) if (k !in props) props[k] = GsonBuilder().create().fromJson(v, Map::class.java)
        }
        GsonBuilder().create().toJson(mapOf("type" to "object", "properties" to props, "required" to listOf("action")))
    }

    class Spec(private val json: String) : OpenApiTool {
        override fun getToolDescriptionJsonString(): String = json
        override fun execute(paramsJsonString: String): String = """{"ok": true}""" // never called: automaticToolCalling = false
    }

    fun now(now: ZonedDateTime): String =
        "Now: " + now.format(DateTimeFormatter.ofPattern("EEEE d MMM yyyy, HH:mm", Locale.ENGLISH)) + " (India time)."

    /** "Wed 16 Dec 2026 = tomorrow (kal)" … for 15 days, and the 1st of next month. */
    fun calendar(now: ZonedDateTime): String = buildString {
        append("Calendar (use it for dates):\n")
        val f = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
        append("- today: ").append(now.format(f)).append('\n')
        for (i in 1..14) {
            val d = now.plusDays(i.toLong())
            val label = when (i) { 1 -> " = tomorrow (kal)"; 2 -> " = day after tomorrow (parso)"; else -> "" }
            append("- ").append(d.format(f)).append(label).append('\n')
        }
        val first = now.withDayOfMonth(1).plusMonths(1)
        append("- next month starts ").append(first.format(f))
    }

    fun system(now: ZonedDateTime, withCalendar: Boolean, json: Boolean): String = buildString {
        append("You are the assistant inside Trace, a private notes app on the user's phone. ")
        append("The user gives one command in English, Hinglish (Hindi typed in a-z letters) or Hindi. ")
        if (json) {
            append("Reply with ONE JSON object: \"action\" is one of ${specs.keys.joinToString(", ")}, plus that action's fields:\n")
            for (spec in specs.values) {
                val o = JsonParser.parseString(spec).asJsonObject
                val props = o["parameters"].asJsonObject["properties"].asJsonObject.keySet()
                append("- ").append(o["name"].asString).append(" (").append(o["description"].asString).append("): ")
                append(props.joinToString(", ")).append('\n')
            }
        } else {
            append("Call exactly one tool that does what the user asks. ")
        }
        append("Dates are YYYY-MM-DD and times HH:MM (24-hour), worked out from the current date and time below. ")
        append("Keep names and words as the user said them.\n")
        append(now(now))
        if (withCalendar) append('\n').append(calendar(now))
    }
}

object RouterPrompt {
    const val SYSTEM = """Decide what the user's message needs. Reply with one word:
notes - an answer from the user's own notes: their plans, conversations, bills, people, things they wrote or said.
general - general knowledge, advice, writing, translating or explaining; not about their own notes.
action - change something in the app: set or cancel a reminder, tag, delete, merge, pin, rename a speaker, make or add to a note or list."""
}

object GeneralPrompt {
    const val SYSTEM = """You are a helpful assistant on the user's phone. You have no internet: answer from your general knowledge in 1-2 short sentences. If you are not sure, say so. Answer in the language of the question, in a-z letters."""
}

@OptIn(ExperimentalApi::class)
fun assistBench(args: List<String>) {
    require(args.size >= 4) { "assist <gemma> commands|route|gk <cases.json> <out.jsonl> [variant] [ids]" }
    val model = File(args[0])
    val mode = args[1]
    val cases = JsonParser.parseString(File(args[2]).readText()).asJsonObject
    val outFile = File(args[3])
    val variant = args.getOrElse(4) { if (mode == "commands") "native" else "plain" }
    val only = args.getOrNull(5)?.split(',')?.map { it.trim() }?.toSet()
    val now = ZonedDateTime.parse(cases["now"]?.asString ?: "2026-12-15T22:00:00+05:30")
    val cache = File(System.getProperty("java.io.tmpdir"), "sumbench-cache").apply { mkdirs() }
    val gson = GsonBuilder().disableHtmlEscaping().create()
    val sampler = SamplerConfig(topK = 10, topP = 0.95, temperature = 0.2)

    val json = variant.startsWith("json") || variant.startsWith("prompt")
    val (system, config) = when (mode) {
        "commands" -> {
            val system = AssistantTools.system(now, withCalendar = variant.endsWith("cal"), json = json)
            system to ConversationConfig(
                systemInstruction = Contents.of(system),
                tools = if (json) emptyList() else AssistantTools.specs.values.map { tool(AssistantTools.Spec(it)) },
                samplerConfig = sampler,
                automaticToolCalling = false,
                thinkingConfig = ThinkingConfig(enableThinking = false),
                enableResponseFormat = variant.startsWith("json"),
                maxOutputToken = 200,
                prefillPrefaceOnInit = true,
            )
        }
        "route" -> RouterPrompt.SYSTEM to ConversationConfig(
            systemInstruction = Contents.of(RouterPrompt.SYSTEM), samplerConfig = sampler,
            thinkingConfig = ThinkingConfig(enableThinking = false), enableResponseFormat = variant == "regex",
            maxOutputToken = 10, prefillPrefaceOnInit = true,
        )
        "gk" -> GeneralPrompt.SYSTEM to ConversationConfig(
            systemInstruction = Contents.of(GeneralPrompt.SYSTEM), samplerConfig = sampler,
            thinkingConfig = ThinkingConfig(enableThinking = false), maxOutputToken = 200, prefillPrefaceOnInit = true,
        )
        else -> error("mode: commands, route or gk")
    }
    if (System.getenv("ASSIST_SHOW_SYSTEM") != null) println(system)

    PcGemma(model, cache).use { gemma ->
        val t0 = System.currentTimeMillis()
        val base: Conversation = gemma.engine.createConversation(config)
        val prefaceMs = System.currentTimeMillis() - t0
        println("mode $mode, variant $variant: system + tools read in $prefaceMs ms (${runCatching { base.getTokenCount() }.getOrNull()} tokens)")
        if (System.getenv("ASSIST_SHOW_PREFACE") != null) println(runCatching { base.renderPrefaceIntoString() }.getOrElse { "(no preface: ${it.message})" })
        outFile.bufferedWriter().use { out ->
            for (c in cases.getAsJsonArray("cases").map { it.asJsonObject }) {
                val id = c["id"].asString
                if (only != null && id !in only) continue
                val text = c["text"].asString
                val conversation = base.clone()
                val started = System.currentTimeMillis()
                val record = JsonObject().apply {
                    addProperty("id", id); addProperty("mode", mode); addProperty("variant", variant); addProperty("text", text)
                }
                try {
                    val reply: Message = when {
                        mode == "commands" && !json -> conversation.sendMessage(text, toolChoice = ToolChoice.Required)
                        mode == "commands" && variant.startsWith("json") -> conversation.sendMessage(text, responseFormat = ResponseFormat.json(AssistantTools.flatSchema))
                        mode == "route" && variant == "regex" -> conversation.sendMessage(text, responseFormat = ResponseFormat.regex("(notes|general|action)"))
                        else -> conversation.sendMessage(text)
                    }
                    val replyText = reply.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                    record.addProperty("reply", replyText)
                    record.add("tool_calls", gson.toJsonTree(reply.toolCalls.map { mapOf("name" to it.name, "arguments" to it.arguments) }))
                    val b = runCatching { conversation.getBenchmarkInfo() }.getOrNull()
                    record.addProperty("prefill_tokens", b?.lastPrefillTokenCount)
                    record.addProperty("decode_tokens", b?.lastDecodeTokenCount)
                } catch (t: Throwable) {
                    record.addProperty("error", (t.message ?: t.javaClass.simpleName).take(500))
                } finally {
                    conversation.close()
                }
                record.addProperty("ms", System.currentTimeMillis() - started)
                out.write(gson.toJson(record)); out.newLine(); out.flush()
                println("[$id] ${record["ms"]} ms${record["error"]?.let { " ERROR ${it.asString.take(120)}" } ?: ""}")
            }
        }
        base.close()
    }
}
