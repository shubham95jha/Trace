package app.trace.android.backup

import java.io.IOException

/**
 * Why a backup file couldn't be read. One exception type with a [reason]
 * instead of five exception classes: the screen only needs to pick a message.
 *
 * It extends IOException because it is thrown from inside stream reads
 * (the decrypting stream, the zip reader): callers that already handle
 * "the file couldn't be read" handle this too.
 */
class BackupException(
    val reason: Reason,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause) {

    enum class Reason {
        /** Doesn't start with Trace's marker: some other file was picked. */
        NOT_A_BACKUP,

        /** Made by a newer Trace whose file format this app doesn't know yet. */
        NEWER_FORMAT,

        /** The password doesn't open it (or the password part of the file was changed). */
        WRONG_PASSWORD,

        /** Changed, cut short or corrupted after it was written. Nothing in it is trusted. */
        DAMAGED,

        /** Made by a newer Trace whose database has columns or tables this app doesn't know. */
        NEWER_DATABASE,
    }
}
