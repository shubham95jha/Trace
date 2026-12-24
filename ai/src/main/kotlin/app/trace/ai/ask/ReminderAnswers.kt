package app.trace.ai.ask

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** A reminder set on a note ("Remind me"), decision 897. [title]: the note's title as the app shows it. */
data class NoteReminder(val noteId: Long, val at: LocalDateTime, val title: String)

/**
 * "What reminders do I have?", "aaj ke reminders", "when is my next reminder?": answered by code from the reminders
 * themselves (decision 897), those on tasks and those on notes. Before, only a question that also named the thing found a
 * task's reminder, and a note's reminder was never found at all.
 *
 * A question that names the thing ("when is the reminder for the passport?") still goes to Gemma with the matching
 * tasks (735), unless a note's reminder is about it: Gemma never sees those. Pure Kotlin: ReminderAnswersTest.
 */
object ReminderAnswers {

    private const val B0 = "(?<![\\p{L}\\p{M}\\p{N}])"
    private const val B1 = "(?![\\p{L}\\p{M}\\p{N}])"
    /** At most this many reminders are listed; the count covers all. */
    const val MAX_LISTED = 15

    private val REMINDER = Regex("$B0(?:reminders?|remind|reminded|yaad\\s+dil\\p{L}*|रिमाइंडर्?स?|याद\\s+दिल[\\p{L}\\p{M}]*)$B1")
    private val NEXT_ONE = Regex("$B0(?:next|agla|agli|अगला|अगली)\\s+(?:reminder|रिमाइंडर)$B1")
    private val TASKS_TOO = Regex("$B0(?:tasks?|to-?dos?|kaam|टास्क|काम)$B1")
    private val PAST = Regex("$B0(?:tha|thi|the|did|was|were|had|rang|था|थी|थे)$B1")

    /** Words such a question is made of. Any other word names what the reminder is about. */
    private val QUESTION_WORDS = setOf(
        "reminder", "reminders", "remind", "reminded", "yaad", "dilana", "dilaana", "dilaoge", "dilayega", "dilaega", "dila", "dilao", "रिमाइंडर", "रिमाइंडर्स", "याद",
        "दिलाना", "दिलाओगे", "दिलाएगा", "trace", "app", "set", "upcoming", "coming", "next", "show", "see", "check", "due", "pending", "active", "current", "currently", "now",
        "right", "today", "todays", "tonight", "tomorrow", "tomorrows", "week", "weeks", "month", "days", "day", "after", "kaunse", "kaunsa", "kaunsi", "konse", "kon", "lage", "laga",
        "lagaye", "lagaya", "lagi", "lagey", "banaye", "abhi", "saare", "sare", "sab", "saari", "aane", "wale", "waale", "wali", "aaj", "kal", "parso", "parson", "hafte", "hafta",
        "mahine", "agle", "agla", "agli", "first", "got", "many", "kitne", "kitna", "still", "left", "been", "being", "get", "getting", "going", "things", "thing", "exist", "hue", "hua",
        "me", "do", "on", "for", "task", "tasks", "todo", "todos", "kaam", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "somvar", "somvaar",
        "mangalvar", "mangalvaar", "budhvar", "budhvaar", "guruvar", "guruvaar", "shukravar", "shukravaar", "shanivar", "shanivaar", "ravivar", "ravivaar", "itvaar",
        "मैंने", "आज", "कल", "परसों", "अगला", "अगली", "अगले", "हफ्ते", "महीने", "सारे", "सब", "लगे", "लगाए", "लगा", "कितने", "कौनसे", "अभी", "सेट", "टास्क", "काम", "दिन",
    )

    private val WEEKDAYS = mapOf(
        DayOfWeek.MONDAY to "monday|somvaa?r", DayOfWeek.TUESDAY to "tuesday|mangalvaa?r", DayOfWeek.WEDNESDAY to "wednesday|budhvaa?r",
        DayOfWeek.THURSDAY to "thursday|guruvaa?r", DayOfWeek.FRIDAY to "friday|shukravaa?r", DayOfWeek.SATURDAY to "saturday|shanivaa?r",
        DayOfWeek.SUNDAY to "sunday|ravivaa?r|itvaar",
    )

