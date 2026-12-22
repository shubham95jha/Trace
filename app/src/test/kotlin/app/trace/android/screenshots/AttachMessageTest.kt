package app.trace.android.screenshots

import app.trace.android.screenshots.Screenshots.Attached
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the note says after images are picked (decision 624). */
class AttachMessageTest {

    @Test
    fun oneImage_asBefore() {
        assertNull(attachMessage(listOf(Attached.ATTACHED)))
        assertEquals("Image attached. No text was found in it.", attachMessage(listOf(Attached.NO_TEXT)))
        assertEquals("Couldn't attach that image.", attachMessage(listOf(Attached.FAILED)))
    }

    @Test
    fun severalImages_countWhatHappened() {
        assertNull(attachMessage(listOf(Attached.ATTACHED, Attached.ATTACHED)))
        assertEquals("3 images attached. One has no text.", attachMessage(listOf(Attached.ATTACHED, Attached.NO_TEXT, Attached.ATTACHED)))
        assertEquals("2 images attached. 2 have no text.", attachMessage(listOf(Attached.NO_TEXT, Attached.NO_TEXT)))
        assertEquals("1 of 3 images attached. 1 too large (over 64 MB).", attachMessage(listOf(Attached.ATTACHED, Attached.TOO_LARGE, Attached.FAILED)))
    }
}
