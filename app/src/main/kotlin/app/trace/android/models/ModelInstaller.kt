package app.trace.android.models

import app.trace.speech.ModelFile
import app.trace.speech.ModelPack
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * A file the user picked in Android's file picker: its name, its size, and a
 * way to open it. `open` is a function (`() -> InputStream`) so nothing is
 * read until we actually copy it. The Android part (ModelsViewModel) builds
 * these from the picker's results; this file never touches Android, so it is
 * tested on the PC (ModelInstallerTest).
 */
class PickedFile(val name: String, val sizeBytes: Long, val open: () -> InputStream)

/** Refused import with a message meant for the user. */
class ModelImportException(message: String) : IOException(message)

/** What we can do with a set of picked files. */
data class ImportPlan(
    /** Models with every file found: these can be installed. Value = catalog file name -> picked file. */
    val complete: Map<ModelPack, Map<String, PickedFile>>,
    /** Models with some files found: the names still missing. */
    val incomplete: Map<ModelPack, List<String>>,
    /** Picked files with a model file's name but the wrong size (a half-copied file, or another model's file). */
    val wrongSize: List<String>,
)

/**
 * Installs speech models into `files/models/<folder>/` (the place the
 * `:speech` module reads them from), checking every byte on the way.
 * Design: DECISIONS.md #28.
 *
 * 1. Match picked files to the catalog by name AND exact size. The size alone
 *    tells apart same-named files of different models (speech-test/models has
 *    four `tokens.txt` files and two `encoder.int8.onnx`).
 * 2. Copy each file into a hidden staging folder, computing its SHA-256 while
 *    copying (one read, not two), and refuse it if the hash differs.
 * 3. Only when every file of the model is in and checked, swap the staging
 *    folder into place with a rename. A rename within one disk is a single step,
 *    so the engine never sees a half-copied model, and a failed import leaves
 *    the previous model untouched.
 */
class ModelInstaller(private val modelsRoot: File) {

    fun folderOf(pack: ModelPack) = File(modelsRoot, pack.folder)

    /** Installed = every file present with the expected size (cheap; the hash was checked at import). */
    fun isInstalled(pack: ModelPack): Boolean =
        pack.files.all { File(folderOf(pack), it.name).length() == it.sizeBytes }

    fun match(packs: List<ModelPack>, picked: List<PickedFile>): ImportPlan {
        val complete = mutableMapOf<ModelPack, Map<String, PickedFile>>()
        val incomplete = mutableMapOf<ModelPack, List<String>>()
        for (pack in packs) {
            // associateWith: builds a map from each catalog file to the picked file that fits it (or null).
            val found = pack.files.associateWith { wanted ->
                picked.firstOrNull { it.name == wanted.name && it.sizeBytes == wanted.sizeBytes }
            }
            val missing = found.filterValues { it == null }.keys.map { it.name }
            when {
                missing.isEmpty() -> complete[pack] = found.entries.associate { (file, pick) -> file.name to pick!! }
                missing.size < pack.files.size -> incomplete[pack] = missing
            }
        }
        val catalog = packs.flatMap { it.files }
        val wrongSize = picked
            .filter { pick -> catalog.any { it.name == pick.name } && catalog.none { it.name == pick.name && it.sizeBytes == pick.sizeBytes } }
            .map { it.name }
            .distinct()
            // A same-named file of another model (e.g. hinglish-apex/tokens.txt) is
            // only worth mentioning if the right one wasn't found too.
            .filter { name -> complete.values.none { name in it } }
        return ImportPlan(complete, incomplete, wrongSize)
    }

    /**
     * Copies [sources] (catalog file name -> picked file) into place as [pack].
     * [onProgress] gets the bytes copied so far, out of [ModelPack.totalBytes].
     * Throws [ModelImportException] (with a user-readable message) if anything
     * doesn't check out; the old model, if any, then stays as it was.
     *
     * `suspend` only so that it can stop early when the screen is closed
     * (ensureActive throws if the coroutine was cancelled).
     */
    suspend fun install(pack: ModelPack, sources: Map<String, PickedFile>, onProgress: (Long) -> Unit = {}) {
        modelsRoot.mkdirs()
        val needed = pack.totalBytes + 16L * 1024 * 1024 // a little headroom
        if (modelsRoot.usableSpace in 1 until needed) {
            throw ModelImportException("Not enough free space: ${pack.title} needs ${megabytes(needed)} MB.")
        }

        val staging = File(modelsRoot, ".importing-${pack.folder}")
        staging.deleteRecursively() // leftovers from an import that was cut off
        if (!staging.mkdirs()) throw IOException("Can't create $staging")
        try {
            var copiedBefore = 0L
            for (file in pack.files) {
                val source = sources[file.name] ?: throw ModelImportException("${file.name} is missing.")
                copyChecked(source, File(staging, file.name), file) { onProgress(copiedBefore + it) }
                copiedBefore += file.sizeBytes
            }
            swapIntoPlace(staging, folderOf(pack))
        } finally {
            staging.deleteRecursively() // nothing left after a successful swap; cleans up after a failure
        }
    }

    /** Undoes a swap that was cut off between its two renames (the app was killed exactly then). */
    fun recover(pack: ModelPack) {
        val target = folderOf(pack)
        val old = oldFolderOf(pack.folder)
        if (!target.exists() && old.exists()) old.renameTo(target)
    }

    private suspend fun copyChecked(source: PickedFile, target: File, expected: ModelFile, onProgress: (Long) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        val input = source.open()
        input.use {
            FileOutputStream(target).use { output ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    copied += n
                    if (copied > expected.sizeBytes) {
                        throw ModelImportException("${expected.name} is larger than expected: not the file Trace needs.")
                    }
                    digest.update(buffer, 0, n)
                    output.write(buffer, 0, n)
                    onProgress(copied)
                }
                output.fd.sync()
            }
        }
        if (copied != expected.sizeBytes) {
            throw ModelImportException("${expected.name} ended early (${copied} of ${expected.sizeBytes} bytes): the copy on the phone is incomplete.")
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != expected.sha256) {
            throw ModelImportException(
                "${expected.name} has the right size but different contents (SHA-256 $actual): " +
                    "a damaged copy or a different version of the model.",
            )
        }
    }

    private fun swapIntoPlace(staging: File, target: File) {
        val old = oldFolderOf(target.name)
        old.deleteRecursively()
        if (target.exists() && !target.renameTo(old)) throw IOException("Can't move the old ${target.name} aside")
        if (!staging.renameTo(target)) {
            old.renameTo(target) // put the old one back
            throw IOException("Can't move the new ${target.name} into place")
        }
        old.deleteRecursively()
    }

    private fun oldFolderOf(folder: String) = File(modelsRoot, ".old-$folder")

    companion object {
        fun megabytes(bytes: Long): Long = (bytes + 500_000) / 1_000_000
    }
}
