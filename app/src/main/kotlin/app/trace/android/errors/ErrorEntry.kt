package app.trace.android.errors

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * One line of the error log (decisions 450-451): a crash, a failure Trace caught, or a time Android closed Trace.
 *
 * Every text field is either fixed text from Trace's own code ([what], [feature], [doing]), a code name (the
 * exception's class, stack frames, thread names), a number, or an error message after [Redact]. Nothing typed,
 * said or imported by you ever goes in, so the file can be shared or copied to the PC as it is.
 *
 * Stored as one JSON object per line ("JSON Lines"): a line cut short by a crash is simply skipped when reading.
 */
data class ErrorEntry(
    /** When it happened, milliseconds since 1970 (UTC). */
    val time: Long,
    val kind: Kind,
    /** Which part of Trace: a [Feature] name, or for Android closing Trace, its reason ("LOW_MEMORY"). */
    val feature: String,
    /** The plain-English line the Error log screen shows ("Transcription failed"). */
    val what: String,
    val device: DeviceInfo,
    /** Free and total memory then, and Trace's own use; for [Kind.EXIT] the memory Trace used when it was closed. */
    val memory: MemoryInfo,
    /** What Trace was busy with in the background then ("summarizing a conversation"), if anything. */
    val doing: String? = null,
    /** The thread a crash happened on ("main", "DefaultDispatcher-worker-3"). */
    val thread: String? = null,
    /** For crashes: the part of Trace's code at the top of the stack ("conversation", "ask", "speech"). */
    val area: String? = null,
    /** The exception's class and its redacted message ("java.io.IOException: open failed: ENOENT (…)"). */
    val error: String? = null,
    /** The stack, Java's layout: "at …" lines, then "Caused by: …" and its own lines. */
    val stack: List<String> = emptyList(),
    /** The same failure happened this many more times in the ten minutes before, without being written. */
    val repeats: Int = 0,
    /** Details Android keeps about why Trace was closed (only for [Kind.EXIT]). */
    val exit: ExitDetails? = null,
) {
    enum class Kind { CRASH, CAUGHT, EXIT }

    /** App and phone, the same for every line written by one install of Trace. */
    data class DeviceInfo(
        /** "0.1.0-dev (1)". */
        val app: String,
        /** "dev" (Trace dev) or "release" (Trace). */
        val build: String,
        /** "16 (API 36)". */
        val android: String,
    )

    /** In megabytes; 0 when unknown. */
    data class MemoryInfo(
        val freeMb: Long = 0,
        val totalMb: Long = 0,
        val low: Boolean = false,
        /** Trace's Java/Kotlin objects. */
        val javaHeapMb: Long = 0,
        /** Memory taken by native code: the speech and AI models live here. */
        val nativeHeapMb: Long = 0,
        /** For exits: Trace's whole memory when Android closed it (PSS and RSS). */
        val pssMb: Long = 0,
        val rssMb: Long = 0,
    )

    data class ExitDetails(
        /** Android's ApplicationExitInfo reason number (REASON_LOW_MEMORY = 3, …). */
        val reason: Int,
        /** How visible Trace was: 100 on screen, 125 working in the foreground, 400+ in the background. */
        val importance: Int,
        /** The exit status or signal number. */
        val status: Int,
        /** Android's own short description, redacted. */
        val description: String? = null,
    )

    fun toJson(): JSONObject {
        val o = JSONObject()
            .put("v", 1)
            .put("t", time)
            .put("kind", kind.name)
            .put("feature", feature)
            .put("what", what)
            .put("app", device.app)
            .put("build", device.build)
            .put("android", device.android)
        val m = JSONObject()
        if (memory.freeMb > 0) m.put("freeMb", memory.freeMb).put("totalMb", memory.totalMb).put("low", memory.low)
        if (memory.javaHeapMb > 0) m.put("javaHeapMb", memory.javaHeapMb)
        if (memory.nativeHeapMb > 0) m.put("nativeHeapMb", memory.nativeHeapMb)
        if (memory.pssMb > 0) m.put("pssMb", memory.pssMb)
        if (memory.rssMb > 0) m.put("rssMb", memory.rssMb)
        o.put("mem", m)
        doing?.let { o.put("doing", it) }
        thread?.let { o.put("thread", it) }
        area?.let { o.put("area", it) }
        error?.let { o.put("error", it) }
        if (stack.isNotEmpty()) o.put("stack", JSONArray(stack))
        if (repeats > 0) o.put("repeats", repeats)
        exit?.let {
            val e = JSONObject().put("reason", it.reason).put("importance", it.importance).put("status", it.status)
            it.description?.let { d -> e.put("description", d) }
            o.put("exit", e)
        }
        return o
    }

    /** Readable text for sharing and for the PC: a heading line, the details, then the stack. */
    fun toText(zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        append(TEXT_TIME.withZone(zone).format(Instant.ofEpochMilli(time))).append("  ").append(what)
        if (repeats > 0) append("  (and ").append(repeats).append(" more times in the 10 minutes before)")
        append('\n')
        append("  ").append(kind.name.lowercase()).append(" · ").append(feature)
        area?.let { append(" · code: ").append(it) }
        doing?.let { append(" · busy: ").append(it) }
        thread?.let { append(" · thread: ").append(it) }
        append('\n')
        append("  Trace ").append(device.app).append(" (").append(device.build).append(") · Android ").append(device.android)
        append(" · ").append(memoryText()).append('\n')
        exit?.let {
            append("  exit: reason ").append(it.reason).append(", importance ").append(it.importance)
            append(", status ").append(it.status)
            it.description?.let { d -> append(", \"").append(d).append('"') }
            append('\n')
        }
        error?.let { append("  ").append(it).append('\n') }
        for (line in stack) append("    ").append(line).append('\n')
    }

    /** "3.1 GB free of 11.6 GB · Trace: Java 45 MB, native 1.2 GB". */
    fun memoryText(): String {
        val parts = mutableListOf<String>()
        if (memory.totalMb > 0) parts += "${mb(memory.freeMb)} free of ${mb(memory.totalMb)}" + if (memory.low) " (low)" else ""
        val own = mutableListOf<String>()
        if (memory.javaHeapMb > 0) own += "Java ${mb(memory.javaHeapMb)}"
        if (memory.nativeHeapMb > 0) own += "native ${mb(memory.nativeHeapMb)}"
        if (memory.pssMb > 0) own += "used ${mb(memory.pssMb)}"
        if (own.isNotEmpty()) parts += "Trace: " + own.joinToString(", ")
        return parts.joinToString(" · ").ifEmpty { "memory unknown" }
    }

    companion object {
        /** The oldest format version this code reads. */
        private const val VERSION = 1

        private val TEXT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH)

        /** One line of the log file, or null if it is damaged or from a newer Trace. */
        fun fromJson(line: String): ErrorEntry? = try {
            val o = JSONObject(line)
            if (o.optInt("v", 0) != VERSION) {
                null
            } else {
                val m = o.optJSONObject("mem") ?: JSONObject()
                val stack = o.optJSONArray("stack")
                val exit = o.optJSONObject("exit")
                ErrorEntry(
                    time = o.getLong("t"),
                    kind = Kind.valueOf(o.getString("kind")),
                    feature = o.getString("feature"),
                    what = o.getString("what"),
                    device = DeviceInfo(o.optString("app"), o.optString("build"), o.optString("android")),
                    memory = MemoryInfo(
                        freeMb = m.optLong("freeMb"),
                        totalMb = m.optLong("totalMb"),
                        low = m.optBoolean("low"),
                        javaHeapMb = m.optLong("javaHeapMb"),
                        nativeHeapMb = m.optLong("nativeHeapMb"),
                        pssMb = m.optLong("pssMb"),
                        rssMb = m.optLong("rssMb"),
                    ),
                    doing = o.optStringOrNull("doing"),
                    thread = o.optStringOrNull("thread"),
                    area = o.optStringOrNull("area"),
                    error = o.optStringOrNull("error"),
                    stack = if (stack == null) emptyList() else List(stack.length()) { stack.getString(it) },
                    repeats = o.optInt("repeats"),
                    exit = exit?.let {
                        ExitDetails(it.getInt("reason"), it.optInt("importance"), it.optInt("status"), it.optStringOrNull("description"))
                    },
                )
            }
        } catch (e: Exception) {
            null // a line cut short by a crash, or garbage: skip it
        }

        private fun JSONObject.optStringOrNull(key: String): String? = if (has(key) && !isNull(key)) getString(key) else null

        /** Megabytes as people read them: "870 MB", "3.1 GB". */
        fun mb(value: Long): String = if (value < 1024) "$value MB" else String.format(Locale.ENGLISH, "%.1f GB", value / 1024.0)
    }
}

