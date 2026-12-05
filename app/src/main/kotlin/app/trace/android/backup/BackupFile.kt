package app.trace.android.backup

import app.trace.android.backup.BackupException.Reason
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/**
 * The encrypted backup file (".tracebackup"). Byte layout, version 1:
 *
 *     "TRACEBAK"            8 bytes   marker: "this is a Trace backup"
 *     format version        2 bytes   = 1
 *     header length         4 bytes
 *     header:
 *       key block                     BackupKeyBlock: password settings, locked private key, public key
 *       data key wrap        1 byte   = 1 (RSA-OAEP with SHA-256)
 *       wrapped data key              the file's own random AES-256 key, locked with the public key
 *       segment size         4 bytes  plaintext bytes per segment (65,536)
 *     segments:                       the payload (a zip, see BackupPayload), cut into pieces
 *       each = AES-256-GCM(data key, nonce = segment number + "last?" flag,
 *                          extra checked data = SHA-256 of everything above)
 *
 * Why segments instead of encrypting the whole payload in one go: voice notes
 * will put hundreds of MB of audio in here. One GCM message must be held in
 * memory whole while decrypting (the check comes at the end). Segments of
 * 64 KB stream through in constant memory, and each one is checked before any
 * of its bytes are used. Numbering them in the nonce, and marking the last one,
 * means segments can't be reordered, dropped, or the file cut short without
 * the check failing. (This is the "STREAM" construction Google's Tink library
 * uses for its streaming AEAD.)
 *
 * Every number is big-endian, as Java's DataOutputStream writes them.
 */
object BackupFile {

    val MAGIC = "TRACEBAK".toByteArray(Charsets.US_ASCII)
    const val FORMAT_VERSION = 1
    const val SEGMENT_SIZE = 64 * 1024
    const val FILE_EXTENSION = "tracebackup"

    /** What every backup file is labelled as for Android's file picker. */
    const val MIME_TYPE = "application/octet-stream"

    private const val WRAP_RSA_OAEP_SHA256 = 1
    private const val TAG_BYTES = 16
    private const val MAX_HEADER = 256 * 1024

    /**
     * Starts a backup file on [out]: writes the header and returns a stream.
     * Everything written to that stream is encrypted; close() writes the last
     * segment and closes [out].
     */
    fun encrypt(out: OutputStream, key: BackupKeyBlock, random: SecureRandom = SecureRandom()): EncryptingStream {
        val dataKeyBytes = ByteArray(32).also(random::nextBytes)
        val dataKey = SecretKeySpec(dataKeyBytes, "AES")
        val wrapped = oaep().run {
            init(Cipher.ENCRYPT_MODE, key.publicKey, OAEP_PARAMS, random)
            doFinal(dataKeyBytes)
        }
        dataKeyBytes.fill(0)

        val header = ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { h ->
                key.write(h)
                h.writeByte(WRAP_RSA_OAEP_SHA256)
                h.writeBlock(wrapped)
                h.writeInt(SEGMENT_SIZE)
            }
        }.toByteArray()

