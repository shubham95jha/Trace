package app.trace.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The note screen's back arrow says "Save" only when there's something to save (decision 328). */
class BackButtonLabelTest {

    @Test fun `reading a note, the arrow is just Back`() {
        assertEquals("Back", backButtonLabel(editing = false))
    }

    @Test fun `editing a note, the arrow saves first`() {
        assertEquals("Save and go back", backButtonLabel(editing = true))
    }
}
