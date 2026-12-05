package app.trace.speech

import java.text.Normalizer

/**
 * Turns IndicConformer's Devanagari into everyday Hinglish spelling
 * ("कल मीटिंग है" -> "kal meeting hai"... approximately: "kal mitting hai").
 *
 * A Kotlin copy of the rules in speech-test/run_test.py (DECISIONS.md #7):
 * common words from a small table, everything else letter by letter with
 * Hindi's silent-"a" rule. It's an approximation; English words written in
 * Devanagari don't always come back spelled the English way ("boksing").
 *
 * Why it exists: you type searches on an English keyboard, so the searchable
 * copy of a conversation (the note's text) is in Roman letters. The
 * conversation screen shows the exact Devanagari too (DECISIONS.md #64).
 */
object Romanizer {

    private val CONSONANTS = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n", 'च' to "ch", 'छ' to "chh", 'ज' to "j",
        'झ' to "jh", 'ञ' to "n", 'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n", 'त' to "t",
        'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n", 'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh",
        'म' to "m", 'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v", 'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
    )
    private val WITH_NUKTA = mapOf(
        'क' to "q", 'ख' to "kh", 'ग' to "g", 'ज' to "z", 'ड' to "d", 'ढ' to "dh", 'फ' to "f", 'य' to "y",
    )
    private val VOWELS = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo", 'ऋ' to "ri", 'ए' to "e",
        'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऑ' to "o", 'ऍ' to "e",
    )
    private val VOWEL_SIGNS = mapOf(
        'ा' to "aa", 'ि' to "i", 'ी' to "ee", 'ु' to "u", 'ू' to "oo", 'ृ' to "ri", 'े' to "e", 'ै' to "ai",
        'ो' to "o", 'ौ' to "au", 'ॉ' to "o", 'ॅ' to "e",
    )
    private val NASALS = setOf('ं', 'ँ')
    private const val HALANT = '्'
    private const val NUKTA = '़'
    private const val VISARGA = 'ः'
    private val SHORT_AT_END = mapOf("aa" to "a", "ee" to "i", "oo" to "u") // था -> "tha", की -> "ki"
    private val COMMON_WORDS = mapOf(
        "है" to "hai", "हैं" to "hain", "में" to "mein", "मैं" to "main", "नहीं" to "nahi", "क्या" to "kya",
        "हम" to "hum", "यह" to "yeh", "वह" to "woh", "और" to "aur", "हाँ" to "haan", "हां" to "haan", "तो" to "toh",
        "कुछ" to "kuch", "अच्छा" to "accha", "हूँ" to "hoon", "हूं" to "hoon", "एक" to "ek", "भी" to "bhi",
    )
    private val DEVANAGARI_RUN = Regex("[ऀ-ॿ]+")

    /** Romanizes every Devanagari word in [text]; anything else is left alone. */
    fun romanize(text: String): String {
        var t = Normalizer.normalize(text, Normalizer.Form.NFC).replace('।', '.').replace('॥', '.')
        t = t.map { c -> if (c in '०'..'९') '0' + (c - '०') else c }.joinToString("")
        return DEVANAGARI_RUN.replace(t) { romanizeWord(it.value) }
    }

    // One letter group: consonant, vowel, whether the vowel is the inherent (droppable) "a", nasal/visarga.
    private class Unit(var consonant: String, var vowel: String, var silentKind: Boolean, var nasal: String)

    fun romanizeWord(word: String): String {
        COMMON_WORDS[word]?.let { return it }
        val units = mutableListOf<Unit>()
        var i = 0
        while (i < word.length) {
            val ch = word[i]
            val consonant = CONSONANTS[ch]
            when {
                consonant != null -> {
                    var roman = consonant
                    if (i + 1 < word.length && word[i + 1] == NUKTA) {
                        roman = WITH_NUKTA[ch] ?: roman
                        i++
                    }
                    units += Unit(roman, "a", true, "")
                }
                ch in VOWEL_SIGNS && units.isNotEmpty() -> units.last().apply { vowel = VOWEL_SIGNS.getValue(ch); silentKind = false }
                ch == HALANT && units.isNotEmpty() -> units.last().apply { vowel = ""; silentKind = false }
                ch in NASALS && units.isNotEmpty() -> units.last().nasal = "n"
                ch == VISARGA && units.isNotEmpty() -> units.last().nasal += "h"
                ch in VOWELS -> units += Unit("", VOWELS.getValue(ch), false, "")
                ch != NUKTA -> units += Unit(ch.toString(), "", false, "")
            }
            i++
        }

        // Silent "a": dropped at the end of a word (कल -> kal) and in the middle
        // between vowels (लड़का -> ladka). Right to left, so each decision sees
        // whether the next letter kept its vowel.
        for (k in units.indices.reversed()) {
            val u = units[k]
            if (!u.silentKind || u.nasal.isNotEmpty()) continue
            if (k == units.lastIndex) {
                if (k > 0) u.vowel = ""
            } else if (k > 0 && units[k - 1].vowel.isNotEmpty() && units[k + 1].consonant.isNotEmpty() && units[k + 1].vowel.isNotEmpty()) {
                u.vowel = ""
            }
        }
        units.lastOrNull()?.let { last ->
            if (last.consonant.isNotEmpty()) SHORT_AT_END[last.vowel]?.let { last.vowel = it }
        }
        return units.joinToString("") { it.consonant + it.vowel + it.nasal }
    }
}
