package app.trace.android.errors

import java.io.IOException
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 451: what one entry holds, how it is stored, and how a stack is cut and cleaned. */
class ErrorEntryTest {
    private val device = ErrorEntry.DeviceInfo("0.1.0-dev (1)", "dev", "16 (API 36)")

    @Test
    fun json_roundTrip_keepsEveryField() {
        val entry = ErrorEntry(
            time = 1_765_380_000_000,
            kind = ErrorEntry.Kind.EXIT,
            feature = "LOW_MEMORY",
            what = "Trace was closed by Android: low memory, while working in the foreground",
            device = device,
            memory = ErrorEntry.MemoryInfo(freeMb = 900, totalMb = 11_900, low = true, javaHeapMb = 40, nativeHeapMb = 3_100, pssMb = 3_250, rssMb = 3_400),
            doing = "summarizing a conversation",
            thread = "main",
            area = "conversation",
            error = "java.io.IOException: open failed: ENOSPC (No space left on device)",
            stack = listOf("at a.B.c(B.kt:1)", "Caused by: x.Y", "… 3 more"),
            repeats = 4,
            exit = ErrorEntry.ExitDetails(reason = 3, importance = 125, status = 9, description = "low memory"),
        )
        assertEquals(entry, ErrorEntry.fromJson(entry.toJson().toString()))
        val minimal = ErrorEntry(5, ErrorEntry.Kind.CAUGHT, "ASK", "Ask failed", device, ErrorEntry.MemoryInfo())
        assertEquals(minimal, ErrorEntry.fromJson(minimal.toJson().toString()))
    }

    @Test
    fun damagedOrNewerLines_areSkipped() {
        assertNull(ErrorEntry.fromJson("{\"v\":1,\"t\":5"))
        assertNull(ErrorEntry.fromJson("not json"))
        assertNull(ErrorEntry.fromJson("{\"v\":2,\"t\":5,\"kind\":\"CAUGHT\",\"feature\":\"ASK\",\"what\":\"x\"}"))
        assertNull(ErrorEntry.fromJson("{\"v\":1,\"t\":5,\"kind\":\"SOMETHING\",\"feature\":\"ASK\",\"what\":\"x\"}"))
    }

    @Test
    fun text_forSharing() {
        val entry = ErrorEntry(
            time = 0, kind = ErrorEntry.Kind.CAUGHT, feature = "SUMMARY", what = "Conversation summary failed", device = device,
            memory = ErrorEntry.MemoryInfo(freeMb = 3_174, totalMb = 11_900, javaHeapMb = 45, nativeHeapMb = 1_230),
            error = "java.lang.IllegalStateException: …", stack = listOf("at a.B.c(B.kt:1)"), repeats = 2,
        )
        val text = entry.toText(ZoneId.of("UTC"))
        assertTrue(text, text.startsWith("1970-01-01 00:00:00  Conversation summary failed  (and 2 more times"))
        assertTrue(text, "Trace 0.1.0-dev (1) (dev) · Android 16 (API 36)" in text)
        assertTrue(text, "3.1 GB free of 11.6 GB · Trace: Java 45 MB, native 1.2 GB" in text)
        assertTrue(text, text.contains("    at a.B.c(B.kt:1)\n"))
    }

    @Test
    fun stack_keepsClassAndFrames_redactsMessages() {
        val cause = IOException("/storage/emulated/0/Recordings/Ravi bhaiya.m4a: open failed: ENOENT (No such file or directory)")
        val error = IllegalStateException("Transcript line was: Mummy ne kaha doodh lana", cause)
        val headline = StackText.headline(error)
        assertTrue(headline, headline.startsWith("java.lang.IllegalStateException: Transcript line was:"))
        val lines = StackText.lines(error)
        val all = (listOf(headline) + lines).joinToString("\n")
        for (word in listOf("Mummy", "doodh", "Ravi", "bhaiya", "Recordings")) assertFalse("\"$word\" leaked:\n$all", all.contains(word))
        // Frames are kept: this test method is on the stack.
        assertTrue(all, lines.any { it.startsWith("at app.trace.android.errors.ErrorEntryTest.stack_keepsClassAndFrames_redactsMessages(") })
        val causedBy = lines.single { it.startsWith("Caused by: ") }
        assertTrue(causedBy, causedBy.startsWith("Caused by: java.io.IOException: <path>"))
        assertTrue(causedBy, causedBy.endsWith("open failed: ENOENT (No such file or directory)"))
    }

