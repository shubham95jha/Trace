package app.trace.android.voice

import android.util.Log
import app.trace.android.errors.ErrorLog
import java.io.File
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Turning a finished recording's ".part" file into the audio of a note (decision 802). */
object RecordingFile {

    /**
     * Renames [part] to [done], then runs [insert], which makes the note. If the note can't be saved (the phone's
     * storage is full), the file gets its ".part" name back, so the next start tries again. Left as [done] without
     * a note, the start-up clean-up would delete it as unused. Null when no note was made.
     */
    suspend fun <T : Any> keep(
        part: File,
        done: File,
        // Replaced in the unit tests, where Android's Log doesn't exist.
        log: (String, Exception?) -> Unit = { message, e ->
            Log.e("Trace", message, e)
            if (e != null) ErrorLog.caught(ErrorLog.Feature.RECORDING, e)
        },
        insert: suspend () -> T,
    ): T? {
        if (!part.renameTo(done)) {
            log("Couldn't rename $part", null)
            return null
        }
        return try {
            // Not cancellable: a note saved while this was being cancelled would lose its file to the rename back.
            withContext(NonCancellable) { insert() }
        } catch (e: Exception) {
            log("Couldn't save the note for ${done.name}; its recording is kept for the next start", e)
            done.renameTo(part)
            null
        }
    }
}
