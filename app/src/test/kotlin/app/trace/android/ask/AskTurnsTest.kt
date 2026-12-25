package app.trace.android.ask

import app.trace.android.chat.chatWaitingLine
import app.trace.android.conversation.ConversationWork
import app.trace.android.ai.GemmaWork
import app.trace.android.chat.ChatUiTurn
import app.trace.android.chat.ChatState
import app.trace.android.chat.ChatPhase
import app.trace.ai.ask.AskFilter
import app.trace.ai.ask.AskSource
import app.trace.ai.ask.CheckedAnswer
import app.trace.ai.ask.Citations
import app.trace.ai.ask.CitationMark
import app.trace.ai.ask.FilterPart
import app.trace.ai.ask.NoteKind
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.feedback.AnswerFeedback
import java.io.FileNotFoundException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Ask screen's chat rules (decisions 290-295): pure logic, no phone needed. */
class AskTurnsTest {

    private fun source(n: Int) = AskSource(number = n, noteId = n.toLong(), date = "4 Dec 2026", kind = "text", text = "note $n")

    private fun checked(vararg cited: Int) =
        CheckedAnswer(text = "answer", marks = cited.map { CitationMark(it, 0..2) }, cited = cited.toList(), notFound = false)

    // ---- Turn history (decision 291) ----

    @Test
    fun aNewQuestionGoesAtTheBottomAndKeepsEarlierOnes() {
        var turns = AskTurns.start(emptyList(), 1, "first")
        turns = AskTurns.update(turns, 1) { it.copy(phase = TurnPhase.DONE, answer = "one") }
        turns = AskTurns.start(turns, 2, "second")
        assertEquals(listOf("first", "second"), turns.map { it.question })
        assertEquals("one", turns[0].answer) // the earlier answer stays on screen
        assertEquals(TurnPhase.FINDING, turns[1].phase)
    }

    @Test
    fun theOldestQuestionsDropOffPastTheLimit() {
        var turns = emptyList<AskTurn>()
        for (id in 1..AskTurns.MAX_TURNS + 3) {
            turns = AskTurns.start(turns, id, "q$id")
            turns = AskTurns.update(turns, id) { it.copy(phase = TurnPhase.DONE) }
        }
        assertEquals(AskTurns.MAX_TURNS, turns.size)
        assertEquals("q4", turns.first().question)
        assertEquals("q${AskTurns.MAX_TURNS + 3}", turns.last().question)
    }

    @Test
    fun anUpdateChangesOnlyItsOwnTurn() {
        var turns = AskTurns.start(AskTurns.start(emptyList(), 1, "a"), 2, "b")
        turns = AskTurns.update(turns, 2) { it.copy(answer = "streamed") }
        assertEquals("", turns[0].answer)
        assertEquals("streamed", turns[1].answer)
        // A turn that has dropped off the list is simply not found: nothing changes, nothing crashes.
        assertEquals(turns, AskTurns.update(turns, 99) { it.copy(answer = "x") })
    }

    @Test
    fun stopKeepsThePartialAnswerAndOnlyTouchesUnfinishedTurns() {
        val streaming = AskTurn(1, "q", phase = TurnPhase.ANSWERING, answer = "half an ans")
        val stopped = AskTurns.stop(streaming)
        assertEquals(TurnPhase.STOPPED, stopped.phase)
        assertEquals("half an ans", stopped.answer)
        val done = AskTurn(2, "q", phase = TurnPhase.DONE, answer = "full")
        assertEquals(done, AskTurns.stop(done)) // leaving the screen after an answer doesn't mark it stopped
    }

    @Test
    fun busyOnlyWhileTheNewestQuestionIsBeingAnswered() {
        assertFalse(AskTurns.busy(emptyList()))
        val finding = listOf(AskTurn(1, "q"))
        assertTrue(AskTurns.busy(finding))
        assertTrue(AskTurns.busy(AskTurns.update(finding, 1) { it.copy(phase = TurnPhase.ANSWERING) }))
        for (phase in listOf(TurnPhase.DONE, TurnPhase.STOPPED, TurnPhase.FAILED)) {
            assertFalse(phase.name, AskTurns.busy(AskTurns.update(finding, 1) { it.copy(phase = phase) }))
        }
        // The state's busy follows the turns (it decides Send vs Stop).
        assertTrue(AskState(turns = finding).busy)
        assertFalse(AskState().busy)
    }

