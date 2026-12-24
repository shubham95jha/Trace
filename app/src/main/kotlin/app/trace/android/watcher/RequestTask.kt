package app.trace.android.watcher

import app.trace.android.tasks.TaskRules
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * What "Make task" on a request makes (decisions 841, 842): the task's words, and its day when the message names one.
 * Plain Kotlin, so RequestTaskTest runs it on the PC.
 */
object RequestTask {

    /**
     * Gemma's to-do, else the message, with who asked: "Buy sweets (Mummy)". The message itself is wiped once the
     * task is made, so without the name "Send the photos" would no longer say to whom.
     */
    fun title(item: RequestItem): String {
        val words = (item.aiTodo?.trim()?.trimEnd('.')?.takeIf { it.isNotBlank() } ?: item.text).trim().replace(Regex("\\s+"), " ")
        val who = item.sender.trim().takeIf { it.isNotEmpty() && !names(words, it) } ?: return words.take(TaskRules.MAX_TITLE)
        val suffix = " ($who)"
        return words.take(TaskRules.MAX_TITLE - suffix.length) + suffix
    }

    /** Does [words] already name [sender], by any part of the name ("Call Rohit" for Rohit Sharma)? */
    private fun names(words: String, sender: String): Boolean {
        fun parts(t: String) = t.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.length >= 3 }
        val said = parts(words).toSet()
        return parts(sender).any { it in said }
    }

    /**
     * The day [text] names, counted from when it was sent: "kal" in yesterday's message is today. null when it names
     * none, or more than one ("aaj ya kal"): a wrong day is worse than none. Never before [today].
     */
    fun day(text: String, receivedAt: Long, today: LocalDate, zone: ZoneId): LocalDate? {
        val sent = Instant.ofEpochMilli(receivedAt).atZone(zone)
        val sentDay = sent.toLocalDate()
        // "Tomorrow" written before 5 am means that same day (decision 561).
        val tomorrow = if (sent.hour < 5) sentDay else sentDay.plusDays(1)
        val past = PAST.containsMatchIn(text)
        val days = mutableSetOf<LocalDate>()

        if (TODAY.containsMatchIn(text)) days += sentDay
        val dayAfter = DAY_AFTER.containsMatchIn(text)
        val rest = DAY_AFTER.replace(text, " ")
        // "kal" and "parso" also mean yesterday and the day before.
        if (dayAfter && !past) days += tomorrow.plusDays(1)
        if (TOMORROW.containsMatchIn(rest) || (KAL.containsMatchIn(rest) && !past)) days += tomorrow
        if (!past) {
            for ((regex, weekday) in WEEKDAYS) {
                val found = regex.find(text) ?: continue
                val next = found.groupValues[1].isNotEmpty()
                days += sentDay.with(if (next) TemporalAdjusters.next(weekday) else TemporalAdjusters.nextOrSame(weekday))
            }
        }
        for (m in DAY_MONTH.findAll(text)) dated(m.groupValues[1], m.groupValues[2], sentDay)?.let { days += it }
        for (m in MONTH_DAY.findAll(text)) dated(m.groupValues[2], m.groupValues[1], sentDay)?.let { days += it }
        for (m in TARIKH.findAll(text)) {
            val d = m.groupValues[1].toInt()
            val month = if (d >= sentDay.dayOfMonth) sentDay else sentDay.plusMonths(1)
            runCatching { month.withDayOfMonth(d) }.getOrNull()?.let { days += it }
        }
        return days.singleOrNull()?.let { maxOf(it, today) }
    }

    /** "5 Jan" sent in December is next year's; a date that has just passed isn't a day to do something. */
    private fun dated(day: String, month: String, sent: LocalDate): LocalDate? {
        val m = MONTHS.indexOf(month.lowercase().take(3)) + 1
        fun of(year: Int) = runCatching { LocalDate.of(year, m, day.toInt()) }.getOrNull()
        val thisYear = of(sent.year) ?: return null
        return when {
            !thisYear.isBefore(sent) -> thisYear
            ChronoUnit.DAYS.between(thisYear, sent) > 180 -> of(sent.year + 1)
            else -> null
        }
    }

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    /** [words] as whole words, in Latin or Hindi letters (\b splits Hindi words at their vowel signs). */
    private fun whole(words: String) = Regex("""(?<![\p{L}\p{M}\p{N}])(?:$words)(?![\p{L}\p{M}\p{N}])""", RegexOption.IGNORE_CASE)

    private const val MONTH = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"

    private val TODAY = whole("today|tonight|aaj|aj|आज")
    private val TOMORROW = whole("tomorrow|tmrw|tmr|tomm?orr?ow")
    private val KAL = whole("kal|कल")
    private val DAY_AFTER = whole("day after tomorrow|parso|parson|parsoo|परसों")
    private val PAST = whole("tha|thi|gaya|gayi|kiya|bheja|bheji|hua|hui|था|थी|थे|गया|गयी|गई|किया|भेजा|हुआ|yesterday|last|pichh?le|पिछले")
    private val DAY_MONTH = whole("""(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?$MONTH""")
    private val MONTH_DAY = whole("""$MONTH\s+(\d{1,2})(?:st|nd|rd|th)?""")
    private val TARIKH = whole("""(\d{1,2})\s*(?:taa?ree?kh|taa?rikh|तारीख|तारीख़)""")

    /** No short forms: "sun" is "listen" in Hinglish, and "sat" a verb. */
    private val WEEKDAYS = mapOf(
        DayOfWeek.MONDAY to "monday|som[wv]aa?r|सोमवार",
        DayOfWeek.TUESDAY to "tuesday|mangal(?:[wv]aa?r)?|मंगलवार",
        DayOfWeek.WEDNESDAY to "wednesday|budh(?:[wv]aa?r)?|बुधवार",
        DayOfWeek.THURSDAY to "thursday|guru[wv]aa?r|veer[wv]aa?r|गुरुवार|गुरूवार",
        DayOfWeek.FRIDAY to "friday|shukra?[wv]aa?r|शुक्रवार",
        DayOfWeek.SATURDAY to "saturday|shani[wv]aa?r|शनिवार",
        DayOfWeek.SUNDAY to "sunday|ravi[wv]aa?r|it[wv]aa?r|रविवार|इतवार",
    ).map { (day, words) -> whole("""(next\s+|agle\s+|अगले\s+)?(?:$words)""") to day }
}
