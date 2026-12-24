package app.trace.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Decision 330: half-typed text kept until saved or cancelled. */
class DraftsTest {

    private class MapStore : Drafts.Store {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    @Test fun captureIsKeptAndBlankRemovesIt() {
        val store = MapStore()
        val drafts = Drafts(store)
        assertEquals("", drafts.capture)
        drafts.capture = "buy milk and"
        assertEquals("buy milk and", Drafts(store).capture) // a fresh start reads it back
        drafts.capture = "   "
        assertEquals("", drafts.capture)
        assertEquals(emptyMap<String, String>(), store.map)
    }

    @Test fun aLockScreenNoteThatFailedShowsInTheBox_beforeWhatYouHadTyped() {
        val drafts = Drafts(MapStore())
        drafts.capture = "half typed"
        drafts.captureFailed("lock note")
        assertEquals("lock note\nhalf typed", Drafts.onResume(drafts.capture, "half typed"))
        assertEquals("half typed", Drafts.onResume("", "half typed"))
    }

    @Test fun aCorrectionComesBackWithItsSpeakerAndBoxes_evenWithOddCharacters() {
        val drafts = Drafts(MapStore())
        val draft = Drafts.Correction(noteId = 12, segmentId = 441, speaker = 0, pieces = listOf("kal | subah", "line two\nwith a break", ""))
        drafts.saveCorrection(draft)
        assertEquals(draft, drafts.correction(12))
        assertNull(drafts.correction(13)) // another conversation doesn't see it
    }

    @Test fun savingOrCancellingClearsOnlyThatLine() {
        val drafts = Drafts(MapStore())
        drafts.saveCorrection(Drafts.Correction(12, 441, 2, listOf("a")))
        drafts.clearCorrection(442)
        assertEquals(441L, drafts.correction(12)?.segmentId)
        drafts.clearCorrection(441)
        assertNull(drafts.correction(12))
    }

    @Test fun aNewCorrectionReplacesTheOld_andGarbageReadsAsNone() {
        val store = MapStore()
        val drafts = Drafts(store)
        drafts.saveCorrection(Drafts.Correction(12, 441, 2, listOf("a")))
        drafts.saveCorrection(Drafts.Correction(12, 500, 1, listOf("b")))
        assertEquals(500L, drafts.correction(12)?.segmentId)
        store.map["correction"] = "2|x|y"
        assertNull(drafts.correction(12))
        assertNull(Drafts.decode(null))
    }
}