    // ---- What the answer area says (decision 294) ----

    @Test
    fun progressLineFollowsThePhase() {
        val turn = AskTurn(1, "q")
        assertEquals("Looking through your notes…", AskTurns.progressLine(turn, gemmaLoading = false))
        val answering = turn.copy(phase = TurnPhase.ANSWERING, sources = listOf(source(1), source(2)))
        assertEquals("Reading 2 notes…", AskTurns.progressLine(answering, gemmaLoading = false))
        assertEquals("Reading 1 note…", AskTurns.progressLine(answering.copy(sources = listOf(source(1))), gemmaLoading = false))
        assertTrue(AskTurns.progressLine(answering, gemmaLoading = true)!!.startsWith("Waiting for Gemma to load"))
        // Once text streams in, or the turn ended, the answer speaks for itself.
        assertNull(AskTurns.progressLine(answering.copy(answer = "Kal"), gemmaLoading = false))
        assertNull(AskTurns.progressLine(answering.copy(phase = TurnPhase.DONE), gemmaLoading = false))
        assertNull(AskTurns.progressLine(answering.copy(phase = TurnPhase.STOPPED), gemmaLoading = true))
    }

    @Test
    fun sourcesLabelSaysHowManyWereCited() {
        val three = AskTurn(1, "q", phase = TurnPhase.DONE, sources = listOf(source(1), source(2), source(3)))
        assertEquals("Sources · 2 cited of 3 read", AskTurns.sourcesLabel(three.copy(checked = checked(1, 3)), oneNote = false))
        assertEquals("Sources", AskTurns.sourcesLabel(three.copy(checked = checked(1, 2, 3)), oneNote = false))
        assertEquals("Notes read (3)", AskTurns.sourcesLabel(three.copy(checked = checked()), oneNote = false))
        assertEquals("Notes read (3)", AskTurns.sourcesLabel(three.copy(phase = TurnPhase.STOPPED), oneNote = false))
        assertEquals("What Gemma read of this note", AskTurns.sourcesLabel(three, oneNote = true))
    }

    @Test
    fun loadingLineCountsSecondsAndSetsExpectations() {
        val line = AskTurns.loadingLine(12)
        assertTrue(line, line.startsWith("Loading Gemma… 12 s."))
        assertTrue(line, "2 minutes" in line)
    }

    @Test
    fun errorsAreInPlainWords() {
        assertTrue(plainError(OutOfMemoryError(), whileLoading = true).startsWith("The phone ran out of memory"))
        assertTrue(plainError(RuntimeException("Failed to allocate 512 MB"), whileLoading = false).startsWith("The phone ran out of memory"))
        assertTrue(plainError(FileNotFoundException("gemma.litertlm"), whileLoading = true).startsWith("Gemma's model file is missing"))
        assertTrue(plainError(IllegalStateException("Model closed while starting"), whileLoading = false).startsWith("Gemma was closed"))
        // Unknown problems keep a short detail for a bug report.
        assertTrue(plainError(IllegalStateException("weird"), whileLoading = false).endsWith("tell Claude: weird"))
        assertTrue(plainError(IllegalStateException("weird"), whileLoading = true).startsWith("Gemma couldn't start"))
        // "room" must not read as "out of memory" (an earlier draft matched "oom").
        assertFalse(plainError(IllegalStateException("Room closed"), whileLoading = false).contains("memory"))
    }

    @Test
    fun tapsOnAMarkerOpenItsNote() {
        // "Friday [1][3]." : [1] at 7..9, [3] at 10..12 (as Citations.check reports them).
        val answer = CheckedAnswer("Friday [1][3].", listOf(CitationMark(1, 7..9), CitationMark(3, 10..12)), listOf(1, 3), notFound = false)
        assertEquals(1, AskTurns.markAt(answer, 8))
        assertEquals(3, AskTurns.markAt(answer, 10)) // exact hit on [3] beats "next to [1]"
        assertEquals(1, AskTurns.markAt(answer, 6)) // just before the bracket still counts
        assertEquals(3, AskTurns.markAt(answer, 13)) // the full stop right after
        assertNull(AskTurns.markAt(answer, 2)) // a tap on "Friday" opens nothing
    }

