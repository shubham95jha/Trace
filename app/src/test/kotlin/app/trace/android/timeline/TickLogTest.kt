package app.trace.android.timeline

import app.trace.android.checklist.Checklist
import app.trace.android.reminders.Reminder
import app.trace.android.reminders.ReminderStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TickLogTest {

    private var saved: String? = null
    private val log = TickLog(object : TickLog.Storage {
        override fun read() = saved
        override fun write(text: String) { saved = text }
    })

    private fun tap(noteId: Long, text: String, line: Int, now: Long): String {
        val mark = Checklist.lines(text).mapNotNull { it.box }[line].mark
        val after = Checklist.toggle(text, mark)
        log.boxTapped(noteId, text, after, mark, now)
        return after
    }

    @Test fun `a tick is kept with its time, an untick takes it back`() {
        var text = "todo\n[ ] hang clothes\n- [ ] draft a convo"
        text = tap(1, text, 0, 100)
        text = tap(1, text, 1, 200)
        assertEquals(listOf(Tick(1, "hang clothes", 100), Tick(1, "draft a convo", 200)), log.all())
        text = tap(1, text, 0, 300) // unticked
        assertEquals(listOf(Tick(1, "draft a convo", 200)), log.all())
        tap(1, text, 0, 400) // ticked again: the new time
        assertEquals(listOf(Tick(1, "draft a convo", 200), Tick(1, "hang clothes", 400)), log.all())
    }

    @Test fun `no box, no tick, and the oldest go past the cap`() {
        assertNull(log.boxTapped(1, "plain", "plain", 0, 1))
        var text = "[ ] a"
        repeat(TickLog.MAX + 5) { i -> text = tap(i.toLong(), "[ ] item $i", 0, i.toLong()) }
        assertEquals(TickLog.MAX, log.all().size)
        assertEquals(5L, log.all().first().noteId)
        assertEquals(emptyList<Tick>(), TickLog.decode("not json"))
    }

    @Test fun `rung reminders are kept, and a store without any reads and writes as before`() {
        val before = ReminderStore.State(mapOf(1L to Reminder(1, 5, 2)), listOf(7))
        assertEquals("""{"reminders":[{"note":1,"at":5,"created":2}],"dismissed":[7]}""", ReminderStore.encode(before))
        val withRung = before.copy(rung = listOf(Reminder(3, 9, 1)))
        assertEquals(withRung, ReminderStore.decode(ReminderStore.encode(withRung)))
    }
}
