package app.trace.speech

import java.text.Normalizer

/**
 * Makes IndicConformer's Devanagari easier to read, without another model.
 * DECISIONS.md #83.
 *
 * The model writes words only: no punctuation, numbers as words ("साढ़े ग्यारह"),
 * and now and then a stray vowel sign glued to a word ("तोू") or standing alone.
 * [format] fixes the clear cases and leaves everything else exactly as written:
 *
 *  1. Stray marks: a vowel sign or other mark at the start of a word is dropped,
 *     and so is a second vowel sign right after another ("तोू" -> "तो"). Neither
 *     is ever correct Hindi spelling.
 *  2. Numbers, only where the meaning is clear:
 *     - times: "दस बजे" -> "10 बजे", "साढ़े ग्यारह बजे/पे" -> "11:30 बजे/पे",
 *       "ढाई बजे" -> "2:30 बजे", "चार बजकर बीस मिनट" -> "4:20";
 *     - money: a number right before रुपये/रूपए/... -> "₹5", "₹150", "₹2000".
 *     Any other number word stays a word: "दो लोग" could be digits too, but a
 *     wrong guess ("साढ़े तीन" = 3:30 or 3.5 kg?) is worse than a word.
 *  3. Sentence ends: each VAD piece (the model's input, cut where the speaker
 *     paused; separated by [SpeakerLabels.PIECE_BREAK] in a stored turn) ends
 *     with "।", or with "?" when it clearly asks something (see [isQuestion]).
 *
 * Pure Kotlin, no Android: HindiTextTest checks every rule.
 */
object HindiText {

    /** The formatted text of one stored turn (pieces separated by line breaks). */
    fun format(raw: String): String =
        raw.split(SpeakerLabels.PIECE_BREAK)
            .map { formatPiece(it) }
            .filter { it.isNotEmpty() }
            .joinToString(" ")

    /**
     * One piece: marks cleaned, numbers converted, ending punctuation added. Empty if no words.
     *
     * A piece with no Devanagari at all (an "English meeting", written by Whisper
     * in Roman letters, DECISIONS.md #147) gets none of the Hindi rules: Whisper
     * already writes punctuation and digits. It only gets a "." if it ends without
     * any, so pieces don't run together.
     */
    fun formatPiece(piece: String): String {
        if (piece.none { it in 'ऀ'..'ॿ' }) {
            val text = piece.trim().replace(WHITESPACE, " ")
            if (text.isEmpty()) return ""
            return if (text.last() in ".?!…,;:\"')") text else "$text."
        }
        val words = numbers(cleanMarks(piece))
        if (words.isEmpty()) return ""
        val last = words.last()
        if (last.endsWith("।") || last.endsWith("?") || last.endsWith(".") || last.endsWith("!")) {
            return words.joinToString(" ") // already punctuated (the model never does this; a future one might)
        }
        return words.joinToString(" ") + if (isQuestion(words)) "?" else "।"
    }

    // ------------------------------------------------------------ stray marks ----

    /**
     * Words of [text] with stray marks removed. A word that was nothing but
     * marks ("ूँ") disappears.
     */
    fun cleanMarks(text: String): List<String> =
        Normalizer.normalize(text, Normalizer.Form.NFC)
            .split(WHITESPACE)
            .map { cleanWord(it) }
            .filter { it.isNotEmpty() }

    private fun cleanWord(word: String): String {
        val start = word.indexOfFirst { !isMark(it) }
        if (start < 0) return "" // only marks
        val out = StringBuilder()
        for (c in word.substring(start)) {
            // A vowel sign straight after another vowel sign: never valid ("तोू").
            if (isVowelSign(c) && out.isNotEmpty() && isVowelSign(out.last())) continue
            // The same nasal mark twice ("हैंं").
            if ((c == ANUSVARA || c == CHANDRABINDU) && out.isNotEmpty() && out.last() == c) continue
            out.append(c)
        }
        return out.toString()
    }

    // Dependent vowel signs (ा ि ी ु ू ृ ॄ ॅ ॆ े ै ॉ ॊ ो ौ and rarer ones).
    private fun isVowelSign(c: Char) = c in 'ऺ'..'ऻ' || c in 'ा'..'ौ' ||
        c in 'ॎ'..'ॏ' || c in 'ॕ'..'ॗ' || c in 'ॢ'..'ॣ'