    // ---- The mic (decision 293) ----

    @Test
    fun spokenWordsGoAfterWhatsTyped() {
        assertEquals("kal ki meeting", AskTurns.appendSpoken("", " kal ki meeting "))
        assertEquals("What did Ravi say about kal ki meeting", AskTurns.appendSpoken("What did Ravi say about ", "kal ki meeting"))
        assertEquals("typed", AskTurns.appendSpoken("typed", ""))
    }

    // ---- Source cards (decision 292) ----

    @Test
    fun sourceTitles() {
        val text = Note(text = "\n  Offer call notes  \nPay is better", createdAt = 0, type = NoteType.TEXT)
        assertEquals("Offer call notes", AskTurns.sourceTitle(text, "x"))
        val talk = Note(text = "Me: haan\nRavi: kal", createdAt = 0, type = NoteType.CONVERSATION, summary = "Ravi and you planned the trip. Then food.")
        assertEquals("Ravi and you planned the trip.", AskTurns.sourceTitle(talk, "x"))
        val talkNoSummary = talk.copy(summary = null)
        assertEquals("Me: haan", AskTurns.sourceTitle(talkNoSummary, "x"))
        val blankShot = Note(text = "", createdAt = 0, type = NoteType.SCREENSHOT)
        assertEquals("Screenshot", AskTurns.sourceTitle(blankShot, "x"))
        // The note was deleted meanwhile: the excerpt Gemma read stands in.
        assertEquals("excerpt", AskTurns.sourceTitle(null, "excerpt\nmore"))
        // The note's own title comes first, whatever kind of note it is (decision 926).
        assertEquals("Naukri", AskTurns.sourceTitle(text.copy(title = "Naukri"), "x"))
        assertEquals("Trip", AskTurns.sourceTitle(talk.copy(title = "Trip"), "x"))
    }

    // ---- What the chat list shows (decision 290) ----

    @Test
    fun rowsBeforeTheFirstQuestion() {
        val noModel = askRows(AskState(llmInstalled = false), indexingLine = null)
        assertEquals(listOf("no-model"), noModel.map { it.key }) // no hint: you can't ask yet
        val ready = askRows(AskState(llmInstalled = true, embeddingInstalled = true), indexingLine = "Indexing 3 of 9")
        assertEquals(listOf("info-indexing", "hint"), ready.map { it.key })
        val keywordsOnly = askRows(AskState(llmInstalled = true, embeddingInstalled = false), indexingLine = null)
        assertEquals(listOf("info-search", "hint"), keywordsOnly.map { it.key })
        val oneNote = askRows(AskState(llmInstalled = true, embeddingInstalled = false, noteOnly = 5, noteOnlyLabel = "Voice note · 4 Dec"), indexingLine = null)
        assertEquals(listOf("about", "hint"), oneNote.map { it.key }) // keyword note is about all notes: not shown here
    }

    @Test
    fun sourcesShowOnceTheAnswerHasFinished() {
        val streaming = AskTurn(1, "q1", phase = TurnPhase.ANSWERING, sources = listOf(source(1)), answer = "Kal")
        val done = AskTurn(2, "q2", phase = TurnPhase.DONE, sources = listOf(source(1)), checked = checked(1))
        val nothing = AskTurn(3, "q3", phase = TurnPhase.DONE, message = "I couldn't find anything about that in your notes.")
        val rows = askRows(AskState(llmInstalled = true, embeddingInstalled = true, turns = listOf(done, nothing, streaming)), null)
        assertEquals(listOf("q2", "a2", "s2", "q3", "a3", "q1", "a1"), rows.map { it.key })
        // Every key is unique: the list needs that to keep each row's place.
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
    }

    // ---- An attached image (decisions 430-434) ----

    @Test
    fun aQuestionKeepsTheImageItWasAskedWith() {
        val image = TurnImage("Total Rs 490", thumbnail = null)
        val turns = AskTurns.start(emptyList(), 1, "How much is the bill?", image)
        assertEquals(image, turns.single().image)
        assertNull(AskTurns.start(turns, 2, "And the date?").last().image)
    }

