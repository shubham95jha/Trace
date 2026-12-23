package app.trace.ai

import java.text.Normalizer

/**
 * Makes text safe to hand to LiteRT-LM (decisions 685, 720).
 *
 * LiteRT-LM 0.20.1 aborts the whole process with a native exception when a prompt holds a character
 * outside Unicode's basic plane: one "😂" is enough (measured on the PC, 22 and 23 Dec). Those are the
 * characters that take 4 bytes in UTF-8 and two `Char`s ("a surrogate pair") in Kotlin: nearly every
 * emoji, flags, skin tones, and a few rare letters such as the "fancy" bold 𝐀𝐁𝐂 people paste into chats.
 *
 * [forPrompt] returns a copy where:
 *  - common emoji that carry meaning become words: 😂 → "(laughing)", 🙏 → "(folded hands)";
 *  - a skin tone or a ZWJ family (👨‍👩‍👧) counts as one emoji: its first emoji's word, or nothing;
 *  - a flag (two letter symbols, 🇮🇳) becomes "(flag IN)";
 *  - fancy letters become plain ones (𝐒𝐚𝐥𝐞 → "Sale");
 *  - anything else outside the basic plane, and broken half-pairs, is dropped.
 * Basic-plane text is left exactly as it was: Hindi/Devanagari, ❤, ☺, ✅.
 *
 * Only the copy sent to Gemma changes; the user's notes are never touched. `LiteRtLlm.generate` calls this on
 * every prompt, so each feature (Ask, Chat, summaries, digests, screenshot titles, open loops, the watcher's
 * filter) is guarded in one place.
 */
object GemmaText {

    /** The same word for a run of the same emoji ("😂😂😂" → one "(laughing)"). */
    private val WORDS: Map<Int, String> = mapOf(
        0x1F602 to "(laughing)", 0x1F923 to "(laughing)", 0x1F606 to "(laughing)", 0x1F605 to "(laughing)",
        0x1F600 to "(smiling)", 0x1F601 to "(smiling)", 0x1F603 to "(smiling)", 0x1F604 to "(smiling)",
        0x1F642 to "(smiling)", 0x1F60A to "(smiling)", 0x1F607 to "(smiling)",
        0x1F60D to "(love)", 0x1F618 to "(love)", 0x1F970 to "(love)", 0x1F495 to "(love)", 0x1F496 to "(love)",
        0x1F497 to "(love)", 0x1F49E to "(love)", 0x1F49B to "(love)", 0x1F49A to "(love)", 0x1F499 to "(love)",
        0x1F49C to "(love)", 0x1F5A4 to "(love)", 0x1F90D to "(love)", 0x1F9E1 to "(love)",
        0x1F622 to "(sad)", 0x1F61E to "(sad)", 0x1F614 to "(sad)", 0x1F97A to "(pleading)", 0x1F62D to "(crying)",
        0x1F620 to "(angry)", 0x1F621 to "(angry)", 0x1F624 to "(angry)", 0x1F92C to "(angry)",
        0x1F631 to "(shocked)", 0x1F632 to "(shocked)", 0x1F62E to "(shocked)", 0x1F633 to "(embarrassed)",
        0x1F914 to "(thinking)", 0x1F644 to "(eye roll)", 0x1F634 to "(sleepy)", 0x1F637 to "(sick)", 0x1F912 to "(sick)",
        0x1F44D to "(thumbs up)", 0x1F44E to "(thumbs down)", 0x1F44C to "(OK)", 0x1F44F to "(clapping)",
        0x1F64F to "(folded hands)", 0x1F44B to "(waving)", 0x1F4AA to "(strong)", 0x1F64C to "(hooray)",
        0x1F389 to "(celebration)", 0x1F973 to "(celebration)", 0x1F38A to "(celebration)", 0x1F382 to "(birthday cake)",
        0x1F381 to "(gift)", 0x1F525 to "(fire)", 0x1F4AF to "(100)", 0x1F440 to "(eyes)",
        0x1F4DE to "(phone)", 0x1F4F1 to "(phone)", 0x1F4B0 to "(money)", 0x1F4B5 to "(money)", 0x1F4B8 to "(money)",
        0x1F3E0 to "(home)", 0x1F697 to "(car)", 0x1F4C5 to "(calendar)", 0x1F4C6 to "(calendar)",
        0x1F552 to "(clock)", 0x1F6A8 to "(alert)", 0x1F4CC to "(pin)", 0x1F4DD to "(note)",
        0x1F338 to "(flower)", 0x1F339 to "(flower)", 0x1F33A to "(flower)", 0x1F490 to "(flowers)",
        0x1F31E to "(sun)", 0x1F319 to "(moon)", 0x1F64B to "(raising hand)", 0x1F937 to "(shrug)",
        0x1F926 to "(facepalm)", 0x1F91D to "(handshake)", 0x1F91E to "(fingers crossed)",
    )

