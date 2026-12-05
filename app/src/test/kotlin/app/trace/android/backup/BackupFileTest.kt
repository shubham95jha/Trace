package app.trace.android.backup

import app.trace.android.backup.BackupException.Reason
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The encrypted file format, on the PC's JVM (Java's crypto is the same API
 * Android implements). Runs with `./gradlew test`.
 */
class BackupFileTest {

    private val password = "correct horse battery staple".toCharArray()

    /** Encrypts [plain] into a complete backup file. */
    private fun encrypt(plain: ByteArray, key: BackupKeyBlock = KEY): ByteArray {
        val file = ByteArrayOutputStream()
        BackupFile.encrypt(file, key).use { it.write(plain) }
        return file.toByteArray()
    }

    private fun decrypt(file: ByteArray, pw: CharArray = password): ByteArray =
        BackupFile.decrypt(ByteArrayInputStream(file), pw).use { it.readBytes() }

    /** Runs [block] and returns the BackupException reason it threw. */
    private fun reasonOf(block: () -> Unit): Reason {
        try {
            block()
        } catch (e: BackupException) {
            return e.reason
        }
        fail("Expected a BackupException")
        error("unreachable")
    }

    @Test
    fun roundTrip_smallMultiSegmentAndEmpty() {
        // Empty, tiny, exactly one segment, one segment + 1 byte, several segments.
        for (size in listOf(0, 1, BackupFile.SEGMENT_SIZE, BackupFile.SEGMENT_SIZE + 1, 3 * BackupFile.SEGMENT_SIZE + 123)) {
            val plain = Random(size).nextBytes(size)
            assertArrayEquals("size $size", plain, decrypt(encrypt(plain)))
        }
    }

    @Test
    fun roundTrip_withDefaultPasswordStrength() {
        val key = BackupKeyBlock.create(password) // 600,000 PBKDF2 rounds, as on the phone
        assertEquals(BackupKeyBlock.DEFAULT_ITERATIONS, key.iterations)
        val plain = "नमस्ते, Trace".toByteArray()
        assertArrayEquals(plain, decrypt(encrypt(plain, key)))
    }

    @Test
    fun ciphertextDoesNotContainThePlaintext() {
        val plain = "a very secret note about the meeting".toByteArray()
        val file = encrypt(plain)
        assertFalse(String(file, Charsets.ISO_8859_1).contains("secret"))
        // Two backups of the same data differ completely (fresh data key each time).
        assertFalse(encrypt(plain).contentEquals(file))
    }

    @Test
    fun wrongPassword_failsCleanly() {
        val file = encrypt("hello".toByteArray())
        assertEquals(Reason.WRONG_PASSWORD, reasonOf { decrypt(file, "correct horse battery stapler".toCharArray()) })
        assertEquals(Reason.WRONG_PASSWORD, reasonOf { decrypt(file, "".toCharArray()) })
    }

    @Test
    fun passwordIsUnicodeNormalized() {
        // "é" typed as one code point vs. "e" + combining accent: same password.
        val key = BackupKeyBlock.create("café au lait!".toCharArray(), BackupKeyBlock.MIN_ITERATIONS)
        val file = encrypt("x".toByteArray(), key)
        assertArrayEquals("x".toByteArray(), decrypt(file, "café au lait!".toCharArray()))
    }

    @Test
    fun tamperedPayload_isRejected() {
        val plain = Random(1).nextBytes(2 * BackupFile.SEGMENT_SIZE + 10)
        val file = encrypt(plain)
        // Flip one bit in each of a few places inside the encrypted segments.
        for (offset in listOf(headerEnd(file) + 5, file.size / 2, file.size - 1)) {
            val bad = file.copyOf()
            bad[offset] = (bad[offset].toInt() xor 1).toByte()
            assertEquals("offset $offset", Reason.DAMAGED, reasonOf { decrypt(bad) })
        }
    }

    @Test
    fun tamperedHeader_isRejected() {
        val file = encrypt("hello".toByteArray())
        // Changing any header byte after the marker and version must make the
        // file unusable (never decrypt to something else). Each try costs a
        // password derivation, so: every byte of the start and end of the
        // header (lengths, settings, wrapped data key's tail, segment size),
        // and every 23rd byte of the long key fields in between.
        val end = headerEnd(file)
        val offsets = (10 until 60) + (60 until end - 40 step 23) + (end - 40 until end)
        for (offset in offsets) {
            val bad = file.copyOf()
            bad[offset] = (bad[offset].toInt() xor 0x40).toByte()
            try {
                decrypt(bad)
                fail("Header byte $offset changed, yet the file decrypted")
            } catch (e: BackupException) {
                // Any reason is fine (DAMAGED, or WRONG_PASSWORD when the password part was hit).
            }
        }
    }

