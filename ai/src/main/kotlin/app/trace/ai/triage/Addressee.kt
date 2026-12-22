package app.trace.ai.triage

/**
 * "Ritu, can you update the tracker?" in a group is for Ritu, not for you. Gemma E2B misses this more
 * often than not (8 of its 14 false alarms on the test set, decision 683), and so do the rules, so it is
 * a fixed check instead: in a group, a message that **starts with a name** that isn't yours is for
 * someone else.
 *
 * A first word counts as a name when it is:
 *  - the first name of someone else who wrote in the same group (the inbox knows who wrote what; your own
 *    messages are never caught, so your name never appears as a sender), or
 *  - any word followed by a comma ("Rahul, tum station se…"), but only when you gave your name, since
 *    otherwise "Aman, …" to you would look the same.
 * A message that also names you anywhere ("@Aman @Vikram tumhara pending hai") stays yours.
 */
object Addressee {

    /** Words that start a message with a comma without being anyone's name. */
    private val NOT_NAMES = setOf(
        "ok", "okay", "ok ok", "haan", "han", "ha", "haa", "hmm", "hi", "hey", "hello", "hlo", "guys", "team", "sab",
        "sabko", "sabhi", "everyone", "everybody", "all", "bhai", "bro", "yaar", "yar", "sir", "madam", "mam", "didi",
        "beta", "ji", "arre", "are", "arey", "acha", "accha", "achha", "so", "and", "but", "also", "btw", "fyi",
        "reminder", "note", "poll", "update", "noted", "sure", "thanks", "thank", "dear", "friends", "folks", "please",
        "pls", "plz", "kal", "aaj", "today", "tomorrow", "sorry", "yes", "no", "nahi", "theek", "thik", "good",
        "namaste", "namaskar", "jai", "well", "anyway", "listen", "suno", "dekho", "toh", "to", "par", "lekin",
        "chalo", "morning", "night", "oh", "wow", "lol", "haha", "mr", "mrs", "ms", "dr", "uncle", "aunty", "anyone", "koi", "who",
    )

    /** "Rohit ne bola…", "Ritu is on leave": the name is who the message is about, not who it's to. */
    private val ABOUT_WORDS = setOf(
        "ne", "ka", "ki", "ke", "ko", "se", "bhi", "aur", "is", "was", "has", "had", "said", "says", "and", "told",
        "bola", "boli", "bol", "kehta", "kehti", "will", "would", "isn't", "wasn't", "can't", "won't", "didn't", "doesn't",
    )

    private val firstWord = Regex("""^[\s@]*([\p{L}][\p{L}\p{M}.'-]*)\s*([,:!]?)\s*([\p{L}'’]*)""")

    /** The words people may call you by: "Aman", or "Aman, Amu, Aman bhai" → aman, amu. */
    fun ownerNames(owner: String?): Set<String> =
        owner.orEmpty().split(',', ';', '/').mapNotNull { it.trim().split(Regex("\\s+")).firstOrNull()?.lowercase()?.takeIf { w -> w.length >= 2 } }.toSet()

    /** First names of [senders], lower case ("Neha Didi" → "neha"). */
    fun memberNames(senders: Collection<String>): Set<String> =
        senders.mapNotNull { s ->
            s.trim().split(Regex("[\\s(]+")).map { it.lowercase().trimEnd('.') }.firstOrNull { it !in TITLES }
                ?.takeIf { it.length >= 2 && it.all { c -> c.isLetter() || c == '\'' || c == '-' } }
        }.toSet()

    private val TITLES = setOf("mr", "mrs", "ms", "dr", "sir", "")

    /**
     * True when [text], posted in a group, is plainly addressed to someone other than you.
     * [members]: first names of the people who wrote in that group ([memberNames]).
     */
    fun toSomeoneElse(text: String, isGroup: Boolean, owner: String?, members: Set<String>): Boolean {
        if (!isGroup) return false
        val m = firstWord.find(text) ?: return false
        val word = m.groupValues[1].lowercase().trimEnd('.', '\'', '-')
        if (word.length < 2 || word in NOT_NAMES) return false
        val mine = ownerNames(owner)
        if (word in mine) return false
        // Named you as well somewhere: yours.
        val lower = text.lowercase()
        if (mine.any { Regex("""(?<![\p{L}])${Regex.escape(it)}(?![\p{L}])""").containsMatchIn(lower) }) return false
        if (m.groupValues[2].isEmpty() && m.groupValues[3].lowercase() in ABOUT_WORDS) return false
        val isMember = word in members - mine
        val vocative = m.groupValues[2] == "," && mine.isNotEmpty()
        return isMember || vocative
    }
}