    /** True when [text] has nothing that needs changing: the common case, checked without copying. */
    fun isSafe(text: String): Boolean = text.none { it.isSurrogate() }

    fun forPrompt(text: String): String {
        if (isSafe(text)) return text
        val sb = StringBuilder(text.length)
        var lastWord: String? = null // the word just added, so "😂😂😂" gives it once
        var spaceDue = false // a word was just added: the next letter gets a space before it
        fun word(w: String) {
            if (w.isEmpty() || w == lastWord) return
            if (sb.isNotEmpty() && !sb.last().isWhitespace()) sb.append(' ')
            sb.append(w)
            lastWord = w
            spaceDue = true
        }
        fun plain(s: String) {
            if (spaceDue && !s[0].isWhitespace()) sb.append(' ')
            sb.append(s)
            spaceDue = false
            if (s.any { !it.isWhitespace() }) lastWord = null
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (!c.isSurrogate()) {
                plain(c.toString())
                i++
                continue
            }
            if (!c.isHighSurrogate() || i + 1 >= text.length || !text[i + 1].isLowSurrogate()) {
                i++ // half of a pair: broken text, nothing to keep
                continue
            }
            val cp = text.codePointAt(i)
            i += 2
            when {
                cp in REGIONAL_A..REGIONAL_Z -> {
                    val next = if (i + 1 < text.length) text.codePointAt(i) else -1
                    if (next in REGIONAL_A..REGIONAL_Z) {
                        i += 2
                        word("(flag ${'A' + (cp - REGIONAL_A)}${'A' + (next - REGIONAL_A)})")
                    }
                }
                cp in SKIN_TONES || cp in TAGS -> { /* belongs to the emoji before it */ }
                else -> {
                    val letter = plainLetter(cp)
                    if (letter != null) {
                        plain(letter)
                    } else {
                        word(WORDS[cp].orEmpty())
                        i = skipJoined(text, i)
                    }
                }
            }
        }
        return sb.toString()
    }

    /** After an emoji: skips its skin tone, variation selector, keycap and every "ZWJ + emoji" joined to it. */
    private fun skipJoined(text: String, from: Int): Int {
        var i = from
        while (i < text.length) {
            val cp = text.codePointAt(i)
            when {
                cp in SKIN_TONES || cp in TAGS || cp == VS16.code || cp == KEYCAP -> i += Character.charCount(cp)
                cp == ZWJ.code && i + 1 < text.length -> {
                    i += 1
                    i += Character.charCount(text.codePointAt(i)) // the joined emoji (or ♀/♂, a basic-plane one)
                }
                else -> return i
            }
        }
        return i
    }

    /** "Fancy" letters and digits (𝐀, 𝒜, 𝟏) as plain ones; null for anything else. */
    private fun plainLetter(cp: Int): String? {
        if (cp !in 0x1D400..0x1D7FF) return null
        val plain = Normalizer.normalize(String(Character.toChars(cp)), Normalizer.Form.NFKC)
        return plain.takeIf { isSafe(it) && it.isNotEmpty() }
    }

    private const val ZWJ = '\u200D'
    private const val VS16 = '\uFE0F'
    private const val KEYCAP = 0x20E3
    private const val REGIONAL_A = 0x1F1E6
    private const val REGIONAL_Z = 0x1F1FF
    private val SKIN_TONES = 0x1F3FB..0x1F3FF
    private val TAGS = 0xE0020..0xE007F
}
