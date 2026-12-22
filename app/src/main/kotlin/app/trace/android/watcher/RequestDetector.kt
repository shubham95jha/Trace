package app.trace.android.watcher

/**
 * Decides whether one incoming message is someone asking you for something
 * ("can you send me the photos", "kal call karna", "doodh le aana"), offline,
 * with fixed rules: no model, no network. Pure Kotlin, so the PC tests in
 * RequestDetectorTest run it on hundreds of sentences in milliseconds.
 *
 * How it works (DECISIONS.md #121): every rule that matches adds points; a
 * message with [THRESHOLD] points or more is a request. A few phrases count 2
 * on their own ("call me", "bhej do", "let me know"); weaker hints count 1
 * ("please", a time like "kal" or "tomorrow", a question to "you"), so two of
 * them together are needed. Promises and past tense ("I'll send", "bhej diya")
 * take points away. OTPs and adverts are thrown out before scoring.
 *
 * `object` = a Kotlin singleton (like a Java class with only static members).
 */
object RequestDetector {

    /** What kind of thing is being asked, shown as a small label in the review list. */
    enum class Kind(val label: String) {
        CALL("Call"),
        SEND("Send"),
        REMIND("Remind"),
        ASK("Reply"),
        TASK("To do"),
    }

    /** A detected request: its kind, and the points it scored (for tests and tuning). */
    data class Match(val kind: Kind, val score: Int)

    const val THRESHOLD = 2

    /**
     * Returns the request found in [text], or null when it isn't one.
     * Case, curly quotes and extra spaces don't matter.
     */
    fun detect(text: String): Match? = score(text)?.takeIf { it.score >= THRESHOLD }

    /**
     * The points [text] scores, whatever they are (below [THRESHOLD] too), or null for an OTP, advert or
     * a message too short to judge. The AI filter's measurement uses it to try a looser first pass
     * (decision 681).
     */
    fun score(text: String): Match? {
        val t = normalize(text)
        if (t.length < 3) return null
        if (REJECT.any { it.containsMatchIn(t) }) return null

        var score = 0
        var kind: Kind? = null
        // Strong phrases, in priority order: the first one that matches names the kind.
        for ((regex, k) in STRONG) {
            if (regex.containsMatchIn(t)) {
                score += 2
                if (kind == null) kind = k
                break // one strong phrase is enough; several don't make it "more" of a request
            }
        }
        if (HINGLISH_IMPERATIVE.containsMatchIn(t) || ENGLISH_IMPERATIVE.containsMatchIn(t)) {
            if (kind == null) score += 2
            if (kind == null) kind = kindFromVerbs(t)
        }
        if (POLITE.containsMatchIn(t)) score += 1
        val hasAction = ACTION_VERB.containsMatchIn(t)
        if (hasAction) score += 1
        if (TIME_CUE.containsMatchIn(t)) score += 1
        val questionToYou = '?' in t && SECOND_PERSON.containsMatchIn(t)
        if (questionToYou) score += 1
        if (SELF_PROMISE.containsMatchIn(t)) score -= 2
        if (ALREADY_DONE.containsMatchIn(t)) score -= 2
        if (THANKS.containsMatchIn(t)) score -= 1

        // No strong phrase: name it by its verbs; a plain question to you ("are you coming
        // tomorrow?") wants a reply.
        val byVerbs = kindFromVerbs(t)
        return Match(kind ?: if (byVerbs == Kind.TASK && questionToYou && !hasAction) Kind.ASK else byVerbs, score)
    }

    /** Lower case, straight quotes, single spaces. */
    internal fun normalize(text: String): String =
        text.lowercase()
            .replace('’', '\'').replace('‘', '\'')
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun kindFromVerbs(t: String): Kind = when {
        CALL_WORDS.containsMatchIn(t) -> Kind.CALL
        SEND_WORDS.containsMatchIn(t) -> Kind.SEND
        REMIND_WORDS.containsMatchIn(t) -> Kind.REMIND
        ASK_WORDS.containsMatchIn(t) -> Kind.ASK
        else -> Kind.TASK
    }

    // --- The rules. `(?:...)` is a group that isn't captured; `\\b` is a word edge. ---

    private fun rx(pattern: String) = Regex(pattern)

    /** Automated texts and adverts: never a request from a person, whatever they say. */
    private val REJECT = listOf(
        rx("\\botp\\b|one[- ]time password|verification code|\\bcode is\\b|is your (?:code|pin)"),
        rx("do not share|don'?t share (?:it|this|your)|never share"),
        rx("unsubscribe|\\bt&c|\\boffer\\b|% off|cashback|\\bwon\\b|lottery|\\bkyc\\b|recharge now"),
        rx("this message was deleted|you deleted this message|missed (?:voice|video) call"),
    )

