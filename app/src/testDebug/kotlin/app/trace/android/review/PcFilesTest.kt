package app.trace.android.review

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 827: the PC can read these files of Trace dev, and nothing else. */
class PcFilesTest {
    @Test
    fun `the files the scripts copy`() {
        listOf(
            "databases/trace.db", "databases/trace.db-wal", "databases/inbox.db-shm", "databases/vectors.db",
            "files/voice/conv-1733393712000.wav", "no_backup/error-log/errors.jsonl", "no_backup/error-log/errors.1.jsonl",
            "no_backup/feedback/feedback.jsonl",
        ).forEach { assertTrue(it, PcFiles.mayRead(it)) }
    }

    @Test
    fun `nothing else, and no way around`() {
        listOf(
            "", "databases", "shared_prefs/lock.xml", "files/speaker/me.bin", "files/screenshots/a.webp", "files/backup/key",
            "databases/../shared_prefs/lock.xml", "files/voice/../../databases/trace.db", "files/voice/a/b.wav",
            "/databases/trace.db", "databases/trace.db\n", "databases/trace.dbx",
        ).forEach { assertFalse(it, PcFiles.mayRead(it)) }
    }
}