    @Test
    fun progressLineSaysTheImageIsRead() {
        val turn = AskTurn(1, "q", phase = TurnPhase.ANSWERING, image = TurnImage("Total Rs 490", null))
        assertEquals("Reading the image's text…", AskTurns.progressLine(turn, gemmaLoading = false))
        assertEquals("Reading the image's text and 1 note…", AskTurns.progressLine(turn.copy(sources = listOf(source(1))), gemmaLoading = false))
        assertEquals("Reading the image's text and 2 notes…", AskTurns.progressLine(turn.copy(sources = listOf(source(1), source(2))), gemmaLoading = false))
    }

    @Test
    fun imageChipSaysPlainlyWhatTheImageGives() {
        assertEquals("Reading the text in the image…", AskTurns.imageChipLines(reading = true, error = null, text = "", expanded = false).first)
        val failed = AskTurns.imageChipLines(false, "Couldn't open this image. Try picking it again.", "", false)
        assertEquals("Couldn't use this image" to "Couldn't open this image. Try picking it again.", failed)
        val none = AskTurns.imageChipLines(false, null, "  \n ", false)
        assertEquals("No text found in this image", none.first)
        assertTrue(none.second.contains("won't use this one"))
        assertEquals("Text read from image" to "4 words · tap to show", AskTurns.imageChipLines(false, null, "Total\nRs 490 paid", false))
        assertEquals("1 word · tap to hide", AskTurns.imageChipLines(false, null, "Total", true).second)
        val page = (1..1500).joinToString(" ") { "word$it" }
        assertEquals("1500 words · Gemma reads the first part · tap to show", AskTurns.imageChipLines(false, null, page, false).second)
    }

    @Test fun `a question re-asked from a chip's x keeps the chosen filter, a typed one reads it later`() {
        val typed = AskTurns.start(emptyList(), 1, "voice notes last week")
        assertNull(typed.single().filter)
        assertFalse(typed.single().filterChosen)
        val chosen = AskFilter(kinds = setOf(NoteKind.VOICE)).without(FilterPart.DATE)
        val again = AskTurns.start(typed, 2, "voice notes last week", filter = chosen)
        assertEquals(chosen, again.last().filter)
        assertTrue(again.last().filterChosen)
    }

    @Test
    fun `an image that isn't ready holds the question instead of asking the notes`() {
        // Decision 555: before, the question went without the image and came back "couldn't find anything".
        assertNull(AskTurns.imageNotReady(attached = false, reading = false, usable = false))
        assertNull(AskTurns.imageNotReady(attached = true, reading = false, usable = true))
        assertTrue(AskTurns.imageNotReady(attached = true, reading = true, usable = false)!!.startsWith("Still reading"))
        assertTrue(AskTurns.imageNotReady(attached = true, reading = false, usable = false)!!.contains("Remove the image"))
    }

    /** Decision 851: a source opens where the answer comes from. */
    @Test
    fun `a source opens in the pieces Gemma read, looking for the question and its own sentence`() {
        val note = Note(id = 1, type = NoteType.TEXT, createdAt = 1, text = "Garden\nWater the roses\nPlumber comes Friday")
        val piece = note.text.indexOf("Water")..note.text.lastIndex
        val answer = "The plumber comes on Friday [1]. Milk costs 60 [2]."
        val turn = AskTurn(
            1, "when is the plumber coming?", phase = TurnPhase.DONE,
            checked = CheckedAnswer(answer, listOf(CitationMark(1, 28..30), CitationMark(2, 47..49)), cited = listOf(1, 2), notFound = false),
            sources = listOf(source(1).copy(ranges = listOf(piece))), sourceNotes = mapOf(1L to note),
        )
        val at = AskTurns.openAt(turn, turn.sources.single())!!
        assertEquals(listOf("Water the roses\nPlumber comes Friday"), at.passages)
        assertEquals("when is the plumber coming? The plumber comes on Friday", at.about)
    }

    @Test
    fun `a source without its note has no place to open at`() = assertEquals(null, AskTurns.openAt(AskTurn(1, "q"), source(1)))

