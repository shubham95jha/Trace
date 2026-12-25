package app.trace.android.ask

import app.trace.ai.ask.AskFilter
import app.trace.ai.ask.AskImage
import app.trace.ai.ask.AskSource
import app.trace.ai.ask.AskedBefore
import app.trace.ai.ask.TaskSources
import app.trace.ai.ask.CheckedAnswer
import app.trace.android.ai.GemmaWork
import app.trace.android.data.Note
import app.trace.android.feedback.AnswerFeedback
import app.trace.android.feedback.FeedbackScreen
import app.trace.android.feedback.Rating
import app.trace.android.data.NoteType
import app.trace.android.data.ownTitle
import app.trace.android.data.textWithImage
import app.trace.android.ui.OpenAt
import java.io.FileNotFoundException

/**
 * Where one question is in its life on the Ask screen.
 *
 * FINDING   = looking through the notes (a moment).
 * ANSWERING = Gemma is reading the notes and writing (the answer streams in).
 * DONE      = finished: an answer, or a plain message such as "couldn't find anything".
 * STOPPED   = you pressed Stop (or left the screen); any partial answer stays.
 * FAILED    = something broke; [AskTurn.message] says what in plain words.
 */
enum class TurnPhase { FINDING, ANSWERING, DONE, STOPPED, FAILED }

/**
 * One question and its answer, as the chat on the Ask screen shows it (decision 291).
 * Kept in memory only, for this visit to the screen: nothing is saved to the database.
 */
data class AskTurn(
    /** Unique on this screen; the list uses it to keep each row's place. */
    val id: Int,
    val question: String,
    val phase: TurnPhase = TurnPhase.FINDING,
    /** The answer as it streams in (already in Roman letters), before checking. */
    val answer: String = "",
    /** Gemma has started reading: before that, the question waits for it to load or to finish something else (decision 894). */
    val reading: Boolean = false,
    /** The finished answer with its [n] markers checked (null while streaming). */
    val checked: CheckedAnswer? = null,
    /** Numbers in the answer that aren't in the notes (decision 159): shown with a warning. */
    val unverifiedNumbers: List<String> = emptyList(),
    /** The notes (and parts of them) Gemma read for this question. */
    val sources: List<AskSource> = emptyList(),
    /** The notes behind [sources], for the source cards and to open them. */
    val sourceNotes: Map<Long, Note> = emptyMap(),
    /** A plain sentence instead of (or after) an answer: nothing found, an error. */
    val message: String? = null,
    /** How long the answer took, e.g. "6.2 s on GPU". */
    val timing: String? = null,
    /** The attached image this question was asked with (decision 431): its bubble shows it, Gemma read its text. */
    val image: TurnImage? = null,
    /**
     * What the question itself said about which notes to read (decisions 520–521): a date, note kinds, people.
     * Shown as chips with an ×; null or inactive = all notes.
     */
    val filter: AskFilter? = null,
    /** The filter came from an × on a chip, not from reading the question: "Ask again" keeps it as it is. */
    val filterChosen: Boolean = false,
    /** The question's filter matched no note, so all notes were read; says so under the chips. */
    val filterDropped: Boolean = false,
    /** Taken as going on from the question before (decision 898); [full] is what it was searched as. */
    val followUp: Boolean = false,
    val full: String? = null,
    /** The search model is there but failed: the notes were found by their words only (decision 893). */
    val wordsOnly: Boolean = false,
    /** Counted or added up by Trace's code, not written by Gemma (decisions 522–523). */
    val byCode: Boolean = false,
    /** A sentence under the answer about an amount read from a "7…" in a screenshot (decision 523). */
    val notice: String? = null,
    /** Which part answered, an [AnswerFeedback.Path] value (decision 580). */
    val path: String? = null,
    /** Your 👍 / 👎 (decision 582) and what you typed under 👎. */
    val rating: Rating = Rating.NONE,
    val rightAnswer: String? = null,
    /** Set at the first rating: rating again replaces that entry instead of adding one. */
    val feedbackId: String? = null,
) {
    /** Finished with something to rate: an answer, or a message such as "couldn't find anything". */
    val rateable: Boolean get() = phase == TurnPhase.DONE && (checked != null || message != null)

    /** Still being worked on: the screen shows Stop instead of Send. */
    val inProgress: Boolean get() = phase == TurnPhase.FINDING || phase == TurnPhase.ANSWERING
}

