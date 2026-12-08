package app.trace.android.reminders

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderStoreTest {
    /** Stands in for SharedPreferences: keeps the JSON text in a variable. */
    private class Memory(var text: String? = null) : ReminderStore.Storage {
        var writes = 0
        override fun read() = text
        override fun write(text: String) {
            this.text = text
            writes++
        }
    }

    @Test
    fun putGetRemove_andKeptForTheNextStart() {
        val memory = Memory()
        val store = ReminderStore(memory)
        store.put(Reminder(42, at = 1_000, noteCreatedAt = 7))
        store.put(Reminder(5, at = 2_000, noteCreatedAt = 8))
        // One per note: setting again replaces.
        store.put(Reminder(42, at = 3_000, noteCreatedAt = 7))
        assertEquals(Reminder(42, 3_000, 7), store.get(42))

        // A new store reading the same text (the app starting again) sees the same reminders.
        val again = ReminderStore(memory)
        assertEquals(store.state.value, again.state.value)
        assertEquals(2, again.state.value.reminders.size)

        assertEquals(Reminder(5, 2_000, 8), again.remove(5))
        assertNull(again.remove(5))
        assertNull(ReminderStore(memory).get(5))
    }

    @Test
    fun unchangedState_isNotWrittenAgain() {
        val memory = Memory()
        val store = ReminderStore(memory)
        store.put(Reminder(1, 10, 1))
        store.put(Reminder(1, 10, 1))
        store.remove(99)
        assertEquals(1, memory.writes)
    }

    @Test
    fun brokenOrMissingText_meansNoReminders() {
        assertEquals(ReminderStore.State(), ReminderStore.decode(null))
        assertEquals(ReminderStore.State(), ReminderStore.decode(""))
        assertEquals(ReminderStore.State(), ReminderStore.decode("not json {"))
        // Entries without a note or a time are skipped; the rest are kept.
        val partial = ReminderStore.decode("""{"reminders":[{"at":5},{"note":3,"at":9,"created":1}],"dismissed":[4,"x"]}""")
        assertEquals(mapOf(3L to Reminder(3, 9, 1)), partial.reminders)
        assertEquals(listOf(4L), partial.dismissedTasks)
    }

    @Test
    fun dismissedTasks_onceEach_newestKept() {
        val store = ReminderStore(Memory())
        store.dismissTask(1)
        store.dismissTask(1)
        assertEquals(listOf(1L), store.state.value.dismissedTasks)
        for (id in 2L..(ReminderStore.MAX_DISMISSED + 5L)) store.dismissTask(id)
        val kept = store.state.value.dismissedTasks
        assertEquals(ReminderStore.MAX_DISMISSED, kept.size)
        assertTrue(1L !in kept)
        assertEquals(ReminderStore.MAX_DISMISSED + 5L, kept.last())
    }
}
