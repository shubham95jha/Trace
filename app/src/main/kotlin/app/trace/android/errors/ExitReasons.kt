package app.trace.android.errors

import android.app.ActivityManager.RunningAppProcessInfo
import android.app.ApplicationExitInfo

/**
 * Times Android closed Trace for a reason Trace's own crash handler can't see (decision 455): a crash inside
 * native code (the speech engine sherpa-onnx, the AI engine LiteRT-LM), "Trace isn't responding" (ANR), or a
 * kill for low memory (Gemma needs about 3.2 GB while summarising). Android keeps the last few of these per
 * app; Trace reads them at every start and writes the new ones to the log.
 *
 * Pure decisions over plain values, so a JVM test checks them (ExitReasonsTest). The Android constants used
 * here are compile-time numbers, copied into the code by the compiler.
 */
object ExitReasons {

    /** One of Android's exit records, reduced to what is decided on. */
    data class Record(
        /** When the process died (wall clock, ms). Android's key for the record, and Trace's. */
        val timestamp: Long,
        val reason: Int,
        val importance: Int,
        val status: Int = 0,
        val pssKb: Long = 0,
        val rssKb: Long = 0,
        val description: String? = null,
        /** What Trace said it was doing (its process state summary, decision 456), if anything. */
        val doing: String? = null,
    )

    /** What [select] found: the records to write, and the timestamps to remember for next time. */
    data class Selection(val toLog: List<Record>, val seenNow: Set<Long>)

    /**
     * Which of Android's [records] to write to the log.
     * - Each record is written once: [seen] holds the timestamps already looked at (null the first time, when
     *   every record Android still has is new). Remembering exactly the timestamps Android still lists is enough,
     *   since a record that has dropped off Android's list never comes back.
     * - Only reasons that point at a problem ([worthLogging]).
     * - A Java crash Trace's own handler already wrote (an entry in [javaCrashTimes] from up to a minute
     *   before) isn't written a second time; Android's record of it has no stack anyway.
     */
    fun select(records: List<Record>, seen: Set<Long>?, javaCrashTimes: List<Long>): Selection {
        val known = seen.orEmpty()
        val toLog = records
            .filter { it.timestamp !in known }
            .filter { worthLogging(it) }
            .filterNot { it.reason == ApplicationExitInfo.REASON_CRASH && javaCrashTimes.any { t -> it.timestamp - t in -5_000L..60_000L } }
            .sortedBy { it.timestamp }
        return Selection(toLog, records.map { it.timestamp }.toSet())
    }

    /**
     * Problems only. Not: a normal exit, an update or install from the PC, "Force stop", a permission change.
     * Low memory and kill signals count only while Trace was doing something you'd notice (on screen, or a
     * recording/transcription/summary running in the foreground): in the background Android closes idle apps
     * all the time to make room, and Trace simply starts fresh next time.
     */
    fun worthLogging(r: Record): Boolean = when (r.reason) {
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        ApplicationExitInfo.REASON_DEPENDENCY_DIED,
        -> true
        ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_SIGNALED,
        -> r.importance < RunningAppProcessInfo.IMPORTANCE_CACHED
        else -> false
    }

    /** The plain-English line for the Error log screen. */
    fun what(r: Record): String {
        val base = when (r.reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY -> "Trace was closed by Android: low memory"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "Trace crashed in native code (speech or AI engine)"
            ApplicationExitInfo.REASON_ANR -> "Trace stopped responding and Android closed it (ANR)"
            ApplicationExitInfo.REASON_CRASH -> "Trace crashed"
            ApplicationExitInfo.REASON_SIGNALED -> "Trace was killed by Android (signal ${r.status})"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Trace was closed by Android: too much CPU or battery use"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Trace failed to start"
            ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "Trace was closed because a part it depends on stopped"
            else -> "Trace was closed by Android (reason ${r.reason})"
        }
        val where = where(r.importance)
        return if (where == null) base else "$base, $where"
    }