/**
 * The turn list's rules, kept apart from the ViewModel so plain JVM tests can check them
 * (AskTurnsTest). Every function returns a new list; nothing is changed in place.
 */
object AskTurns {

    /**
     * Where [source]'s note opens (decision 851): in the pieces Gemma read, at the line that has most in common with
     * the question and what the answer says with this source's number (the whole answer if it never cites it).
     */
    fun openAt(turn: AskTurn, source: AskSource): OpenAt? {
        val text = turn.sourceNotes[source.noteId]?.textWithImage ?: return null
        val passages = source.ranges.filter { it.first < text.length }.map { text.substring(it.first, minOf(it.last + 1, text.length)) }
        if (passages.isEmpty()) return null
        val answer = turn.checked?.let { c ->
            val said = c.marks.filter { it.number == source.number }.map { sentenceAt(c.text, it.range.first) }
            if (said.isEmpty()) c.text else said.distinct().joinToString(" ")
        }
        // Without the [1] marks: a "1" in the note would look like a match.
        return OpenAt(passages = passages, about = listOfNotNull(turn.full ?: turn.question, answer).joinToString(" ").replace(CITATION, " "))
    }

    private val CITATION = Regex("\\[\\d+]")

    /** The sentence of [text] around position [at]; a mark after the full stop belongs to the sentence before it. */
    private fun sentenceAt(text: String, at: Int): String {
        val before = text.substring(0, at).trimEnd().trimEnd('.', '!', '?', '।')
        val start = before.lastIndexOfAny(charArrayOf('.', '!', '?', '।', '\n')) + 1
        return text.substring(start, at).trim()
    }

    /** The feedback entry for a rated [turn] (decision 580), or null when it has nothing to rate. */
    fun feedback(turn: AskTurn, id: String, now: Long, app: String): AnswerFeedback? {
        if (!turn.rateable) return null
        val answer = listOfNotNull(turn.checked?.text, turn.message).joinToString("\n")
        val cited = turn.checked?.cited.orEmpty().mapNotNull { n -> turn.sources.firstOrNull { it.number == n }?.noteId }.filter { it != TaskSources.SOURCE_ID }.distinct()
        return AnswerFeedback(
            id = id,
            time = now,
            screen = FeedbackScreen.ASK,
            question = turn.full ?: turn.question, // "and tomorrow?" alone would mean nothing in the log
            answer = answer,
            citedNoteIds = cited,
            readNoteIds = turn.sources.map { it.noteId }.filter { it != TaskSources.SOURCE_ID }.distinct(),
            path = turn.path ?: AnswerFeedback.Path.GEMMA,
            rating = turn.rating,
            rightAnswer = turn.rightAnswer?.takeIf { turn.rating == Rating.DOWN },
            app = app,
        )
    }

    /**
     * How many questions stay on screen. Each turn holds the notes it read (a long
     * conversation is ~60 KB of text), so 20 turns stay well under 10 MB.
     */
    const val MAX_TURNS = 20

    /** Adds a new question at the bottom; the oldest drops off past [MAX_TURNS]. */
    fun start(turns: List<AskTurn>, id: Int, question: String, image: TurnImage? = null, filter: AskFilter? = null): List<AskTurn> =
        (turns + AskTurn(id = id, question = question, image = image, filter = filter, filterChosen = filter != null)).takeLast(MAX_TURNS)

    /** Changes only the turn with [id]; a turn that has dropped off is simply not found. */
    fun update(turns: List<AskTurn>, id: Int, change: (AskTurn) -> AskTurn): List<AskTurn> =
        turns.map { if (it.id == id) change(it) else it }