/**
 * The exception's first line and stack, in Java's own layout, with every message passed through [Redact].
 * Capped so one entry stays a few KB: the top exception keeps [maxFrames] frames, each cause [maxCauseFrames],
 * and at most [maxCauses] causes are followed (a loop of causes is cut too).
 */
object StackText {
    const val MAX_FRAMES = 40
    const val MAX_CAUSE_FRAMES = 15
    const val MAX_CAUSES = 4

    /** "java.io.IOException: open failed: ENOENT (No such file or directory)". */
    fun headline(t: Throwable): String {
        val message = Redact.message(t.message)
        return if (message.isNullOrEmpty()) t.javaClass.name else "${t.javaClass.name}: $message"
    }

    fun lines(t: Throwable, maxFrames: Int = MAX_FRAMES, maxCauseFrames: Int = MAX_CAUSE_FRAMES, maxCauses: Int = MAX_CAUSES): List<String> {
        val out = mutableListOf<String>()
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        seen += t
        appendFrames(out, t.stackTrace, null, maxFrames)
        var enclosing = t.stackTrace
        var cause = t.cause
        var causes = 0
        while (cause != null && cause !in seen) {
            if (causes == maxCauses) {
                out += "Caused by: … (more causes left out)"
                break
            }
            seen += cause
            out += "Caused by: " + headline(cause)
            appendFrames(out, cause.stackTrace, enclosing, maxCauseFrames)
            enclosing = cause.stackTrace
            cause = cause.cause
            causes++
        }
        return out
    }