    // ---- After "couldn't find" (decision 890) ----

    @Test
    fun `a question the notes can't answer can go on in the chat`() {
        val notFound = CheckedAnswer("I couldn't find that in your notes.", emptyList(), emptyList(), notFound = true)
        val gemma = AskTurn(1, "capital of India?", phase = TurnPhase.DONE, checked = notFound)
        assertTrue(AskTurns.offersChat(gemma))
        // No note matched at all: no Gemma call was made, only a message.
        assertTrue(AskTurns.offersChat(AskTurn(1, "q", phase = TurnPhase.DONE, message = "nothing", path = AnswerFeedback.Path.NOT_FOUND)))
        assertFalse("an answer", AskTurns.offersChat(gemma.copy(checked = checked(1))))
        assertFalse("half an answer", AskTurns.offersChat(gemma.copy(checked = notFound.copy(cited = listOf(1)))))
        assertTrue("its image goes along (decision 931)", AskTurns.offersChat(gemma.copy(image = TurnImage("Total 490", null))))
        assertFalse("still writing", AskTurns.offersChat(gemma.copy(phase = TurnPhase.ANSWERING)))
        assertFalse("an empty note", AskTurns.offersChat(AskTurn(1, "q", phase = TurnPhase.DONE, message = "x", path = AnswerFeedback.Path.MESSAGE)))
    }

    // ---- Copy (decision 895) ----

    @Test
    fun `copy takes the answer without its source numbers`() {
        val done = AskTurn(1, "q", phase = TurnPhase.DONE, checked = CheckedAnswer("Friday [1][3].\n• Rs 6,850 [2]", emptyList(), listOf(1), false))
        assertEquals("Friday.\n• Rs 6,850", AskTurns.copyText(done))
        assertNull(AskTurns.copyText(AskTurn(1, "q", phase = TurnPhase.DONE, message = "nothing found")))
    }

    // ---- Honest about what was read (decision 896) ----

    @Test
    fun `a long conversation says how much of it was read`() {
        val talk = Note(id = 1, text = "x".repeat(1_000), createdAt = 0, type = NoteType.CONVERSATION, summary = "They planned a trip.")
        val turn = AskTurn(
            1, "q", phase = TurnPhase.DONE, checked = checked(1),
            sources = listOf(source(1).copy(ranges = listOf(0..99, 400..449))), sourceNotes = mapOf(1L to talk),
        )
        assertEquals("Gemma read about 15 % of this conversation: its summary and the parts closest to your question.", AskTurns.readShare(turn))
        assertTrue(AskTurns.readShare(turn.copy(checked = checked().copy(notFound = true)))!!.endsWith("ask again with a word that was used there."))
        assertTrue(AskTurns.readShare(turn.copy(sourceNotes = mapOf(1L to talk.copy(type = NoteType.TEXT))))!!.contains("of this note: the parts"))
        assertNull("all of it", AskTurns.readShare(turn.copy(sources = listOf(source(1).copy(ranges = listOf(0..999))))))
        assertNull("no answer yet", AskTurns.readShare(turn.copy(phase = TurnPhase.ANSWERING, checked = null)))
    }

    @Test
    fun `only one note is called this note`() {
        fun about(scope: AskScope?, noteOnly: Long? = null) =
            askRows(AskState(llmInstalled = true, scope = scope, noteOnly = noteOnly, noteOnlyLabel = "x"), null).filterIsInstance<AskRow.AboutNote>().single().several
        assertFalse(about(null, noteOnly = 5))
        assertTrue(about(AskScope(tag = "work")))
        assertTrue(about(AskScope(ids = setOf(1, 2))))
        assertFalse(about(AskScope(ids = setOf(1))))
    }

    // ---- The screen stays on (decision 892) ----