    /** Short name of the reason for the log's "feature" field. */
    fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "NATIVE_CRASH"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        else -> "EXIT_$reason"
    }

    /** "while on screen", from Android's importance number. */
    fun where(importance: Int): String? = when {
        importance <= 0 -> null
        importance <= RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "while on screen"
        importance <= RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "while working in the foreground"
        importance <= RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "while visible"
        importance < RunningAppProcessInfo.IMPORTANCE_CACHED -> "while working in the background"
        else -> "while in the background"
    }

    /** Remembered timestamps as stored in Trace's settings: "1765380000000,1765383600000". */
    fun encodeSeen(seen: Set<Long>): String = seen.sorted().joinToString(",")

    fun decodeSeen(text: String?): Set<Long>? = text?.split(',')?.mapNotNull { it.trim().toLongOrNull() }?.toSet()

    // ---- What Android saved about the dying process ----

    /**
     * The main thread's part of an ANR trace (Android's text dump of every thread): its state line and its
     * frames, at most [maxLines] lines. That is where Trace was stuck. Other threads are left out: they are long
     * and rarely matter. Lines are code names, memory addresses and library paths, never note text.
     */
    fun anrMainThread(trace: String, maxLines: Int = 60): List<String> {
        val lines = trace.lineSequence().toList()
        val start = lines.indexOfFirst { it.startsWith("\"main\"") }
        if (start < 0) return emptyList()
        val out = mutableListOf<String>()
        for (i in start until lines.size) {
            val line = lines[i]
            if (line.isBlank()) break
            if (out.size == maxLines) {
                out += "… more lines left out"
                break
            }
            out += line.trim().let { if (it.startsWith("native:")) shortenLibraryPath(it) else it }
        }
        return out
    }

    /** "/data/app/~~x==/app.trace.android.debug-y==/lib/arm64/libsherpa-onnx-jni.so" → "libsherpa-onnx-jni.so". */
    internal fun shortenLibraryPath(line: String): String = LIBRARY_PATH.replace(line) { it.groupValues[1] }

    private val LIBRARY_PATH = Regex("/\\S*/([^/\\s]+\\.(?:so|apk|oat|odex|vdex|jar))")
}

/**
 * Reads the few useful fields of a native crash report ("tombstone"), which Android hands over as protobuf
 * bytes (decision 455): the signal, the abort message (redacted) and the crashing thread's frames, as
 * "#00 libc.so (abort+164)". Enough to see whether sherpa-onnx or LiteRT-LM died, and in which function.
 *
 * A tiny reader for protobuf's wire format instead of a protobuf library (which would add a dependency for
 * one screen of code). Field numbers are from Android's tombstone.proto. Anything unexpected → null; the
 * entry is then written without frames.
 */
object Tombstone {

    data class Summary(val signal: String?, val abortMessage: String?, val thread: String?, val frames: List<String>)

    fun read(bytes: ByteArray, maxFrames: Int = 30): Summary? = try {
        parse(bytes, maxFrames)
    } catch (e: Exception) {
        null
    }

    private fun parse(bytes: ByteArray, maxFrames: Int): Summary {
        var tid = -1L
        var signal: String? = null
        var abort: String? = null
        val threads = mutableMapOf<Long, Pair<String?, List<String>>>()
        Wire(bytes, 0, bytes.size).forEach { field, wire ->
            when {
                field == 6 && wire is Value.Varint -> tid = wire.v
                field == 10 && wire is Value.Bytes -> signal = signalText(wire)
                field == 14 && wire is Value.Bytes -> abort = Redact.message(wire.text())
                field == 16 && wire is Value.Bytes -> {
                    var key = -1L
                    var thread: Pair<String?, List<String>>? = null
                    wire.message().forEach { f, w ->
                        if (f == 1 && w is Value.Varint) key = w.v
                        if (f == 2 && w is Value.Bytes) thread = threadOf(w, maxFrames)
                    }
                    thread?.let { threads[key] = it }
                }
            }
        }
        val crashed = threads[tid]
        return Summary(signal, abort, crashed?.first?.let(::cleanName), crashed?.second.orEmpty())
    }