    /** Phrases that are a request by themselves (2 points). The first match names the kind. */
    private val STRONG = listOf(
        rx("\\b(?:call|ring|phone) (?:me|us|him|her|them|back|mom|mummy|papa)\\b|\\bgive (?:me|us) a (?:call|ring)\\b") to Kind.CALL,
        rx("\\b(?:call|phone|video call) (?:kar ?(?:na|lena|le|do|dena|o)|karo|kariye|karna)\\b") to Kind.CALL,
        rx("\\bmujhe (?:call|phone)\\b|\\b(?:कॉल|फोन|फ़ोन) (?:करना|कर लेना|करो|कर दो)") to Kind.CALL,
        rx("\\b(?:send|share|forward|mail|email|text|whatsapp) (?:me|us|it to me|them to me)\\b") to Kind.SEND,
        rx("\\bbhej(?:o|na| ?do| ?dena| ?de| ?dijiye| ?dijiyega| ?dena na| ?do na)\\b|भेज (?:दो|देना|दीजिए|दीजियेगा)|भेजो|भेजना") to Kind.SEND,
        rx("\\bremind me\\b|\\byaad (?:dila|dilana|dila ?do|dila ?dena|se)\\b|याद दिला") to Kind.REMIND,
        rx("\\b(?:don'?t|do not) forget\\b|\\bbhool(?:na)? mat\\b|\\bmat bhoolna\\b|\\bremember to\\b") to Kind.REMIND,
        rx("\\blet me know\\b|\\btell me\\b|\\bget back to me\\b|\\bbata(?:o|na| ?do| ?dena| ?dijiye)\\b|बताना|बताओ|बता (?:दो|देना)") to Kind.ASK,
        rx("\\b(?:need|want) you to\\b|\\bi need (?:the|a|my|your)\\b") to Kind.TASK,
    )

    /**
     * Hinglish imperatives: a verb, then "do / dena / lena / na / lo..." ("le aana",
     * "kar dena", "check kar lena", "la do"). "karna hai" (= I have to do) is not
     * a request, so "na" followed by hai/tha/padega doesn't count.
     */
    private val HINGLISH_IMPERATIVE = rx(
        "\\b(?:kar|de|le|la|dekh|dikha|mangwa|utha|bol|puch|pooch|sun|samjha|nikal|rakh|bhijwa|pahuncha|lete|leke)" +
            " ?(?:do|dena|de|dijiye|dijiyega|dijye|lena|lo|lijiye|lijiyega|aana|ana|na)\\b(?! (?:hai|tha|thi|hoga|padega|padta|chahiye|raha|rahi|rahe))" +
            "|\\b(?:karo|lao|dekho|bolo|dikhao|bhijwao|sunao|samjhao|uthao|rakho|aao|aa jana|aa jao)\\b" +
            "|(?:कर|ले|ला|देख) ?(?:दो|देना|लेना|आना)",
    )

    /** An English command at the start ("Send the file", "Pls call when free"). */
    private val ENGLISH_IMPERATIVE = rx(
        "^(?:(?:hey|hi|bro|bhai|yaar|dear|sir|madam|ma'am|didi)[ ,!]+)?(?:please |pls |plz |kindly )?" +
            "(?:send|call|share|bring|buy|get|pick up|check|tell|remind|forward|pay|reply|text|ping|email|mail|book|order|fix|come|grab|drop|ring|transfer|confirm|review|sign|submit|print|collect|keep)\\b",
    )

    private val POLITE = rx(
        "\\b(?:can|could|would|will) (?:you|u)\\b(?! (?:believe|imagine|guess))|\\bplease\\b|\\bpls\\b|\\bplz\\b|\\bkindly\\b" +
            "|\\bzara\\b|\\bjara\\b|\\bplease\\b|\\bmake sure\\b|\\bif (?:you|u) can\\b|\\bho sake to\\b|\\bkya (?:tum|aap|tu) .*sakte\\b",
    )

    private val ACTION_VERB = rx(
        "\\b(?:send|share|forward|call|ring|phone|bring|buy|pay|check|book|order|pick|drop|reply|email|mail|remind|transfer|confirm|submit|collect|bhej|mangwa)\\b",
    )

    private val TIME_CUE = rx(
        "\\b(?:tomorrow|tmrw|tmr|tonight|today|asap|eod|morning|evening|weekend|monday|tuesday|wednesday|thursday|friday|saturday|sunday)\\b" +
            "|\\bby (?:\\d|noon|tonight|evening|morning|eod)|\\b\\d{1,2}(?::\\d\\d)? ?(?:am|pm|baje)\\b" +
            "|\\b(?:kal|aaj|parso|parson|shaam|subah|raat|abhi|jaldi)\\b|कल|आज|शाम|सुबह",
    )

    private val SECOND_PERSON = rx("\\b(?:you|u|tum|aap|tu|tumhe|aapko|tujhe|tumne|aapne)\\b|तुम|आप")

    /** "I'll send it", "main bhej dunga": the sender promising, not asking. */
    private val SELF_PROMISE = rx(
        "^(?:ok(?:ay)?[ ,]+)?(?:i'?ll|i will|i'?m going to|i am going to|i can|i'?ve|i have|main|mai|me)\\b(?! (?:know|need))" +
            "|\\b(?:dunga|dungi|kar dunga|kar dungi|bhej dunga|bhej dungi|karta hu|karti hu|karunga|karungi)\\b",
    )

    /** "Sent", "bhej diya", "ho gaya": already happened. */
    private val ALREADY_DONE = rx(
        "\\b(?:sent|did|done|finished|ho gaya|ho gya|kar diya|kar diye|kardiya|bhej diya|bhej diye|bhej di|de diya|bata diya|mil gaya|mil gya)\\b",
    )

    private val THANKS = rx("\\b(?:thanks|thank you|thx|ty|shukriya|dhanyavad)\\b")

    private val CALL_WORDS = rx("\\b(?:call|ring|phone)\\b|कॉल|फोन")
    private val SEND_WORDS = rx("\\b(?:send|share|forward|mail|email|bhej|bhijwa|transfer|pay)\\w*|भेज")
    private val REMIND_WORDS = rx("\\b(?:remind|yaad|forget|bhool)\\w*")
    private val ASK_WORDS = rx("\\b(?:bata|tell|let me know|puch|pooch|confirm|reply)\\w*")
}
