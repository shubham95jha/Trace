package app.trace.android.conversation

import app.trace.ai.summary.SummaryTurn
import app.trace.android.data.ConversationSegment
import app.trace.android.data.Person
import app.trace.android.ui.ShareText
import app.trace.speech.ConversationLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Speakers' names, merges and their carry-over (decisions 390-393). */
class SpeakerNamesTest {

    private var nextId = 1L

    private fun line(start: Int, end: Int, speaker: Int, corrected: Int? = null, text: String = "हाँ") =
        ConversationSegment(id = nextId++, noteId = 7, startMs = start * 1000L, endMs = end * 1000L, speaker = speaker, text = text, correctedSpeaker = corrected)

    // ---- text with names ----

    @Test
    fun noteText_usesTheNames_butNeverRenamesMeOrUnknown() {
        val lines = listOf(line(1, 3, 0), line(4, 6, 2), line(7, 9, -1), line(10, 12, 3))
        val text = ConversationText.noteText(lines, mapOf(2 to "Papa", 0 to "X", -1 to "Y"))
        assertEquals(listOf("Me", "Papa", "?", "Speaker 3"), text.lines().map { it.substringAfter("] ").substringBefore(":") })
    }

    @Test
    fun noteText_withoutNames_isExactlyAsBefore() {
        val lines = listOf(line(1, 3, 0), line(4, 6, 2))
        assertEquals(ConversationText.noteText(lines), ConversationText.noteText(lines, emptyMap()))
        assertTrue(ConversationText.noteText(lines).contains("Speaker 2:"))
    }

    @Test
    fun summaryRename_replacesWholeLabelsOnly() {
        val summary = "Speaker 2 asked about rent. Speaker 21 agreed; Speaker 2's son too."
        assertEquals(
            "Papa asked about rent. Speaker 21 agreed; Papa's son too.",
            ConversationText.renameInSummary(summary, "Speaker 2", "Papa"),
        )
        // Back again (Undo uses the old summary, but a removed name goes this way).
        assertEquals("Speaker 2 called.", ConversationText.renameInSummary("Papa called.", "Papa", "Speaker 2"))
        assertEquals("Papad and Papa.", ConversationText.renameInSummary("Papad and Papa.", "Papad", "Papad"))
        assertEquals(null, ConversationText.renameInSummary(null, "Speaker 2", "Papa"))
        // A "$" in a name is text, not a regex group.
        assertEquals("Ra\$hul said", ConversationText.renameInSummary("Speaker 1 said", "Speaker 1", "Ra\$hul"))
    }

    @Test
    fun summaryTurnsAndShare_useTheNames() {
        val lines = listOf(line(1, 3, 0), line(4, 6, 2), line(7, 9, 1))
        assertEquals(
            listOf("Me", "Papa", "Speaker 1"),
            ConversationSummaryText.turns(lines, mapOf(2 to "Papa")).map(SummaryTurn::speaker),
        )
        val shared = ShareText.conversation(lines, null, ConversationLanguage.HINDI, "1 Dec", "0:09", roman = true, fallbackText = "", names = mapOf(2 to "Papa"))
        assertTrue(shared.contains("] Papa: "))
        // One speaker still unnamed: the "Speaker 1…" explanation stays.
        assertTrue(shared.contains("\"Speaker 1\""))
        val allNamed = ShareText.conversation(lines, null, ConversationLanguage.HINDI, "1 Dec", "0:09", roman = true, fallbackText = "", names = mapOf(1 to "Bhaiya", 2 to "Papa"))
        assertFalse(allNamed.contains("\"Speaker 1\""))
    }

    @Test
    fun personKey_foldsCaseAndSpaces() {
        assertEquals("papa ji", Person.keyOf("  Papa   Ji "))
        assertEquals(Person.keyOf("papa"), Person.keyOf("PAPA"))
    }

    // ---- merge ----

    @Test
    fun merge_changesEveryLineShownAsTheSpeaker_includingYourOwnChoices() {
        val lines = listOf(
            line(1, 3, 3), // model said 3
            line(4, 6, 1, corrected = 3), // you said 3
            line(7, 9, 3, corrected = 1), // model said 3, you said 1: not shown as 3, untouched
            line(10, 12, 0),
        )
        val changes = SpeakerNames.mergeChanges(lines, from = 3, into = 0)
        assertEquals(listOf(lines[0].id to 0, lines[1].id to 0), changes.map { it.first.id to it.second })
        // Merging into the model's own label clears the choice instead of storing it.
        val back = SpeakerNames.mergeChanges(lines, from = 3, into = 1)
        assertEquals(listOf(lines[0].id to 1, lines[1].id to null), back.map { it.first.id to it.second })
    }