    /** One reminder, on a task or on a note. */
    private data class Item(val at: LocalDateTime, val title: String, val task: PlannedTask?, val note: NoteReminder?)

    /** Whether [question] asks for the user's reminders (and maybe tasks), or about one of them. */
    fun asksForReminders(question: String): Boolean = REMINDER.containsMatchIn(AskDates.normalize(question))

    /**
     * The code answer, or null: not about reminders, or about one that no note has. [keywordGroups]: the question's
     * words without those the filter used. [notes] give a note source its text; a missing one is still listed.
     */
    fun answer(
        question: String,
        filter: AskFilter,
        notes: List<RetrievalNote>,
        tasks: List<PlannedTask>,
        reminders: List<NoteReminder>,
        now: LocalDateTime,
        formatDate: (Long) -> String,
        language: QuestionLanguage,
        keywordGroups: List<List<String>>,
    ): CodeAnswer? {
        if (!asksForReminders(question) || filter.kinds.isNotEmpty()) return null
        val q = AskDates.normalize(question)
        val byId = notes.associateBy { it.id }
        val topics = keywordGroups.filter { g -> g.none { it in QUESTION_WORDS } } + filter.people.flatMap { AskRetrieval.keywords(it.name) }.map(::listOf)
        val all = tasks.mapNotNull { t -> t.remindAt?.let { Item(it, t.title.trim(), t, null) } } + reminders.map { Item(it.at, it.title.trim(), null, it) }
        val about = if (topics.isEmpty()) all else {
            all.filter { i -> val text = listOfNotNull(i.title, i.note?.let { byId[it.noteId]?.searchable }).joinToString("\n"); topics.all { g -> g.any { w -> has(text, w) } } }
                .takeIf { found -> found.any { it.note != null } } ?: return null
        }
        val days = daysOf(q, filter, now.toLocalDate())
        val sorted = about.sortedBy { it.at }
        // Without a day: what is still to come. With one: all of that day, also what already rang.
        val open = sorted.filter { !it.at.isBefore(now) && it.task?.done != true }
        val asked = when {
            days != null -> sorted.filter { it.at.toLocalDate() in days }
            NEXT_ONE.containsMatchIn(q) -> open.take(1)
            // "When is the reminder for the passport?": also when it has already rung.
            else -> open.ifEmpty { if (topics.isEmpty()) open else sorted }
        }
        val nextInstead = if (asked.isEmpty() && days != null) open.firstOrNull() else null
        val listed = asked.take(MAX_LISTED) + listOfNotNull(nextInstead)

        val en = language == QuestionLanguage.ENGLISH
        val noteIds = listed.mapNotNull { it.note }.distinctBy { it.noteId }
        val sources = noteIds.mapIndexed { i, r ->
            val n = byId[r.noteId]
            val preview = n?.text?.take(300).orEmpty()
            AskSource(i + 1, r.noteId, n?.let { formatDate(it.createdAt) }.orEmpty(), n?.kind ?: "text", preview.ifBlank { r.title }, if (preview.isEmpty()) emptyList() else listOf(preview.indices))
        }
        val tasksSource = TaskSources.source(sources.size + 1, listed.mapNotNull { it.task })
        fun line(i: Item): String {
            val number = i.note?.let { n -> noteIds.indexOfFirst { it.noteId == n.noteId } + 1 } ?: tasksSource!!.number
            val state = when {
                i.task?.done == true -> " (done)"
                i.at.isBefore(now) -> if (en) " (already rang)" else " (baj chuka)"
                else -> ""
            }
            return "${i.at.format(WHEN).replace("AM", "am").replace("PM", "pm")} · ${i.title}$state [$number]"
        }

        val range = days?.let(CodeAnswers::rangeText)
        val n = asked.size
        val word = if (n == 1) "reminder" else "reminders"
        val lines = buildList {
            when {
                n == 0 && range != null -> add(if (en) "No reminders for $range." else "$range ke liye koi reminder nahi hai.")
                n == 0 -> add(if (en) "You have no reminders coming up." else "Abhi koi reminder set nahi hai.")
                range != null -> add(if (en) "$n $word for $range:" else "$range ke $n $word:")
                topics.isEmpty() && NEXT_ONE.containsMatchIn(q) -> add(if (en) "Your next reminder:" else "Aapka agla reminder:")
                topics.isEmpty() -> add(if (en) "You have $n $word coming up:" else "Aapke $n $word aane wale hain:")
                else -> add(if (en) "$n $word about that:" else "Iske $n $word:")
            }
            if (nextInstead != null) add((if (en) "Your next one: " else "Agla reminder: ") + line(nextInstead))
            else listed.forEach { add("• " + line(it)) }
            val more = asked.size - MAX_LISTED
            if (more > 0) add(if (en) "…and $more more." else "…aur $more.")
        }
        return CodeAnswer(lines.joinToString("\n"), sources + listOfNotNull(tasksSource), CodeAnswer.Kind.REMINDERS)
    }