    /**
     * "Ask Gemma without your notes" (decision 890): your notes don't have it, but Gemma may simply know it. An attached
     * image goes along (decision 931).
     */
    fun offersChat(turn: AskTurn): Boolean = turn.phase == TurnPhase.DONE &&
        (turn.path == AnswerFeedback.Path.NOT_FOUND || turn.checked?.let { it.notFound && it.cited.isEmpty() } == true)

    /**
     * "Ask this note" on something long (decision 896): how much of it Gemma read, or null when it read all of it (or
     * there's no answer yet). Without this, "I couldn't find that in this note" sounded as if it had read everything.
     */
    fun readShare(turn: AskTurn): String? {
        if (turn.phase != TurnPhase.DONE || turn.byCode || turn.checked == null) return null
        val source = turn.sources.singleOrNull() ?: return null
        val note = turn.sourceNotes[source.noteId] ?: return null
        val length = note.textWithImage.length
        val read = source.ranges.sumOf { (it.last - it.first + 1).coerceAtLeast(0) }
        if (length == 0 || read >= length * WHOLE) return null
        val percent = (read * 100L / length).coerceAtLeast(1)
        val what = if (note.type == NoteType.CONVERSATION) "conversation" else "note"
        val parts = if (note.type == NoteType.CONVERSATION && !note.summary.isNullOrBlank()) "its summary and the parts" else "the parts"
        val line = "Gemma read about $percent % of this $what: $parts closest to your question."
        return if (turn.checked.notFound) "$line The answer may be in the rest: ask again with a word that was used there." else line
    }

    /** From here on it counts as all of it: the pieces leave out only spaces and line ends. */
    private const val WHOLE = 0.97

    /** What "Copy" takes (decision 895): the finished answer without its [1] marks, which mean nothing outside Trace. */
    fun copyText(turn: AskTurn): String? = turn.checked?.text
        ?.replace(Regex(" ?\\[\\d+]"), "")?.trim()?.takeIf { it.isNotEmpty() && turn.phase == TurnPhase.DONE }

    /** A finished answer as the next question may go on from it (decision 898), or null when there is none. */
    fun askedBefore(turn: AskTurn): AskedBefore? {
        val checked = turn.checked?.takeIf { turn.phase == TurnPhase.DONE && turn.image == null } ?: return null
        val used = turn.sources.filter { checked.cited.isEmpty() || it.number in checked.cited }.map { it.noteId }.filter { it != TaskSources.SOURCE_ID }
        val counted = turn.path == AnswerFeedback.Path.COUNT || turn.path == AnswerFeedback.Path.SUM
        return AskedBefore(turn.question, turn.full ?: turn.question, checked.text, used, counted)
    }

    /** What a question after [turns] may go on from. Nothing when the last one was stopped or failed: "it" would then mean an older one. */
    fun askedBefore(turns: List<AskTurn>): List<AskedBefore> =
        if (turns.lastOrNull()?.let(::askedBefore) == null) emptyList() else turns.mapNotNull(::askedBefore)

    /** The filter "Ask again" keeps: one you chose with ×, also when × left nothing of it. Null: read it from the question. */
    fun chosenFilter(turn: AskTurn): AskFilter? = if (turn.filterChosen) turn.filter ?: AskFilter() else null

    /** A question too long for Gemma: out of the chat and back in the box, unless you have typed something there since. */
    fun giveBack(state: AskState, id: Int, question: String): AskState = state.copy(
        turns = state.turns.filter { it.id != id },
        draft = state.draft.ifBlank { question },
        inputNote = "That's too long for Gemma to read at once. Shorten it, then ask again.",
    )

    /** Stop pressed: an unfinished turn keeps what it has so far and is marked stopped. */
    fun stop(turn: AskTurn): AskTurn = if (turn.inProgress) turn.copy(phase = TurnPhase.STOPPED) else turn

    /** True while the newest question is still being answered (only one at a time). */
    fun busy(turns: List<AskTurn>): Boolean = turns.lastOrNull()?.inProgress == true

