package app.trace.android.errors

import android.app.ActivityManager.RunningAppProcessInfo
import android.app.ApplicationExitInfo
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decisions 455-456: which of Android's exit records are written, each once, and what their traces give. */
class ExitReasonsTest {
    private val fg = RunningAppProcessInfo.IMPORTANCE_FOREGROUND // 100: on screen
    private val fgService = RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE // 125: recording, summarising
    private val cached = RunningAppProcessInfo.IMPORTANCE_CACHED // 400: idle in the background

    private fun record(t: Long, reason: Int, importance: Int = fg) = ExitReasons.Record(t, reason, importance)

    @Test
    fun eachExitIsWrittenOnce_keyedByItsTimestamp() {
        val lowMemory = record(1_000, ApplicationExitInfo.REASON_LOW_MEMORY, fgService)
        val native = record(2_000, ApplicationExitInfo.REASON_CRASH_NATIVE)
        // First start with the log: everything Android still has is new.
        val first = ExitReasons.select(listOf(native, lowMemory), seen = null, javaCrashTimes = emptyList())
        assertEquals(listOf(1_000L, 2_000L), first.toLog.map { it.timestamp }) // oldest first
        // Next start, nothing new: nothing written again.
        val second = ExitReasons.select(listOf(native, lowMemory), first.seenNow, emptyList())
        assertEquals(emptyList<ExitReasons.Record>(), second.toLog)
        // A new ANR: only it.
        val anr = record(3_000, ApplicationExitInfo.REASON_ANR)
        val third = ExitReasons.select(listOf(anr, native, lowMemory), second.seenNow, emptyList())
        assertEquals(listOf(anr), third.toLog)
        assertEquals(setOf(1_000L, 2_000L, 3_000L), third.seenNow)
    }

    @Test
    fun recordsAndroidDropped_areForgotten_soTheListStaysSmall() {
        val a = record(1_000, ApplicationExitInfo.REASON_ANR)
        val b = record(2_000, ApplicationExitInfo.REASON_ANR)
        val selection = ExitReasons.select(listOf(b), seen = setOf(1_000L, 2_000L), javaCrashTimes = emptyList())
        assertEquals(emptyList<ExitReasons.Record>(), selection.toLog)
        assertEquals(setOf(2_000L), selection.seenNow)
        assertFalse(a.timestamp in selection.seenNow)
    }

    @Test
    fun skippedReasons_areStillRemembered() {
        val update = record(5_000, ApplicationExitInfo.REASON_PACKAGE_UPDATED)
        val selection = ExitReasons.select(listOf(update), seen = null, javaCrashTimes = emptyList())
        assertEquals(emptyList<ExitReasons.Record>(), selection.toLog)
        assertEquals(setOf(5_000L), selection.seenNow)
    }

    @Test
    fun javaCrashTheHandlerWrote_isNotWrittenTwice() {
        val crash = record(100_000, ApplicationExitInfo.REASON_CRASH)
        // The handler wrote its entry 2 s before the process died.
        assertEquals(emptyList<ExitReasons.Record>(), ExitReasons.select(listOf(crash), null, javaCrashTimes = listOf(98_000)).toLog)
        // No handler entry near it (the handler itself failed): Android's record is written.
        assertEquals(listOf(crash), ExitReasons.select(listOf(crash), null, javaCrashTimes = listOf(10_000)).toLog)
    }

    @Test
    fun onlyProblems_count() {
        val worth = listOf(
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
            ApplicationExitInfo.REASON_DEPENDENCY_DIED,
        )
        for (reason in worth) assertTrue("reason $reason", ExitReasons.worthLogging(record(1, reason, cached)))
        val normal = listOf(
            ApplicationExitInfo.REASON_EXIT_SELF,
            ApplicationExitInfo.REASON_USER_REQUESTED,
            ApplicationExitInfo.REASON_USER_STOPPED,
            ApplicationExitInfo.REASON_PACKAGE_UPDATED,
            ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE,
            ApplicationExitInfo.REASON_PERMISSION_CHANGE,
            ApplicationExitInfo.REASON_OTHER,
            ApplicationExitInfo.REASON_UNKNOWN,
        )
        for (reason in normal) assertFalse("reason $reason", ExitReasons.worthLogging(record(1, reason, fg)))
    }

