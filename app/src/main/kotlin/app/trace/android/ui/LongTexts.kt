package app.trace.android.ui

/**
 * Texts of an open note for Android's saved state, which must stay small: when Trace leaves the screen, everything in it
 * goes to Android in one piece of at most half a megabyte, and more closes the app. The open note keeps its text there
 * four times or more (what's typed, what was saved, how it was before), so about 60,000 letters were too many.
 *
 * A long text stays in Trace's memory, and only a number goes along. That covers turning the phone and the app lock. If
 * Android ended Trace meanwhile, [restore] gives null and the page starts from the note as it was saved on leaving.
 */
object LongTexts {
    /** Longer than any usual note, and five of them still fit. */
    const val MAX_SAVED = 20_000

    /** One open note's versions, and those of a few notes under it. */
    private const val KEPT = 12
    private const val TEXT = "t"
    private const val HELD = "#"

    private val held = LinkedHashMap<String, String>()
    private var next = System.currentTimeMillis() // another run of Trace must not find this run's numbers

    @Synchronized
    fun save(text: String): String {
        if (text.length <= MAX_SAVED) return TEXT + text
        // The same text again: once in memory is enough. It counts as the newest.
        val key = held.entries.firstOrNull { it.value == text }?.key ?: "$HELD${next++}"
        held.remove(key)
        held[key] = text
        while (held.size > KEPT) held.remove(held.keys.first())
        return key
    }

    @Synchronized
    fun restore(saved: String): String? = if (saved.startsWith(HELD)) held[saved] else saved.removePrefix(TEXT)
}
