package app.trace.ai.ask

/**
 * The language of a question, which the answer must match (decision 140). Answers are always in
 * Roman letters: the user types English or Roman Hinglish ("tamatar", never "टमाटर").
 */
enum class QuestionLanguage(val instruction: String) {
    ENGLISH("Answer in English."),
    // No word "English" in this line: with it, Gemma answered "mujhe market se kya kya laana hai"
    // in English (phone QA on main 19b2b4f).
    HINGLISH(
        "Answer in Hinglish, the way the question is written: Hindi sentences typed in a-z letters, e.g. " +
            "\"Aapko market se tamatar aur pyaaz laane hain [2].\" Not a translation, and not Devanagari script.",
    ),
}

/**
 * How Ask should answer one question (decisions 140–142): in which language and script,
 * and how long. Pure Kotlin, tested in AnswerStyleTest.
 */
data class AnswerStyle(val language: QuestionLanguage, val detailed: Boolean) {

    /** Token cap for the answer (LiteRT-LM's maxOutputToken). */
    val maxAnswerTokens: Int get() = if (detailed) DETAILED_ANSWER_TOKENS else SHORT_ANSWER_TOKENS

    /** Estimated tokens of note text Gemma may read. */
    val noteBudget: Int get() = if (detailed) DETAILED_NOTE_BUDGET else SHORT_NOTE_BUDGET

    /** The length rule for the system instruction. */
    val lengthRule: String
        get() = if (detailed) {
            "Give a complete answer covering every relevant point in the notes: up to about 12 sentences, or a " +
                "short list of points. Cite each point."
        } else {
            "Keep the answer short: 1–4 sentences."
        }

    companion object {
        /*
         * The context budget (decision 142). Gemma runs with a 4,096-token context (prompt + answer;
         * LiteRT-LM's EngineConfig.maxNumTokens, unchanged: a bigger one costs more phone memory, which
         * QA measured at 2.5–2.7 GB already). Our token estimate (Chunker.estimateTokens) can be ~25 % low
         * for Roman Hinglish, so note text is counted ×1.25 below:
         *   system ~250 + notes ×1.25 + question ~60 + answer  ≤ 4,096
         *   short:    250 + 1,500×1.25 + 60 + 350 = 2,535
         *   detailed: 250 + 2,400×1.25 + 60 + 700 = 4,010
         * Short questions were 2,000 until phone QA (decision 157): filling 2,000 tokens with transcript
         * gave a simple question so much noise that Gemma missed a note it was shown.
         */
        const val CONTEXT_TOKENS = 4096
        const val SHORT_NOTE_BUDGET = 1500
        const val DETAILED_NOTE_BUDGET = 2400
        const val SHORT_ANSWER_TOKENS = 350
        const val DETAILED_ANSWER_TOKENS = 700

        fun of(question: String) = AnswerStyle(languageOf(question), wantsDetail(question))

        /**
         * Hinglish if the question uses common Hindi function words ("kya", "hai", "ne", "kab"…), else
         * English. A question with Devanagari in it (pasted text; the user doesn't type it) counts as
         * Hinglish, so the answer is still Hindi, in Roman letters.
         */
        fun languageOf(question: String): QuestionLanguage {
            if (question.any { isDevanagari(it) }) return QuestionLanguage.HINGLISH
            val words = question.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
            val hindiWords = words.count { it in HINGLISH_MARKERS }
            // Two Hindi words, or one in a very short question ("Amit kab aayega?"). One alone in a longer
            // English sentence ("What did mom say about the kal plan?") is more likely a borrowed word.
            return if (hindiWords >= 2 || (hindiWords == 1 && words.size <= 4)) {
                QuestionLanguage.HINGLISH
            } else {
                QuestionLanguage.ENGLISH
            }
        }

        /** Does the question ask for detail ("explain", "everything", "kya kya", "विस्तार से")? */
        fun wantsDetail(question: String): Boolean {
            val q = question.lowercase()
            return DETAIL_PHRASES.any { q.contains(it) } ||
                Regex("[a-z]+").findAll(q).any { it.value in DETAIL_WORDS }
        }

        /**
         * The Roman-script fallback (decision 141): if the model still wrote Devanagari, the answer is
         * shown through [romanize] (Trace's Romanizer, from :speech). Only Devanagari runs change; English
         * words, numbers and the [n] citations stay as they are.
         */
        fun displayText(answer: String, romanize: (String) -> String): String {
            // A label copied from the prompt to the answer's start ("Summary: The notes mention…").
            val text = LEADING_LABEL.replaceFirst(answer, "")
            return if (text.any { isDevanagari(it) }) romanize(text) else text
        }

        private val LEADING_LABEL =
            Regex("""^\s*(?:summary|overview(?: written by the app)?|answer|transcript(?: parts)?)\s*:\s*""", RegexOption.IGNORE_CASE)

        private fun isDevanagari(c: Char) = c in 'ऀ'..'ॿ'


        private val HINGLISH_MARKERS = setOf(
            "kya", "kab", "kaun", "kahan", "kaise", "kyun", "kyon", "kitna", "kitne", "kitni", "hai", "hain", "tha",
            "thi", "the", "ne", "ko", "ka", "ki", "ke", "mein", "mujhe", "maine", "mera", "meri", "mere", "aur", "bhi",
            "nahi", "nahin", "baare", "bare", "liye", "wala", "wali", "kuch", "koi", "kis", "kisne", "bola", "boli",
            "bole", "kaha", "tak", "se", "pe", "par", "batao", "bataao", "bata", "raha", "rahi", "rahe", "hua", "hui",
            "huye", "gaya", "gayi", "karna", "karni", "kar", "diya", "liya", "uska", "uski", "unka", "unki", "unhone",
            "humne", "hum", "aap", "tum", "abhi", "kal", "aaj", "sab", "baat", "jo",
        ).minus("the") // "the" is far more often English than Hindi "थे"

        private val DETAIL_WORDS = setOf(
            "detail", "details", "detailed", "explain", "elaborate", "describe", "summarize", "summarise", "summary",
            "everything", "full", "complete", "all", "list", "points", "overview", "discussed", "discuss",
            "vistar", "vistaar", "poori", "poora", "pura", "puri", "sab", "sabhi", "saari", "saare",
        )

        private val DETAIL_PHRASES = listOf(
            "kya kya", "what all", "step by step", "in depth", "विस्तार", "सब कुछ", "क्या क्या", "पूरी", "सारी",
        )
    }
}
