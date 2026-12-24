package app.trace.android.conversation

import java.io.File

/**
 * Where the finished 10-minute parts of transcriptions that aren't done yet are kept (decision 860): one file per
 * conversation, named by its note's id, in Trace's private "no backup" storage. They hold words and voices, so they
 * live apart from the recordings: backups and exports take only files a note names, and never look here.
 */
internal class KeptTranscriptions(private val dir: File) {

    fun fileFor(noteId: Long) = File(dir, "$noteId$SUFFIX")

    /** The transcript is saved, or the conversation is gone. */
    fun delete(noteId: Long) {
        fileFor(noteId).delete()
    }

    /** Deletes what's left of conversations that [stillThere] says are gone (deleted from home, or without their recording). */
    suspend fun clean(stillThere: suspend (noteId: Long) -> Boolean) {
        for (file in dir.listFiles().orEmpty()) {
            val id = file.name.removeSuffix(SUFFIX).toLongOrNull()
            if (id == null || !stillThere(id)) file.delete()
        }
    }

    companion object {
        const val DIR = "transcribing"
        private const val SUFFIX = ".windows"
    }
}
