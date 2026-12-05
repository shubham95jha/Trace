package app.trace.android.models

import app.trace.speech.ModelFile
import app.trace.speech.ModelPack
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ModelInstallerTest {
    private val root: File = Files.createTempDirectory("models-test").toFile()
    private val installer = ModelInstaller(root)

    // A small made-up model with real hashes of made-up contents.
    private val encoder = "encoder bytes".toByteArray()
    private val tokens = "a 1\nb 2\n".toByteArray()
    private val pack = ModelPack("tiny", "Tiny model", listOf(catalogEntry("encoder.onnx", encoder), catalogEntry("tokens.txt", tokens)))
    private val goodSources get() = mapOf("encoder.onnx" to picked("encoder.onnx", encoder), "tokens.txt" to picked("tokens.txt", tokens))

    @Test
    fun matchesByNameAndSizeAndIgnoresSameNamedFilesOfOtherModels() {
        val otherTokens = picked("tokens.txt", "another model's tokens, longer".toByteArray())
        val plan = installer.match(
            listOf(pack),
            listOf(otherTokens, picked("encoder.onnx", encoder), picked("tokens.txt", tokens), picked("notes.md", tokens)),
        )
        assertEquals(setOf(pack), plan.complete.keys)
        assertEquals(tokens.size.toLong(), plan.complete.getValue(pack).getValue("tokens.txt").sizeBytes)
        assertTrue(plan.wrongSize.isEmpty()) // the right tokens.txt was found too, so no complaint
    }

    @Test
    fun reportsMissingFilesAndWrongSizes() {
        val plan = installer.match(listOf(pack), listOf(picked("encoder.onnx", encoder), picked("tokens.txt", "cut".toByteArray())))
        assertTrue(plan.complete.isEmpty())
        assertEquals(listOf("tokens.txt"), plan.incomplete.getValue(pack))
        assertEquals(listOf("tokens.txt"), plan.wrongSize)
    }

    @Test
    fun installsCheckedFilesAndReportsProgress() = runBlocking {
        val progress = mutableListOf<Long>()
        installer.install(pack, goodSources) { progress += it }
        assertTrue(installer.isInstalled(pack))
        assertArrayEquals(tokens, File(root, "tiny/tokens.txt").readBytes())
        assertEquals(pack.totalBytes, progress.last())
        assertEquals(listOf("tiny"), root.list()!!.toList()) // no staging or old folders left behind
    }

    @Test
    fun reinstallingReplacesTheModel() = runBlocking {
        installer.install(pack, goodSources)
        installer.install(pack, goodSources)
        assertTrue(installer.isInstalled(pack))
        assertEquals(listOf("tiny"), root.list()!!.toList())
    }

    @Test
    fun aTamperedFileIsRefusedAndTheInstalledModelStays() = runBlocking {
        installer.install(pack, goodSources)
        val tampered = tokens.copyOf().also { it[0] = 'X'.code.toByte() } // same size, different contents
        try {
            installer.install(pack, goodSources + ("tokens.txt" to picked("tokens.txt", tampered)))
            fail("tampered file was accepted")
        } catch (e: ModelImportException) {
            assertTrue(e.message!!, e.message!!.contains("tokens.txt"))
        }
        assertArrayEquals(tokens, File(root, "tiny/tokens.txt").readBytes())
        assertEquals(listOf("tiny"), root.list()!!.toList())
    }

    @Test
    fun aFileThatEndsEarlyIsRefused() = runBlocking {
        // The picker reported the right size, but the stream delivers less.
        val short = PickedFile("tokens.txt", tokens.size.toLong()) { ByteArrayInputStream(tokens.copyOf(3)) }
        try {
            installer.install(pack, goodSources + ("tokens.txt" to short))
            fail("short file was accepted")
        } catch (e: ModelImportException) {
            assertTrue(e.message!!, e.message!!.contains("ended early"))
        }
        assertFalse(installer.isInstalled(pack))
    }

    @Test
    fun recoverPutsBackAModelCutOffMidSwap() {
        File(root, ".old-tiny").mkdirs()
        installer.recover(pack)
        assertTrue(File(root, "tiny").isDirectory)
    }

    private fun picked(name: String, bytes: ByteArray) = PickedFile(name, bytes.size.toLong()) { ByteArrayInputStream(bytes) }

    private fun catalogEntry(name: String, bytes: ByteArray) = ModelFile(
        name,
        bytes.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) },
    )
}
