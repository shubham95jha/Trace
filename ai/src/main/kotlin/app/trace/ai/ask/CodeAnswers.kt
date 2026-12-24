package app.trace.ai.ask

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * An answer worked out by code, not by Gemma (decisions 522–523): counting notes and adding up amounts. Gemma got
 * 1 of 8 such questions right on the user's notes (decision 491), and a bigger model didn't help (499): it has to
 * see every note to count them and does arithmetic badly. [text] has [n] markers that point at [sources], like
 * Gemma's answers, so every number can be checked with a tap.
 */
data class CodeAnswer(val text: String, val sources: List<AskSource>, val kind: Kind) {
    enum class Kind { COUNT, SUM, TASKS, REMINDERS }
}

/** Pure Kotlin: CodeAnswersTest. */
object CodeAnswers {

    private const val B0 = "(?<![\\p{L}\\p{M}\\p{N}])"
    private const val B1 = "(?![\\p{L}\\p{M}\\p{N}])"
    /** At most this many notes are listed (and given as sources) under a count; the count itself covers all. */
    const val MAX_LISTED = 15

    /**
     * The code answer for [question], or null when it isn't a counting or adding-up question (or nothing to add
     * was found): then Gemma answers as before. [notes]: every note, empty ones too (a count needs them);
     * [filter]: what QuestionFilters read from the question.
     */
    fun answer(
        question: String,
        filter: AskFilter,
        notes: List<RetrievalNote>,
        zone: ZoneId,
        formatDate: (Long) -> String,
        language: QuestionLanguage,
        romanize: ((String) -> String)? = null,
        today: LocalDate = LocalDate.now(zone),
        /** False only in the PC bench's "before" runs (ASK_TASKS=0). */
        tasks: Boolean = true,
        /** The app's Tasks (decision 670), answered with the task lists. */
        planned: List<PlannedTask> = emptyList(),
        /** Reminders set on notes, those that rang too (decision 897); tasks carry their own. */
        reminders: List<NoteReminder> = emptyList(),
        now: LocalDateTime = if (today == LocalDate.now(zone)) LocalDateTime.now(zone) else today.atStartOfDay(),
    ): CodeAnswer? {
        val skip = QuestionFilters.filterWords(question, filter) + filter.people.flatMap { AskRetrieval.keywords(it.name) }
        val groups = AskRetrieval.keywordGroups(question, romanize).filter { it.first() !in skip }
        // "Swiggy and Sharma Kirana": each side of the "and" is its own topic (decision 731).
        val topics = AskDates.normalize(question).split(JOINER)
            .map { part -> AskRetrieval.keywordGroups(part, romanize).filter { it.first() !in skip && it.first() !in SUM_WORDS } }
            .filter { it.isNotEmpty() }
        fun reminders(): CodeAnswer? {
            val found = ReminderAnswers.answer(question, filter, notes, planned, reminders, now, formatDate, language, groups) ?: return null
            if (!tasks || !ReminderAnswers.asksForTasksToo(question)) return found
            val others = groups.filterNot { ReminderAnswers.isQuestionWord(it) }
            val list = TaskLists.answer(question, filter, notes, zone, today, formatDate, language, others, planned) ?: return found
            return ReminderAnswers.join(list, found)
        }
        return count(question, filter, notes, zone, formatDate, language, groups) ?: sum(question, filter, notes, zone, formatDate, language, topics)
            // "What reminders do I have?" (decision 897).
            ?: reminders()
            // "My tasks for today", "aaj kya karna hai": the newest task list's open items (decisions 560–563).
            ?: if (!tasks) null else TaskLists.answer(question, filter, notes, zone, today, formatDate, language, groups, planned)
    }

    // ---- counting notes ----

