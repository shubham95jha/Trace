package app.trace.android.review

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * Lets the PC copy a few of Trace dev's files over USB (decision 827): `adb exec-out content read --uri
 * content://app.trace.android.debug.pcfiles/databases/trace.db`. The old way, `run-as`, only works on debuggable builds,
 * and those are slow.
 *
 * Read-only, only the files in [PcFiles], and only for a caller holding android.permission.DUMP (see the manifest):
 * `adb shell` has it, apps on the phone can't get it. Not in the real Trace: this folder is src/debug.
 */
class PcFilesProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val path = uri.path.orEmpty().removePrefix("/")
        if (mode != "r" || !PcFiles.mayRead(path)) throw FileNotFoundException("Not allowed: $path")
        return ParcelFileDescriptor.open(File(requireContext().dataDir, path), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    // Everything else a provider could do, this one doesn't.
    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
}