    /** "SIGSEGV (SEGV_MAPERR)". */
    private fun signalText(b: Value.Bytes): String? {
        var name: String? = null
        var code: String? = null
        b.message().forEach { f, w ->
            if (f == 2 && w is Value.Bytes) name = cleanName(w.text())
            if (f == 4 && w is Value.Bytes) code = cleanName(w.text())
        }
        return when {
            name == null -> null
            code.isNullOrEmpty() -> name
            else -> "$name ($code)"
        }
    }

    private fun threadOf(b: Value.Bytes, maxFrames: Int): Pair<String?, List<String>> {
        var name: String? = null
        val frames = mutableListOf<String>()
        b.message().forEach { f, w ->
            if (f == 2 && w is Value.Bytes) name = w.text()
            if (f == 4 && w is Value.Bytes) {
                if (frames.size < maxFrames) frames += frameText(frames.size, w) else if (frames.size == maxFrames) frames += "… more frames left out"
            }
        }
        return name to frames
    }

    /** "#03 libsherpa-onnx-jni.so (Ort::Run+120)". */
    private fun frameText(index: Int, b: Value.Bytes): String {
        var function: String? = null
        var offset = 0L
        var file: String? = null
        var relPc = 0L
        b.message().forEach { f, w ->
            when {
                f == 1 && w is Value.Varint -> relPc = w.v
                f == 4 && w is Value.Bytes -> function = cleanName(w.text())
                f == 5 && w is Value.Varint -> offset = w.v
                f == 6 && w is Value.Bytes -> file = w.text().substringAfterLast('/')
            }
        }
        val where = if (function.isNullOrEmpty()) "pc %x".format(relPc) else "$function+$offset"
        return "#%02d %s (%s)".format(index, cleanName(file ?: "?"), where)
    }

    /** Symbol and library names only: letters, digits and the punctuation C++ names use; cut to 120 characters. */
    private fun cleanName(s: String): String = s.filter { it.isLetterOrDigit() || it in "_:.<>~,*&()[] -+" }.take(120)

    // ---- protobuf wire format: (field number << 3 | type) as a varint, then the value ----

    private sealed interface Value {
        class Varint(val v: Long) : Value
        class Bytes(private val data: ByteArray, private val from: Int, private val to: Int) : Value {
            fun text(): String = String(data, from, to - from, Charsets.UTF_8)
            fun message(): Wire = Wire(data, from, to)
        }
        data object Fixed : Value
    }

    private class Wire(private val data: ByteArray, private val from: Int, private val to: Int) {
        fun forEach(action: (field: Int, value: Value) -> Unit) {
            var pos = from
            fun varint(): Long {
                var result = 0L
                var shift = 0
                while (true) {
                    require(pos < to && shift < 64) { "bad varint" }
                    val b = data[pos++].toInt()
                    result = result or ((b and 0x7f).toLong() shl shift)
                    if (b and 0x80 == 0) return result
                    shift += 7
                }
            }
            while (pos < to) {
                val key = varint()
                val field = (key ushr 3).toInt()
                when ((key and 7).toInt()) {
                    0 -> action(field, Value.Varint(varint()))
                    1 -> { require(pos + 8 <= to) { "short" }; pos += 8; action(field, Value.Fixed) }
                    2 -> {
                        val len = varint()
                        require(len in 0..(to - pos).toLong()) { "bad length" }
                        val start = pos
                        pos += len.toInt()
                        action(field, Value.Bytes(data, start, pos))
                    }
                    5 -> { require(pos + 4 <= to) { "short" }; pos += 4; action(field, Value.Fixed) }
                    else -> throw IllegalArgumentException("unsupported wire type")
                }
            }
        }
    }
}
