package app.trace.android.conversation

import app.trace.android.reminders.ReminderStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CutOffsTest {
    private val storage = object : ReminderStore.Storage {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }
    private val cutOffs = CutOffs(storage)

    @Test
    fun `finished is no cut-off`() {
        assertFalse(cutOffs.recently(0))
        cutOffs.begin(1_000)
        cutOffs.end()
        assertFalse(cutOffs.recently(2_000))
    }

    @Test
    fun `careful for a week after a cut-off, whatever goes well in between`() {
        cutOffs.begin(1_000)
        assertTrue(cutOffs.recently(2_000))
        cutOffs.begin(3_000)
        cutOffs.end()
        assertTrue(cutOffs.recently(CutOffs.CAREFUL_MS))
        assertFalse(cutOffs.recently(1_000 + CutOffs.CAREFUL_MS))
    }

    @Test
    fun `a file nobody understands is no cut-off`() {
        storage.text = "?"
        assertFalse(cutOffs.recently(0))
    }
}