    /** Java's "... 12 more": frames a cause shares with the exception around it are not repeated. */
    private fun appendFrames(out: MutableList<String>, frames: Array<StackTraceElement>, enclosing: Array<StackTraceElement>?, max: Int) {
        var unique = frames.size
        if (enclosing != null) {
            var i = frames.size - 1
            var j = enclosing.size - 1
            while (i >= 0 && j >= 0 && frames[i] == enclosing[j]) {
                i--
                j--
            }
            unique = i + 1
        }
        val shown = minOf(unique, max)
        for (k in 0 until shown) out += "at " + frames[k]
        val hidden = frames.size - shown
        if (hidden > 0) out += "… $hidden more"
    }

    /**
     * The part of Trace's code nearest the top of the stack: "conversation" for
     * app.trace.android.conversation.Conversations, "speech" for app.trace.speech.*, "ai" for app.trace.ai.*.
     * Null if no Trace code is on the stack (a crash inside Android or a library alone).
     */
    fun area(t: Throwable): String? {
        var current: Throwable? = t
        var depth = 0
        while (current != null && depth < 5) {
            for (frame in current.stackTrace) {
                val cls = frame.className
                if (!cls.startsWith("app.trace.")) continue
                val parts = cls.removePrefix("app.trace.").split('.')
                return when {
                    parts.first() == "android" && parts.size > 2 -> parts[1]
                    parts.first() == "android" -> "app"
                    else -> parts.first()
                }
            }
            current = current.cause
            depth++
        }
        return null
    }
}
