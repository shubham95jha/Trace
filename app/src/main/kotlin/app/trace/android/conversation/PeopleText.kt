package app.trace.android.conversation

/** Pure text rules for people pages (decision 394), no Android: PeopleTextTest. */
object PeopleText {

    /**
     * Whether [text] mentions [name] as whole words, ignoring case: "Papa" matches "papa ne kaha" and
     * "Papa's", not "papad". A name of several words matches them in order with any spaces between.
     */
    fun mentions(text: String, name: String): Boolean {
        val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        val pattern = words.joinToString("\\s+") { Regex.escape(it) }
        return Regex("(?<![\\p{L}\\p{N}])$pattern(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE).containsMatchIn(text)
    }
}