    private const val NOUN = "voice\\s*notes?|voice\\s*memos?|notes?|conversations?|screenshots?|recordings?|baat\\s*cheet|baatcheet|" +
        "वॉइस\\s*नोट्स?|नोट्स?|बातचीत|स्क्रीनशॉट|रिकॉर्डिंग"
    private val COUNT = listOf(
        Regex("${B0}how\\s+many\\s+(?:of\\s+)?(?:my\\s+|the\\s+)?(?:[\\p{L}-]+\\s+){0,2}?($NOUN)$B1"),
        Regex("$B0(?:kitne|kitni|kitna|कितने|कितनी|कितना)\\s+(?:[\\p{L}\\p{M}]+\\s+){0,2}?($NOUN)$B1"),
        Regex("$B0($NOUN)\\s+(?:[\\p{L}\\p{M}]+\\s+){0,3}?(?:kitne|kitni|कितने|कितनी)$B1"),
    )

    /**
     * "What notes did I make on 11 December?", "kal kaun se notes banaye?": a list, answered like a count. Only
     * with a date, kind or person in the question; "what notes do I have about the tent" is for Gemma.
     */
    private val LIST = listOf(
        Regex("$B0(?:what|which)\\s+(?:all\\s+)?(?:of\\s+my\\s+)?($NOUN)\\s+(?:did|have|had)\\s+i\\s+(?:make|take|write|record|save|add|create|get)$B1"),
        Regex("$B0(?:list|show)\\s+(?:me\\s+)?(?:all\\s+)?(?:my\\s+|the\\s+)?($NOUN)$B1"),
        Regex("$B0(?:kaun\\s*(?:kaun\\s*)?se|kya\\s+kya|कौन\\s*(?:कौन\\s*)?से)\\s+($NOUN)$B1"),
    )
    private val EMPTY = Regex("$B0(?:empty|blank|khaali|khali|खाली|no\\s+speech|without\\s+(?:any\\s+)?(?:text|words|speech))$B1")

    /** What an empty recording's note says (TranscriptionQueue / ConversationText.NO_SPEECH). */
    private val NO_SPEECH = Regex("^\\(No speech heard in this (?:recording|conversation)\\)$")

    /** Words of a counting question that say what to count or how, not what the notes are about. */
    private val COUNT_WORDS = setOf(
        "many", "much", "count", "total", "record", "recorded", "make", "made", "save", "saved", "take", "took", "got",
        "get", "have", "mention", "mentions", "mentioned", "empty", "blank", "khaali", "khali", "kitne", "kitni", "kitna",
        "notes", "note", "voice", "memo", "memos", "conversation", "conversations", "screenshot", "screenshots",
        "recording", "recordings", "baatcheet", "baat", "cheet", "kiye", "kiya", "banaye", "banayi", "speech", "text",
        "words", "without", "wale", "wali", "waale", "waali", "what", "which", "list", "show", "all", "kaun", "banaye",
        "कितने", "कितनी", "कितना", "खाली", "नोट", "नोट्स", "बातचीत", "स्क्रीनशॉट", "वॉइस", "रिकॉर्डिंग",
    )

    /** Whether [question] counts or lists notes: then a month in it says when they were made (decision 732). */
    internal fun countsNotes(question: String): Boolean =
        AskDates.normalize(question).let { q -> COUNT.any { it.containsMatchIn(q) } || LIST.any { it.containsMatchIn(q) } }

