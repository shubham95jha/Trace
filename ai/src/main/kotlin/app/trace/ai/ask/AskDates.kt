package app.trace.ai.ask

import java.text.Normalizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** A span of days, both ends included. */
data class DayRange(val from: LocalDate, val to: LocalDate) {
    operator fun contains(day: LocalDate): Boolean = !day.isBefore(from) && !day.isAfter(to)
    val single: Boolean get() = from == to
}

/**
 * A date read out of a question (decision 520).
 *
 * [specificDay]: the question names a calendar day ("11 Dec", "9 tarikh", "5/12/2026"). Such a day may be when a
 * note was made OR a day the note talks about ("spent on 5 Dec" is a screenshot saved on the 6th listing the 5th's
 * payments), so a note passes if it was made that day or its text mentions it. Relative words ("last week",
 * "kal", "December") only ever mean when the note was made.
 */
data class QuestionDate(val days: DayRange, val words: String, val specificDay: Boolean)

/**
 * Dates in a question, in English, Hinglish and Hindi (decision 520). Pure Kotlin: AskDatesTest.
 *
 * Only what can be read without guessing. "Kal" is yesterday OR tomorrow in Hindi, so it counts only next to a
 * past-tense word ("kal kya bola tha", "kal kitna kharcha hua"); "kal kya karna hai" is about tomorrow and gives
 * no filter (a note made today can be about tomorrow). Weekdays alone ("on Monday") are left out for the same
 * reason; "last Monday" counts.
 */
object AskDates {

    /** Weeks start on Monday, as in Trace's search filters (SearchFilter). */
    private val WEEK_START = DayOfWeek.MONDAY

    fun find(question: String, today: LocalDate): QuestionDate? {
        val q = normalize(question)
        return numeric(q, today) ?: dayAndMonth(q, today) ?: dayOfMonth(q, today) ?: relative(q, today) ?: monthAlone(q, today)
    }

    /**
     * Whether [text] mentions [day]: "05 Dec", "5th December", "Dec 5", "5/12", "05-12-2026", "5 दिसंबर",
     * "5 tarikh". Case and spacing as OCR leaves them ("04 DeC"). A number with a different month or year
     * next to it doesn't count.
     */
    fun mentions(text: String, day: LocalDate): Boolean {
        val t = normalize(text)
        val d = day.dayOfMonth
        val dd = "0?$d"
        val month = MONTHS.entries.filter { it.value == day.monthValue }.joinToString("|") { Regex.escape(it.key) }
        val year = "(?:${day.year}|${day.year % 100})"
        val patterns = listOf(
            "$B0$dd(?:st|nd|rd|th)?\\s*(?:of\\s+)?(?:$month)$B1(?!\\s*,?\\s*(?!$year)\\d{4})",
            "$B0(?:$month)\\s*$dd(?:st|nd|rd|th)?$B1(?!\\s*,?\\s*(?!$year)\\d{4})",
            "$B0$dd[/.-]0?${day.monthValue}(?:[/.-]$year)?$B1(?![/.-]\\d)",
            "$B0$dd\\s*(?:$TARIKH)$B1",
        )
        return patterns.any { Regex(it).containsMatchIn(t) }
    }

    // ---- the patterns ----

    /** Not a letter, mark or digit around a word: \b doesn't work for Devanagari (its vowel signs aren't \w). */
    private const val B0 = "(?<![\\p{L}\\p{M}\\p{N}])"
    private const val B1 = "(?![\\p{L}\\p{M}\\p{N}])"
    private const val TARIKH = "tarikh|tareekh|taarikh|taareekh|tarik|tareek|तारीख़|तारीख|तारिख"
    private const val ORD = "(?:st|nd|rd|th)"

