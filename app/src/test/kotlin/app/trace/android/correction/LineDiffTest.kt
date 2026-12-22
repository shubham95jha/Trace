package app.trace.android.correction

import app.trace.android.correction.LineDiff.Kind.NEW
import app.trace.android.correction.LineDiff.Kind.OLD
import app.trace.android.correction.LineDiff.Kind.SAME
import app.trace.android.correction.LineDiff.Piece
import org.junit.Assert.assertEquals
import org.junit.Test

class LineDiffTest {

    @Test fun `one word changed is struck through and followed by the new word`() {
        assertEquals(
            listOf(Piece("jab ye", SAME), Piece("setaap", OLD), Piece("setup", NEW), Piece("poora hoga", SAME)),
            LineDiff.pieces("jab ye setaap poora hoga", "jab ye setup poora hoga"),
        )
    }

    @Test fun `a word that becomes two, at the start and at the end`() {
        assertEquals(
            listOf(Piece("subah", OLD), Piece("Subhash ji", NEW), Piece("aaye", SAME)),
            LineDiff.pieces("subah aaye", "Subhash ji aaye"),
        )
        assertEquals(listOf(Piece("light", SAME), Piece("laait", OLD), Piece("let", NEW)), LineDiff.pieces("light laait", "light let"))
    }

    @Test fun `two separate changes and unchanged lines`() {
        assertEquals(
            listOf(Piece("pas", OLD), Piece("purse", NEW), Piece("mein", SAME), Piece("pas", OLD), Piece("purse", NEW)),
            LineDiff.pieces("pas mein pas", "purse mein purse"),
        )
        assertEquals(listOf(Piece("same line", SAME)), LineDiff.pieces("same  line", "same line"))
        assertEquals(emptyList<Piece>(), LineDiff.pieces("", ""))
    }
}
