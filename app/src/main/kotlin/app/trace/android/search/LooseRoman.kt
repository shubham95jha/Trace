package app.trace.android.search

import app.trace.speech.Romanizer
import java.text.Normalizer

/**
 * Loose Roman matching for keyword search (decisions 150–152). You type
 * Roman Hinglish or English; notes may hold the same word in Devanagari
 * (screenshot OCR, pasted Hindi) or in another Roman spelling (the
 * conversation Romanizer writes "tamaatar", you type "tamatar").
 *
 * Both sides are turned into a "loose key" the same way:
 * 1. Devanagari words are romanized (the same Romanizer conversations use):
 *    टमाटर → tamaatar.
 * 2. Lower case.
 * 3. Spellings that Hinglish writers mix up are folded together:
 *    ee → i, oo → u, chh → ch, ph → f, w → v, z → j, q → k, c → k (not in "ch"),
 *    "ain" + consonant → "an" (बैंक → baink → bank), then doubled letters → one
 *    (aa → a, kk → k). So tamaatar, tamatar and टमाटर all become "tamatar".
 * A note matches a query word when the word's key appears anywhere in the
 * note's key, like the normal keyword search does with the plain text.
 *
 * Every key character remembers which characters of the original text it came
 * from, so the match can be highlighted in the original (a whole Devanagari
 * word lights up when any part of it matched).
 *
 * Pure Kotlin, tested on the PC (LooseRomanTest).
 */
object LooseRoman {

    /**
     * A loose key plus, for each of its characters, the original text's range
     * [starts[i], ends[i]) it came from.
     */
    class Key(val key: String, internal val starts: IntArray, internal val ends: IntArray)

    // Devanagari letters and signs; danda (।), double danda and the digits are left out on purpose.
    private val DEVANAGARI_WORD = Regex("[\\u0900-\\u0963\\u0971-\\u097F]+")

    fun key(text: String): Key {
        // Step 1+2: romanize Devanagari words and lower-case everything, tracking origins.
        val chars = StringBuilder()
        val starts = ArrayList<Int>()
        val ends = ArrayList<Int>()
        fun emit(c: Char, s: Int, e: Int) {
            chars.append(c); starts += s; ends += e
        }
        var i = 0
        for (m in DEVANAGARI_WORD.findAll(text)) {
            while (i < m.range.first) {
                val c = text[i]
                emit(if (c in '०'..'९') '0' + (c - '०') else c.lowercaseChar(), i, i + 1)
                i++
            }
            // NFC first: "क़" may be stored as one code point; the Romanizer expects क + nukta.
            val roman = Romanizer.romanizeWord(Normalizer.normalize(m.value, Normalizer.Form.NFC)).lowercase()
            for (c in roman) emit(c, m.range.first, m.range.last + 1)
            i = m.range.last + 1
        }
        while (i < text.length) {
            val c = text[i]
            emit(if (c in '०'..'९') '0' + (c - '०') else c.lowercaseChar(), i, i + 1)
            i++
        }
        return fold(chars, starts, ends)
    }

    /** Step 3: the spelling folds, applied left to right in one pass, then doubled letters collapsed. */
    private fun fold(src: CharSequence, srcStarts: List<Int>, srcEnds: List<Int>): Key {
        val out = StringBuilder()
        val starts = ArrayList<Int>()
        val ends = ArrayList<Int>()
        fun emit(c: Char, from: Int, toExclusive: Int) {
            // A replacement covers source characters [from, toExclusive) of src.
            out.append(c); starts += srcStarts[from]; ends += srcEnds[toExclusive - 1]
        }
        fun at(k: Int): Char = if (k < src.length) src[k] else ' '
        var k = 0
        while (k < src.length) {
            val c = src[k]
            when {
                c == 'c' && at(k + 1) == 'c' && at(k + 2) == 'h' -> { emit('c', k, k + 2); emit('h', k + 2, k + 3); k += 3 } // accha = acha
                c == 'c' && at(k + 1) == 'h' && at(k + 2) == 'h' -> { emit('c', k, k + 1); emit('h', k + 1, k + 3); k += 3 }
                c == 'c' && at(k + 1) == 'h' -> { emit('c', k, k + 1); emit('h', k + 1, k + 2); k += 2 }
                c == 'c' -> { emit('k', k, k + 1); k++ }
                c == 'p' && at(k + 1) == 'h' -> { emit('f', k, k + 2); k += 2 }
                c == 'e' && at(k + 1) == 'e' -> { emit('i', k, k + 2); k += 2 }
                c == 'o' && at(k + 1) == 'o' -> { emit('u', k, k + 2); k += 2 }
                // बैंक → "baink" → "bank": English words with "a" written with ै (bank, tank, band).
                c == 'a' && at(k + 1) == 'i' && at(k + 2) == 'n' && isConsonant(at(k + 3)) -> { emit('a', k, k + 2); emit('n', k + 2, k + 3); k += 3 }
                c == 'w' -> { emit('v', k, k + 1); k++ }
                c == 'z' -> { emit('j', k, k + 1); k++ }
                c == 'q' -> { emit('k', k, k + 1); k++ }
                else -> { emit(c, k, k + 1); k++ }
            }
        }
        // Doubled letters → one (aa → a, kk → k). Letters only: "100" must stay "100".
        val key = StringBuilder()
        val keyStarts = ArrayList<Int>()
        val keyEnds = ArrayList<Int>()
        for (j in out.indices) {
            val c = out[j]
            if (key.isNotEmpty() && c in 'a'..'z' && key.last() == c) {
                keyEnds[keyEnds.lastIndex] = maxOf(keyEnds.last(), ends[j])
                continue
            }
            key.append(c); keyStarts += starts[j]; keyEnds += ends[j]
        }
        return Key(key.toString(), keyStarts.toIntArray(), keyEnds.toIntArray())
    }

    private fun isConsonant(c: Char) = c in 'a'..'z' && c !in "aeiou"

    /** The loose keys of the search words, empty ones (e.g. "-") left out. */
    fun queryKeys(words: List<String>): List<String> = words.map { key(it).key }.filter { it.isNotBlank() }

    /** Whether [key] contains [queryKey]. */
    fun contains(key: Key, queryKey: String): Boolean = key.key.contains(queryKey)

    /**
     * Where the loose matches of [words] are in [text] (original positions,
     * sorted and merged like KeywordSearch.matchRanges), for highlighting.
     */
    fun matchRanges(text: String, words: List<String>): List<IntRange> {
        val queryKeys = queryKeys(words)
        if (queryKeys.isEmpty()) return emptyList()
        val k = key(text)
        val found = mutableListOf<IntRange>()
        for (q in queryKeys) {
            var from = 0
            while (true) {
                val at = k.key.indexOf(q, from)
                if (at < 0) break
                val last = at + q.length - 1
                found += k.starts[at] until k.ends[last]
                from = at + 1
            }
        }
        return KeywordSearch.mergeRanges(found)
    }
}