    @Test
    fun lowMemory_countsOnlyWhileTraceWasDoingSomething() {
        assertTrue(ExitReasons.worthLogging(record(1, ApplicationExitInfo.REASON_LOW_MEMORY, fgService)))
        assertTrue(ExitReasons.worthLogging(record(1, ApplicationExitInfo.REASON_LOW_MEMORY, fg)))
        // Idle in the background: Android's normal housekeeping.
        assertFalse(ExitReasons.worthLogging(record(1, ApplicationExitInfo.REASON_LOW_MEMORY, cached)))
        assertFalse(ExitReasons.worthLogging(record(1, ApplicationExitInfo.REASON_SIGNALED, cached)))
        assertTrue(ExitReasons.worthLogging(record(1, ApplicationExitInfo.REASON_SIGNALED, fg)))
    }

    @Test
    fun plainEnglishLines() {
        assertEquals(
            "Trace was closed by Android: low memory, while working in the foreground",
            ExitReasons.what(record(1, ApplicationExitInfo.REASON_LOW_MEMORY, fgService)),
        )
        assertEquals(
            "Trace stopped responding and Android closed it (ANR), while on screen",
            ExitReasons.what(record(1, ApplicationExitInfo.REASON_ANR, fg)),
        )
        assertEquals("LOW_MEMORY", ExitReasons.reasonName(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals("NATIVE_CRASH", ExitReasons.reasonName(ApplicationExitInfo.REASON_CRASH_NATIVE))
    }

    @Test
    fun seenTimestamps_roundTrip() {
        val seen = setOf(1765380000000L, 1765383600000L)
        assertEquals(seen, ExitReasons.decodeSeen(ExitReasons.encodeSeen(seen)))
        assertNull(ExitReasons.decodeSeen(null))
        assertEquals(setOf(5L), ExitReasons.decodeSeen("5,junk,"))
        assertEquals(emptySet<Long>(), ExitReasons.decodeSeen(""))
    }

    @Test
    fun anrTrace_givesTheMainThreadOnly_withShortLibraryNames() {
        val trace = """
            ----- pid 1234 at 2026-12-10 14:02:11 -----
            Cmd line: app.trace.android.debug

            "Signal Catcher" daemon prio=10 tid=6 Runnable
              at some.Other.thread(Other.java:1)

            "main" prio=5 tid=1 Blocked
              | group="main" sCount=1 ucsCount=0 flags=1 obj=0x72a3c5f8 self=0xb4000071
              at app.trace.android.voice.TranscriptionQueue.kick(TranscriptionQueue.kt:63)
              - waiting to lock <0x0a1b2c3d> (a java.lang.Object) held by thread 23
              native: #00 pc 000000000004a2c8  /apex/com.android.runtime/lib64/bionic/libc.so (syscall+24)
              native: #01 pc 0000000000123456  /data/app/~~abc==/app.trace.android.debug-xyz==/lib/arm64/libsherpa-onnx-jni.so (Run+8)

            "DefaultDispatcher-worker-1" daemon prio=5 tid=23 Native
              at app.trace.speech.Transcriber.decode(Native Method)
        """.trimIndent()
        val lines = ExitReasons.anrMainThread(trace)
        assertEquals("\"main\" prio=5 tid=1 Blocked", lines.first())
        assertTrue(lines.any { it == "at app.trace.android.voice.TranscriptionQueue.kick(TranscriptionQueue.kt:63)" })
        assertTrue(lines.any { it.endsWith("libc.so (syscall+24)") && "/apex" !in it })
        assertTrue(lines.any { it.endsWith("libsherpa-onnx-jni.so (Run+8)") && "/data/app" !in it })
        assertFalse(lines.any { "Other.java" in it || "Transcriber.decode" in it })
        assertEquals(emptyList<String>(), ExitReasons.anrMainThread("no threads here"))
        // Capped.
        val long = "\"main\" prio=5\n" + (1..200).joinToString("\n") { "  at a.B.c(B.kt:$it)" }
        assertEquals(31, ExitReasons.anrMainThread(long, maxLines = 30).size)
    }

    // ---- Native crash reports (tombstones) ----

    /** A tiny protobuf writer, enough to build a tombstone like Android's. */
    private class Proto {
        val out = ByteArrayOutputStream()
        private fun varint(v: Long) {
            var x = v
            while (x and 0x7fL.inv() != 0L) {
                out.write(((x and 0x7f) or 0x80).toInt())
                x = x ushr 7
            }
            out.write(x.toInt())
        }
        fun int(field: Int, v: Long) = apply { varint((field shl 3).toLong()); varint(v) }
        fun bytes(field: Int, b: ByteArray) = apply { varint(((field shl 3) or 2).toLong()); varint(b.size.toLong()); out.write(b) }
        fun string(field: Int, s: String) = bytes(field, s.toByteArray())
        fun message(field: Int, m: Proto) = bytes(field, m.out.toByteArray())
        fun fixed64(field: Int) = apply { varint(((field shl 3) or 1).toLong()); out.write(ByteArray(8)) }
    }

    private fun frame(relPc: Long, function: String?, offset: Long, file: String) = Proto().apply {
        int(1, relPc)
        if (function != null) string(4, function)
        int(5, offset)
        string(6, file)
        string(8, "abcdef0123")
    }

    private fun tombstone(): ByteArray {
        val crashed = Proto()
            .int(1, 42)
            .string(2, "DefaultDispatcher-worker-3")
            .message(4, frame(0x1234, "Ort::Run", 120, "/data/app/~~x==/app.trace.android.debug-y==/lib/arm64/libonnxruntime.so"))
            .message(4, frame(0x99, null, 0, "/apex/com.android.runtime/lib64/bionic/libc.so"))
        val other = Proto().int(1, 7).string(2, "main").message(4, frame(1, "epoll_wait", 8, "/apex/lib64/libc.so"))
        return Proto()
            .string(2, "google/comet/comet:16/BP2A/1234:user/release-keys") // build fingerprint: not read
            .int(6, 42) // the crashing thread's id
            .message(10, Proto().int(1, 11).string(2, "SIGSEGV").int(3, 1).string(4, "SEGV_MAPERR").fixed64(9))
            .string(14, "Check failed: model at /data/user/0/app.trace.android.debug/files/models/Ravi notes.task")
            .message(16, Proto().int(1, 7).message(2, other))
            .message(16, Proto().int(1, 42).message(2, crashed))
            .message(18, Proto().string(1, "main").string(2, "logcat line with private text")) // log buffers: not read
            .out.toByteArray()
    }

    @Test
    fun tombstone_givesSignalAbortThreadAndFrames() {
        val summary = Tombstone.read(tombstone())!!
        assertEquals("SIGSEGV (SEGV_MAPERR)", summary.signal)
        assertEquals("DefaultDispatcher-worker-3", summary.thread)
        assertEquals(listOf("#00 libonnxruntime.so (Ort::Run+120)", "#01 libc.so (pc 99)"), summary.frames)
        // The abort message is redacted like any other.
        val abort = summary.abortMessage!!
        assertTrue(abort, abort.startsWith("Check failed: model at <path>"))
        assertFalse(abort, abort.contains("Ravi"))
        assertFalse(abort, abort.contains("models"))
    }

    @Test
    fun tombstone_garbage_givesNull_notACrash() {
        assertNull(Tombstone.read(byteArrayOf(0x0a, 0x7f, 0x01))) // a length past the end
        assertNull(Tombstone.read(byteArrayOf(0x0b))) // wire type 3 (old "groups"): not supported
        val empty = Tombstone.read(ByteArray(0))!!
        assertEquals(emptyList<String>(), empty.frames)
        assertNull(empty.signal)
    }

    @Test
    fun tombstone_framesAreCapped() {
        val thread = Proto().int(1, 1).string(2, "main")
        repeat(50) { thread.message(4, frame(it.toLong(), "f$it", 0, "libx.so")) }
        val bytes = Proto().int(6, 1).message(16, Proto().int(1, 1).message(2, thread)).out.toByteArray()
        val frames = Tombstone.read(bytes, maxFrames = 30)!!.frames
        assertEquals(31, frames.size)
        assertEquals("… more frames left out", frames.last())
    }

    // ---- What Trace was doing ----

    @Test
    fun workText_describesAndChecks() {
        val text = WorkText.describe(recording = false, conversationPhase = "SUMMARIZING", voiceNote = false, answering = false, summarizing = true, indexing = true)
        assertEquals("summarizing a conversation, indexing notes for search", text)
        assertNull(WorkText.describe(false, "IDLE", false, false, false, false))
        assertNull(WorkText.describe(false, null, false, false, false, false))
        // Read back from Android: only Trace's own phrases pass.
        assertEquals(text, WorkText.clean(text!!))
        assertNull(WorkText.clean("summarizing Ravi's call"))
        assertNull(WorkText.clean(""))
    }

    @Test
    fun workText_namesTheNativeStepFirstAndFitsAndroidsLimit() {
        // Decision 554: the step a native abort happened in, ahead of everything else.
        val text = WorkText.describe(
            recording = true, conversationPhase = "SUMMARIZING", voiceNote = true, answering = true, summarizing = true, indexing = true,
            native = listOf("loading Gemma on the GPU", "Ravi's note"),
        )!!
        assertTrue(text, text.startsWith("loading Gemma on the GPU, "))
        assertFalse("only Trace's own phrases", "Ravi" in text)
        // Android keeps 128 bytes: phrases that don't fit are left out whole, so the text still reads back.
        assertTrue(text.toByteArray().size <= 128)
        assertEquals(text, WorkText.clean(text))
    }
}
