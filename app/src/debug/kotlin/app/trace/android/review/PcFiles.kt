package app.trace.android.review

/** Which of Trace dev's private files the PC may read over USB (decision 827). Pure, so a PC test checks it. */
object PcFiles {
    private val ALLOWED = listOf(
        Regex("""databases/(trace|inbox|vectors)\.db(-wal|-shm)?"""), // the backup before every install
        Regex("""files/voice/[A-Za-z0-9._-]+\.wav"""), // a conversation's sound, for measuring transcripts
        Regex("""no_backup/error-log/errors(\.1)?\.jsonl"""),
        Regex("""no_backup/feedback/feedback\.jsonl"""),
    )

    /** [path] is relative to the app's data folder. No "..", no other folder: only exactly these names. */
    fun mayRead(path: String): Boolean = ALLOWED.any { it.matches(path) }
}
