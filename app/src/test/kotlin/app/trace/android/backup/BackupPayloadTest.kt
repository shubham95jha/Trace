package app.trace.android.backup

import app.trace.android.backup.BackupException.Reason
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** What goes inside the encryption: the zip with manifest and rows. */
class BackupPayloadTest {

    private val manifest = BackupManifest(
        createdAt = 1_764_900_000_000,
        appId = "app.trace.android.debug",
        appVersion = "0.1.0-dev",
        databaseVersion = 2,
        tableRows = mapOf("notes" to 3),
    )

    private val notes: List<Row> = listOf(
        mapOf("id" to 1L, "text" to "milk\neggs\natta", "createdAt" to 1_764_800_000_000, "type" to "TEXT", "editedAt" to null),
        mapOf("id" to 2L, "text" to "kal meeting hai — नमस्ते \"quoted\" 🙂", "createdAt" to 1_764_800_000_001, "type" to "TEXT", "editedAt" to 1_764_850_000_000),
        // A column today's Note doesn't have, as voice notes will add: carried along untouched.
        mapOf("id" to 3L, "text" to "", "createdAt" to 5L, "type" to "VOICE", "editedAt" to null, "durationSeconds" to 12.5),
    )

    private fun roundTrip(contents: BackupContents): BackupContents {
        val bytes = ByteArrayOutputStream().also { BackupPayload.write(it, contents) }.toByteArray()
        return BackupPayload.read(ByteArrayInputStream(bytes))
    }

    @Test
    fun roundTrip_keepsEveryColumnAndType() {
        val back = roundTrip(BackupContents(manifest, mapOf("notes" to notes)))
        assertEquals(manifest, back.manifest)
        assertEquals(notes, back.tables["notes"])
    }

    @Test
    fun roundTrip_blobs() {
        val bytes = byteArrayOf(0, 1, 2, -1, 127)
        val back = roundTrip(BackupContents(manifest, mapOf("t" to listOf(mapOf("b" to bytes)))))
        assertArrayEquals(bytes, back.tables["t"]!!.single()["b"] as ByteArray)
    }

    @Test
    fun throughEncryption_endToEnd() {
        val key = BackupKeyBlock.create("long enough password".toCharArray(), BackupKeyBlock.MIN_ITERATIONS)
        val file = ByteArrayOutputStream()
        BackupPayload.write(BackupFile.encrypt(file, key), BackupContents(manifest, mapOf("notes" to notes)))
        val back = BackupPayload.read(
            BackupFile.decrypt(ByteArrayInputStream(file.toByteArray()), "long enough password".toCharArray()),
        )
        assertEquals(notes, back.tables["notes"])
    }

    @Test
    fun newerPayloadVersion_isRefused() {
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use {
            it.putNextEntry(ZipEntry("manifest.json"))
            it.write("""{"payloadVersion": 2}""".toByteArray())
            it.closeEntry()
        }
        try {
            BackupPayload.read(ByteArrayInputStream(zip.toByteArray()))
            fail("Expected NEWER_FORMAT")
        } catch (e: BackupException) {
            assertEquals(Reason.NEWER_FORMAT, e.reason)
        }
    }

    @Test
    fun unknownEntries_areSkipped_missingManifest_isDamaged() {
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use {
            it.putNextEntry(ZipEntry("files/audio/1.m4a"))
            it.write(ByteArray(10))
            it.closeEntry()
        }
        try {
            BackupPayload.read(ByteArrayInputStream(zip.toByteArray()))
            fail("Expected DAMAGED")
        } catch (e: BackupException) {
            assertEquals(Reason.DAMAGED, e.reason)
        }
    }
}
