package app.trace.ai.chat

import app.trace.ai.ask.AnswerStyle
import app.trace.ai.ask.PromptTokens
import app.trace.ai.ask.QuestionFilters
import app.trace.ai.ask.QuestionLanguage
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One question and its answer, kept in memory for the current chat only (decision 570). */
data class ChatTurn(val question: String, val answer: String)

/** What Gemma is sent for one chat answer. [kept] is how many earlier turns fit (the newest ones). */
data class ChatPrompt(val system: String, val user: String, val maxAnswerTokens: Int, val kept: Int)

/**
 * The general chat (decisions 570–575): Gemma's own knowledge, no notes, no internet. Pure Kotlin, tested in
 * GeneralChatTest. Each answer is one Gemma call whose message carries the earlier turns as text, so follow-ups
 * work and the whole prompt is counted (and trimmed) before it is sent.
 */
object GeneralChat {
    /** Shown under every answer (decision 572). */
    const val LABEL = "From Gemma's general knowledge: no internet, may be wrong or out of date."

    /** Longest question the box accepts. */
    const val MAX_QUESTION_CHARS = 2000

    /** An earlier answer is remembered up to this many characters, so one long answer can't push out every other turn. */
    const val REMEMBERED_ANSWER_CHARS = 1500

    private val DAY = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH)

    fun systemInstruction(today: LocalDate): String = """
        |You are Gemma, a small AI model running offline on the user's phone. There is no internet.
        |- Answer from your general knowledge. Keep answers short: a few sentences, or a short list when asked for steps.
        |- If you are not sure, say so plainly. Never make up facts, numbers, names or dates.
        |- You don't know news, prices, weather or anything recent. Say so if you are asked.
        |- You can't see the user's notes, and you can't set reminders or make lists in this chat.
        |- Today is ${DAY.format(today)}.
    """.trimMargin()

    /** The language line at the end of the message (like Ask's, decision 140, without citations). */
    fun languageLine(language: QuestionLanguage): String = when (language) {
        QuestionLanguage.ENGLISH -> "Answer in English."
        QuestionLanguage.HINGLISH ->
            "Answer in Hinglish, the way the question is written: Hindi sentences typed in a-z letters, e.g. " +
                "\"Dilli Bharat ki rajdhani hai.\" Not a translation, and not Devanagari script."
    }

    fun userMessage(history: List<ChatTurn>, question: String, language: QuestionLanguage): String = buildString {
        if (history.isNotEmpty()) {
            append("Earlier in this chat:\n")
            for (t in history) {
                append("User: ").append(t.question.trim()).append('\n')
                append("You: ").append(t.answer.trim()).append("\n\n")
            }
            append("The user's new message (answer this one; use the earlier ones only for context):\n")
        }
        append(question.trim())
        append("\n\n").append(languageLine(language))
    }

    /**
     * The prompt for [question] after [history] (oldest first). The oldest turns are dropped until the prompt plus
     * the answer's room fits the 4,096-token window, counted with [PromptTokens] (real Gemma counts, decision 525).
     */
    fun prompt(question: String, history: List<ChatTurn>, today: LocalDate): ChatPrompt {
        val style = AnswerStyle.of(question)
        val system = systemInstruction(today)
        val q = question.trim().take(MAX_QUESTION_CHARS)
        var kept = history.map { it.copy(answer = remembered(it.answer)) }
        var user = userMessage(kept, q, style.language)
        while (kept.isNotEmpty() && !PromptTokens.fits(system, user, style.maxAnswerTokens)) {
            kept = kept.drop(1)
            user = userMessage(kept, q, style.language)
        }
        return ChatPrompt(system, user, style.maxAnswerTokens, kept.size)
    }

    private fun remembered(answer: String): String =
        if (answer.length <= REMEMBERED_ANSWER_CHARS) answer
        else answer.take(REMEMBERED_ANSWER_CHARS).substringBeforeLast(' ') + " …"
}

/**
 * Decision 573: a question that clearly looks like it is about the user's own notes gets a one-tap
 * "Ask your notes instead" hint. Only a hint: the chat still answers. Signs: my/mera/maine (the user's own
 * things), "did I", "I wrote/noted/said…", "in my notes"/"notes mein", or a name from the People list.
 */
object NotesHint {
    private const val B0 = "(?<![\\p{L}\\p{M}\\p{N}])"
    private const val B1 = "(?![\\p{L}\\p{M}\\p{N}])"
    private val SIGNS = listOf(
        "my", "mine", "myself", "mera", "meri", "mere", "maine", "mainne", "humne", "hamara", "hamari", "hamare",
        "मेरा", "मेरी", "मेरे", "मैंने", "हमने", "हमारा", "हमारी", "हमारे",
    )
    private val OWN = Regex("$B0(${SIGNS.joinToString("|")})$B1", RegexOption.IGNORE_CASE)
    private val I_DID = Regex(
        "$B0(did i|have i|i (wrote|noted|saved|recorded|said|told|decided|planned|bought|paid|spent|ordered|asked))$B1",
        RegexOption.IGNORE_CASE,
    )
    private val IN_NOTES = Regex(
        "$B0((in|from) (the |my )?(notes?|recordings?|screenshots?|conversations?)|" +
            "(notes?|recording|screenshot|conversation) (mein|me|se|में))$B1",
        RegexOption.IGNORE_CASE,
    )

    fun looksLikeNotes(question: String, people: List<String> = emptyList()): Boolean =
        OWN.containsMatchIn(question) || I_DID.containsMatchIn(question) || IN_NOTES.containsMatchIn(question) ||
            people.any { it.isNotBlank() && QuestionFilters.mentionsName(question, it) }
}