    /**
     * The small grey line shown under a question while there is no answer text yet,
     * or null when there is nothing to say (the answer itself is showing).
     */
    fun progressLine(turn: AskTurn, gemmaLoading: Boolean, gemmaBusy: String? = null): String? = when {
        turn.phase == TurnPhase.FINDING -> "Looking through your notes…"
        turn.phase != TurnPhase.ANSWERING || turn.answer.isNotEmpty() -> null
        !turn.reading && !gemmaLoading && gemmaBusy != null -> GemmaWork.waitingLine(gemmaBusy)
        !turn.reading && gemmaLoading -> "Waiting for Gemma to load (the first time after an update can take 2 minutes)…"
        turn.image != null && turn.sources.isEmpty() -> "Reading the image's text…"
        turn.image != null -> "Reading the image's text and ${notes(turn.sources.size)}…"
        else -> "Reading ${notes(turn.sources.size)}…"
    }

    private fun notes(n: Int) = if (n == 1) "1 note" else "$n notes"

    /**
     * The attached image chip's two lines (decision 430): what's happening, then what it means for the
     * answer. Gemma can't see pictures yet, so an image without text is said plainly to add nothing.
     */
    /**
     * Why a question can't be sent yet with the image above the box, or null when it can (decision 555):
     * the image is still being read, or Gemma can't use it (no text, or it couldn't be opened). The
     * question stays in the box; removing the image asks the notes instead.
     */
    fun imageNotReady(attached: Boolean, reading: Boolean, usable: Boolean, without: String = "to ask your notes"): String? = when {
        !attached || usable -> null
        reading -> "Still reading the image. Send again in a moment."
        else -> "Gemma can only use the text in an image, and Trace found none in this one. Remove the image (×) $without."
    }

    fun imageChipLines(reading: Boolean, error: String?, text: String, expanded: Boolean, isCut: Boolean = AskImage.forModel(text).cut): Pair<String, String> = when {
        reading -> "Reading the text in the image…" to "On this phone, like screenshot notes."
        error != null -> "Couldn't use this image" to error
        text.isBlank() -> "No text found in this image" to "Gemma reads only the text in images for now, so questions won't use this one."
        else -> {
            val words = text.split(Regex("""\s+""")).count { it.isNotEmpty() }
            val cut = if (isCut) " · Gemma reads the first part" else ""
            "Text read from image" to "${if (words == 1) "1 word" else "$words words"}$cut · tap to ${if (expanded) "hide" else "show"}"
        }
    }

    /**
     * Which [n] a tap at character [offset] of the answer hit, or null (decision 296). A tap
     * right next to "[2]" counts too, since the marker is only three characters wide; an exact
     * hit wins, so in "[1][3]" each tap opens the marker it landed on.
     */
    fun markAt(checked: CheckedAnswer, offset: Int): Int? =
        (checked.marks.firstOrNull { offset in it.range }
            ?: checked.marks.firstOrNull { offset in (it.range.first - 1)..(it.range.last + 1) })?.number

    /** The line above the input while Gemma loads, e.g. after 12 s (decision 294). */
    fun loadingLine(seconds: Long): String =
        "Loading Gemma… $seconds s. The first time after an update can take 2 minutes, after that about 10 s. You can type meanwhile."

