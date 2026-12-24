package app.trace.ai.ask

/** An earlier question on the Ask screen, with what came of it. */
data class AskedBefore(
    val question: String,
    /** The question in full: for a follow-up, with the words it borrowed ([FollowUp.full]). */
    val full: String,
    val answer: String,
    /** The notes the answer cites, or the ones it was read from when it cites none. */
    val noteIds: List<Long>,
    /** Counted or added up by code: a new thing then replaces the old one ("and on Uber?"). */
    val counted: Boolean = false,
)

/** What a follow-up borrows from the questions before it (decision 898). */
data class FollowUp(
    /** For searching, dates, tasks and counting: the earlier question and this one, as one. */
    val full: String,
    /** Put first among the notes: the answer before was about these. */
    val noteIds: List<Long>,
    /** For Gemma's prompt: at most [FollowUps.TURNS] earlier questions and answers, a line each. */
    val earlier: List<String>,
)

/**
 * "And tomorrow?", "aur uska venue?", "what time?" (decisions 497, 898): a short question that only makes sense after the
 * one before it. Found and completed by code, without a Gemma call. Any other question is answered on its own, with
 * exactly the prompt it always had. Pure Kotlin: FollowUpsTest.
 */
object FollowUps {
    const val TURNS = 2
    private const val MAX_WORDS = 8
    private const val ANSWER_CHARS = 200

    private const val B0 = "(?<![\\p{L}\\p{M}\\p{N}])"
    private const val B1 = "(?![\\p{L}\\p{M}\\p{N}])"

    /** Starts by going on: "and …", "what about …", "aur …". */
    private val GOES_ON = Regex("^(?:(?:and|also|then|ok|okay|or|aur|phir|और|फिर)$B1[\\s,]*)*(?:(?:what|how)\\s+about$B1)?\\s*")
    /** "Also, what books do I want to read?" is a whole question; "and Riya's dance class?" isn't. */
    private val ASKS_ITSELF = Regex("^(?:what|when|where|who|which|how|why|did|do|does|is|are|was|were)$B1")
    /** Points back: "uska", "that", "did he". */
    private val POINTS_BACK = Regex(
        "$B0(?:it|its|that|those|he|she|they|him|his|her|them|their|uska|uski|uske|usko|usne|usme|usmein|unka|unki|unke|unko|unhone|iska|iski|iske|isko|" +
            "isme|ismein|inka|inki|wahan|vahan|उसका|उसकी|उसके|उसको|उसने|उसमें|उनका|उनकी|उनके|इसका|इसकी|इसके|इसमें|वहाँ|वहां)$B1",
    )
    /** Words that ask for a detail without saying of what. */
    private val DETAIL = setOf(
        "time", "date", "day", "much", "many", "long", "place", "exactly", "else", "more", "again", "kitna", "kitne", "kitni", "baje", "din", "cost", "price",
        "address", "venue", "name", "number", "amount", "happened", "hua", "tha", "thi", "is", "it", "that", "come", "pay", "paid", "far", "often", "per", "each", "next", "one", "weeks", "months", "days", "hours", "agla", "agli", "agle", "hafte", "mahine", "ghante", "uska", "uski", "uske",
        "समय", "कितना", "कितने", "कितनी", "बजे", "दिन", "हुआ",
    )
    private val DAY_WORDS = Regex(
        "$B0(?:day\\s+after\\s+tomorrow|day\\s+before\\s+yesterday|today|tonight|tomorrow|yesterday|(?:this|next|last)\\s+(?:week|month|year|monday|tuesday|wednesday|thursday|friday|" +
            "saturday|sunday)|monday|tuesday|wednesday|thursday|friday|saturday|sunday|aaj|kal|parso|parson|(?:is|iss|agle|pichh?le)\\s+(?:hafte|mahine)|आज|कल|परसों)$B1",
    )
    /** Left hanging when the day after it is taken out: "tasks for ⟨today⟩". */
    private val HANGING = Regex("\\s+(?:for|on|in|of|ke|ka|ki|ko)\\s*(?=[?.!]?\\s*$)")

    /** Whether [question] only makes sense after another one. Careful: a question of its own must never be taken for one. */
    fun isOne(question: String): Boolean {
        val q = AskDates.normalize(question).trim()
        if (q.isEmpty() || q.split(' ').size > MAX_WORDS) return false
        val goesOn = GOES_ON.find(q)?.value.orEmpty()
        val topics = AskRetrieval.keywordGroups(q).filter { g -> g.none { it in DETAIL } && !POINTS_BACK.matches(g.first()) }
        if (goesOn.isNotBlank() && goesOn.length < q.length) return topics.size <= 1 || !ASKS_ITSELF.containsMatchIn(q.substring(goesOn.length))
        if (POINTS_BACK.containsMatchIn(q)) return topics.size <= 1
        return topics.isEmpty() && dayIn(q) == null && !ReminderAnswers.asksForReminders(q) && !TaskLists.asksForTasks(q)
    }

    /** What [question] borrows from [before] (oldest first), or null when it stands on its own. */
    fun of(question: String, before: List<AskedBefore>): FollowUp? {
        val last = before.lastOrNull() ?: return null
        if (!isOne(question)) return null
        val q = AskDates.normalize(question).trim()
        val rest = q.removePrefix(GOES_ON.find(q)?.value.orEmpty()).trim().ifEmpty { q }
        var base = last.full.trim()
        // A new day replaces the old one: "my tasks for today" + "tomorrow".
        dayIn(q)?.let {
            var text = base
            while (true) text = text.replaceFirst(dayIn(text) ?: break, " ")
            base = text
        }
        // Counting notes that mention Swiggy AND Uber isn't meant: the new thing replaces the old one.
        val named = AskRetrieval.keywordGroups(DAY_WORDS.replace(rest, " ")).filter { g -> g.none { it in DETAIL } }
        if (last.counted && named.isNotEmpty()) {
            for (g in AskRetrieval.keywordGroups(base)) if (!CodeAnswers.isCountingWord(g.first())) base = base.replace(Regex("$B0${Regex.escape(g.first())}$B1", RegexOption.IGNORE_CASE), " ")
        }
        base = base.trimEnd('?', '.', '!', ' ').let { HANGING.replace(it, "") }
        return FollowUp(
            full = "$base ${rest.trimEnd('?', ' ')}?".replace(Regex("\\s+"), " "),
            noteIds = last.noteIds.distinct(),
            earlier = before.takeLast(TURNS).map { "Q: ${oneLine(it.question)} A: ${oneLine(it.answer)}" },
        )
    }

    /** The words of a day in [text], as they are written there. */
    private fun dayIn(text: String): String? = DAY_WORDS.find(text.lowercase())?.let { text.substring(it.range) }
        ?: AskDates.find(text, java.time.LocalDate.now())?.words?.takeIf { it.isNotBlank() }?.let { w -> Regex(Regex.escape(w), RegexOption.IGNORE_CASE).find(text)?.value }

    /** Without citations: their numbers belong to the earlier list of notes. */
    private fun oneLine(text: String): String =
        text.replace(Regex(" ?\\[\\d+]"), "").replace(Regex("\\s+"), " ").trim().let { if (it.length <= ANSWER_CHARS) it else it.take(ANSWER_CHARS).substringBeforeLast(' ') + " …" }

    /** [ranking] with the notes of the answer before first. */
    fun first(noteIds: List<Long>, ranking: List<Long>, known: Set<Long>): List<Long> = (noteIds.filter { it in known } + ranking).distinct()
}
