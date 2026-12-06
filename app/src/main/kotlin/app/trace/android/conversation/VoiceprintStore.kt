package app.trace.android.conversation

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Your enrolled voiceprint ("this is my voice"), kept in the app's private
 * storage as `files/speaker/me.voiceprint`. DECISIONS.md #62.
 *
 * Format: "TVP1", the number count (Int), then the numbers (Float),
 * little-endian. 512 numbers = 2 KB. It describes how your voice sounds to
 * one specific model (CAM++); it can't be turned back into audio.
 *
 * Not in backups on purpose: re-enrolling takes 15 seconds, and a voiceprint is
 * only valid for the model version that made it.
 *
 * Pure Kotlin (VoiceprintStoreTest).
 */
class VoiceprintStore(private val dir: File) {

    private val file get() = File(dir, "me.voiceprint")

    fun exists(): Boolean = file.isFile

    fun load(): FloatArray? = if (!file.isFile) null else try {
        decode(file.readBytes())
    } catch (e: IOException) {
        null
    }

    /** Saves with a rename, so a crash mid-write never leaves half a voiceprint. */
    fun save(voiceprint: FloatArray) {
        dir.mkdirs()
        val tmp = File(dir, "me.voiceprint.tmp")
        tmp.writeBytes(encode(voiceprint))
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw IOException("Couldn't save the voiceprint")
        }
    }

    fun delete() {
        file.delete()
    }

    companion object {
        private val MAGIC = "TVP1".toByteArray(Charsets.US_ASCII)

        fun encode(v: FloatArray): ByteArray =
            ByteBuffer.allocate(8 + 4 * v.size).order(ByteOrder.LITTLE_ENDIAN).apply {
                put(MAGIC)
                putInt(v.size)
                v.forEach { putFloat(it) }
            }.array()

        fun decode(bytes: ByteArray): FloatArray {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (bytes.size < 8 || !bytes.copyOfRange(0, 4).contentEquals(MAGIC)) throw IOException("Not a voiceprint file")
            b.position(4)
            val n = b.int
            if (n <= 0 || n > 4096 || bytes.size != 8 + 4 * n) throw IOException("Damaged voiceprint file")
            return FloatArray(n) { b.float }
        }
    }
}