    @Test
    fun lineCounts_countLinesAsShown() {
        val lines = listOf(line(1, 2, 3), line(3, 4, 1, corrected = 3), line(5, 6, 0))
        assertEquals(mapOf(3 to 2, 0 to 1), SpeakerNames.lineCounts(lines))
    }

    // ---- carry-over after "Transcribe again" ----

    @Test
    fun carryOver_followsTheVoice_toItsNewNumber() {
        val old = listOf(line(0, 10, 0), line(10, 20, 1), line(20, 30, 2), line(30, 40, 1))
        // The new run numbered them the other way round.
        val new = listOf(line(0, 10, 0), line(10, 20, 2), line(20, 30, 1), line(30, 40, 2))
        assertEquals(mapOf(1 to 2, 2 to 1), SpeakerNames.carryOver(old, new, setOf(1, 2)))
    }

    @Test
    fun carryOver_dropsTheName_whenTheVoiceIsSplitTooDifferently() {
        val old = listOf(line(0, 10, 1), line(10, 20, 1), line(20, 30, 1))
        val new = listOf(line(0, 10, 1), line(10, 20, 2), line(20, 30, 3))
        assertEquals(emptyMap<Int, Int>(), SpeakerNames.carryOver(old, new, setOf(1)))
    }

    @Test
    fun carryOver_neverOntoMeOrUnknown_andOneNamePerNewSpeaker() {
        val old = listOf(line(0, 10, 1), line(10, 20, 2), line(20, 25, 3))
        // 1 became "Me", 2 and 3 both became new speaker 1 (3 shares less time and loses).
        val new = listOf(line(0, 10, 0), line(10, 25, 1))
        assertEquals(mapOf(2 to 1), SpeakerNames.carryOver(old, new, setOf(1, 2, 3)))
    }

    @Test
    fun carryOver_aFewWordsInsideAnothersTalk_dontNameThatVoice() {
        // "me:- … preeti:- …" split one line of unnamed Speaker 1; the new run hears one long line there.
        val old = listOf(line(0, 30, 1), line(30, 34, 0), line(34, 40, 1, corrected = 3))
        val new = listOf(line(0, 30, 1), line(30, 40, 1), line(40, 60, 3))
        assertEquals(emptyMap<Int, Int>(), SpeakerNames.carryOver(old, new, setOf(3)))
        assertEquals("not the stranger's number 3", mapOf(3 to 4), SpeakerNames.numbers(old, new, setOf(3)))
    }

    @Test
    fun carryOver_usesTheLinesAsShown() {
        // Old: you said lines of model speaker 2 were speaker 1 ("Who said this?"); the name was on 1.
        val old = listOf(line(0, 10, 2, corrected = 1), line(10, 20, 2, corrected = 1))
        val new = listOf(line(0, 20, 4))
        assertEquals(mapOf(1 to 4), SpeakerNames.carryOver(old, new, setOf(1)))
    }

    // ---- a summary written with labels that have changed since ----

    @Test
    fun newLabels_followARenameAndAMerge_andTwoNamesCanSwap() {
        val then = listOf(line(0, 1, 0), line(1, 2, 2), line(2, 3, 3), line(3, 4, -1))
        val merged = then.map { if (it.speaker == 3) it.copy(correctedSpeaker = 0) else it }
        val labels = SpeakerNames.newLabels(then, emptyMap(), merged, mapOf(2 to "Papa"))
        assertEquals(mapOf("Speaker 2" to "Papa", "Speaker 3" to "Me"), labels)
        assertEquals("Papa told Me. Speaker 21?", SpeakerNames.relabel("Speaker 2 told Speaker 3. Speaker 21?", labels))
        assertEquals("B met A.", SpeakerNames.relabel("A met B.", mapOf("A" to "B", "B" to "A")))
        assertEquals(emptyMap<String, String>(), SpeakerNames.newLabels(then, mapOf(2 to "Papa"), then, mapOf(2 to "Papa")))
    }
}