    /** "What tasks and reminders do I have today?": both lists. The tasks part is then asked without the reminder words. */
    internal fun asksForTasksToo(question: String): Boolean = asksForReminders(question) && TASKS_TOO.containsMatchIn(AskDates.normalize(question))

    internal fun isQuestionWord(group: List<String>): Boolean = group.any { REMINDER.matches(it) || it in QUESTION_WORDS }

    /** [first], then [second] with its sources counted on from the first one's. */
    internal fun join(first: CodeAnswer, second: CodeAnswer): CodeAnswer {
        val shift = first.sources.size
        val text = MARK.replace(second.text) { "[${it.groupValues[1].toInt() + shift}]" }
        return CodeAnswer(first.text + "\n\n" + text, first.sources + second.sources.map { it.copy(number = it.number + shift) }, first.kind)
    }
    private val MARK = Regex("\\[(\\d+)]")

    private val WHEN = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH)

    /** [word] starts a word of [text]: "passport" in "passports", not "car" in "scar". */
    private fun has(text: String, word: String) = Regex(B0 + Regex.escape(word)).containsMatchIn(AskDates.normalize(text))

    /**
     * The days asked about. Reminders lie ahead, so "this week" runs from today to Sunday and "Friday" is the next one;
     * what [filter] reads from the question ("today", "27 Dec", "last week") comes after that.
     */
    internal fun daysOf(q: String, filter: AskFilter, today: LocalDate): DayRange? {
        fun says(words: String) = Regex("$B0(?:$words)$B1").containsMatchIn(q)
        val past = PAST.containsMatchIn(q)
        val sunday = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        fun one(day: LocalDate) = DayRange(day, day)
        return when {
            says("day\\s+after\\s+tomorrow") || (!past && says("parso|parson|परसों")) -> one(today.plusDays(2))
            says("tomorrow|tomorrow's|tmrw") || (!past && says("kal|कल")) -> one(today.plusDays(1))
            says("(?:next|agle|agla|अगले)\\s+(?:week|hafte|hafta|हफ्ते)") -> DayRange(sunday.plusDays(1), sunday.plusDays(7))
            says("(?:this|is|iss|इस)\\s+(?:week|hafte|hafta|हफ्ते)") && !past -> DayRange(today, sunday)
            says("(?:this|is|iss|इस)\\s+(?:month|mahine|महीने)") && !past -> DayRange(today, today.with(TemporalAdjusters.lastDayOfMonth()))
            filter.date != null -> filter.date.days
            else -> WEEKDAYS.entries.firstOrNull { says(it.value) }?.let { one(today.with(TemporalAdjusters.nextOrSame(it.key))) }
        }
    }
}