    private fun count(
        question: String, filter: AskFilter, notes: List<RetrievalNote>, zone: ZoneId, formatDate: (Long) -> String,
        language: QuestionLanguage, keywordGroups: List<List<String>>,
    ): CodeAnswer? {
        val q = AskDates.normalize(question)
        val counting = COUNT.firstNotNullOfOrNull { it.find(q) }
        val listing = if (counting == null && filter.active) LIST.firstNotNullOfOrNull { it.find(q) } else null
        val noun = (counting ?: listing)?.groupValues?.get(1) ?: return null
        val nounKinds: Set<NoteKind> = when {
            noun.startsWith("voice") || noun.startsWith("वॉइस") -> setOf(NoteKind.VOICE)
            noun.startsWith("conversation") || noun.startsWith("baat") || noun == "बातचीत" -> setOf(NoteKind.CONVERSATION)
            noun.startsWith("screenshot") || noun == "स्क्रीनशॉट" -> setOf(NoteKind.SCREENSHOT)
            noun.startsWith("recording") || noun == "रिकॉर्डिंग" -> setOf(NoteKind.VOICE, NoteKind.CONVERSATION)
            else -> emptySet() // "notes": every kind, unless the question names one
        }
        val kinds = filter.kinds + nounKinds // empty: every kind
        val empty = EMPTY.containsMatchIn(q)
        // Each remaining word of the question must be in the note (in Devanagari or a-z letters).
        val groups = keywordGroups.filter { it.first() !in COUNT_WORDS }
        val words = groups.map { it.last() }
        // A count is of notes made then: "how many voice notes on 5 Dec" doesn't mean notes that mention the 5th.
        val made = filter.copy(kinds = emptySet(), madeOnly = true)
        val counted = notes.filter { n ->
            (kinds.isEmpty() || kinds.any { it.kind == n.kind }) && made.matches(n, zone) &&
                (!empty || n.text.isBlank() || NO_SPEECH.matches(n.text.trim())) &&
                groups.all { g -> g.any { w -> n.searchable.contains(w, ignoreCase = true) } }
        }.sortedBy { it.createdAt }

        val listed = counted.take(MAX_LISTED)
        val sources = listed.mapIndexed { i, n ->
            val preview = n.text.take(300)
            AskSource(i + 1, n.id, formatDate(n.createdAt), n.kind, preview.ifBlank { n.summary.orEmpty().take(300) }, if (preview.isEmpty()) emptyList() else listOf(preview.indices))
        }
        val what = nounFor(kinds, counted.size)
        val people = filter.people.joinToString(" or ") { it.name }
        val days = filter.date?.let { rangeText(it.days) }
        val head = when (language) {
            QuestionLanguage.ENGLISH -> buildString {
                append(if (counted.isEmpty()) "No $what" else "${counted.size} $what")
                if (people.isNotEmpty()) append(" with $people")
                if (days != null) append(if (filter.date.days.single) " on $days" else " from $days")
                if (words.isNotEmpty()) append(" mention ").append(words.joinToString(" and ") { "“$it”" })
                if (empty) append(if (counted.size == 1) " is empty" else " are empty")
                append(if (counted.isEmpty()) "." else ":")
            }
            QuestionLanguage.HINGLISH -> buildString {
                if (counted.isEmpty()) append("Koi $what nahi") else append("${counted.size} $what")
                if (people.isNotEmpty()) append(" ($people ke saath)")
                if (days != null) append(if (filter.date.days.single) " $days ko" else " $days ke beech")
                if (words.isNotEmpty()) append(" jismein ").append(words.joinToString(" aur ") { "“$it”" }).append(" hai")
                if (empty) append(" khaali")
                append(if (counted.isEmpty()) " mila." else " hain:")
            }
        }
        val lines = listed.mapIndexed { i, n -> "• ${shortDate(n.createdAt, zone)} · ${titleOf(n)} [${i + 1}]" }
        // A count with nothing found says so in code; a list with nothing found is left to Gemma's "couldn't find".
        if (listing != null && counted.isEmpty()) return null
        val more = (counted.size - listed.size).takeIf { it > 0 }?.let { if (language == QuestionLanguage.ENGLISH) "…and $it more." else "…aur $it." }
        return CodeAnswer((listOf(head) + lines + listOfNotNull(more)).joinToString("\n"), sources, CodeAnswer.Kind.COUNT)
    }

    private fun nounFor(kinds: Set<NoteKind>, n: Int): String {
        val one = n == 1
        return when (kinds) {
            setOf(NoteKind.VOICE) -> if (one) "voice note" else "voice notes"
            setOf(NoteKind.CONVERSATION) -> if (one) "conversation" else "conversations"
            setOf(NoteKind.SCREENSHOT) -> if (one) "screenshot" else "screenshots"
            setOf(NoteKind.TEXT) -> if (one) "text note" else "text notes"
            setOf(NoteKind.VOICE, NoteKind.CONVERSATION) -> if (one) "recording" else "recordings"
            else -> if (one) "note" else "notes"
        }
    }

    // ---- adding up amounts ----