    @Test
    fun truncatedOrExtendedFile_isRejected() {
        val plain = Random(2).nextBytes(2 * BackupFile.SEGMENT_SIZE + 10)
        val file = encrypt(plain)
        val segment = BackupFile.SEGMENT_SIZE + 16
        // Cut off exactly the last segment: the file now ends on a segment that wasn't the last.
        assertEquals(Reason.DAMAGED, reasonOf { decrypt(file.copyOf(file.size - 26)) })
        assertEquals(Reason.DAMAGED, reasonOf { decrypt(file.copyOf(headerEnd(file) + segment)) })
        assertEquals(Reason.DAMAGED, reasonOf { decrypt(file.copyOf(file.size - 1)) })
        assertEquals(Reason.DAMAGED, reasonOf { decrypt(file + byteArrayOf(0)) })
        // Inside the header.
        assertEquals(Reason.DAMAGED, reasonOf { decrypt(file.copyOf(40)) })
    }

    @Test
    fun reorderedSegments_areRejected() {
        val plain = Random(3).nextBytes(3 * BackupFile.SEGMENT_SIZE)
        val file = encrypt(plain)
        val start = headerEnd(file)
        val segment = BackupFile.SEGMENT_SIZE + 16
        val swapped = file.copyOf()
        System.arraycopy(file, start, swapped, start + segment, segment)
        System.arraycopy(file, start + segment, swapped, start, segment)
        assertEquals(Reason.DAMAGED, reasonOf { decrypt(swapped) })
    }

    @Test
    fun formatVersion_isChecked() {
        val file = encrypt("hello".toByteArray())
        val newer = file.copyOf().also { it[8] = 0; it[9] = 2 } // version field = 2
        assertEquals(Reason.NEWER_FORMAT, reasonOf { decrypt(newer) })
        val zero = file.copyOf().also { it[8] = 0; it[9] = 0 }
        assertEquals(Reason.DAMAGED, reasonOf { decrypt(zero) })
    }

    @Test
    fun otherFiles_areNotBackups() {
        assertEquals(Reason.NOT_A_BACKUP, reasonOf { decrypt(ByteArray(0)) })
        assertEquals(Reason.NOT_A_BACKUP, reasonOf { decrypt("# Trace notes\n\nhello".toByteArray()) })
        assertEquals(Reason.NOT_A_BACKUP, reasonOf { decrypt("TRACE".toByteArray()) })
    }

    @Test
    fun keyBlock_survivesStorageAndOtherFilesKeyFails() {
        val restored = BackupKeyBlock.fromBytes(KEY.toBytes())
        assertTrue(restored.sameKeyAs(KEY))
        val file = encrypt("hi".toByteArray(), restored)
        assertArrayEquals("hi".toByteArray(), decrypt(file))

        // A file made with a different key: the right password for KEY is useless.
        val other = BackupKeyBlock.create("another password!".toCharArray(), BackupKeyBlock.MIN_ITERATIONS)
        assertFalse(other.sameKeyAs(KEY))
        assertEquals(Reason.WRONG_PASSWORD, reasonOf { decrypt(encrypt("hi".toByteArray(), other)) })
    }

    @Test
    fun implausibleIterationCount_isRejectedNotRun() {
        val file = encrypt("hello".toByteArray())
        // The iteration count sits right after the header length and the scheme byte.
        val bad = file.copyOf()
        ByteBuffer.wrap(bad, 15, 4).putInt(Int.MAX_VALUE)
        assertEquals(Reason.DAMAGED, reasonOf { decrypt(bad) })
    }

    /** Offset of the first encrypted segment: 8 marker + 2 version + 4 length + header. */
    private fun headerEnd(file: ByteArray): Int = 14 + ByteBuffer.wrap(file, 10, 4).int

    companion object {
        // RSA-4096 key generation takes a moment, so the tests share one key.
        // MIN_ITERATIONS keeps the password step fast in tests.
        private val KEY: BackupKeyBlock by lazy {
            BackupKeyBlock.create("correct horse battery staple".toCharArray(), BackupKeyBlock.MIN_ITERATIONS)
        }
    }
}