        val prefix = ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { p ->
                p.write(MAGIC)
                p.writeShort(FORMAT_VERSION)
                p.writeInt(header.size)
                p.write(header)
            }
        }.toByteArray()
        out.write(prefix)
        return EncryptingStream(out, dataKey, sha256(prefix), SEGMENT_SIZE)
    }

    /** The parsed start of a backup file. Reading it needs no password. */
    class Header internal constructor(
        val formatVersion: Int,
        val key: BackupKeyBlock,
        private val wrappedDataKey: ByteArray,
        internal val segmentSize: Int,
        /** SHA-256 of the marker, version and header: checked with every segment. */
        internal val digest: ByteArray,
    ) {
        /** Unlocks this file's data key with the backup's private key. */
        fun dataKey(privateKey: PrivateKey): SecretKeySpec {
            val bytes = try {
                oaep().run {
                    init(Cipher.DECRYPT_MODE, privateKey, OAEP_PARAMS)
                    doFinal(wrappedDataKey)
                }
            } catch (e: GeneralSecurityException) {
                throw BackupException(Reason.DAMAGED, "Data key doesn't unwrap", e)
            }
            if (bytes.size != 32) throw BackupException(Reason.DAMAGED, "Data key has ${bytes.size} bytes")
            return SecretKeySpec(bytes, "AES")
        }
    }

    /**
     * Reads and checks the start of a backup file: marker, format version,
     * header. [input] is left at the first segment.
     */
    fun readHeader(input: InputStream): Header {
        val data = DataInputStream(input)
        try {
            val magic = ByteArray(MAGIC.size)
            val got = readUpTo(data, magic, 0, magic.size)
            if (got < magic.size || !magic.contentEquals(MAGIC)) {
                throw BackupException(Reason.NOT_A_BACKUP, "Not a Trace backup file")
            }
            val version = data.readUnsignedShort()
            if (version > FORMAT_VERSION) {
                throw BackupException(Reason.NEWER_FORMAT, "Backup format $version is newer than this app's $FORMAT_VERSION")
            }
            if (version < 1) throw BackupException(Reason.DAMAGED, "Format version $version")

            val headerSize = data.readInt()
            if (headerSize !in 1..MAX_HEADER) throw BackupException(Reason.DAMAGED, "Implausible header size $headerSize")
            val header = ByteArray(headerSize).also { data.readFully(it) }

            val prefix = ByteArrayOutputStream().also { bytes ->
                DataOutputStream(bytes).use { p ->
                    p.write(MAGIC)
                    p.writeShort(version)
                    p.writeInt(headerSize)
                    p.write(header)
                }
            }.toByteArray()

            val h = DataInputStream(header.inputStream())
            val key = BackupKeyBlock.read(h)
            val wrap = h.readUnsignedByte()
            if (wrap != WRAP_RSA_OAEP_SHA256) throw BackupException(Reason.DAMAGED, "Unknown key wrap $wrap")
            val wrapped = h.readBlock()
            val segmentSize = h.readInt()
            if (segmentSize !in 1024..(16 * 1024 * 1024)) {
                throw BackupException(Reason.DAMAGED, "Implausible segment size $segmentSize")
            }
            return Header(version, key, wrapped, segmentSize, sha256(prefix))
        } catch (e: EOFException) {
            throw BackupException(Reason.DAMAGED, "File ends inside the header", e)
        }
    }

    /**
     * The decrypted payload of a file whose header was just read from [input].
     * Each segment is checked before any of its bytes come out; a changed,
     * reordered or missing segment throws BackupException(DAMAGED) from read().
     */
    fun decryptingStream(input: InputStream, header: Header, dataKey: SecretKeySpec): InputStream =
        DecryptingStream(input, dataKey, header.digest, header.segmentSize)

    /** Convenience: header + password → payload stream. The slow step is the password. */
    fun decrypt(input: InputStream, password: CharArray): InputStream {
        val header = readHeader(input)
        val privateKey = header.key.unlock(password)
        return decryptingStream(input, header, header.dataKey(privateKey))
    }

    // RSA-OAEP with SHA-256 for both the hash and MGF1, spelled out in full.
    // The short name "OAEPWithSHA-256AndMGF1Padding" means SHA-1 for MGF1 on
    // desktop Java but SHA-256 on Android; explicit parameters mean the same
    // thing everywhere.
    private val OAEP_PARAMS = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)

    private fun oaep(): Cipher = Cipher.getInstance("RSA/ECB/OAEPPadding")

    /** Nonce for segment [index]: 8-byte number, 3 zero bytes, 1 = last segment. */
    internal fun nonce(index: Long, last: Boolean): ByteArray =
        ByteBuffer.allocate(12).putLong(index).put(byteArrayOf(0, 0, if (last) 1 else 0)).array()

    /** Reads until [len] bytes or the end of the stream; returns how many were read. */
    internal fun readUpTo(input: InputStream, buffer: ByteArray, offset: Int, len: Int): Int {
        var total = 0
        while (total < len) {
            val n = input.read(buffer, offset + total, len - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    /**
     * Collects plaintext into a segment-sized buffer and encrypts it piece by
     * piece. A full buffer is only written out once more data arrives, because
     * only then do we know it isn't the last segment.
     */
    class EncryptingStream internal constructor(
        private val out: OutputStream,
        private val dataKey: SecretKeySpec,
        private val aad: ByteArray,
        segmentSize: Int,
    ) : OutputStream() {
        private val buffer = ByteArray(segmentSize)
        private var filled = 0
        private var index = 0L
        private var closed = false

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            check(!closed) { "Stream closed" }
            var pos = off
            var left = len
            while (left > 0) {
                if (filled == buffer.size) flushSegment(last = false)
                val n = minOf(left, buffer.size - filled)
                System.arraycopy(b, pos, buffer, filled, n)
                filled += n
                pos += n
                left -= n
            }
        }

        private fun flushSegment(last: Boolean) {
            val cipher = aesGcm(Cipher.ENCRYPT_MODE, dataKey, nonce(index, last), aad)
            out.write(cipher.doFinal(buffer, 0, filled))
            index++
            filled = 0
        }

        /** Writes the final segment (possibly empty) and closes the file. */
        override fun close() {
            if (closed) return
            closed = true
            try {
                flushSegment(last = true)
                buffer.fill(0)
            } finally {
                out.close()
            }
        }

        /** The file's data key, kept so the caller can read the file back to verify it. */
        internal fun verificationKey(): SecretKeySpec = dataKey
    }

    /**
     * Reads one encrypted segment at a time, checks it, and hands out its
     * plaintext. A segment is the last one exactly when the file ends after
     * it; that fact is part of its nonce, so cutting the file short at a
     * segment boundary also fails the check.
     */
    private class DecryptingStream(
        private val input: InputStream,
        private val dataKey: SecretKeySpec,
        private val aad: ByteArray,
        segmentSize: Int,
    ) : InputStream() {
        private val sealed = ByteArray(segmentSize + TAG_BYTES)
        private var plain = ByteArray(0)
        private var pos = 0
        private var index = 0L
        private var finished = false
        private var lookahead = -1 // one byte read past a full segment to see if the file goes on

        override fun read(): Int {
            if (!fill()) return -1
            return plain[pos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!fill()) return -1
            val n = minOf(len, plain.size - pos)
            System.arraycopy(plain, pos, b, off, n)
            pos += n
            return n
        }

        /** Makes sure unread plaintext is available; false = end of the payload. */
        private fun fill(): Boolean {
            while (pos >= plain.size) {
                if (finished) return false
                readSegment()
            }
            return true
        }

        private fun readSegment() {
            var got = 0
            if (lookahead >= 0) {
                sealed[0] = lookahead.toByte()
                got = 1
                lookahead = -1
            }
            got += readUpTo(input, sealed, got, sealed.size - got)
            val last = if (got < sealed.size) {
                true
            } else {
                lookahead = input.read()
                lookahead < 0
            }
            if (got < TAG_BYTES) throw BackupException(Reason.DAMAGED, "File is cut short")
            plain = try {
                aesGcm(Cipher.DECRYPT_MODE, dataKey, nonce(index, last), aad).doFinal(sealed, 0, got)
            } catch (e: AEADBadTagException) {
                throw BackupException(Reason.DAMAGED, "Segment $index failed its check", e)
            } catch (e: GeneralSecurityException) {
                throw BackupException(Reason.DAMAGED, "Segment $index unusable", e)
            }
            pos = 0
            index++
            finished = last
        }

        override fun close() = input.close()
    }
}