    private val SUM = listOf(
        Regex("${B0}how\\s+much\\s+(?:money\\s+)?(?:did|have|had|do)\\s+(?:i|we)\\s+(?:spend|spent|pay|paid)$B1"),
        Regex("$B0(?:total|overall)\\s+(?:amount\\s+)?(?:spend|spent|spending|expenses?|expenditure|paid)$B1"),
        Regex("$B0(?:spent|paid|spend)\\s+in\\s+total$B1"),
        Regex("${B0}how\\s+much\\s+(?:was|is)\\s+(?:my|the)?\\s*(?:total\\s+)?(?:spend|spending|expenses?)$B1"),
        Regex("$B0(?:kitna|kitne)\\s+(?:paisa\\s+|paise\\s+|rupaye\\s+|rupees?\\s+)?(?:kharch|kharcha|kharacha|kharche|spend|pay|payment)$B1"),
        Regex("$B0(?:kitne|kitna)\\s+(?:paise|rupaye|rupees?|rs)\\s+(?:diye|lage|gaye|kharch|spend|pay)"),
        Regex("$B0(?:kharch|kharcha)\\s+kitna$B1|${B0}total\\s+kitna$B1"),
        Regex("${B0}कितना\\s+खर्च|${B0}खर्चा?\\s+कितना|${B0}कितने\\s+(?:पैसे|रुपये)"),
    )
    /** "Add these up" (decision 730): "milake", "jod ke", "kul", "together"; a sum only next to a word for "how much". */
    private val ADD_UP = Regex(
        "$B0(?:mila\\s*(?:ke|kar)|milaa\\s*(?:ke|kar)|jod\\s*(?:ke|kar)|kul|together|combined|altogether|मिला\\s*(?:के|कर)|जोड़\\s*(?:के|कर)|कुल)$B1",
    )
    private val HOW_MUCH = Regex("$B0(?:how\\s+much|kitna|kitne|kitni|total|कितना|कितने|कितनी)$B1")
    /** Splits "electricity aur water bill" into its topics. */
    private val JOINER = Regex("$B0(?:and|aur|plus|or|और)$B1|[,&+]")
    /** Words that say it's a payment but not for what: needed in the note only when nothing else is asked. */
    private val LOOSE_TOPICS = setOf("ride", "rides", "bill", "bills", "order", "orders", "trip", "trips")

    private val SUM_WORDS = setOf(
        "together", "combined", "altogether", "mila", "milake", "milakar", "milaake", "milaakar", "jod", "jodke", "jodkar", "kul", "kar",
        "wale", "waale", "waala", "cost", "how", "dono", "donon", "both", "दोनों", "मिला", "मिलाके", "मिलाकर", "जोड़", "जोड़के", "जोड़कर", "कुल", "कर",
        "much", "money", "spend", "spent", "spending", "pay", "paid", "payment", "payments", "total", "overall", "amount",
        "expense", "expenses", "expenditure", "kitna", "kitne", "kharch", "kharcha", "kharacha", "kharche", "paisa", "paise",
        "rupaye", "rupees", "rupee", "diye", "lage", "gaye", "hua", "hue", "huye", "kiya", "kiye", "did", "all", "in",
        "कितना", "कितने", "खर्च", "खर्चा", "पैसे", "रुपये", "हुआ", "हुए",
    )

    /** A word that says to count or add up, not what (for [FollowUps]). */
    internal fun isCountingWord(word: String): Boolean = word in SUM_WORDS || word in COUNT_WORDS

    fun isSum(question: String): Boolean = AskDates.normalize(question).let { q ->
        SUM.any { it.containsMatchIn(q) } || (ADD_UP.containsMatchIn(q) && HOW_MUCH.containsMatchIn(q))
    }

