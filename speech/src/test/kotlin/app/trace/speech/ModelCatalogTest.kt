package app.trace.speech

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The import screen installs what ModelCatalog lists; the engine loads what SpeechModels lists. They must agree. */
class ModelCatalogTest {

    @Test
    fun catalogInstallsExactlyTheFilesNoteModeLoads() {
        val root = File("models-root")
        val models = SpeechModels(root)
        val installed = ModelCatalog.noteMode.flatMap { pack ->
            pack.files.map { File(File(root, pack.folder), it.name) }
        }
        assertEquals(models.missingForNoteMode().toSet(), installed.toSet()) // nothing exists under models-root
    }

    @Test
    fun hashesAreLowercaseSha256Hex() {
        for (file in ModelCatalog.noteMode.flatMap { it.files }) {
            assertTrue(file.name, file.sha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue(file.name, file.sizeBytes > 0)
        }
    }

    @Test
    fun fileNamesAreUniqueAcrossNoteModePacks() {
        // The importer matches picked files by name (and size); duplicates would be ambiguous.
        val names = ModelCatalog.noteMode.flatMap { pack -> pack.files.map { it.name } }
        assertEquals(names.size, names.toSet().size)
    }
}
