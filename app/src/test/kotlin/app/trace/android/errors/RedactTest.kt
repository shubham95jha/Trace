package app.trace.android.errors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 452: an error message keeps its technical words and loses everything personal. */
class RedactTest {

    /** The brief's test: a fake transcript line and a file path in one message come out clean. */
    @Test
    fun transcriptLineAndFilePath_comeOutClean() {
        val raw = "Failed on line: Mummy ne kaha kal subah Ravi bhaiya ko call karna hai " +
            "(file /storage/emulated/0/Recordings/Ravi bhaiya birthday call.m4a)"
        val out = Redact.message(raw)!!
        for (word in listOf("Mummy", "kaha", "kal", "subah", "Ravi", "bhaiya", "karna", "birthday", "Recordings", "storage", "emulated", "m4a")) {
            assertFalse("\"$word\" leaked: $out", out.contains(word, ignoreCase = true))
        }
        // The technical part survives.
        assertTrue(out, out.startsWith("Failed on line:"))
    }

    @Test
    fun hindiTranscriptLine_leavesNoLetterBehind() {
        val out = Redact.message("Bad segment: मैं कल सुबह घर जाऊँगा, माँ ने कहा")!!
        assertTrue(out, out.none { it in 'ऀ'..'ॿ' })
        assertTrue(out, out.startsWith("Bad segment:"))
    }

    @Test
    fun androidFileError_keepsItsMeaning() {
        // A name with spaces: the path stops at the first space, the rest goes word by word.
        val spaced = Redact.message("/data/user/0/app.trace.android.debug/files/voice/Ravi call 2026.wav: open failed: ENOENT (No such file or directory)")!!
        assertTrue(spaced, spaced.startsWith("<path>"))
        assertTrue(spaced, spaced.endsWith("open failed: ENOENT (No such file or directory)"))
        for (word in listOf("Ravi", "voice", "2026", "wav")) assertFalse(spaced, spaced.contains(word))
        assertEquals(
            "<path>: open failed: EACCES (Permission denied)",
            Redact.message("/storage/emulated/0/Download/notes.md: open failed: EACCES (Permission denied)"),
        )
    }

    @Test
    fun addressesQuotesNumbersAndEmails_areReplaced() {
        assertEquals(
            "Couldn't read <uri>",
            Redact.message("Couldn't read content://com.android.providers.downloads.documents/document/msf%3A1234"),
        )
        assertEquals("Can't parse \"…\"", Redact.message("Can't parse \"Ravi bhaiya ka number\""))
        assertEquals("Can't find \"…\" in the table", Redact.message("Can't find 'Mummy' in the table"))
        assertEquals("Index # out of bounds for length #", Redact.message("Index 5 out of bounds for length 3"))
        assertEquals("Sent to <email>", Redact.message("Sent to ravi.sharma@example.com"))
        val phone = Redact.message("Bad number +91 98765 43210")!!
        assertFalse(phone, phone.any { it.isDigit() })
    }

    @Test
    fun fileNames_withoutPath_areReplaced_butClassNamesStay() {
        assertEquals("Not a model: <file>", Redact.message("Not a model: Ravi_ki_shaadi.m4a"))
        assertEquals(
            "Unable to instantiate java.io.IOException",
            Redact.message("Unable to instantiate java.io.IOException"),
        )
        assertEquals("kotlin.Unit cannot be cast to java.lang.String", Redact.message("kotlin.Unit cannot be cast to java.lang.String"))
    }

    @Test
    fun codeNamesStay_namesGo() {
        assertEquals(
            "lateinit property … has not been initialized",
            Redact.message("lateinit property transcriber has not been initialized"),
        )
        // CamelCase code names and CONSTANT_NAMES stay; a capitalised name alone doesn't.
        assertEquals("ERROR_GPU_INIT in LlmEngine", Redact.message("ERROR_GPU_INIT in LlmEngine"))
        assertEquals("… failed", Redact.message("Ravi failed"))
        assertEquals("…", Redact.message("RAVI SHARMA"))
    }

    @Test
    fun severalRemovedWordsInARow_becomeOneEllipsis() {
        assertEquals("Model failed: …", Redact.message("Model failed: aaj bahut garmi thi yaar"))
    }

    @Test
    fun hashtagsAndHinglishWords_go() {
        val out = Redact.message("Tag #review not found in Doodh lana hai")!!
        assertFalse(out, out.contains("review"))
        assertFalse(out, out.contains("Doodh"))
        assertTrue(out, out.startsWith("Tag … not found in"))
    }

    @Test
    fun longMessages_areCut() {
        val out = Redact.message("failed ".repeat(200))!!
        assertTrue(out.length <= Redact.MAX_MESSAGE)
        assertTrue(out.endsWith("…"))
    }

    @Test
    fun nullAndEmpty() {
        assertNull(Redact.message(null))
        assertEquals("", Redact.message(""))
        assertEquals("", Redact.message("   \n  "))
    }

    @Test
    fun multiLineMessages_becomeOneLine() {
        val out = Redact.message("failed to load\nRavi\tbhaiya")!!
        assertFalse(out.contains('\n'))
        assertEquals("failed to load …", out)
    }
}
