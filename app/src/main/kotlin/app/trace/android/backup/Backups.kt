package app.trace.android.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.trace.android.TraceApplication
import kotlinx.coroutines.launch
import app.trace.android.backup.BackupException.Reason
import app.trace.android.data.TraceDatabase
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Everything the app does with backups, in one place: the backup key, writing
 * a backup, reading one, and restoring from it. The screen (BackupViewModel)
 * and the nightly job (NightlyBackupWorker) both go through this class.
 *
 * A backup holds every note (all columns), every conversation's segments,
 * every voice note's and conversation's recording, every screenshot note's image and every image attached
 * to a text note (several per note since database version 14, decision 627).
 *
 * Obtained with Backups.get(context); there is one per app process.
 */
class Backups private constructor(
    private val context: Context,
    private val database: TraceDatabase,
    /** Where voice notes' recordings live (files/voice/); notes.audioFile holds a name in it. */
    private val voiceDir: File,
    /** Where screenshot notes' images live (files/screenshots/); notes.imageFile holds a name in it. */
    private val imagesDir: File,
    /** Called after a restore brought back recordings: transcribes any voice note still waiting. */
    private val onRecordingsRestored: () -> Unit,
) {
    private val keyStore = BackupKeyStore(File(context.filesDir, "backup"))

    // Recordings of the backup being restored wait here between "open" and
    // "confirm". Same disk as files/voice/, so moving them in is a quick rename.
    private val stagingDir = File(context.filesDir, "backup/restore-staging")
    // Screenshot images of that backup, likewise (same disk as files/screenshots/).
    private val stagingImagesDir = File(context.filesDir, "backup/restore-staging-images")

    // One backup or restore at a time: a nightly backup and a "Back up now"
    // tapped at 3 a.m. must not both write, and a restore must not run while
    // a backup reads the table. A coroutine Mutex waits without blocking a thread.
    private val busy = Mutex()

    /** The tables a backup holds. Each new table that holds your data must be added here (and to restore). */
    private val tables = listOf(NOTES, SEGMENTS, FIXES, CORRECTION_EVENTS, PEOPLE, SPEAKERS, BOOKMARKS, NOTE_IMAGES, TASKS)

    /** This phone's backup key, or null if no backup password has been set yet. */
    suspend fun currentKey(): BackupKeyBlock? = withContext(Dispatchers.IO) { keyStore.load() }

    /**
     * Makes a new backup key locked with [password] and makes it this phone's
     * key. Earlier backups keep their old password. Takes a few seconds.
     */
    suspend fun createKey(password: CharArray): BackupKeyBlock = withContext(Dispatchers.Default) {
        BackupKeyBlock.create(password).also { keyStore.save(it) }
    }

    // -----------------------------------------------------------------------
    // Backing up
    // -----------------------------------------------------------------------

    data class BackupResult(val notes: Int, val recordings: Int, val bytes: Long, val images: Int = 0)

    /**
     * Writes a complete backup into [uri] (a file the user picked, or one the
     * nightly job created), then reads the whole file back and decrypts it to
     * prove it's readable. Needs a backup key, never the password.
     */
    suspend fun backUpTo(uri: Uri): BackupResult = busy.withLock {
        withContext(Dispatchers.IO) {
            val key = keyStore.load() ?: throw IllegalStateException("No backup password set")
            val snapshot = snapshot()
            val recordings = recordingsOf(snapshot)
            val images = imagesOf(snapshot)
            val files = recordings + images
            val contents = snapshot.copy(manifest = snapshot.manifest.copy(fileCount = files.size))
            try {
                // "wt" = write + truncate, so an existing file is replaced whole.
                val counting = CountingOutputStream(
                    context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Can't write $uri"),
                )
                val encrypting = BackupFile.encrypt(counting, key)
                val dataKey = encrypting.verificationKey()
                // Closes the streams: the file is complete.
                BackupPayload.write(encrypting, contents, files)

                // Reading back decrypts and checks every segment, recordings included.
                val readBack = context.contentResolver.openInputStream(uri)?.buffered()?.use { verify(it, dataKey) }
                    ?: throw IOException("Can't read back $uri")
                if (readBack.manifest.tableRows != contents.manifest.tableRows || readBack.files.size != files.size) {
                    throw IOException("Backup read back with ${readBack.manifest.tableRows} and ${readBack.files.size} files")
                }
                BackupResult(contents.tables[NOTES].orEmpty().size, recordings.size, counting.count, images.size)
            } catch (e: Exception) {
                // Don't leave a half-written file that looks like a backup.
                try {
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                } catch (cleanup: Exception) {
                    e.addSuppressed(cleanup) // keep the original error; note this one with it
                }
                throw e
            }
        }
    }

    /** A consistent copy of every backed-up table, plus the manifest. */
    private fun snapshot(): BackupContents {
        val db = database.openHelper.writableDatabase
        val access = TableAccess(db)
        // In one transaction, so a note saved meanwhile can't half-appear.
        return database.runInTransaction<BackupContents> {
            // A table this database doesn't have can't be read (never happens: Room created them all).
            val data = tables.filter { access.hasTable(it) }.associateWith { access.readAll(it, orderBy = "rowid") }
            BackupContents(
                manifest = BackupManifest(
                    createdAt = System.currentTimeMillis(),
                    appId = context.packageName,
                    appVersion = appVersion(),
                    databaseVersion = db.version,
                    tableRows = data.mapValues { it.value.size },
                ),
                tables = data,
            )
        }
    }

    /**
     * The recording of every voice note in [contents], streamed into the backup
     * as "voice/<name>" when it's written. A note whose file is already missing
     * on this phone is backed up without audio.
     */
    private fun recordingsOf(contents: BackupContents): List<PayloadFile> =
        contents.tables[NOTES].orEmpty()
            .mapNotNull { it[AUDIO_FILE] as? String }
            .distinct()
            .filter { BackupPayload.isSafePath("$VOICE/$it") && File(voiceDir, it).isFile }
            .map { name -> PayloadFile("$VOICE/$name") { File(voiceDir, name).inputStream() } }

    /**
     * Every screenshot note's image (database version 5) and every attached image (version 14), as
     * "images/<name>". Missing files are skipped.
     */
    private fun imagesOf(contents: BackupContents): List<PayloadFile> =
        imageFileNames(contents.tables)
            .filter { BackupPayload.isSafePath("$IMAGES/$it") && File(imagesDir, it).isFile }
            .map { name -> PayloadFile("$IMAGES/$name") { File(imagesDir, name).inputStream() } }

    private fun verify(input: InputStream, dataKey: SecretKeySpec): BackupContents {
        val header = BackupFile.readHeader(input)
        // The default file handler skips each file's bytes, which still decrypts and checks them.
        return BackupPayload.read(BackupFile.decryptingStream(input, header, dataKey))
    }

    // -----------------------------------------------------------------------
    // Restoring
    // -----------------------------------------------------------------------

    /**
     * A decrypted, checked backup: notes in memory, recordings unpacked in the
     * staging folder, until you confirm the restore (or [discard] it).
     */
    class OpenedBackup internal constructor(
        val contents: BackupContents,
        val key: BackupKeyBlock,
        /** Names of the recordings waiting in the staging folder. */
        internal val stagedRecordings: Set<String>,
        /** Names of the screenshot images waiting in their staging folder. */
        internal val stagedImages: Set<String> = emptySet(),
    )

    /**
     * Reads, decrypts and checks the backup in [uri]. Recordings are unpacked
     * into a staging folder on the way; nothing else is touched until restore().
     * @throws BackupException with the reason it can't be used.
     */
    suspend fun open(uri: Uri, password: CharArray): OpenedBackup = busy.withLock {
        withContext(Dispatchers.IO) { openLocked(uri, password) }
    }

    private fun openLocked(uri: Uri, password: CharArray): OpenedBackup {
        val input = try {
            context.contentResolver.openInputStream(uri) ?: throw IOException("Can't read $uri")
        } catch (e: FileNotFoundException) {
            throw IOException("Can't read $uri", e)
        }
        clearStaging()
        stagingDir.mkdirs()
        stagingImagesDir.mkdirs()
        val staged = linkedSetOf<String>()
        val stagedImages = linkedSetOf<String>()
        try {
            return input.buffered().use { stream ->
                val header = BackupFile.readHeader(stream)
                val privateKey = header.key.unlock(password) // the slow, password step
                val payload = BackupFile.decryptingStream(stream, header, header.dataKey(privateKey))
                val contents = BackupPayload.read(payload) { path, bytes ->
                    // Recordings ("voice/<name>") and screenshot images ("images/<name>");
                    // BackupPayload already refused unsafe paths.
                    val name = path.substringAfter('/')
                    when (path.substringBefore('/')) {
                        VOICE -> {
                            File(stagingDir, name).outputStream().use { bytes.copyTo(it) }
                            staged += name
                        }
                        IMAGES -> {
                            File(stagingImagesDir, name).outputStream().use { bytes.copyTo(it) }
                            stagedImages += name
                        }
                    }
                }
                checkCompatible(contents)
                OpenedBackup(contents, header.key, staged, stagedImages)
            }
        } catch (e: Exception) {
            // Wrong password, damaged file...: the unpacked recordings go too.
            clearStaging()
            throw e
        }
    }

    /** Forgets an opened backup that won't be restored: deletes its unpacked recordings. */
    suspend fun discard() {
        busy.withLock { withContext(Dispatchers.IO) { clearStaging() } }
    }

    private fun clearStaging() {
        stagingDir.deleteRecursively()
        stagingImagesDir.deleteRecursively()
    }

    /**
     * A backup from a newer Trace may hold columns this app's database doesn't
     * have yet; restoring it would quietly drop them. Refuse instead and ask
     * for an app update. (Older backups are fine: columns added since then get
     * their default values.)
     */
    private fun checkCompatible(contents: BackupContents) {
        val current = database.openHelper.readableDatabase.version
        if (contents.manifest.databaseVersion > current) {
            throw BackupException(
                Reason.NEWER_DATABASE,
                "Backup database version ${contents.manifest.databaseVersion} > this app's $current",
            )
        }
        if (NOTES !in contents.tables) throw BackupException(Reason.DAMAGED, "Backup has no notes table")
    }

    data class RestorePreview(
        val manifest: BackupManifest,
        val inBackup: Int,
        val alreadyPresent: Int,
        val toAdd: Int,
        /** Recordings in the backup. */
        val recordings: Int,
        /** Screenshot images in the backup. */
        val images: Int = 0,
    )

    /** What a restore would do right now, without doing it. */
    suspend fun preview(backup: OpenedBackup): RestorePreview = withContext(Dispatchers.IO) {
        val plan = plan(TableAccess(database.openHelper.readableDatabase), backup)
        RestorePreview(
            manifest = backup.contents.manifest,
            inBackup = backup.contents.tables[NOTES].orEmpty().size,
            alreadyPresent = plan.alreadyPresent,
            toAdd = plan.toInsert.size,
            recordings = backup.stagedRecordings.size,
            images = backup.stagedImages.size,
        )
    }

    data class RestoreResult(
        val added: Int,
        val alreadyPresent: Int,
        val recordingsAdded: Int,
        val keyAdopted: Boolean,
        val imagesAdded: Int = 0,
    )

    /**
     * Adds the backup's notes that Trace doesn't have yet (see RestorePlanner),
     * with their recordings, all in one transaction: either every note is added
     * or, if anything fails, none is (and recordings moved in are removed).
     *
     * If this phone has no backup password yet (a new phone), it adopts the
     * backup's key, so future backups use the same password as the old phone.
     */
    suspend fun restore(backup: OpenedBackup): RestoreResult = busy.withLock {
        withContext(Dispatchers.IO) {
            val access = TableAccess(database.openHelper.writableDatabase)
            val moved = mutableListOf<Pair<File, File>>() // (now in files/voice or files/screenshots, came from staging)
            try {
                // runInTransaction also tells Room the table changed, so the notes
                // list on screen updates by itself.
                val result = database.runInTransaction<RestoreResult> {
                    val plan = plan(access, backup)
                    val audio = RestorePlanner.placeAudio(
                        rows = plan.toInsert,
                        staged = backup.stagedRecordings,
                        nameTaken = { File(voiceDir, it).exists() },
                        sameFile = { sameContent(File(stagingDir, it), File(voiceDir, it)) },
                    )
                    // Recordings go in BEFORE their notes: the moment a waiting voice
                    // note exists, the transcription queue may look for its file.
                    voiceDir.mkdirs()
                    for (move in audio.moves) {
                        val target = File(voiceDir, move.targetName)
                        val staged = File(stagingDir, move.stagedName)
                        if (!staged.renameTo(target)) throw IOException("Couldn't move recording ${move.stagedName}")
                        moved += target to staged
                        // A fresh date: the start-up clean-up spares files changed in
                        // the last 10 minutes, so the note always arrives first.
                        target.setLastModified(System.currentTimeMillis())
                    }
                    // Screenshot images: the same rules, in files/screenshots/ (database version 5).
                    val images = RestorePlanner.placeFiles(
                        rows = audio.rows,
                        column = IMAGE_FILE,
                        staged = backup.stagedImages,
                        nameTaken = { File(imagesDir, it).exists() },
                        sameFile = { sameContent(File(stagingImagesDir, it), File(imagesDir, it)) },
                    )
                    imagesDir.mkdirs()
                    for (move in images.moves) {
                        val target = File(imagesDir, move.targetName)
                        val staged = File(stagingImagesDir, move.stagedName)
                        if (!staged.renameTo(target)) throw IOException("Couldn't move image ${move.stagedName}")
                        moved += target to staged
                        target.setLastModified(System.currentTimeMillis()) // spared by the start-up clean-up
                    }
                    // Images attached to the notes added now (version 14): the same rules, sharing the names given above.
                    val attached = placeNoteImages(backup.contents.tables, plan, audio.rows, images.rows, backup.stagedImages)
                    for (move in attached.moves) {
                        val target = File(imagesDir, move.targetName)
                        val staged = File(stagingImagesDir, move.stagedName)
                        if (!staged.renameTo(target)) throw IOException("Couldn't move image ${move.stagedName}")
                        moved += target to staged
                        target.setLastModified(System.currentTimeMillis())
                    }
                    // Notes get new ids; remember old -> new to re-link their segments.
                    val newIdOf = hashMapOf<Long, Long>()
                    images.rows.forEachIndexed { i, row ->
                        val newId = access.insert(NOTES, row)
                        plan.oldIds.getOrNull(i)?.let { old -> newIdOf[old] = newId }
                    }
                    restoreChildren(access, backup.contents.tables + (NOTE_IMAGES to attached.rows), newIdOf)
                    RestoreResult(
                        images.rows.size,
                        plan.alreadyPresent,
                        audio.moves.size,
                        keyAdopted = false,
                        imagesAdded = images.moves.size + attached.moves.size,
                    )
                }
                moved.clear() // committed: the recordings stay
                clearStaging()
                val adopt = keyStore.load() == null
                if (adopt) keyStore.save(backup.key)
                if (result.recordingsAdded > 0) onRecordingsRestored()
                // Restored tasks' reminders still ahead are booked (decision 672).
                (context.applicationContext as? TraceApplication)?.let { app -> app.appScope.launch { app.taskReminders.rebookAll() } }
                result.copy(keyAdopted = adopt)
            } finally {
                // Only non-empty if the transaction failed: its notes were rolled
                // back, so put the recordings it moved in back where they were.
                moved.forEach { (target, staged) -> if (!target.renameTo(staged)) target.delete() }
            }
        }
    }

    private fun placeNoteImages(
        tables: Map<String, List<Row>>,
        plan: RestorePlanner.Plan,
        notesBefore: List<Row>,
        notesAfter: List<Row>,
        staged: Set<String>,
    ): RestorePlanner.AudioPlan = placeNoteImageFiles(
        tables, plan, notesBefore, notesAfter, staged,
        nameTaken = { File(imagesDir, it).exists() },
        sameFile = { sameContent(File(stagingImagesDir, it), File(imagesDir, it)) },
    )

    private fun plan(access: TableAccess, backup: OpenedBackup): RestorePlanner.Plan =
        planNotes(access, backup.contents.tables[NOTES].orEmpty())

    /** True if both files hold exactly the same bytes (same size, same SHA-256). */
    private fun sameContent(a: File, b: File): Boolean =
        a.length() == b.length() && sha256Of(a).contentEquals(sha256Of(b))

    private fun sha256Of(file: File): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest()
    }

    private fun appVersion(): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"

    /** Counts bytes on their way to the file, for "Backup saved (12 KB)". */
    private class CountingOutputStream(private val out: OutputStream) : OutputStream() {
        var count = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            count += len
        }

        override fun flush() = out.flush()
        override fun close() = out.close()
    }

    companion object {
        const val NOTES = "notes"

        /** Who said what in each conversation (database version 4); rows point to notes by [SEGMENT_NOTE_ID]. */
        const val SEGMENTS = "conversation_segments"
        const val SEGMENT_NOTE_ID = "noteId"

        /** Your fix list (database version 8); one row per [FIX_KEY]. */
        const val FIXES = "fixes"
        const val FIX_KEY = "fromKey"

        /** The history of your transcript corrections (database version 8); rows point to notes by noteId. */
        const val CORRECTION_EVENTS = "correction_events"

        /** People you named (database version 12, decision 390); matched on restore by [PERSON_KEY]. */
        const val PEOPLE = "people"
        const val PERSON_KEY = "nameKey"

        /** Each conversation's speakers: name (personId) and voiceprint (version 12); rows point to notes by noteId. */
        const val SPEAKERS = "conversation_speakers"
        const val SPEAKER_PERSON = "personId"

        /** ★ moments in conversations (version 12, decision 396); rows point to notes by noteId. */
        const val BOOKMARKS = "bookmarks"

        /** Images attached to text notes (version 14, decision 624); rows point to notes by noteId. */
        const val NOTE_IMAGES = "note_images"

        /** Tasks (version 15, decision 660); restored by [TASK_KEY], linked to notes by noteId + noteCreatedAt. */
        const val TASKS = "tasks"
        val TASK_KEY = listOf("createdAt", "title")
        const val TASK_NOTE_ID = "noteId"
        const val TASK_NOTE_CREATED_AT = "noteCreatedAt"

        /** The note_images column holding the image's file name in files/screenshots/. */
        const val NOTE_IMAGE_FILE = "file"

        /** The names of every image file the [tables] refer to: screenshots, first images and attached images. */
        internal fun imageFileNames(tables: Map<String, List<Row>>): List<String> =
            (tables[NOTES].orEmpty().mapNotNull { it[IMAGE_FILE] as? String } +
                tables[NOTE_IMAGES].orEmpty().mapNotNull { it[NOTE_IMAGE_FILE] as? String }).distinct()

        /**
         * Where the attached images of the notes a restore adds go (decision 627): only those notes' rows, each
         * file placed like a screenshot's (RestorePlanner.placeFiles), reusing the name it already got as a
         * note's first image. Shared with OldBackupRestoreTest.
         */
        internal fun placeNoteImageFiles(
            tables: Map<String, List<Row>>,
            plan: RestorePlanner.Plan,
            notesBefore: List<Row>,
            notesAfter: List<Row>,
            staged: Set<String>,
            nameTaken: (String) -> Boolean,
            sameFile: (String) -> Boolean,
        ): RestorePlanner.AudioPlan {
            val added = plan.oldIds.filterNotNull().toSet()
            return RestorePlanner.placeChildFiles(
                parentsBefore = notesBefore,
                parentsAfter = notesAfter,
                parentColumn = IMAGE_FILE,
                children = tables[NOTE_IMAGES].orEmpty().filter { (it[SEGMENT_NOTE_ID] as? Long) in added },
                childColumn = NOTE_IMAGE_FILE,
                staged = staged,
                nameTaken = nameTaken,
                sameFile = sameFile,
            )
        }

        /** The notes column holding a voice note's recording file name (database version 3). */
        const val AUDIO_FILE = "audioFile"

        /** The notes column holding a screenshot note's image file name (database version 5). */
        const val IMAGE_FILE = "imageFile"

        /** Folder of recordings inside a backup ("voice/<name>"). */
        private const val VOICE = "voice"

        /** Folder of screenshot images inside a backup ("images/<name>"). */
        private const val IMAGES = "images"

        @Volatile private var instance: Backups? = null

        /** The one Backups object, created on first use (double-checked locking, as in Java). */
        fun get(context: Context): Backups =
            instance ?: synchronized(this) {
                instance ?: run {
                    val app = context.applicationContext as TraceApplication
                    Backups(app, app.database, app.voiceNotes.voiceDir, app.screenshots.store.dir) {
                        app.transcription.kick()
                        app.conversations.kick() // restored conversations still waiting for their transcript
                    }
                        .also { instance = it }
                }
            }

        /**
         * The rows that hang off notes or stand on their own, inside restore's
         * transaction once the notes are in ([newIdOf]: backup id -> new id):
         * segments and the correction history only for notes added now, and
         * fix-list entries this phone doesn't have yet. Shared with
         * OldBackupRestoreTest so the test runs exactly this code ([insert]: the
         * PC test writes rows with JDBC, Android's ContentValues isn't there).
         */
        internal fun restoreChildren(
            access: TableAccess,
            tables: Map<String, List<Row>>,
            newIdOf: Map<Long, Long>,
            insert: (String, Row) -> Long = { table, row -> access.insert(table, row) },
        ) {
            // Conversation segments (database version 4). A backup from before
            // version 4 simply has none.
            val segmentRows = tables[SEGMENTS].orEmpty()
            if (segmentRows.isNotEmpty() && access.hasTable(SEGMENTS)) {
                val columns = access.columns(SEGMENTS)
                RestorePlanner.planChildren(
                    rows = segmentRows,
                    newIdOf = newIdOf,
                    parentColumn = SEGMENT_NOTE_ID,
                    tableColumns = columns.map { it.name }.toSet(),
                    primaryKey = columns.single { it.isPrimaryKey }.name,
                ).forEach { insert(SEGMENTS, it) }
            }
            // Correction history (database version 8, decision 165): like the segments, only for notes added now.
            val eventRows = tables[CORRECTION_EVENTS].orEmpty()
            if (eventRows.isNotEmpty() && access.hasTable(CORRECTION_EVENTS)) {
                val columns = access.columns(CORRECTION_EVENTS)
                RestorePlanner.planChildren(
                    rows = eventRows,
                    newIdOf = newIdOf,
                    parentColumn = SEGMENT_NOTE_ID,
                    tableColumns = columns.map { it.name }.toSet(),
                    primaryKey = columns.single { it.isPrimaryKey }.name,
                ).forEach { insert(CORRECTION_EVENTS, it) }
            }
            // People (database version 12, decision 397): one person per name. A name this phone already has is
            // the same person (their conversations join up); a new name is added. Backup id -> id here.
            val personIdOf = HashMap<Long, Long>()
            val peopleRows = tables[PEOPLE].orEmpty()
            if (peopleRows.isNotEmpty() && access.hasTable(PEOPLE)) {
                val columns = access.columns(PEOPLE)
                val names = columns.map { it.name }.toSet()
                val primaryKey = columns.single { it.isPrimaryKey }.name
                val have = access.readAll(PEOPLE, orderBy = "id").associate { it[PERSON_KEY] to it[primaryKey] as Long }.toMutableMap()
                for (row in peopleRows) {
                    val key = row[PERSON_KEY] as? String ?: continue
                    val old = row[primaryKey] as? Long ?: continue
                    personIdOf[old] = have[key] ?: insert(PEOPLE, row.filterKeys { it != primaryKey && it in names }).also { have[key] = it }
                }
            }
            // Speakers' names and voiceprints, and ★ moments: like the segments, only for notes added now.
            // A speaker whose person isn't in the backup comes back unnamed.
            for (table in listOf(SPEAKERS, BOOKMARKS, NOTE_IMAGES)) {
                val rows = tables[table].orEmpty()
                if (rows.isEmpty() || !access.hasTable(table)) continue
                val columns = access.columns(table)
                RestorePlanner.planChildren(
                    rows = rows,
                    newIdOf = newIdOf,
                    parentColumn = SEGMENT_NOTE_ID,
                    tableColumns = columns.map { it.name }.toSet(),
                    primaryKey = columns.single { it.isPrimaryKey }.name,
                ).forEach { row ->
                    val linked = if (SPEAKER_PERSON in row) row + (SPEAKER_PERSON to (row[SPEAKER_PERSON] as? Long)?.let(personIdOf::get)) else row
                    insert(table, linked)
                }
            }
            // Notes from a backup made before version 14 carry their one image the old way (notes.imageFile and
            // imageText): give them their note_images row now, as opening the database does (decision 625).
            if (access.hasTable(NOTE_IMAGES)) access.exec(TraceDatabase.ADOPT_ATTACHED_IMAGES_SQL)
            // Your fix list (decision 163): entries this phone doesn't have yet are added; existing ones stay as they are.
            val fixRows = tables[FIXES].orEmpty()
            if (fixRows.isNotEmpty() && access.hasTable(FIXES)) {
                val columns = access.columns(FIXES)
                val names = columns.map { it.name }.toSet()
                val primaryKey = columns.single { it.isPrimaryKey }.name
                val have = access.identityKeys(FIXES, listOf(FIX_KEY)).map { it.single() }.toSet()
                fixRows.filter { it[FIX_KEY] != null && it[FIX_KEY] !in have }
                    .distinctBy { it[FIX_KEY] }
                    .forEach { row -> insert(FIXES, row.filterKeys { it != primaryKey && it in names }) }
            }
            restoreTasks(access, tables, newIdOf, insert)
        }

        /**
         * Tasks (database version 15, decision 672): a restore only adds. A task is "already here" when one with the
         * same [TASK_KEY] (creation time and title) exists. Its note link points at the restored copy of its note, or
         * at the note of the same creation time already on this phone; with neither, the link is cleared but
         * noteCreatedAt stays, so the task says "from a deleted note". A backup from before version 15 has no tasks.
         */
        private fun restoreTasks(access: TableAccess, tables: Map<String, List<Row>>, newIdOf: Map<Long, Long>, insert: (String, Row) -> Long) {
            val taskRows = tables[TASKS].orEmpty()
            if (taskRows.isEmpty() || !access.hasTable(TASKS)) return
            val columns = access.columns(TASKS)
            val names = columns.map { it.name }.toSet()
            val primaryKey = columns.single { it.isPrimaryKey }.name
            val have = access.identityKeys(TASKS, TASK_KEY).toMutableSet()
            val noteIdAt = access.identityKeys(NOTES, listOf("createdAt", "id")).associate { it[0] to it[1] as? Long }
            for (row in taskRows) {
                val key = TASK_KEY.map { row[it] }
                if (!have.add(key)) continue
                val noteId = (row[TASK_NOTE_ID] as? Long)?.let(newIdOf::get)
                    ?: (row[TASK_NOTE_CREATED_AT] as? Long)?.let(noteIdAt::get)
                insert(TASKS, row.filterKeys { it != primaryKey && it in names } + (TASK_NOTE_ID to noteId))
            }
        }

        /**
         * What restoring [backupRows] would do to the notes table as it is now
         * (see RestorePlanner). Used by preview and restore; run on the PC by
         * OldBackupRestoreTest against a real SQLite database.
         */
        internal fun planNotes(access: TableAccess, backupRows: List<Row>): RestorePlanner.Plan {
            val columns = access.columns(NOTES)
            return RestorePlanner.plan(
                backupRows = backupRows,
                existingKeys = access.identityKeys(NOTES, RestorePlanner.IDENTITY_COLUMNS),
                tableColumns = columns.map { it.name }.toSet(),
                primaryKey = columns.single { it.isPrimaryKey }.name,
                existingRecordings = access.identityKeys(NOTES, RestorePlanner.RECORDING_COLUMNS),
            )
        }
    }
}