    /** Month names as people write them: English (full, short), Hinglish, Hindi. */
    internal val MONTHS: Map<String, Int> = buildMap {
        val names = listOf(
            listOf("january", "jan", "janvari", "janavari", "janwari", "जनवरी"),
            listOf("february", "feb", "farvari", "farwari", "फ़रवरी", "फरवरी"),
            listOf("march", "mar", "maarch", "मार्च"),
            listOf("april", "apr", "aprail", "aprel", "अप्रैल", "अप्रेल"),
            listOf("may", "mai", "मई"),
            listOf("june", "jun", "joon", "जून"),
            listOf("july", "jul", "julai", "जुलाई"),
            listOf("august", "aug", "agast", "अगस्त"),
            listOf("september", "sept", "sep", "sitambar", "sitmbar", "सितंबर", "सितम्बर"),
            listOf("october", "oct", "aktubar", "aktoobar", "अक्टूबर", "अक्तूबर"),
            listOf("november", "nov", "navambar", "navmbar", "नवंबर", "नवम्बर"),
            listOf("december", "dec", "disambar", "disamber", "दिसंबर", "दिसम्बर"),
        )
        names.forEachIndexed { i, list -> list.forEach { put(it, i + 1) } }
    }

    /** Month words that are also everyday words ("may", Hinglish "mai" = "main"): only with a day or "in". */
    private val AMBIGUOUS_MONTHS = setOf("may", "mai", "mar", "march", "jan")

