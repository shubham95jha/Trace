package app.trace.android.conversation

import android.content.ContextWrapper
import app.trace.android.data.ConversationDao
import app.trace.android.data.ConversationSegment
import app.trace.android.data.ConversationSpeaker
import app.trace.android.data.CorrectionDao
import app.trace.android.data.Note
import app.trace.android.data.NoteType
import app.trace.android.data.PeopleDao
import app.trace.android.data.Person
import app.trace.android.data.SpeakerName
import app.trace.speech.SpeechModels
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Undo after a speaker was named or merged (decision 391), when the conversation has changed since. */
class SpeakerEditsTest {
    private val note = MutableStateFlow<Note?>(Note(id = 7, text = "", createdAt = 1, type = NoteType.CONVERSATION, summary = "Speaker 2 called Speaker 3."))
    private var lines = listOf(line(1, 2), line(2, 3))
    private val people = FakePeople()

    private fun line(id: Long, speaker: Int) = ConversationSegment(id = id, noteId = 7, startMs = id * 1000, endMs = id * 1000 + 900, speaker = speaker, text = "haan")

    private val conversations = Conversations(
        context = ContextWrapper(null),
        audioDir = File("unused"),
        dao = object : ConversationDao by unused<ConversationDao>() {
            override fun observeNote(id: Long) = note
            override suspend fun setSummary(id: Long, summary: String) {
                note.value = note.value!!.copy(summary = summary)
            }
        },
        models = SpeechModels(File("unused")),
        voiceprint = VoiceprintStore(File("unused")),
        corrections = object : CorrectionDao by unused<CorrectionDao>() {
            override suspend fun segments(noteId: Long) = lines
            override suspend fun setNoteText(id: Long, text: String) = Unit
            override suspend fun setCorrectedSpeaker(id: Long, speaker: Int?) {
                lines = lines.map { if (it.id == id) it.copy(correctedSpeaker = speaker) else it }
            }
        },
        people = people,
    )

    private val summary get() = note.value!!.summary

    @Test
    fun `undo puts the name and the summary back`() = runBlocking {
        val undo = conversations.renameSpeaker(7, 2, "Papa")!!
        assertEquals("Papa called Speaker 3.", summary)
        conversations.undoSpeakerEdit(undo)
        assertEquals("Speaker 2 called Speaker 3.", summary)
        assertEquals(emptyList<SpeakerName>(), people.names(7))
    }

    @Test
    fun `undo keeps a summary written since, with the name taken out`() = runBlocking {
        val undo = conversations.renameSpeaker(7, 2, "Papa")!!
        note.value = note.value!!.copy(summary = "A new one: Papa was ill.")
        conversations.undoSpeakerEdit(undo)
        assertEquals("A new one: Speaker 2 was ill.", summary)
    }

    @Test
    fun `undo after Transcribe again leaves the new run's speakers alone`() = runBlocking {
        val undo = conversations.mergeSpeaker(7, 3, 2)!!
        assertEquals("Speaker 2 called Speaker 2.", summary)
        lines = listOf(line(11, 2), line(12, 3))
        people.named[3] = "Mummy"
        note.value = note.value!!.copy(summary = "Speaker 2 called Mummy.")
        conversations.undoSpeakerEdit(undo)
        assertEquals("Speaker 2 called Mummy.", summary)
        assertEquals("Mummy", people.names(7).single().name)
    }
}

/** Who the speakers of one conversation are, in memory. */
internal class FakePeople : PeopleDao by unused<PeopleDao>() {
    val named = LinkedHashMap<Int, String>()
    private val persons = ArrayList<String>()

    private fun idOf(name: String): Long {
        if (name !in persons) persons += name
        return persons.indexOf(name) + 1L
    }

    override suspend fun names(noteId: Long) = named.map { (speaker, name) -> SpeakerName(speaker, idOf(name), name) }
    override suspend fun speakers(noteId: Long) = named.map { (speaker, name) -> ConversationSpeaker(noteId = noteId, speaker = speaker, personId = idOf(name)) }
    override suspend fun setPerson(noteId: Long, speaker: Int, personId: Long?) = updatePerson(noteId, speaker, personId)
    override suspend fun updatePerson(noteId: Long, speaker: Int, personId: Long?) {
        if (personId == null) named -= speaker else named[speaker] = persons[personId.toInt() - 1]
    }
    override suspend fun replaceSpeakers(noteId: Long, rows: List<ConversationSpeaker>) = Unit
    override suspend fun personNamed(name: String, now: Long) = Person(id = idOf(name), name = name, nameKey = Person.keyOf(name), createdAt = now)
}

/** A [T] whose every call fails the test: only what a test expects is implemented. */
private inline fun <reified T> unused(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ ->
    error("unexpected call: ${m.name}")
} as T
