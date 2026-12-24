package app.trace.android.ai

import app.trace.android.TraceApplication
import app.trace.android.conversation.ConversationWork
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * What Gemma is writing in the background, in words for a question that has to wait for it (decision 894). Gemma writes
 * one thing at a time; a question goes in after the part being written now, not after the whole summary.
 */
object GemmaWork {
    fun follow(app: TraceApplication): Flow<String?> =
        combine(app.ai.summarizing, app.conversations.work, ::describe).distinctUntilChanged()

    /** "a conversation summary (40 % done)", or null when it isn't busy. */
    fun describe(writing: Boolean, work: ConversationWork): String? = when {
        work.phase == ConversationWork.Phase.SUMMARIZING -> {
            val percent = ((work.progress ?: 0f) * 100).toInt()
            "a conversation summary" + if (percent > 0) " ($percent % done)" else ""
        }
        writing -> "something in the background, such as a digest or a screenshot's title"
        else -> null
    }

    /** The line under a question that waits. */
    fun waitingLine(what: String): String = "Gemma is still writing $what. Your question comes next…"
}
