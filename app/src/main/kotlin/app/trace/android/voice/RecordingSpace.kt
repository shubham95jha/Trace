package app.trace.android.voice

import java.io.File

/**
 * Whether a recording fits on the phone, asked before it starts (decision 824). Without this, a full phone ended a
 * recording in the middle with an error.
 */
object RecordingSpace {
    /** Left free for the notes database, which has to save the recording's note afterwards. */
    const val RESERVE_BYTES = 50L * 1024 * 1024

    /** Less room than this isn't worth starting for. */
    const val SHORTEST_MS = 60_000L

    /** 16-bit mono at 16,000 samples a second: 32 bytes per millisecond, about 2 MB a minute. */
    private const val BYTES_PER_MS = Wav.SAMPLE_RATE * 2 / 1000

    const val MESSAGE = "Not enough free space to record. Make some room on the phone, then try again."

    /** The longest recording that fits in [freeBytes], at most [maxMs]; null when less than a minute does. */
    fun longestMs(freeBytes: Long, maxMs: Long): Long? =
        ((freeBytes - RESERVE_BYTES) / BYTES_PER_MS).takeIf { it >= SHORTEST_MS }?.coerceAtMost(maxMs)

    /** The same for a recording written to [file], whose folder must exist. */
    fun longestMs(file: File, maxMs: Long): Long? = longestMs(checkNotNull(file.parentFile).usableSpace, maxMs)
}