    /**
     * The money lines about one [topic] (its words, each with its a-z form), decision 731. Every word must be in the
     * line's note, and one of them in the line itself: "Goa hotel" must not add up the Jaipur hotel.
     * A note whose Title has every word ("Electricity bill November") and that holds just one amount counts too,
     * though the amount's own line doesn't repeat the title. Only when no line matched: a titled bill also lists its items.
     */
    private fun linesFor(topic: List<List<String>>, lines: List<MoneyLine>, notes: Map<Long, RetrievalNote>): List<MoneyLine> {
        val needed = topic.filter { it.first() !in LOOSE_TOPICS }.ifEmpty { topic }
        fun has(text: String, group: List<String>) = group.any { matchesWord(text, it) }
        val inLine = lines.filter { l -> needed.any { has(l.label, it) } && needed.all { has(notes.getValue(l.noteId).searchable, it) } }
        if (inLine.isNotEmpty()) return inLine
        return lines.groupBy { it.noteId }.filterValues { it.size == 1 }.mapNotNull { (id, one) ->
            val title = titleLine(notes.getValue(id).text)?.takeIf { t -> needed.all { has(t, it) } } ?: return@mapNotNull null
            one.single().let { it.copy(label = "$title: ${it.label}") }
        }
    }

    /** The note's own Title, which its text carries as a "Title: …" line (Note.textWithImage). */
    internal fun titleLine(text: String): String? =
        TITLE_LINE.findAll(text).lastOrNull()?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
    private val TITLE_LINE = Regex("(?:^|\\n\\n)Title: ([^\\n]+)")

    private fun sum(
        question: String, filter: AskFilter, notes: List<RetrievalNote>, zone: ZoneId, formatDate: (Long) -> String,
        language: QuestionLanguage, topics: List<List<List<String>>>,
    ): CodeAnswer? {
        if (!isSum(question)) return null
        val groups = topics.flatten().distinct()
        val days = filter.date?.days
        val byId = notes.associateBy { it.id }
        // The date is checked per payment, not per note: a screenshot saved on the 6th lists the 5th's payments.
        val all = notes.filter { filter.without(FilterPart.DATE).matches(it, zone) }.flatMap { MoneyLines.find(it, zone) }
        val inDays = all.filter { line ->
            val day = line.day ?: Instant.ofEpochMilli(byId.getValue(line.noteId).createdAt).atZone(zone).toLocalDate()
            days == null || day in days
        }
        // Every topic must be found: a total that silently misses one is worse than Gemma's answer (decision 731).
        val matching = if (topics.isEmpty()) inDays else {
            val perTopic = topics.map { linesFor(it, inDays, byId) }
            if (perTopic.any { it.isEmpty() }) return null
            perTopic.flatten().distinctBy { it.noteId to it.range to it.shown }.sortedBy { inDays.indexOfFirst { l -> l.noteId == it.noteId && l.range == it.range } }
        }
        if (matching.isEmpty()) return null
        // The same payment in two overlapping screenshots counts once. Within one note two equal payments are two
        // payments (two ₹25 rides with the same driver), so of each repeated payment the note with most copies is kept.
        val kept = matching.groupBy { Triple(it.amount, it.day, it.label.lowercase()) }.values
            .flatMap { same -> same.groupBy { it.noteId }.values.maxBy { it.size } }.toSet()
        val unique = matching.filter { it in kept }
        val repeated = matching.size - unique.size
        val total = unique.fold(BigDecimal.ZERO) { a, l -> a + l.amount }

        val noteOrder = unique.map { it.noteId }.distinct()
        val number = noteOrder.withIndex().associate { (i, id) -> id to i + 1 }
        val sources = noteOrder.map { id ->
            val n = byId.getValue(id)
            val ranges = AskRetrieval.mergeRanges(unique.filter { it.noteId == id }.map { it.range }, n.text.length)
            AskSource(number.getValue(id), id, formatDate(n.createdAt), n.kind, ranges.joinToString(" … ") { n.text.substring(it.first, it.last + 1).trim() }, ranges)
        }
        val refs = noteOrder.joinToString("") { "[${number.getValue(it)}]" }
        val forWhat = groups.joinToString(", ") { it.last() }
        val dayText = days?.let { rangeText(it) }
        val payments = if (unique.size == 1) "1 payment" else "${unique.size} payments"
        val head = when (language) {
            QuestionLanguage.ENGLISH -> "Total: ${MoneyLines.rupees(total)} — $payments" +
                (if (forWhat.isNotEmpty()) " for $forWhat" else "") +
                (if (dayText != null) (if (days.single) " on $dayText" else " from $dayText") else "") + " $refs:"
            QuestionLanguage.HINGLISH -> "Total: ${MoneyLines.rupees(total)} — " +
                (if (dayText != null) (if (days.single) "$dayText ko " else "$dayText ke beech ") else "") +
                (if (forWhat.isNotEmpty()) "$forWhat ke " else "") + "$payments $refs:"
        }
        val lines = unique.map { l ->
            val day = l.day ?: Instant.ofEpochMilli(byId.getValue(l.noteId).createdAt).atZone(zone).toLocalDate()
            "• ${MoneyLines.rupees(l.amount)} · ${l.label.ifBlank { "(no name)" }} · ${day.format(SHORT)} [${number.getValue(l.noteId)}]"
        }
        val sevens = unique.filter { it.rupeeAsSeven }
        val sevenNote = if (sevens.isEmpty()) null else {
            val shown = sevens.joinToString(", ") { it.shown }
            val ifReal = MoneyLines.rupees(unique.fold(BigDecimal.ZERO) { a, l -> a + l.asWritten })
            when (language) {
                QuestionLanguage.ENGLISH -> if (sevens.size == 1) {
                    "The screenshot text has $shown here; Trace read its first 7 as the ₹ sign, which screenshots often turn into a 7. If it really is $shown, the total is $ifReal."
                } else {
                    "The screenshot text has $shown; Trace read the first 7 of each as the ₹ sign, which screenshots often turn into a 7. If those are the real numbers, the total is $ifReal."
                }
                QuestionLanguage.HINGLISH ->
                    "Screenshot ke text mein $shown likha hai; Trace ne pehla 7 ₹ ka nishaan maana (screenshot mein ₹ aksar 7 ban jaata hai). Agar sach mein yahi number hain, to total $ifReal hai."
            }
        }
        val repeatNote = if (repeated == 0) null else when (language) {
            QuestionLanguage.ENGLISH -> if (repeated == 1) "One payment appears in two notes; it is counted once." else "$repeated payments appear twice; each is counted once."
            QuestionLanguage.HINGLISH -> "$repeated payment do baar dikhe; ek hi baar gine gaye."
        }
        return CodeAnswer((listOf(head) + lines + listOfNotNull(sevenNote, repeatNote)).joinToString("\n"), sources, CodeAnswer.Kind.SUM)
    }