    @Test
    fun `the screen stays on only while Gemma loads or writes`() {
        val turn = AskTurn(1, "q")
        assertTrue(AskState(loadingSince = 1).keepsScreenOn)
        assertTrue(AskState(turns = listOf(turn.copy(phase = TurnPhase.ANSWERING))).keepsScreenOn)
        assertFalse("reading the answer", AskState(turns = listOf(turn.copy(phase = TurnPhase.DONE))).keepsScreenOn)
        assertFalse("typing", AskState(draft = "when").keepsScreenOn)
        assertTrue(ChatState(turns = listOf(ChatUiTurn(1, "q"))).keepsScreenOn)
        assertTrue(ChatState(loadingSince = 1).keepsScreenOn)
        assertFalse(ChatState(turns = listOf(ChatUiTurn(1, "q", phase = ChatPhase.DONE))).keepsScreenOn)
    }

    // ---- What a question waits for (decision 894) ----

    @Test
    fun `a waiting question says what Gemma is still writing`() {
        val summary = GemmaWork.describe(true, ConversationWork(ConversationWork.Phase.SUMMARIZING, 0.4f))
        val turn = AskTurn(1, "q", phase = TurnPhase.ANSWERING, sources = listOf(source(1)))
        assertEquals("Gemma is still writing a conversation summary (40 % done). Your question comes next…", AskTurns.progressLine(turn, false, summary))
        // Its turn: the summary now waits for the question, not the other way round.
        assertEquals("Reading 1 note…", AskTurns.progressLine(turn.copy(reading = true), false, summary))
        assertTrue(AskTurns.progressLine(turn, gemmaLoading = true, summary)!!.startsWith("Waiting for Gemma to load"))
        assertEquals("a conversation summary", GemmaWork.describe(false, ConversationWork(ConversationWork.Phase.SUMMARIZING)))
        assertTrue(GemmaWork.describe(true, ConversationWork())!!.contains("digest"))
        assertNull("only a transcription: that isn't Gemma", GemmaWork.describe(false, ConversationWork(ConversationWork.Phase.TRANSCRIBING)))
        val chat = ChatUiTurn(1, "q")
        assertTrue(chatWaitingLine(chat, false, summary).contains("a conversation summary"))
        assertEquals("Thinking…", chatWaitingLine(chat.copy(reading = true), false, summary))
        assertEquals("Loading Gemma…", chatWaitingLine(chat, true, null))
    }

    // ---- Short follow-ups (decision 898) ----

    @Test
    fun `a follow-up goes on from finished answers only`() {
        val done = AskTurn(
            1, "When is the dentist?", phase = TurnPhase.DONE, sources = listOf(source(1), source(2)),
            checked = Citations.check("On 26 Dec [2].", 2),
        )
        val before = AskTurns.askedBefore(done)!!
        assertEquals(listOf(done.sources[1].noteId), before.noteIds)
        assertEquals("When is the dentist?", before.full)
        assertEquals("the whole question behind a follow-up", "When is the dentist what time?", AskTurns.askedBefore(done.copy(question = "what time?", full = "When is the dentist what time?"))!!.full)
        assertNull("still being written", AskTurns.askedBefore(done.copy(phase = TurnPhase.ANSWERING)))
        assertEquals(1, AskTurns.askedBefore(listOf(done)).size)
        // "It" would mean the stopped question, not the one before it.
        assertTrue(AskTurns.askedBefore(listOf(done, AskTurn(2, "And the bill?", phase = TurnPhase.STOPPED))).isEmpty())
        assertTrue(AskTurns.askedBefore(emptyList()).isEmpty())
    }

    @Test
    fun `a question too long for Gemma goes back in the box, with a word why`() {
        val long = "bijli ka bill ".repeat(900) // 12,600 letters
        val asked = AskState(turns = listOf(AskTurn(1, "earlier"), AskTurn(2, long)))
        val back = AskTurns.giveBack(asked, 2, long)
        assertEquals(listOf(1), back.turns.map { it.id })
        assertEquals(long, back.draft)
        assertEquals(true, "too long" in back.inputNote.orEmpty())
        assertEquals("typed since", "naya", AskTurns.giveBack(asked.copy(draft = "naya"), 2, long).draft)
    }

    @Test
    fun `Ask again keeps the filter you chose, also when you removed all of it`() {
        assertEquals("read it from the question", null, AskTurns.chosenFilter(AskTurn(1, "q", filter = null)))
        assertEquals("removed with ×: no filter, not the question's again", AskFilter(), AskTurns.chosenFilter(AskTurn(1, "q", filter = null, filterChosen = true)))
    }
}
