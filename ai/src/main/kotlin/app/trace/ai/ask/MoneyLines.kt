package app.trace.ai.ask

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * An amount of money found in a note (decision 523).
 *
 * [shown] is the number as the note's text has it ("726"); [amount] what Trace takes it to be. They differ only
 * when [rupeeAsSeven]: in screenshots the ₹ sign is often read as a 7 ("₹26" → "726"), so a payment-list amount
 * that starts with 7 and has no ₹ before it is taken without the 7, and every answer that uses it says so.
 */
data class MoneyLine(
    val noteId: Long,
    val amount: BigDecimal,
    val shown: String,
    val label: String,
    /** The day printed next to the amount (a payment list's "05 Dec"), or null: then the note's own day counts. */
    val day: LocalDate?,
    val rupeeAsSeven: Boolean,
    /** Where the amount's line (or payment block) is in the note's text. */
    val range: IntRange,
) {
    /** The amount if the 7 really was a 7. */
    val asWritten: BigDecimal get() = if (rupeeAsSeven) BigDecimal(shown.replace(",", "")) else amount
}

/**
 * Finds amounts of money in notes, for sums done by code (decision 523). Pure Kotlin: MoneyLinesTest.
 *
 * Two kinds of text:
 * 1. A payment app's list in a screenshot. OCR gives each payment as a few lines: who, the amount (its ₹ sign read
 *    as "₹", "T", "F", "7" or nothing, and an arrow icon read as one more character: "726 7", "F400 1", "7599 a"),
 *    a tag ("rapido"), and a date line ("05 Dec"). A note is read this way only if it has at least two date lines
 *    and two amount lines; each date line closes one payment.
 * 2. Anywhere else, only amounts with a currency next to them: "₹500", "Rs. 1,200", "450 rupaye", "300/-".
 * A number without a currency outside a payment list is never taken: "Room 302" is not money.
 */
object MoneyLines {

    private const val B0 = "(?<![\\p{L}\\p{M}\\p{N}])"
    private const val B1 = "(?![\\p{L}\\p{M}\\p{N}])"