    /** A question word in a payment's label: "rapido" in "Irfan Khan · rapido"; "rides" also as "ride". */
    private fun matchesWord(label: String, word: String): Boolean {
        val l = label.lowercase()
        if (l.contains(word)) return true
        val stem = when {
            word.length > 4 && word.endsWith("es") -> word.dropLast(2)
            word.length > 3 && word.endsWith("s") -> word.dropLast(1)
            else -> return false
        }
        return l.contains(stem)
    }

    // ---- small helpers ----

    private val SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val WITH_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    private fun shortDate(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().format(SHORT)

    /** "5 Dec" or "1 Dec – 31 Dec 2026". */
    internal fun rangeText(days: DayRange): String =
        if (days.single) days.from.format(SHORT) else "${days.from.format(SHORT)} – ${days.to.format(WITH_YEAR)}"

    /**
     * A note's one-line title for a list: a conversation's first summary sentence, otherwise its first line
     * without a transcript's "[0:08] Speaker 1:" start. At most 70 characters.
     */
    internal fun titleOf(note: RetrievalNote): String {
        val summary = note.summary?.trim()?.takeIf { it.isNotEmpty() }
        val raw = if (summary != null) {
            val s = summary.replace(Regex("""^[#*>\-\s]+"""), "")
            Regex("""[.!?](\s|$)""").find(s)?.let { s.substring(0, it.range.first + 1) } ?: s.lineSequence().first()
        } else {
            note.text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                ?.replace(Regex("""^\[\d+:\d{2}(?::\d{2})?]\s*"""), "")
                ?.replace(Regex("""^(?:Speaker\s+\d+|Me|\?)\s*:\s*"""), "")
                ?.replace(Regex("""^[#*>\-\s]+"""), "") // a Markdown heading or bullet: "### 11 December – Plan"
                ?.ifBlank { null }
                ?: "(empty)"
        }
        return if (raw.length > 70) raw.take(70).trimEnd() + "…" else raw
    }
}
