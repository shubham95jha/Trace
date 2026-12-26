package app.trace.android.ai

import app.trace.ai.AiModels
import app.trace.ai.summary.ConversationSummaryWriter
import app.trace.ai.summary.TextGenerator
import app.trace.ai.summary.TodoFinder
import app.trace.android.conversation.ConversationSummarizer
import app.trace.android.conversation.ConversationSummaryText
import app.trace.android.data.ConversationSegment
import kotlinx.coroutines.flow.fold

/**
 * English conversation summaries by Gemma 4 E2B (DECISIONS.md #111): the app's
 * side of the `:ai` module's [ConversationSummaryWriter], which does the
 * chunking and merging. Called by Conversations after the transcripts, inside
 * the conversation service (so it carries on with the screen off).
 *
 * Gemma is shared with the Ask screen: held while summarising and closed after,
 * unless Ask still has it open. Background indexing pauses during each call.
 */
class GemmaSummarizer(private val ai: AiServices) : ConversationSummarizer {

    /** A cheap file-size check, fine on any thread; true as soon as the import finishes. */
    override fun isAvailable(): Boolean = ai.files.isInstalled(AiModels.gemma4E2B)

    override fun hasRoom(): Boolean = ai.roomForGemma()

    override fun hasRoomAtRest(): Boolean = ai.roomForGemmaAtRest()

    override suspend fun summarize(segments: List<ConversationSegment>, onProgress: (Float) -> Unit, names: Map<Int, String>): String? {
        if (!isAvailable()) return null
        return ai.withGemma { llm ->
            val generator = TextGenerator { system, user ->
                ai.summarizing.value = true
                try {
                    // The answer arrives in pieces; join them into one string.
                    llm.generate(system, user).fold(StringBuilder()) { all, piece -> all.append(piece) }.toString()
                } finally {
                    ai.summarizing.value = false
                }
            }
            ConversationSummaryWriter(generator).summarize(ConversationSummaryText.turns(segments, names)) { done, total ->
                onProgress(if (total == 0) 0f else done.toFloat() / total)
            }
        }
    }

    /** One short call on the summary (≈ 1,000 tokens in, ≤ 300 out); decisions 380-381. */
    override suspend fun findTodos(summary: String): List<String> {
        if (!isAvailable() || summary.isBlank()) return emptyList()
        return TodoFinder { system, user -> write(system, user, TODO_TOKENS).orEmpty() }.find(summary)
    }

    override suspend fun <T> holding(block: suspend () -> T): T = if (!isAvailable()) block() else ai.withGemma { block() }

    override suspend fun write(system: String, user: String, maxOutputTokens: Int): String? {
        if (!isAvailable()) return null
        return ai.withGemma { llm ->
            ai.summarizing.value = true // the indexer waits, as during a summary
            try {
                llm.generate(system, user, maxOutputTokens = maxOutputTokens).fold(StringBuilder()) { all, piece -> all.append(piece) }.toString()
            } finally {
                ai.summarizing.value = false
            }
        }
    }

    private companion object {
        const val TODO_TOKENS = 300
    }
}