    /** Spoken words go after anything already typed, with one space between. */
    fun appendSpoken(draft: String, heard: String): String =
        listOf(draft.trim(), heard.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    /**
     * A source card's title, and the widget's: the note's own title (decision 926), else a conversation's first summary sentence (its
     * transcript starts with speaker names, which say little), a screenshot without text
     * "Screenshot", otherwise the note's first non-empty line. The card cuts it to one line.
     */
    fun sourceTitle(note: Note?, fallbackText: String): String {
        note?.ownTitle?.let { return it }
        val summary = note?.summary?.takeIf { note.type == NoteType.CONVERSATION && it.isNotBlank() }
        if (summary != null) return firstSentence(summary)
        val text = note?.text ?: fallbackText
        if (note?.type == NoteType.SCREENSHOT && text.isBlank()) return "Screenshot"
        return text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.take(120) ?: "(empty note)"
    }

    private fun firstSentence(text: String): String {
        val trimmed = text.trim()
        val end = Regex("""[.!?।](\s|$)""").find(trimmed)?.range?.first
        return (if (end != null) trimmed.substring(0, end + 1) else trimmed.lineSequence().first()).take(120)
    }

    /** "Sources" label for a finished turn: what Gemma read, and how many it cited. */
    fun sourcesLabel(turn: AskTurn, oneNote: Boolean): String {
        val cited = turn.checked?.cited?.size ?: 0
        val read = turn.sources.size
        return when {
            oneNote -> "What Gemma read of this note"
            turn.checked == null || cited == 0 -> if (read == 1) "Note read" else "Notes read ($read)"
            cited == read -> "Sources"
            else -> "Sources · $cited cited of $read read"
        }
    }
}

/**
 * Turns an exception into a sentence the user can act on (decision 294). The technical
 * detail still goes to the log; the screen keeps a short version at the end only for
 * cases we don't recognise, so a bug report has something to go on.
 */
fun plainError(t: Throwable, whileLoading: Boolean): String {
    val detail = (t.message ?: t.javaClass.simpleName).take(120)
    val lower = detail.lowercase()
    return when {
        t is OutOfMemoryError || "out of memory" in lower || "failed to allocate" in lower ->
            "The phone ran out of memory for Gemma. Close a few apps (camera, games) and try again."
        t is FileNotFoundException || "no such file" in lower || "not found" in lower && "model" in lower ->
            "Gemma's model file is missing or damaged. Import it again on the Models screen."
        "closed while starting" in lower ->
            "Gemma was closed while starting. Ask again."
        whileLoading -> "Gemma couldn't start on this phone. Try again; if it keeps failing, import the model again. ($detail)"
        else -> "Something went wrong while answering. Ask again; if it keeps happening, tell Claude: $detail"
    }
}

/** One row of the chat list. [key] keeps each row's place (and scroll position) as the list grows. */
sealed class AskRow(val key: String) {
    /** [several]: a tag or a search's notes, not one note. */
    class AboutNote(val label: String, val several: Boolean) : AskRow("about")
    data object NoModel : AskRow("no-model")
    class Info(val text: String, id: String) : AskRow("info-$id")
    class Hint(val oneNote: Boolean, val several: Boolean) : AskRow("hint")
    class Question(val turn: AskTurn) : AskRow("q${turn.id}")
    class Answer(val turn: AskTurn) : AskRow("a${turn.id}")
    class Sources(val turn: AskTurn) : AskRow("s${turn.id}")
}

/**
 * What the chat list shows, top to bottom: which note (Ask this note), a missing model, small
 * status lines, a hint before the first question, then each question with its answer and sources.
 * Sources appear once the answer has finished, so the cards don't jump down as the text streams in.
 */
fun askRows(state: AskState, indexingLine: String?): List<AskRow> = buildList {
    state.noteOnlyLabel?.let { add(AskRow.AboutNote(it, several = state.severalNotes)) }
    if (!state.llmInstalled) add(AskRow.NoModel)
    if (state.llmInstalled && !state.embeddingInstalled && state.noteOnly == null) {
        add(AskRow.Info("Search model not imported: notes are found by their words only, not by meaning.", "search"))
    }
    indexingLine?.let { add(AskRow.Info(it, "indexing")) }
    if (state.turns.isEmpty() && state.llmInstalled) add(AskRow.Hint(oneNote = state.oneNote, several = state.severalNotes))
    for (turn in state.turns) {
        add(AskRow.Question(turn))
        add(AskRow.Answer(turn))
        if (turn.sources.isNotEmpty() && turn.phase != TurnPhase.ANSWERING) add(AskRow.Sources(turn))
    }
}
