package app.trace.speech

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The import screen installs what ModelCatalog lists; the engine loads what SpeechModels lists. They must agree. */
class ModelCatalogTest {

    private val root = File("models-root") // nothing exists under it, so "missing" = everything
    private val models = SpeechModels(root)

    private fun installed(packs: List<ModelPack>) =
        packs.flatMap { pack -> pack.files.map { File(File(root, pack.folder), it.name) } }.toSet()

    @Test
    fun catalogInstallsExactlyTheFilesNoteModeLoads() {
        assertEquals(models.missingForNoteMode().toSet(), installed(ModelCatalog.noteMode))
    }

    @Test
    fun catalogInstallsExactlyTheFilesConversationModeLoads() {
        assertEquals(models.missingForConversationMode().toSet(), installed(ModelCatalog.conversationMode))
        assertTrue(installed(ModelCatalog.conversationMode).containsAll(models.missingForEnrollment()))
    }

    @Test
    fun hashesAreLowercaseSha256Hex() {
        for (file in ModelCatalog.all.flatMap { it.files }) {
            assertTrue(file.name, file.sha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue(file.name, file.sizeBytes > 0)
        }
    }

    @Test
    fun filesAreUniqueByNameAndSize() {
        // The importer matches picked files by name AND size. Two tokens.txt files
        // (Swift and IndicConformer) are fine because their sizes differ.
        val keys = ModelCatalog.all.flatMap { pack -> pack.files.map { it.name to it.sizeBytes } }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(ModelCatalog.all.size, ModelCatalog.all.map { it.folder }.toSet().size)
    }
}
