package app.trace.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfCheckTest {
    @Test fun clipIsBundled() {
        // A full path: release builds rename the class, and a path next to it would point nowhere (seen 25 Dec).
        assertTrue(OwnIndicConformer.SELF_CHECK_CLIP.startsWith("/app/trace/speech/"))
        val bytes = OwnIndicConformer::class.java.getResourceAsStream(OwnIndicConformer.SELF_CHECK_CLIP)!!.use { it.readBytes() }
        assertEquals(148992, bytes.size) // 4.66 s of 16 kHz 16-bit mono
        assertTrue(IndicCtc.fbank(OwnIndicConformer.pcmToFloats(bytes)).size > 400)
    }

    @Test fun passesWithAtMostOneWordWrong() {
        assertTrue(OwnIndicConformer.selfCheckPasses("क्या इसका स्वाद अच्छा है".split(" ")))
        assertTrue(OwnIndicConformer.selfCheckPasses("क्या इसका स्वार अच्छा है".split(" ")))
        assertFalse(OwnIndicConformer.selfCheckPasses("क्या इसका".split(" ")))
        assertFalse(OwnIndicConformer.selfCheckPasses(emptyList()))
    }
}
