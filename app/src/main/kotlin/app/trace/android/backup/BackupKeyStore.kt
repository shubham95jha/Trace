package app.trace.android.backup

import android.util.AtomicFile
import java.io.File
import java.io.IOException

/**
 * Keeps this phone's backup key block in app-private storage:
 * files/backup/key.bin. It holds the public key and the password-locked
 * private key, nothing usable without the password.
 *
 * AtomicFile (part of Android) writes a new version next to the old one and
 * swaps them in one step, so a crash mid-write never leaves half a key.
 */
internal class BackupKeyStore(directory: File) {

    private val file = AtomicFile(File(directory, "key.bin"))

    fun load(): BackupKeyBlock? =
        if (!file.baseFile.exists()) null else BackupKeyBlock.fromBytes(file.readFully())

    fun save(key: BackupKeyBlock) {
        file.baseFile.parentFile?.mkdirs()
        val out = file.startWrite()
        try {
            out.write(key.toBytes())
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }
}