    @Test
    fun stack_isCapped_andCauseLoopsEnd() {
        fun deep(n: Int): Nothing = if (n == 0) throw IllegalArgumentException("deep") else deep(n - 1)
        val error = try {
            deep(200)
        } catch (e: IllegalArgumentException) {
            e
        }
        val lines = StackText.lines(error)
        assertEquals(StackText.MAX_FRAMES + 1, lines.size)
        assertTrue(lines.last(), lines.last().matches(Regex("… \\d+ more")))

        // A cause chain that loops back on itself.
        val a = RuntimeException("a")
        val b = RuntimeException("b", a)
        a.initCause(b)
        val looped = StackText.lines(a)
        assertEquals(1, looped.count { it.startsWith("Caused by:") })

        // Many causes: at most MAX_CAUSES followed.
        var chain: Throwable = RuntimeException("root")
        repeat(10) { chain = RuntimeException("level $it", chain) }
        val many = StackText.lines(chain)
        assertEquals(StackText.MAX_CAUSES + 1, many.count { it.startsWith("Caused by:") })
        assertTrue(many.contains("Caused by: … (more causes left out)"))
    }

    @Test
    fun area_isTheNearestTraceCode() {
        fun at(vararg classes: String) = RuntimeException("x").apply {
            stackTrace = classes.map { StackTraceElement(it, "run", "F.kt", 1) }.toTypedArray()
        }
        assertEquals("conversation", StackText.area(at("java.io.File", "app.trace.android.conversation.Conversations", "app.trace.android.MainActivity")))
        assertEquals("speech", StackText.area(at("app.trace.speech.Transcriber")))
        assertEquals("ai", StackText.area(at("app.trace.ai.LlmEngine")))
        assertEquals("app", StackText.area(at("app.trace.android.MainActivity")))
        assertNull(StackText.area(at("android.os.Looper", "java.lang.Thread")))
        // Found through the cause when the top exception has no Trace frames.
        val wrapped = RuntimeException("outer", at("app.trace.android.backup.Backups")).apply {
            stackTrace = arrayOf(StackTraceElement("androidx.work.Worker", "run", "W.java", 1))
        }
        assertEquals("backup", StackText.area(wrapped))
    }

    @Test
    fun caught_beforeInstall_doesNothing() {
        // PC tests and code that runs before TraceApplication.onCreate: no file, no crash.
        ErrorLog.caught(ErrorLog.Feature.SUMMARY, RuntimeException("x"))
        assertEquals(emptyList<ErrorEntry>(), ErrorLog.entries())
    }

    @Test
    fun shareText_saysWhatIsInIt_andIsCapped() {
        val entries = (1..500).map {
            ErrorEntry(it.toLong() * 1000, ErrorEntry.Kind.CAUGHT, "SEARCH", "Meaning-based search failed (keyword results only)", device, ErrorEntry.MemoryInfo(), stack = List(20) { n -> "at a.B.c(B.kt:$n)" })
        }
        val text = ErrorLog.shareText(entries, maxChars = 20_000)
        assertTrue(text.length <= 20_000)
        assertTrue(text.lines().first(), text.startsWith("Trace error log"))
        assertTrue(text.lines().first().contains("no note text"))
        assertTrue(text, text.contains("older entries left out"))
        assertTrue(ErrorLog.shareText(emptyList()).contains("No errors recorded."))
    }
}