    private val MONTH_ALT = AskDates.MONTHS.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }

    /** A payment list's date line: "05 Dec", "04 DeC", "5 Dec 2026". */
    private val DATE_LINE = Regex("^\\s*(\\d{1,2})\\s+($MONTH_ALT)\\.?(?:\\s+(\\d{4}))?\\s*$", RegexOption.IGNORE_CASE)

    /** A payment list's amount line: optional ₹ (or what OCR made of it), the number, optional icon character. */
    private val AMOUNT_LINE = Regex("^\\s*(₹|rs\\.?\\s*|inr\\s*|[tf])?\\s*(\\d{1,3}(?:,\\d{2,3})+|\\d+)(\\.\\d{1,2})?(?:\\s+\\S{1,2})?\\s*$", RegexOption.IGNORE_CASE)

    private const val CURRENCY_BEFORE = "(?:₹|rs\\.?|inr|रु\\.?)"
    private const val CURRENCY_AFTER = "(?:₹|rs\\.?|/-|rupees?|rupaye|rupaiye|rupay|rupe|rupaiya|रुपये|रुपए|रुपया|रु\\.?)"
    private const val NUMBER = "(\\d{1,3}(?:,\\d{2,3})+|\\d+)(\\.\\d{1,2})?"
    private val WITH_CURRENCY = Regex("$B0$CURRENCY_BEFORE\\s*$NUMBER$B1|$B0$NUMBER\\s*$CURRENCY_AFTER(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)

    fun find(note: RetrievalNote, zone: ZoneId): List<MoneyLine> {
        val made = Instant.ofEpochMilli(note.createdAt).atZone(zone).toLocalDate()
        val list = if (note.kind == NoteKind.SCREENSHOT.kind) paymentList(note.id, note.text, made) else null
        return list ?: withCurrency(note.id, note.text, made)
    }

    /**
     * The text Gemma reads of a screenshot (decision 523): in [excerpt] (a part of [fullText]), each payment-list
     * amount line becomes "₹26", with "(screenshot text: 726)" where the 7 was taken for ₹, and without the
     * arrow icon OCR read as one more character ("25 7" could be read as 257). Other lines are unchanged. Not a
     * screenshot, or no payment list in it: [excerpt] unchanged.
     */
    fun forModel(excerpt: String, fullText: String, kind: String): String {
        if (kind != NoteKind.SCREENSHOT.kind) return excerpt
        val lines = paymentList(0, fullText, LocalDate.now()) ?: return excerpt
        val written = lines.mapNotNull { line ->
            val at = amountLineIn(fullText, line.range) ?: return@mapNotNull null
            fullText.substring(at.first, at.last + 1) to
                MoneyLines.rupees(line.amount) + if (line.rupeeAsSeven) " (screenshot text: ${line.shown})" else ""
        }.toMap()
        if (written.isEmpty()) return excerpt
        return excerpt.split('\n').joinToString("\n") { l -> written[l.trim()]?.let { w -> l.replace(l.trim(), w) } ?: l }
    }

    private val READ_AS_SEVEN = Regex("₹(\\d[\\d,]*(?:\\.\\d{1,2})?) \\(screenshot text: (\\d[\\d,]*(?:\\.\\d{1,2})?)\\)")

    /**
     * For an answer Gemma wrote (decision 523): a sentence for each amount in it that Trace read from a "7…" in a
     * screenshot ([forModel] wrote it into the source text), so the guess is never silent. Null = none used.
     */
    fun sevenNotice(answer: String, sources: List<AskSource>): String? {
        val answerNumbers = Regex("(?<![\\d,.])\\d[\\d,]*(?:\\.\\d{1,2})?").findAll(answer).map { it.value.replace(",", "") }.toSet()
        val used = sources.flatMap { READ_AS_SEVEN.findAll(it.text).toList() }
            .map { it.groupValues[1].replace(",", "") to it.groupValues[2] }
            .filter { (amount, _) -> amount in answerNumbers }
            .distinct()
        if (used.isEmpty()) return null
        val list = used.joinToString(", ") { (amount, shown) -> "“$shown” as ${rupees(BigDecimal(amount))}" }
        return "Trace read $list in a screenshot: the ₹ sign often comes out as a 7 there. Check the screenshot if it matters."
    }

    // ---- payment lists ----

    private data class Line(val text: String, val start: Int) {
        val range get() = start until start + text.length
    }

    private fun lines(text: String): List<Line> {
        val out = mutableListOf<Line>()
        var start = 0
        for (part in text.split('\n')) {
            out += Line(part, start)
            start += part.length + 1
        }
        return out
    }

    private fun paymentList(noteId: Long, text: String, made: LocalDate): List<MoneyLine>? {
        val all = lines(text)
        val dateIdx = all.indices.filter { DATE_LINE.matches(all[it].text) }
        if (dateIdx.size < 2 || all.count { isAmountLine(it.text) } < 2) return null
        val out = mutableListOf<MoneyLine>()
        var blockStart = 0
        for (d in dateIdx) {
            val block = (blockStart until d).map { all[it] }
            blockStart = d + 1
            val amountAt = block.indexOfFirst { isAmountLine(it.text) }
            if (amountAt < 0) continue
            val amountLine = block[amountAt]
            val parsed = parseAmount(amountLine.text, paymentList = true) ?: continue
            val before = block.subList(0, amountAt).lastOrNull { labelOf(it.text) != null }
            val after = block.subList(amountAt + 1, block.size).mapNotNull { labelOf(it.text) }
            val label = (listOfNotNull(before?.let { labelOf(it.text) }) + after).joinToString(" · ")
            val dm = DATE_LINE.find(all[d].text)!!
            val day = dayOf(dm.groupValues[1].toInt(), AskDates.MONTHS[dm.groupValues[2].lowercase()] ?: continue, dm.groupValues[3].toIntOrNull(), made)
            val first = before?.start ?: amountLine.start
            out += MoneyLine(noteId, parsed.amount, parsed.shown, label, day, parsed.rupeeAsSeven, first until all[d].range.last + 1)
        }
        return out
    }

    private fun isAmountLine(line: String): Boolean {
        val m = AMOUNT_LINE.matchEntire(line) ?: return false
        // A lone digit ("8") is OCR noise from an icon, not an amount.
        return m.groupValues[1].isNotEmpty() || m.groupValues[2].length >= 2
    }

    private fun amountLineIn(text: String, range: IntRange): IntRange? {
        val block = text.substring(range.first, minOf(range.last + 1, text.length))
        var start = range.first
        for (part in block.split('\n')) {
            if (isAmountLine(part)) {
                val lead = part.length - part.trimStart().length
                val trimmed = part.trim()
                return (start + lead) until (start + lead + trimmed.length)
            }
            start += part.length + 1
        }
        return null
    }

    private data class Parsed(val amount: BigDecimal, val shown: String, val rupeeAsSeven: Boolean)

    private fun parseAmount(line: String, paymentList: Boolean): Parsed? {
        val m = AMOUNT_LINE.matchEntire(line) ?: return null
        val glyph = m.groupValues[1]
        val digits = m.groupValues[2]
        val decimals = m.groupValues[3]
        val shown = digits + decimals
        val plainDigits = digits.replace(",", "")
        // The ₹ sign read as 7: only in a payment list, only without any other ₹ mark, and only if what's left is a number.
        if (paymentList && glyph.isEmpty() && plainDigits.length >= 2 && plainDigits[0] == '7' && plainDigits[1] != '0' && !digits.startsWith("7,")) {
            return Parsed(BigDecimal(plainDigits.substring(1) + decimals), shown, rupeeAsSeven = true)
        }
        return Parsed(BigDecimal(plainDigits + decimals), shown, rupeeAsSeven = false)
    }

    /** A line worth showing as a payment's label: some letters, OCR's stray marks and "#" taken off. Null = noise. */
    private fun labelOf(line: String): String? {
        if (DATE_LINE.matches(line) || isAmountLine(line)) return null
        val cleaned = line.trim().replace(Regex("^[^\\p{IsLatin}]+"), "").removePrefix("#").trim()
        return cleaned.takeIf { it.count { c -> c.isLetter() && c.code < 0x250 } >= 3 }
    }

    /** The year of a payment list's "05 Dec": the screenshot's own year, or the one before if that would be after it. */
    private fun dayOf(d: Int, month: Int, year: Int?, made: LocalDate): LocalDate? {
        fun make(y: Int) = runCatching { LocalDate.of(y, month, d) }.getOrNull()
        if (year != null) return make(year)
        val same = make(made.year) ?: return null
        return if (same.isAfter(made.plusDays(1))) make(made.year - 1) else same
    }

    // ---- amounts with a currency ----

    private fun withCurrency(noteId: Long, text: String, made: LocalDate): List<MoneyLine> {
        val out = mutableListOf<MoneyLine>()
        for (line in lines(text)) {
            for (m in WITH_CURRENCY.findAll(line.text)) {
                val digits = m.groupValues[1].ifEmpty { m.groupValues[3] }
                val decimals = m.groupValues[2].ifEmpty { m.groupValues[4] }
                val amount = BigDecimal(digits.replace(",", "") + decimals)
                if (amount.signum() == 0) continue
                val label = line.text.trim().let { if (it.length > 80) it.take(80).trimEnd() + "…" else it }
                out += MoneyLine(noteId, amount, digits + decimals, label, dayIn(line.text, made), rupeeAsSeven = false, range = line.range)
            }
        }
        return out
    }

    /** A "5 Dec" on the same line, for a typed list of expenses with dates. */
    private fun dayIn(line: String, made: LocalDate): LocalDate? {
        val m = Regex("$B0(\\d{1,2})\\s*($MONTH_ALT)$B1(?:\\s*(\\d{4}))?", RegexOption.IGNORE_CASE).find(line) ?: return null
        val month = AskDates.MONTHS[m.groupValues[2].lowercase()] ?: return null
        return dayOf(m.groupValues[1].toInt(), month, m.groupValues[3].toIntOrNull(), made)
    }

    /** "1217", "599.5": no trailing zeros, no exponent. */
    fun plain(amount: BigDecimal): String = amount.stripTrailingZeros().toPlainString()

    /** "₹1,217" or "₹4,872.50": Indian grouping (12,34,567). */
    fun rupees(amount: BigDecimal): String {
        val plain = plain(amount)
        val int = plain.substringBefore('.')
        val dec = plain.substringAfter('.', "")
        val grouped = if (int.length <= 3) int else {
            val last3 = int.takeLast(3)
            val rest = int.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
            "$rest,$last3"
        }
        return "₹$grouped" + if (dec.isNotEmpty()) ".${dec.padEnd(2, '0')}" else ""
    }
}
