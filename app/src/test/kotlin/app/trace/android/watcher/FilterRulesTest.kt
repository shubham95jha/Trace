package app.trace.android.watcher

import app.trace.ai.triage.TriageLabel
import app.trace.ai.triage.TriageResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterRulesTest {

    private var nextId = 1L
    private fun item(
        text: String = "kal call karna",
        ruleCaught: Boolean = true,
        ai: TriagePile? = null,
        user: TriagePile? = null,
        group: Boolean = false,
        sender: String = "Rohit",
        chat: String = sender,
    ) = RequestItem(
        id = nextId++, dedupeKey = "k$nextId", packageName = "com.whatsapp", conversation = chat, sender = sender, text = text,
        kind = if (ruleCaught) "CALL" else Watcher.NOT_CAUGHT, receivedAt = nextId, isGroup = group, ruleCaught = ruleCaught,
        aiLabel = ai?.name, userLabel = user?.name,
    )

    @Test fun `pile - your correction, else the AI, else the rules`() {
        assertEquals(TriagePile.FOR_YOU, item().pile) // the rules caught it, not sorted: for you, as before
        assertNull(item(ruleCaught = false).pile) // kept only for the filter, not sorted yet
        assertEquals(TriagePile.CONVERSATION, item(ai = TriagePile.CONVERSATION).pile)
        assertEquals(TriagePile.FOR_YOU, item(ruleCaught = false, ai = TriagePile.FOR_YOU).pile)
        assertEquals(TriagePile.FOR_YOU, item(ai = TriagePile.CONVERSATION, user = TriagePile.FOR_YOU).pile)
        assertEquals(TriagePile.CONVERSATION, item(ai = TriagePile.FOR_YOU, user = TriagePile.CONVERSATION).pile)
    }

    @Test fun `sections and the evening count`() {
        val list = listOf(item(), item(ruleCaught = false), item(ai = TriagePile.CONVERSATION), item(ruleCaught = false, ai = TriagePile.FOR_YOU))
        val s = FilterRules.sections(list)
        assertEquals(listOf(list[0], list[3]), s.forYou)
        assertEquals(listOf(list[1]), s.unsorted)
        assertEquals(listOf(list[2]), s.conversation)
    }

    @Test fun `before the reminder Gemma needs the charger or enough battery`() {
        val evening = SortPower.CHARGER_OR_BATTERY
        assertTrue(FilterRules.powerAllows(evening, charging = true, batteryPercent = 5))
        assertTrue(FilterRules.powerAllows(evening, charging = false, batteryPercent = 30))
        assertFalse(FilterRules.powerAllows(evening, charging = false, batteryPercent = 29))
        assertFalse(FilterRules.powerAllows(evening, charging = false, batteryPercent = Int.MIN_VALUE)) // Android can't say
        assertFalse(FilterRules.powerAllows(SortPower.CHARGER, charging = false, batteryPercent = 100))
        assertTrue(FilterRules.powerAllows(SortPower.ANY, charging = false, batteryPercent = 5))
    }

    @Test fun `without the filter (no AI labels, all rule-caught) everything is for you, as before`() {
        val list = listOf(item(), item(text = "send the photos"))
        assertEquals(list, FilterRules.sections(list).forYou)
    }

    @Test fun `fixed check - a group ask to another member is theirs`() {
        val ask = item(text = "Ritu can you update the tracker?", group = true, sender = "Priya", chat = "Office")
        assertEquals("Asked of Ritu, not you", FilterRules.someoneElse(ask, listOf("Priya", "Ritu", "Manish"), "Aman"))
        assertNull(FilterRules.someoneElse(item(text = "Aman can you take the demo?", group = true, sender = "Priya", chat = "Office"), listOf("Priya", "Ritu"), "Aman"))
        assertNull(FilterRules.someoneElse(item(text = "Ritu can you update the tracker?"), listOf("Ritu"), "Aman")) // one-to-one
    }

    @Test fun `gemma's verdict to a pile`() {
        assertEquals(TriagePile.FOR_YOU, FilterRules.pileOf(TriageResult(1, TriageLabel.FOR_YOU, "asks you", "Buy milk")))
        assertEquals(TriagePile.CONVERSATION, FilterRules.pileOf(TriageResult(1, TriageLabel.CONVERSATION, "chat", null)))
    }

    @Test fun `saved note starts with the to-do when there is one`() {
        assertEquals("To do: Buy sweets\nRequest from Mummy: …", FilterRules.noteText("Request from Mummy: …", "Buy sweets."))
        assertEquals("Request from Mummy: …", FilterRules.noteText("Request from Mummy: …", null))
        assertEquals("Request from Mummy: …", FilterRules.noteText("Request from Mummy: …", " "))
    }

    @Test fun `messages from inbox items keep chat, sender, group and order`() {
        val m = FilterRules.message(item(text = "hi", group = true, sender = "Neha", chat = "Family"))
        assertEquals("Family", m.chat)
        assertEquals("Neha", m.sender)
        assertEquals(true, m.isGroup)
        assertEquals("hi", m.text)
    }
}
