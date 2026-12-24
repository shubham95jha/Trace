package app.trace.speech

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.CRC32

/**
 * The finished 10-minute windows of a transcription that isn't done yet, in one [file], so an interrupted run goes on
 * after them instead of starting over (decision 860).
 *
 * [key] says what the windows were made from: the recording, its type and the models. A file with another key is
 * deleted, never mixed in.
 *
 * The file is a row of records: length, checksum, content. The first holds the key, each other one a window. A window
 * is only ever added at the end, so Trace being closed in the middle of writing can damage only the last record, and
 * [load] cuts that off. Numbers are stored bit for bit: the linking at the end must see exactly the same voiceprints.
 *
 * It holds words and voices. Whoever chooses [file] must keep it out of backups and exports, and [onProblem] gets
 * only errors about the file, never what's in it.
 */
internal class KeptWindows(
    private val file: File,
    private val key: String,
    private val onProblem: (Exception) -> Unit = {},
) {
    /** After a failed write the end of the file is unusable: keep nothing more in this run. */
    private var broken = false

    /** The windows kept so far, in order from the first. Empty when there are none, or they belong to something else. */
    fun load(): List<WindowResult> {
        if (!file.isFile) return emptyList()
        try {
            val results = ArrayList<WindowResult>()
            RandomAccessFile(file, "rw").use { raf ->
                val header = raf.nextRecord()
                if (header != null && header.contentEquals(headerBytes())) {
                    var good = raf.filePointer
                    while (true) {
                        val (window, result) = decode(raf.nextRecord() ?: break)
                        if (window != results.size) break
                        results += result
                        good = raf.filePointer
                    }
                    if (good < raf.length()) raf.setLength(good)
                    return results
                }
            }
        } catch (e: Exception) {
            onProblem(e)
        }
        file.delete()
        return emptyList()
    }

    /** Keeps one window. A full phone only means it isn't kept; the transcription goes on. */
    fun add(window: Int, result: WindowResult) {
        if (broken) return
        try {
            file.parentFile?.mkdirs()
            FileOutputStream(file, true).use { out ->
                if (file.length() == 0L) out.write(record(headerBytes()))
                out.write(record(encode(window, result)))
                out.fd.sync() // really on the storage, also if the phone switches off now
            }
        } catch (e: IOException) {
            broken = true
            onProblem(e)
        }
    }

    private fun headerBytes() = "trace-windows-1\n$key".toByteArray()

    /** The next whole, undamaged record, or null. */
    private fun RandomAccessFile.nextRecord(): ByteArray? {
        if (length() - filePointer < 8) return null
        val size = readInt()
        val crc = readInt()
        if (size < 0 || size > length() - filePointer) return null
        return ByteArray(size).also { readFully(it) }.takeIf { checksum(it) == crc }
    }

    private fun record(content: ByteArray): ByteArray = bytes {
        writeInt(content.size)
        writeInt(checksum(content))
        write(content)
    }

    private fun checksum(content: ByteArray): Int = CRC32().apply { update(content) }.value.toInt()

    private fun encode(window: Int, r: WindowResult): ByteArray = bytes {
        writeInt(window)
        writeInt(r.pieces.size)
        for (p in r.pieces) {
            writeDouble(p.start)
            writeDouble(p.end)
            writeBoolean(p.speaker != null)
            p.speaker?.let { speaker(it) }
            val text = p.text.toByteArray()
            writeInt(text.size)
            write(text)
            writeInt(p.scores?.size ?: -1)
            p.scores?.forEach { writeFloat(it) }
        }
        writeInt(r.prints.size)
        for ((who, print) in r.prints) {
            speaker(who)
            writeInt(print.size)
            print.forEach { writeFloat(it) }
        }
        writeInt(r.firstHeard.size)
        for ((who, at) in r.firstHeard) {
            speaker(who)
            writeDouble(at)
        }
    }

    private fun decode(content: ByteArray): Pair<Int, WindowResult> = DataInputStream(ByteArrayInputStream(content)).run {
        val window = readInt()
        val pieces = List(readInt()) {
            val start = readDouble()
            val end = readDouble()
            val who = if (readBoolean()) speaker() else null
            val text = String(ByteArray(readInt()).also { readFully(it) })
            val scores = readInt()
            Piece(start, end, who, text, if (scores < 0) null else List(scores) { readFloat() })
        }
        val prints = linkedMapOf<WindowSpeaker, FloatArray>()
        repeat(readInt()) { prints[speaker()] = FloatArray(readInt()) { readFloat() } }
        val firstHeard = linkedMapOf<WindowSpeaker, Double>()
        repeat(readInt()) { firstHeard[speaker()] = readDouble() }
        window to WindowResult(pieces, prints, firstHeard)
    }

    private fun DataOutputStream.speaker(who: WindowSpeaker) {
        writeInt(who.window)
        writeInt(who.id)
    }

    private fun DataInputStream.speaker() = WindowSpeaker(readInt(), readInt())

    private fun bytes(write: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()
}
