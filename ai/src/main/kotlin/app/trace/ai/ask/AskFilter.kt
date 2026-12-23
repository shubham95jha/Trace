package app.trace.ai.ask

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The note kinds a question can name, with RetrievalNote.kind's word for each. */
enum class NoteKind(val kind: String, val label: String) {
    TEXT("text", "Notes"),
    VOICE("voice note", "Voice notes"),
    CONVERSATION("conversation", "Conversations"),
    SCREENSHOT("screenshot", "Screenshots"),
    /** No words name it: an image note counts only under "notes". */
    IMAGE("image", "Images"),
}

/** Someone on the People list (DB v12, decision 390): the names a question can mention. */
data class PersonName(val id: Long, val name: String)

/** One part of a filter, for its chip and its ×. */
enum class FilterPart { DATE, KIND, PERSON }

/**
 * What a question itself says about which notes it is about (decisions 520–521): a date, note kinds, people.
 * Ask reads only the notes that pass, the same way "Ask about these" limits it to a scope. Every part is shown
 * as a chip with an ×, so a wrong reading costs one tap.
 *
 * - Date: the note was made in [date]'s days; for a named calendar day also when its text mentions that day
 *   (AskDates.mentions), unless [madeOnly] (the question asks what you made/wrote/recorded then).
 * - Kinds: any of them.
 * - People: the name in the note's text or summary. A conversation's text already has the names you gave its
 *   speakers ("[0:09] Papa: …", decision 390). A conversation with a speaker nobody has named yet ("Speaker 2")
 *   stays in, since that speaker may be the person; one whose speakers all have names, none of them this
 *   person, is left out.
 */
data class AskFilter(
    val date: QuestionDate? = null,
    val madeOnly: Boolean = false,
    val kinds: Set<NoteKind> = emptySet(),
    val people: List<PersonName> = emptyList(),
) {
    val active: Boolean get() = date != null || kinds.isNotEmpty() || people.isNotEmpty()

    fun matches(note: RetrievalNote, zone: ZoneId): Boolean {
        if (kinds.isNotEmpty() && kinds.none { it.kind == note.kind }) return false
        date?.let { d ->
            val made = Instant.ofEpochMilli(note.createdAt).atZone(zone).toLocalDate()
            val ok = made in d.days || (d.specificDay && !madeOnly && AskDates.mentions(note.searchable, d.days.from))
            if (!ok) return false
        }
        if (people.isNotEmpty() && people.none { p -> QuestionFilters.mentionsName(note.searchable, p.name) }) {
            val unnamedSpeaker = note.kind == NoteKind.CONVERSATION.kind && UNNAMED_SPEAKER.containsMatchIn(note.text)
            if (!unnamedSpeaker) return false
        }
        return true
    }

    private companion object {
        /** A transcript line by a speaker without a name: "[0:09] Speaker 2: …" or "[0:09] ?: …" (ConversationText). */
        val UNNAMED_SPEAKER = Regex("^\\[\\d+:\\d{2}(?::\\d{2})?] (?:Speaker \\d+|\\?):", RegexOption.MULTILINE)
    }

    fun without(part: FilterPart): AskFilter = when (part) {
        FilterPart.DATE -> copy(date = null, madeOnly = false)
        FilterPart.KIND -> copy(kinds = emptySet())
        FilterPart.PERSON -> copy(people = emptyList())
    }

    /** The chips: "Made last week (7–13 Dec)", "Conversations", "Papa". */
    fun chips(): List<Pair<FilterPart, String>> = buildList {
        date?.let { add(FilterPart.DATE to dateLabel(it)) }
        if (kinds.isNotEmpty()) add(FilterPart.KIND to NoteKind.entries.filter { it in kinds }.joinToString(" or ") { it.label })
        if (people.isNotEmpty()) add(FilterPart.PERSON to people.joinToString(" or ") { it.name })
    }

    private fun dateLabel(d: QuestionDate): String {
        val f = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        val days = if (d.days.single) d.days.from.format(f) else "${d.days.from.format(f)}–${d.days.to.format(f)}"
        return when {
            d.specificDay && !madeOnly -> "$days (made or mentioned)"
            d.specificDay -> "Made $days"
            d.words.equals(days, ignoreCase = true) -> "Made $days"
            else -> "Made ${d.words} ($days)"
        }
    }
}

/**
 * Reads an [AskFilter] out of a question (decision 520). Pure Kotlin: AskFilterTest. Words, not a model: what it
 * can't read for certain it leaves out, and Ask works as before.
 */
object QuestionFilters {

    private const val B0 = "(?<![\\p{L}\\p{M}\\p{N}])"
    private const val B1 = "(?![\\p{L}\\p{M}\\p{N}])"

    /**
     * Note kinds by the words for them. "Meeting" and "recording" are left out on purpose: "When is my meeting
     * with Vivek?" is about a meeting, not about recorded meetings.
     */
    private val KIND_WORDS: List<Pair<Regex, NoteKind>> = listOf(
        Regex("${B0}voice\\s*(?:notes?|memos?|messages?|recordings?)$B1|${B0}वॉइस\\s*नोट") to NoteKind.VOICE,
        Regex("${B0}(?:conversations?|baat\\s*cheet|baatcheet|batcheet|batchit|बातचीत|कन्वर्सेशन)$B1") to NoteKind.CONVERSATION,
        Regex("${B0}(?:screenshots?|screen\\s+shots?|स्क्रीनशॉट)$B1") to NoteKind.SCREENSHOT,
        Regex("${B0}(?:text|typed|written)\\s+notes?$B1") to NoteKind.TEXT,
    )

