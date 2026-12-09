package app.trace.android.errors

import java.io.File
import java.io.FileOutputStream

/**
 * The error log on disk (decision 453): two files in Trace's private storage, never more than about 1 MB
 * together. New lines go to `errors.jsonl`; when it would pass [maxBytes], it becomes `errors.1.jsonl` (the
 * one before is deleted) and a new `errors.jsonl` starts. So the newest ~512 KB to 1 MB of errors are always
 * kept and the log can never fill the phone.
 *
 * Every method locks the same object, so a crash being written on one thread and a caught failure on another
 * never mix their lines. Plain java.io: a JVM test checks rotation (LogFilesTest).
 */
class LogFiles(val dir: File, private val maxBytes: Long = MAX_BYTES) {

    val current = File(dir, CURRENT)
    val previous = File(dir, PREVIOUS)

    /** Adds one line (no newline inside it). */
    @Synchronized
    fun append(line: String) {
        val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
        if (!dir.isDirectory) dir.mkdirs()
        if (current.exists() && current.length() + bytes.size > maxBytes) {
            previous.delete()
            if (!current.renameTo(previous)) current.delete() // never let the file grow past the cap
        }
        FileOutputStream(current, true).use { it.write(bytes) }
    }

    /** Every line, oldest first. Unreadable files count as empty. */
    @Synchronized
    fun lines(): List<String> = listOf(previous, current).flatMap { file ->
        if (!file.isFile) emptyList() else runCatching { file.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
    }.filter { it.isNotBlank() }

    /** Every entry that can still be read, newest first. */
    fun entriesNewestFirst(): List<ErrorEntry> = lines().mapNotNull { ErrorEntry.fromJson(it) }.sortedByDescending { it.time }

    /** Both files together, in bytes. */
    @Synchronized
    fun sizeBytes(): Long = current.length() + previous.length()

    /** "Clear": deletes both files. */
    @Synchronized
    fun clear() {
        current.delete()
        previous.delete()
    }

    companion object {
        /** Each of the two files stops at 512 KB, so the log never passes about 1 MB. */
        const val MAX_BYTES = 512L * 1024
        const val CURRENT = "errors.jsonl"
        const val PREVIOUS = "errors.1.jsonl"
    }
}

/**
 * Keeps one failure that repeats over and over (a broken model fails at every search, every keystroke) from
 * filling the log and pushing out the morning's crash (decision 454). The first one is written; the same
 * failure again within [windowMs] is only counted; the next one after the window is written with that count
 * ("and 37 more times"). "The same" = same feature, same exception class, same top line of the stack.
 *
 * Crashes and Android's exit records never pass through here: each is written.
 */
class Throttle(private val windowMs: Long = WINDOW_MS) {
    private class Seen(var writtenAt: Long, var skipped: Int)

    private val seen = HashMap<String, Seen>()

    /** Null: skip this one. Otherwise write it, with this many repeats skipped since the last one written. */
    @Synchronized
    fun admit(key: String, now: Long): Int? {
        val s = seen[key]
        if (s == null) {
            if (seen.size > 200) seen.clear() // never grows without bound
            seen[key] = Seen(now, 0)
            return 0
        }
        if (now - s.writtenAt < windowMs && now >= s.writtenAt) {
            s.skipped++
            return null
        }
        val skipped = s.skipped
        s.writtenAt = now
        s.skipped = 0
        return skipped
    }

    @Synchronized
    fun clear() = seen.clear()

    companion object {
        const val WINDOW_MS = 10 * 60 * 1000L
    }
}