    private val MONTH_ALT = MONTHS.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }

    private fun numeric(q: String, today: LocalDate): QuestionDate? {
        // "5/12", "5/12/2026", "05-12-2026", "5.12.26". Without a year only "/" counts: "8-11 baje" and "10.30" are times.
        val m = Regex("$B0(\\d{1,2})(?:/(\\d{1,2})(?:/(\\d{2}|\\d{4}))?|([.-])(\\d{1,2})\\4(\\d{2}|\\d{4}))$B1").find(q) ?: return null
        val d = m.groupValues[1].toInt()
        val mo = (m.groupValues[2].ifEmpty { m.groupValues[5] }).toInt()
        val y = m.groupValues[3].ifEmpty { m.groupValues[6] }.takeIf { it.isNotEmpty() }?.toInt()?.let { if (it < 100) 2000 + it else it }
        val day = dateOf(d, mo, y, today) ?: return null
        return QuestionDate(DayRange(day, day), m.value, specificDay = true)
    }

    private fun dayAndMonth(q: String, today: LocalDate): QuestionDate? {
        val a = Regex("$B0(\\d{1,2})$ORD?\\s*(?:of\\s+)?($MONTH_ALT)$B1(?:\\s*,?\\s*(\\d{4})$B1)?").find(q)
        val b = Regex("$B0($MONTH_ALT)\\s*(\\d{1,2})$ORD?$B1(?:\\s*,?\\s*(\\d{4})$B1)?").find(q)
        val m = listOfNotNull(a, b).minByOrNull { it.range.first } ?: return null
        val (d, monthWord, year) = if (m === a) Triple(m.groupValues[1], m.groupValues[2], m.groupValues[3]) else Triple(m.groupValues[2], m.groupValues[1], m.groupValues[3])
        val day = dateOf(d.toInt(), MONTHS.getValue(monthWord), year.toIntOrNull(), today) ?: return null
        return QuestionDate(DayRange(day, day), m.value.trim(), specificDay = true)
    }

    /** "9 tarikh", "9 तारीख", "on the 9th", "9th ko": that day of the month nearest to today. */
    private fun dayOfMonth(q: String, today: LocalDate): QuestionDate? {
        val m = Regex("$B0(\\d{1,2})\\s*(?:$TARIKH)$B1").find(q)
            ?: Regex("${B0}on\\s+(?:the\\s+)?(\\d{1,2})$ORD$B1").find(q)
            ?: Regex("$B0(\\d{1,2})$ORD\\s+ko$B1").find(q)
            ?: return null
        val d = m.groupValues[1].toInt()
        if (d !in 1..31) return null
        val candidates = (-1L..1L).mapNotNull { offset ->
            val month = today.plusMonths(offset)
            if (d <= month.lengthOfMonth()) month.withDayOfMonth(d) else null
        }
        // Nearest to today; on a tie the past one (notes are mostly about what was).
        val day = candidates.minWithOrNull(compareBy<LocalDate> { Math.abs(ChronoUnit.DAYS.between(today, it)) }.thenBy { it }) ?: return null
        return QuestionDate(DayRange(day, day), m.value.trim(), specificDay = true)
    }

    private fun relative(q: String, today: LocalDate): QuestionDate? {
        val past = PAST.containsMatchIn(q)
        fun found(regex: String, days: DayRange): QuestionDate? = Regex(regex).find(q)?.let { QuestionDate(days, it.value.trim(), specificDay = false) }
        val monday = today.with(TemporalAdjusters.previousOrSame(WEEK_START))
        val lastMonth = today.minusMonths(1)
        // "last 3 days", "pichhle 3 din", "पिछले 3 दिन"
        Regex("$B0(?:last|past|pichh?le|पिछले)\\s+(\\d{1,3})\\s+(?:days|din|दिन|दिनों)$B1").find(q)?.let { m ->
            val n = m.groupValues[1].toInt().coerceIn(1, 366)
            return QuestionDate(DayRange(today.minusDays(n - 1L), today), m.value, specificDay = false)
        }
        lastWeekday(q, today)?.let { return it }
        return found("${B0}day before yesterday$B1", DayRange(today.minusDays(2), today.minusDays(2)))
            ?: (if (past) found("$B0(?:parso|parson|parsoon|परसों|परसो)$B1", DayRange(today.minusDays(2), today.minusDays(2))) else null)
            ?: found("${B0}yesterday$B1", DayRange(today.minusDays(1), today.minusDays(1)))
            ?: (if (past && !Regex("${B0}aaj\\s*kal$B1|${B0}आजकल$B1|${B0}आज\\s+कल$B1").containsMatchIn(q)) found("$B0(?:kal|कल)$B1", DayRange(today.minusDays(1), today.minusDays(1))) else null)
            ?: (if (!Regex("${B0}aaj\\s*kal$B1|${B0}आजकल$B1|${B0}आज\\s+कल$B1").containsMatchIn(q)) found("$B0(?:today|tonight|aaj|आज)$B1", DayRange(today, today)) else null)
            ?: found("$B0(?:this|is|iss|इस)\\s+(?:week|hafte|hafta|हफ्ते|हफ़्ते|सप्ताह)$B1", DayRange(monday, today))
            ?: found("$B0(?:last|previous|pichh?le|पिछले)\\s+(?:week|hafte|hafta|हफ्ते|हफ़्ते|सप्ताह)$B1", DayRange(monday.minusWeeks(1), monday.minusDays(1)))
            ?: found("$B0(?:this|is|iss|इस)\\s+(?:month|mahine|mahina|महीने)$B1", DayRange(today.withDayOfMonth(1), today))
            ?: found(
                "$B0(?:last|previous|pichh?le|पिछले)\\s+(?:month|mahine|mahina|महीने)$B1",
                DayRange(lastMonth.withDayOfMonth(1), lastMonth.withDayOfMonth(lastMonth.lengthOfMonth())),
            )
    }

    private val WEEKDAYS: Map<String, DayOfWeek> = buildMap {
        listOf(
            DayOfWeek.MONDAY to listOf("monday", "somvar", "somvaar", "सोमवार"),
            DayOfWeek.TUESDAY to listOf("tuesday", "mangalvar", "mangalvaar", "मंगलवार"),
            DayOfWeek.WEDNESDAY to listOf("wednesday", "budhvar", "budhvaar", "बुधवार"),
            DayOfWeek.THURSDAY to listOf("thursday", "guruvar", "guruvaar", "brihaspativar", "गुरुवार", "बृहस्पतिवार"),
            DayOfWeek.FRIDAY to listOf("friday", "shukravar", "shukravaar", "शुक्रवार"),
            DayOfWeek.SATURDAY to listOf("saturday", "shanivar", "shanivaar", "शनिवार"),
            DayOfWeek.SUNDAY to listOf("sunday", "ravivar", "ravivaar", "itvaar", "itvar", "रविवार", "इतवार"),
        ).forEach { (day, words) -> words.forEach { put(it, day) } }
    }

    /** "last Monday", "pichhle somvaar": the most recent such day before today. */
    private fun lastWeekday(q: String, today: LocalDate): QuestionDate? {
        val alt = WEEKDAYS.keys.joinToString("|") { Regex.escape(it) }
        val m = Regex("$B0(?:last|previous|pichh?le|पिछले)\\s+($alt)$B1").find(q) ?: return null
        val day = today.with(TemporalAdjusters.previous(WEEKDAYS.getValue(m.groupValues[1])))
        return QuestionDate(DayRange(day, day), m.value, specificDay = false)
    }

    /** "in December", "December mein", "दिसंबर में", "December 2026": the whole month (the latest one, not later than today). */
    private fun monthAlone(q: String, today: LocalDate): QuestionDate? {
        for (m in Regex("$B0($MONTH_ALT)$B1(?:\\s*,?\\s*(\\d{4})$B1)?").findAll(q)) {
            val word = m.groupValues[1]
            val year = m.groupValues[2].toIntOrNull()
            if (word in AMBIGUOUS_MONTHS && year == null) {
                val before = q.substring(0, m.range.first).trimEnd()
                val after = q.substring(m.range.last + 1).trimStart()
                val inContext = Regex("${B0}(?:in|during|of)$").containsMatchIn(before) || Regex("^(?:mein|me|mai|में)$B1").containsMatchIn(after)
                if (!inContext || word == "mai") continue
            }
            val month = MONTHS.getValue(word)
            val y = year ?: if (month <= today.monthValue) today.year else today.year - 1
            val first = LocalDate.of(y, month, 1)
            return QuestionDate(DayRange(first, first.withDayOfMonth(first.lengthOfMonth())), m.value.trim(), specificDay = false)
        }
        return null
    }

    /** A real date, with the year nearest to today when none is given (so "5 Jan" asked on 20 Dec is next January). */
    private fun dateOf(d: Int, month: Int, year: Int?, today: LocalDate): LocalDate? {
        if (month !in 1..12 || d !in 1..31) return null
        fun make(y: Int) = runCatching { LocalDate.of(y, month, d) }.getOrNull()
        if (year != null) return make(year)
        return listOf(today.year - 1, today.year, today.year + 1).mapNotNull(::make)
            .minByOrNull { Math.abs(ChronoUnit.DAYS.between(today, it)) }
    }

    /** Past-tense words that make "kal" / "parso" mean yesterday / the day before. Not Hinglish "the" (were): it is English "the" too. */
    private val PAST = Regex(
        "$B0(?:tha|thi|thaa|kiya|kiye|kiyaa|kari|hua|hui|hue|huye|huaa|bola|boli|bole|kaha|kahi|kahe|gaya|gayi|gaye|gya|gyi|" +
            "mila|mili|mile|liya|liye|diya|diye|dekha|dekhi|suna|suni|likha|likhi|khareeda|kharida|kharidi|aaya|aayi|aaye|aya|ayi|" +
            "laya|layi|bheja|bheji|did|was|were|had|said|told|spent|paid|bought|went|got|recorded|noted|saved|wrote|made|sent|asked|" +
            "called|met|talked|discussed|decided|happened|था|थी|थे|किया|किये|किए|हुआ|हुई|हुए|बोला|बोली|बोले|कहा|गया|गई|गए|मिला|मिली|" +
            "लिया|दिया|देखा|सुना|लिखा|खरीदा|आया|आई)$B1",
    )

    /** Lower case, NFC, Devanagari digits as 0-9, one space between words. */
    internal fun normalize(text: String): String {
        val nfc = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase()
        val sb = StringBuilder(nfc.length)
        for (c in nfc) sb.append(if (c in '०'..'९') '0' + (c - '०') else c)
        return sb.toString().replace(Regex("[ \\t]+"), " ")
    }
}