    // Anything that can only follow a letter: vowel signs, ँ ं ः, nukta, virama.
    private fun isMark(c: Char) = isVowelSign(c) || c in 'ऀ'..'ः' || c == NUKTA || c == VIRAMA

    // ---------------------------------------------------------------- numbers ----

    /** [words] with clear times and amounts of money written in digits. */
    fun numbers(words: List<String>): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            // Never start inside a longer number ("दो तीन सौ": a range, left alone).
            val afterNumber = i > 0 && isNumberWord(words[i - 1])
            val match = if (afterNumber) null else time(words, i) ?: money(words, i)
            if (match != null) {
                out += match.replacement
                i += match.length
            } else {
                out += words[i]
                i++
            }
        }
        return out
    }

    private class Match(val replacement: List<String>, val length: Int)

    /**
     * "H बजे" -> "H बजे" in digits; "साढ़े/सवा/पौने H" + बजे/पे/पर/तक -> "H:30/H:15/(H-1):45";
     * "डेढ़/ढाई बजे" -> "1:30/2:30 बजे"; "H बजकर M मिनट" -> "H:MM".
     */
    private fun time(words: List<String>, i: Int): Match? {
        val w = key(words[i])
        val next = words.getOrNull(i + 1)?.let(::key)
        // डेढ़ बजे, ढाई बजे
        HALF_PAST[w]?.let { t -> if (next == BAJE) return Match(listOf(t, words[i + 1]), 2) }
        // साढ़े / सवा / पौने + hour
        QUARTER[w]?.let { minutes ->
            val hour = next?.let { UNITS[it] }?.takeIf { it in 1..12 } ?: return null
            val after = words.getOrNull(i + 2)?.let(::key)
            if (after != BAJE && after !in TIME_POSTPOSITIONS) return null // "साढ़े तीन किलो": not a time
            val h = if (minutes == 45) (if (hour == 1) 12 else hour - 1) else hour
            return Match(listOf("$h:%02d".format(minutes), words[i + 2]), 3)
        }
        // hour + बजे / hour + बजकर + minutes + मिनट
        val hour = UNITS[w]?.takeIf { it in 1..12 } ?: return null
        if (next == BAJE) return Match(listOf("$hour", words[i + 1]), 2)
        if (next == BAJKAR) {
            val minutes = words.getOrNull(i + 2)?.let { UNITS[key(it)] }?.takeIf { it in 1..59 } ?: return null
            if (words.getOrNull(i + 3)?.let(::key) != MINUTE) return null
            return Match(listOf("$hour:%02d".format(minutes)), 4)
        }
        return null
    }

    /** A whole number of rupees in words, directly followed by a rupee word -> "₹N". */
    private fun money(words: List<String>, i: Int): Match? {
        val (value, length) = amount(words, i) ?: return null
        if (words.getOrNull(i + length)?.let(::key) !in RUPEES) return null
        return Match(listOf("₹$value"), length + 1)
    }

    /**
     * Reads an Indian-style amount starting at [i]: groups of (coefficient
     * multiplier) with multipliers getting smaller (करोड़ > लाख > हज़ार > सौ),
     * optionally ending in a plain number. "तीन सौ पचास" = 350, "डेढ़ लाख" =
     * 150000, "सवा सौ" = 125. Returns (value, words used), or null if [i] doesn't
     * start a whole number (fractions like "साढ़े तीन" alone are not money).
     *
     * Works in quarters, so ¼, ½, ¾ coefficients stay exact.
     */
    fun amount(words: List<String>, i: Int): Pair<Long, Int>? {
        var j = i
        var total = 0L // in quarters
        var lastMultiplier = Long.MAX_VALUE
        while (j < words.size) {
            val (coefQuarters, coefLength) = coefficient(words, j) ?: break
            val multiplier = words.getOrNull(j + coefLength)?.let { MULTIPLIERS[key(it)] }
            if (multiplier != null) {
                if (multiplier >= lastMultiplier) break
                total += coefQuarters * multiplier
                lastMultiplier = multiplier
                j += coefLength + 1
            } else {
                if (coefQuarters % 4 != 0L) break // a fraction needs a multiplier: "डेढ़ सौ" yes, "डेढ़" no
                total += coefQuarters
                j += coefLength
                break // a plain number ends the amount
            }
        }
        // A bare multiplier at the start: "सौ रुपये" = 100.
        if (j == i) {
            val multiplier = MULTIPLIERS[key(words[i])] ?: return null
            total = 4 * multiplier
            j = i + 1
        }
        if (total % 4 != 0L || total == 0L) return null
        return total / 4 to (j - i)
    }

    /** A coefficient in quarters and its length in words: "पाँच" = 20/1, "डेढ़" = 6/1, "साढ़े तीन" = 14/2, "सवा" = 5/1. */
    private fun coefficient(words: List<String>, j: Int): Pair<Long, Int>? {
        val w = key(words[j])
        UNITS[w]?.let { return 4L * it to 1 }
        FRACTIONS[w]?.let { return it to 1 }
        QUARTER[w]?.let { minutes ->
            val n = words.getOrNull(j + 1)?.let { UNITS[key(it)] }
            val offset = when (minutes) {
                30 -> 2L // साढ़े N = N + ½
                15 -> 1L // सवा N = N + ¼
                else -> -1L // पौने N = N - ¼
            }
            if (n != null) return 4L * n + offset to 2
            // सवा / पौने straight before a multiplier: "सवा सौ" = 1¼ × 100.
            if (minutes != 30) return 4L + offset to 1
        }
        return null
    }

    private fun isNumberWord(word: String): Boolean {
        val k = key(word)
        return k in UNITS || k in FRACTIONS || k in QUARTER || k in MULTIPLIERS
    }

    // ------------------------------------------------------------- questions ----

    /**
     * True when a piece clearly asks something. Conservative: a piece is
     * often several sentences (it only ends where the speaker paused), and a
     * wrong "?" reads worse than a missing one. A question if
     *  - it ends in "क्या" (the tag in "...है क्या"), or
     *  - a question word (कब, कहाँ, कौन, कैसे, क्यों, कितना, क्या...) is among the
     *    last 4 words, or
     *  - it is short (at most 6 words) and starts with one,
     * unless it says "पता नहीं / मालूम नहीं" (I don't know when...) or uses a
     * relative word (जो, जब, जहाँ...: "जब तुम कहोगे तब" is not a question).
     */
    fun isQuestion(words: List<String>): Boolean {
        val keys = words.map { key(it.trimEnd('।', '?', '.', '!', ',')) }
        if (keys.isEmpty()) return false
        if (keys.any { it in RELATIVES }) return false
        val joined = keys.joinToString(" ")
        if (NOT_KNOWING.any { it in joined }) return false
        if (keys.last() == KYA) return true
        if (keys.takeLast(4).any { it in QUESTION_WORDS }) return true
        return keys.size <= 6 && keys.first() in QUESTION_WORDS
    }

    // ------------------------------------------------------------- the words ----

    /**
     * Lookup form of a word: NFC, nukta removed, chandrabindu as anusvara. So
     * "हज़ार"/"हजार", "पाँच"/"पांच" and "साढ़े" in either Unicode spelling all match.
     */
    private fun key(word: String): String =
        Normalizer.normalize(word, Normalizer.Form.NFC)
            .replace(NUKTA.toString(), "")
            .replace(CHANDRABINDU, ANUSVARA)

    private fun keys(vararg words: String) = words.map(::key).toSet()

    private const val NUKTA = '़'
    private const val VIRAMA = '्'
    private const val ANUSVARA = 'ं'
    private const val CHANDRABINDU = 'ँ'
    private val WHITESPACE = Regex("\\s+")

    /** 1-99: Hindi has its own word for every one. Common spelling variants included. */
    private val UNITS: Map<String, Int> = listOf(
        1 to "एक", 2 to "दो", 3 to "तीन", 4 to "चार", 5 to "पाँच", 5 to "पांच", 6 to "छह", 6 to "छः", 6 to "छे", 6 to "छै",
        7 to "सात", 8 to "आठ", 9 to "नौ", 10 to "दस", 11 to "ग्यारह", 12 to "बारह", 13 to "तेरह", 14 to "चौदह",
        15 to "पंद्रह", 15 to "पन्द्रह", 16 to "सोलह", 17 to "सत्रह", 18 to "अठारह", 19 to "उन्नीस", 20 to "बीस",
        21 to "इक्कीस", 22 to "बाईस", 23 to "तेईस", 24 to "चौबीस", 25 to "पच्चीस", 26 to "छब्बीस", 27 to "सत्ताईस",
        28 to "अट्ठाईस", 28 to "अठाईस", 29 to "उनतीस", 30 to "तीस", 31 to "इकतीस", 32 to "बत्तीस", 33 to "तैंतीस",
        34 to "चौंतीस", 35 to "पैंतीस", 36 to "छत्तीस", 37 to "सैंतीस", 38 to "अड़तीस", 39 to "उनतालीस", 40 to "चालीस",
        41 to "इकतालीस", 42 to "बयालीस", 43 to "तैंतालीस", 44 to "चवालीस", 45 to "पैंतालीस", 46 to "छियालीस",
        47 to "सैंतालीस", 48 to "अड़तालीस", 49 to "उनचास", 50 to "पचास", 51 to "इक्यावन", 52 to "बावन", 53 to "तिरपन",
        54 to "चौवन", 55 to "पचपन", 56 to "छप्पन", 57 to "सत्तावन", 58 to "अट्ठावन", 59 to "उनसठ", 60 to "साठ",
        61 to "इकसठ", 62 to "बासठ", 63 to "तिरसठ", 64 to "चौंसठ", 65 to "पैंसठ", 66 to "छियासठ", 67 to "सड़सठ",
        68 to "अड़सठ", 69 to "उनहत्तर", 70 to "सत्तर", 71 to "इकहत्तर", 72 to "बहत्तर", 73 to "तिहत्तर", 74 to "चौहत्तर",
        75 to "पचहत्तर", 76 to "छिहत्तर", 77 to "सतहत्तर", 78 to "अठहत्तर", 79 to "उन्यासी", 79 to "उनासी", 80 to "अस्सी",
        81 to "इक्यासी", 82 to "बयासी", 83 to "तिरासी", 84 to "चौरासी", 85 to "पचासी", 86 to "छियासी", 87 to "सत्तासी",
        88 to "अट्ठासी", 89 to "नवासी", 90 to "नब्बे", 91 to "इक्यानवे", 92 to "बानवे", 93 to "तिरानवे", 94 to "चौरानवे",
        95 to "पचानवे", 96 to "छियानवे", 97 to "सत्तानवे", 98 to "अट्ठानवे", 99 to "निन्यानवे",
    ).associate { (n, w) -> key(w) to n }

    /** डेढ़ = 1½, ढाई = 2½ (in quarters). */
    private val FRACTIONS: Map<String, Long> = mapOf(key("डेढ़") to 6L, key("डेढ") to 6L, key("ढाई") to 10L)

    /** साढ़े = and a half, सवा = and a quarter, पौने = less a quarter: as clock minutes. */
    private val QUARTER: Map<String, Int> = mapOf(key("साढ़े") to 30, key("सवा") to 15, key("पौने") to 45)

    /** डेढ़ बजे = 1:30, ढाई बजे = 2:30. */
    private val HALF_PAST: Map<String, String> = mapOf(key("डेढ़") to "1:30", key("ढाई") to "2:30")

    private val MULTIPLIERS: Map<String, Long> = mapOf(
        key("सौ") to 100L, key("हज़ार") to 1_000L, key("लाख") to 100_000L, key("करोड़") to 10_000_000L,
    )

    private val RUPEES = keys("रुपए", "रुपये", "रुपया", "रुपयों", "रूपए", "रूपये", "रूपया", "रूपयों", "रुपै", "रूपै")
    private val BAJE = key("बजे")
    private val BAJKAR = key("बजकर")
    private val MINUTE = key("मिनट")
    private val TIME_POSTPOSITIONS = keys("पे", "पर", "तक")

    private val KYA = key("क्या")
    private val QUESTION_WORDS = keys(
        "क्या", "कब", "कहाँ", "कहां", "किधर", "कौन", "कौनसा", "कौनसी", "कौनसे", "कैसे", "कैसा", "कैसी", "क्यों", "क्यूँ",
        "क्यूं", "कितना", "कितनी", "कितने", "किसको", "किसका", "किसकी", "किसके", "किसने", "किससे",
    )
    private val RELATIVES = keys("जो", "जब", "जहाँ", "जहां", "जैसे", "जैसा", "जितना", "जितने", "जिसको", "जिसका", "जिसने")
    private val NOT_KNOWING = listOf("पता नहीं", "नहीं पता", "मालूम नहीं", "नहीं मालूम").map(::key)
}