    /** "What notes did I make / write / record on…": the date is when the note was made, not a day it mentions. */
    private val MADE = Regex(
        "$B0(?:did|have|had)\\s+i\\s+(?:make|take|write|record|save|add|create|note)$B1|" +
            "$B0(?:i\\s+)?(?:made|wrote|recorded|saved|added|created|noted)$B1|" +
            "$B0(?:likha|likhi|likhe|banaya|banayi|लिखा|लिखी)$B1|" +
            "$B0(?:note|record|save|add)\\s+(?:kiya|kiye|ki|kari|kara|किया)$B1",
    )

    /**
     * [romanize]: the app's Romanizer, so a Hindi question ("पापा ने क्या कहा") finds a person typed in Roman
     * letters ("Papa"). Null = names are matched as written only.
     */
    fun parse(question: String, today: LocalDate, people: List<PersonName> = emptyList(), romanize: ((String) -> String)? = null): AskFilter {
        val q = AskDates.normalize(question)
        val date = AskDates.find(question, today)?.takeUnless { monthIsTopic(q, question, it) }
        val kinds = KIND_WORDS.filter { (regex, _) -> regex.containsMatchIn(q) }.map { it.second }.toSet()
        val roman = romanize?.takeIf { q.any { c -> c in 'ऀ'..'ॿ' } }?.invoke(question)
        return AskFilter(
            date = date,
            madeOnly = date != null && MADE.containsMatchIn(q),
            kinds = kinds,
            people = peopleIn(question, roman, people),
        )
    }

    /** "What did Papa say in November": something recorded then, so the month still filters. */
    private val SAID = Regex("$B0(?:say|said|tell|told|talk|talked|discuss|discussed|mention|mentioned|bola|boli|bole|kaha|kahi|बोला|बोली|कहा)$B1")
    /** Words that leave a month as the only thing asked about: "what happened in November". */
    private val NO_TOPIC = setOf(
        "happen", "happened", "hua", "hui", "hue", "kiya", "kiye", "do", "done", "did", "going", "important", "special", "everything", "anything",
        "something", "things", "summary", "summarize", "summarise", "sab", "kaam", "हुआ", "किया", "सब", "in", "during",
    )

    /**
     * A month alone ("in November") usually says what the thing is, not when the note was made: the November bill's
     * note is from December (decision 732). So it filters only when the question counts, lists, adds up or asks for
     * tasks, says made / wrote / said, or has nothing else to search for. Otherwise it stays a search word.
     * Days and relative dates ("11 Dec", "last week") are not touched.
     */
    private fun monthIsTopic(q: String, question: String, date: QuestionDate): Boolean {
        if (date.specificDay || date.words.takeWhile { it.isLetter() || it.category == CharCategory.NON_SPACING_MARK || it.category == CharCategory.COMBINING_SPACING_MARK } !in AskDates.MONTHS) return false
        if (CodeAnswers.countsNotes(question) || CodeAnswers.isSum(question) || TaskLists.asksForTasks(question)) return false
        if (MADE.containsMatchIn(q) || SAID.containsMatchIn(q) || KIND_WORDS.any { (r, _) -> r.containsMatchIn(q) }) return false
        return (AskRetrieval.keywords(question) - AskRetrieval.keywords(date.words).toSet() - NO_TOPIC).isNotEmpty()
    }

    /** Names on the People list that the question mentions; a longer name wins over one inside it ("Vivek Bhaiya" over "Vivek"). */
    internal fun peopleIn(question: String, romanized: String?, people: List<PersonName>): List<PersonName> {
        val found = people.filter { p -> p.name.isNotBlank() && (mentionsName(question, p.name) || (romanized != null && mentionsName(romanized, p.name))) }
        return found.filter { p -> found.none { o -> o !== p && o.name.length > p.name.length && mentionsName(o.name, p.name) } }
            .distinctBy { it.id }
    }

    /** [name] as a whole word (or words) in [text], any case: "Papa" in "Papa ne kaha", "papa's", not in "papad". */
    fun mentionsName(text: String, name: String): Boolean {
        val words = name.trim().split(Regex("\\s+")).joinToString("\\s+") { Regex.escape(it) }
        if (words.isEmpty()) return false
        return Regex("$B0$words$B1", RegexOption.IGNORE_CASE).containsMatchIn(text)
    }

    /** Words the filter used up: they shouldn't also count as keywords ("december" would match every December note). */
    fun filterWords(question: String, filter: AskFilter): Set<String> = buildSet {
        filter.date?.words?.let { w -> AskRetrieval.keywords(w).forEach(::add) }
        val q = AskDates.normalize(question)
        for ((regex, kind) in KIND_WORDS) if (kind in filter.kinds) regex.findAll(q).forEach { m -> AskRetrieval.keywords(m.value).forEach(::add) }
    }
}
