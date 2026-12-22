package app.trace.android.backup

import app.trace.android.data.SampleNotes
import app.trace.android.data.Schemas
import app.trace.android.data.TestDatabase
import app.trace.android.data.Upgrade
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Backups across versions, on the PC:
 *
 *  - a backup file written by the version-3 app's own code
 *    (resources/backup/v3-era.tracebackup, see the README there) opens and
 *    restores into today's database: every value, every recording, defaults
 *    for the columns added since, and restoring twice adds nothing;
 *  - backups shaped like versions 1 and 2 restore too;
 *  - every column and table of the newest schema goes into a backup and
 *    comes back out.
 *
 * What runs here is the app's own code for decrypting (BackupFile,
 * BackupKeyBlock), unpacking (BackupPayload), reading tables (TableAccess,
 * through TestDatabase.support) and deciding what to add (Backups.planNotes,
 * RestorePlanner). Two thin Android-only steps are re-enacted, line for line,
 * in [open] and [restore]: reading the Uri, and the insert, which builds
 * Android's ContentValues (only a stub on the PC). The phone checklist covers
 * those (docs/STATUS.md).
 */
class OldBackupRestoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // The app's private folders, as Backups uses them.
    private val voiceDir get() = File(tmp.root, "voice")
    private val imagesDir get() = File(tmp.root, "screenshots")
    private val stagingDir get() = File(tmp.root, "backup/restore-staging")
    private val stagingImagesDir get() = File(tmp.root, "backup/restore-staging-images")

    private val v3File: ByteArray = checkNotNull(javaClass.getResourceAsStream("/backup/v3-era.tracebackup")).use { it.readBytes() }
    private val v3Password = "v3-era fixture password"

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    // -----------------------------------------------------------------------
    // The two Android-only steps of Backups, re-enacted
    // -----------------------------------------------------------------------

    /** Backups.openLocked, with bytes instead of a Uri: decrypt and check everything, unpack files into staging. */
    private fun open(file: ByteArray, password: String): Backups.OpenedBackup {
        stagingDir.deleteRecursively()
        stagingImagesDir.deleteRecursively()
        stagingDir.mkdirs()
        stagingImagesDir.mkdirs()
        val staged = linkedSetOf<String>()
        val stagedImages = linkedSetOf<String>()
        ByteArrayInputStream(file).buffered().use { stream ->
            val header = BackupFile.readHeader(stream)
            val privateKey = header.key.unlock(password.toCharArray())
            val payload = BackupFile.decryptingStream(stream, header, header.dataKey(privateKey))
            val contents = BackupPayload.read(payload) { path, bytes ->
                val name = path.substringAfter('/')
                when (path.substringBefore('/')) {
                    "voice" -> File(stagingDir, name).outputStream().use { bytes.copyTo(it) }.also { staged += name }
                    "images" -> File(stagingImagesDir, name).outputStream().use { bytes.copyTo(it) }.also { stagedImages += name }
                }
            }
            // Backups.checkCompatible
            assertTrue("backup from a newer database", contents.manifest.databaseVersion <= Schemas.latest)
            assertTrue("backup without notes", Backups.NOTES in contents.tables)
            return Backups.OpenedBackup(contents, header.key, staged, stagedImages)
        }
    }

    private data class Restored(val added: Int, val alreadyPresent: Int, val recordingsAdded: Int, val imagesAdded: Int)

    /**
     * Backups.restore's transaction, step for step: plan, move recordings in,
     * move images in, insert notes with new ids, then Backups.restoreChildren
     * (segments, correction history, fix list).
     */
    private fun restore(db: TestDatabase, backup: Backups.OpenedBackup): Restored {
        val access = TableAccess(db.support)
        val moved = mutableListOf<Pair<File, File>>()
        db.jdbc.autoCommit = false
        try {
            val plan = Backups.planNotes(access, backup.contents.tables[Backups.NOTES].orEmpty())
            val audio = RestorePlanner.placeAudio(
                rows = plan.toInsert,
                staged = backup.stagedRecordings,
                nameTaken = { File(voiceDir, it).exists() },
                sameFile = { sameContent(File(stagingDir, it), File(voiceDir, it)) },
            )
            voiceDir.mkdirs()
            for (move in audio.moves) {
                val target = File(voiceDir, move.targetName)
                assertTrue(File(stagingDir, move.stagedName).renameTo(target))
                moved += target to File(stagingDir, move.stagedName)
            }
            val images = RestorePlanner.placeFiles(
                rows = audio.rows,
                column = Backups.IMAGE_FILE,
                staged = backup.stagedImages,
                nameTaken = { File(imagesDir, it).exists() },
                sameFile = { sameContent(File(stagingImagesDir, it), File(imagesDir, it)) },
            )
            imagesDir.mkdirs()
            for (move in images.moves) {
                val target = File(imagesDir, move.targetName)
                assertTrue(File(stagingImagesDir, move.stagedName).renameTo(target))
                moved += target to File(stagingImagesDir, move.stagedName)
            }
            val attached = Backups.placeNoteImageFiles(
                backup.contents.tables, plan, audio.rows, images.rows, backup.stagedImages,
                nameTaken = { File(imagesDir, it).exists() },
                sameFile = { sameContent(File(stagingImagesDir, it), File(imagesDir, it)) },
            )
            for (move in attached.moves) {
                val target = File(imagesDir, move.targetName)
                assertTrue(File(stagingImagesDir, move.stagedName).renameTo(target))
                moved += target to File(stagingImagesDir, move.stagedName)
            }
            val newIdOf = hashMapOf<Long, Long>()
            images.rows.forEachIndexed { i, row ->
                val newId = insert(db, Backups.NOTES, row)
                plan.oldIds.getOrNull(i)?.let { old -> newIdOf[old] = newId }
            }
            Backups.restoreChildren(access, backup.contents.tables + (Backups.NOTE_IMAGES to attached.rows), newIdOf) { table, row -> insert(db, table, row) }
            db.jdbc.commit()
            moved.clear()
            stagingDir.deleteRecursively()
            stagingImagesDir.deleteRecursively()
            return Restored(images.rows.size, plan.alreadyPresent, audio.moves.size, images.moves.size + attached.moves.size)
        } catch (e: Throwable) {
            db.jdbc.rollback()
            moved.forEach { (target, staged) -> if (!target.renameTo(staged)) target.delete() }
            throw e
        } finally {
            db.jdbc.autoCommit = true
        }
    }

    /** TableAccess.insert (ContentValues + CONFLICT_ABORT): the given columns, SQLite's defaults for the rest. */
    private fun insert(db: TestDatabase, table: String, row: Row): Long {
        db.exec("INSERT INTO `$table` (${row.keys.joinToString { "`$it`" }}) VALUES (${row.keys.joinToString { "?" }})", row.values.toList())
        return db.query("SELECT last_insert_rowid() AS id").rows.single()["id"] as Long
    }

    private fun sameContent(a: File, b: File) = a.length() == b.length() && a.readBytes().contentEquals(b.readBytes())

    /** Backups.backUpTo's content, with bytes instead of a Uri: snapshot (TableAccess, SELECT *), recordings, images. */
    private fun backUp(db: TestDatabase, tables: List<String>, key: BackupKeyBlock): ByteArray {
        val access = TableAccess(db.support)
        // An older app's database lacks the newer tables: its backup simply has none of them.
        val data = tables.filter { access.hasTable(it) }.associateWith { access.readAll(it, orderBy = "rowid") }
        val notes = data.getValue(Backups.NOTES)
        val recordings = notes.mapNotNull { it[Backups.AUDIO_FILE] as? String }.distinct().filter { File(voiceDir, it).isFile }
            .map { name -> PayloadFile("voice/$name") { File(voiceDir, name).inputStream() } }
        val images = Backups.imageFileNames(data).filter { File(imagesDir, it).isFile }
            .map { name -> PayloadFile("images/$name") { File(imagesDir, name).inputStream() } }
        val manifest = BackupManifest(
            createdAt = 1_765_000_000_000,
            appId = "app.trace.android",
            appVersion = "test",
            databaseVersion = db.query("PRAGMA user_version").rows.single().values.single().let { (it as Long).toInt() },
            tableRows = data.mapValues { it.value.size },
            fileCount = recordings.size + images.size,
        )
        val out = ByteArrayOutputStream()
        BackupPayload.write(BackupFile.encrypt(out, key), BackupContents(manifest, data), recordings + images)
        return out.toByteArray()
    }

    private fun fastKey(password: String) = BackupKeyBlock.create(password.toCharArray(), BackupKeyBlock.MIN_ITERATIONS)

    /** A database of the newest version, as on a phone that just installed today's Trace. */
    private fun newestDatabase() = TestDatabase().apply { createVersion(Schemas.latest) }

    /** Restored row = backup row, column by column (same value, same type), except the new id; columns it lacked hold their default. */
    private fun assertRestoredAs(backupRow: Row, restored: Map<String, Any?>, table: String = Backups.NOTES, except: Set<String> = setOf("id")) {
        for (column in Schemas.columns(Schemas.latest, table) - except) {
            val expected = if (column in backupRow) backupRow[column] else Schemas.defaultValue(Schemas.latest, table, column)
            val actual = restored[column]
            val what = "${backupRow["createdAt"]} $column"
            if (expected is ByteArray) assertArrayEquals(what, expected, actual as ByteArray) else assertEquals(what, expected, actual)
            assertEquals("$what (type)", expected?.javaClass, actual?.javaClass)
        }
    }

    // -----------------------------------------------------------------------
    // The backup file written by the version-3 app
    // -----------------------------------------------------------------------

    @Test
    fun theV3File_isTheOneTheOldCodeWrote_andOpensToday() {
        assertEquals("bd500b4d8461cd2579be3f5c3380b4ac0192b0b96ccf02148e5fd7da72be4a01", sha256(v3File)) // README.md
        val backup = open(v3File, v3Password)
        val m = backup.contents.manifest
        assertEquals(3, m.databaseVersion)
        assertEquals("app.trace.android", m.appId)
        assertEquals(mapOf("notes" to 10), m.tableRows)
        assertEquals(2, m.fileCount)
        assertEquals(setOf("notes"), backup.contents.tables.keys) // no segments before version 4
        for (row in backup.contents.tables.getValue("notes")) assertEquals(Schemas.columns(3, "notes").toSet(), row.keys) // JSON: any order
        assertEquals(setOf("voice-1733390000000", "voice-1733390500000"), backup.stagedRecordings)
        assertEquals("14dc60fece31e996100633a7ff887354c99021bcd1c93b8949d6805ddfcbd602", sha256(File(stagingDir, "voice-1733390000000").readBytes()))
        assertEquals("b1cf7a7b540a99b9f09f121512194cc1e11f7a340e50d7710c8a90b6c4e3aa9f", sha256(File(stagingDir, "voice-1733390500000").readBytes()))
    }

    /** A new phone (or a reinstalled Trace) with today's build: the v3 backup comes back whole. */
    @Test
    fun v3File_restoresOnANewPhone_everyValueAndRecording() {
        newestDatabase().use { db ->
            val backup = open(v3File, v3Password)
            val rows = backup.contents.tables.getValue("notes")
            val result = restore(db, backup)
            assertEquals(Restored(added = 10, alreadyPresent = 0, recordingsAdded = 2, imagesAdded = 0), result)

            val restored = db.rows("notes")
            assertEquals(10, restored.size)
            rows.zip(restored).forEach { (b, r) -> assertRestoredAs(b, r) }
            for (r in restored) {
                // Columns added since version 3: "not a screenshot", "no summary yet", "Hindi" (NULL).
                for (c in listOf("imageFile", "imageHash", "sourceApp", "summary", "language")) assertEquals(null, r[c])
            }
            val byTime = restored.associateBy { it["createdAt"] }
            val waiting = byTime.getValue(1_733_390_500_000L)
            assertEquals(1L, waiting["transcriptPending"]) // the transcription queue picks it up after the restore
            assertEquals("voice-1733390500000", waiting["audioFile"])
            assertEquals("dabcfa3d79382f942519b786077e3cb280c81eb6181c2b0053562f8b24f79efb", sha256((byTime.getValue(1_733_394_000_000L)["text"] as String).toByteArray()))

            // The two recordings, byte for byte; the one that was already missing stays missing, its note still there.
            assertEquals(setOf("voice-1733390000000", "voice-1733390500000"), voiceDir.list()!!.toSet())
            assertEquals("14dc60fece31e996100633a7ff887354c99021bcd1c93b8949d6805ddfcbd602", sha256(File(voiceDir, "voice-1733390000000").readBytes()))
            assertEquals("voice-1733391000000", byTime.getValue(1_733_391_000_000L)["audioFile"])
        }
    }

    @Test
    fun v3File_restoredTwice_addsNothingTheSecondTime() {
        newestDatabase().use { db ->
            restore(db, open(v3File, v3Password))
            val second = restore(db, open(v3File, v3Password))
            assertEquals(Restored(added = 0, alreadyPresent = 10, recordingsAdded = 0, imagesAdded = 0), second)
            assertEquals(10, db.count("notes"))
            assertEquals(2, voiceDir.list()!!.size) // identical recordings reused, no "-restored-1" copies
        }
    }

    /**
     * The real Trace's own case: the phone that made the backup, upgraded to
     * today's build, restores it (say, to get back a deleted note). Nothing is
     * duplicated, not even the voice note that was waiting in the backup and
     * has been transcribed on the phone since (#190).
     */
    @Test
    fun v3File_restoredOnTheUpgradedPhoneThatMadeIt_addsOnlyWhatWasDeleted() {
        TestDatabase().use { db ->
            db.createVersion(3)
            val rows = open(v3File, v3Password).contents.tables.getValue("notes")
            for (row in rows) insert(db, "notes", row) // the phone's notes, ids and all
            voiceDir.mkdirs()
            for (name in listOf("voice-1733390000000", "voice-1733390500000")) File(stagingDir, name).copyTo(File(voiceDir, name))

            Upgrade.upgrade(db, from = 3)
            // After the upgrade: the waiting note gets its transcript, and the user deletes one note.
            db.exec("UPDATE notes SET text = 'Buy a gift for Maa', transcriptPending = 0 WHERE createdAt = 1733390500000")
            db.exec("DELETE FROM notes WHERE createdAt = 1733392000000")

            val result = restore(db, open(v3File, v3Password))
            assertEquals(Restored(added = 1, alreadyPresent = 9, recordingsAdded = 0, imagesAdded = 0), result)
            assertEquals(10, db.count("notes"))
            assertEquals(setOf("voice-1733390000000", "voice-1733390500000"), voiceDir.list()!!.toSet())
            assertEquals(1L, db.query("SELECT COUNT(*) AS n FROM notes WHERE createdAt = 1733390500000").rows.single()["n"])
            assertEquals("Buy a gift for Maa", db.query("SELECT text FROM notes WHERE createdAt = 1733390500000").rows.single()["text"])
        }
    }

    /** A different file already has the recording's name: it is kept, and the restored recording gets a new name. */
    @Test
    fun v3File_recordingNameTaken_byAnotherFile_isRenamed_nothingOverwritten() {
        newestDatabase().use { db ->
            voiceDir.mkdirs()
            File(voiceDir, "voice-1733390000000").writeText("a different recording")
            restore(db, open(v3File, v3Password))
            assertEquals("a different recording", File(voiceDir, "voice-1733390000000").readText())
            val note = db.query("SELECT audioFile FROM notes WHERE createdAt = 1733390000000").rows.single()
            assertEquals("voice-1733390000000-restored-1", note["audioFile"])
            assertEquals("14dc60fece31e996100633a7ff887354c99021bcd1c93b8949d6805ddfcbd602", sha256(File(voiceDir, "voice-1733390000000-restored-1").readBytes()))
        }
    }

    // -----------------------------------------------------------------------
    // Older shapes, and today's columns
    // -----------------------------------------------------------------------

    /** Decision 174: a version-8 backup (Trace dev before "Who said this?") restores with no speaker changed. */
    @Test
    fun v8Backup_restoresIntoTheNewest_withNoSpeakerChanged() {
        // A backup from Trace dev on version 8 (corrections, fix list, history), restored after the upgrade to 9.
        val source = TestDatabase().apply { createVersion(8); SampleNotes.fill(this, 8) }
        voiceDir.mkdirs()
        for (row in source.rows("notes")) (row["audioFile"] as String?)?.let { File(voiceDir, it).writeText("audio of $it") }
        val before = source.rows(Backups.SEGMENTS)
        val file = source.use { backUp(it, BACKED_UP_TABLES, fastKey("v8 password")) }
        voiceDir.deleteRecursively()
        newestDatabase().use { db ->
            val backup = open(file, "v8 password")
            assertEquals(8, backup.contents.manifest.databaseVersion)
            restore(db, backup)
            val segments = db.rows(Backups.SEGMENTS)
            assertEquals(before.size, segments.size)
            assertTrue("a corrected line came back", segments.any { it["correctedText"] == "mehndi ka payment" })
            assertTrue("no speaker changed", segments.all { it["correctedSpeaker"] == null })
            assertEquals(1, db.rows(Backups.FIXES).size)
            assertEquals(1, db.rows(Backups.CORRECTION_EVENTS).size)
            // A backup from before pins (version 10, decision 335) restores with no note pinned.
            assertTrue("no note pinned", db.rows(Backups.NOTES).all { it["pinnedAt"] == null })
            // ...and from before people pages (version 12, decision 397) with no names, people or moments.
            for (table in listOf(Backups.PEOPLE, Backups.SPEAKERS, Backups.BOOKMARKS)) assertEquals(table, 0, db.count(table))
        }
    }

    /**
     * Decision 627: a backup from before version 14 (one image per note, in the note's own columns) restores
     * into today's Trace with that image as the note's image 1, its text kept apart from the typed text.
     */
    @Test
    fun v13Backup_oneImagePerNote_becomesImageOne() {
        val source = TestDatabase().apply { createVersion(13); SampleNotes.fill(this, 13) }
        imagesDir.mkdirs()
        for (row in source.rows("notes")) (row["imageFile"] as String?)?.let { File(imagesDir, it).writeText("image $it") }
        val file = source.use { backUp(it, BACKED_UP_TABLES, fastKey("v13 password")) }
        imagesDir.deleteRecursively()
        newestDatabase().use { db ->
            val backup = open(file, "v13 password")
            assertFalse(Backups.NOTE_IMAGES in backup.contents.tables)
            restore(db, backup)
            val parking = db.rows(Backups.NOTES).single { it["createdAt"] == 1_733_470_000_000L }
            assertEquals("Parking today", parking["text"])
            assertEquals(null, parking["title"])
            val image = db.rows(Backups.NOTE_IMAGES).single()
            assertEquals(parking["id"], image["noteId"])
            assertEquals(0L, image["position"])
            assertEquals("note-20261210-221500-3f2a9c1e.webp", image["file"])
            assertEquals("Level B2 · Bay 41 · ₹60", image["text"])
            assertEquals("image note-20261210-221500-3f2a9c1e.webp", File(imagesDir, image["file"] as String).readText())
            // Restoring it again adds no note and no second image row.
            restore(db, open(file, "v13 password"))
            assertEquals(1, db.count(Backups.NOTE_IMAGES))
        }
    }

    /**
     * A different picture already has an attached image's name: it is kept, the restored image gets a new name,
     * and the note's first-image column follows the same new name (decision 627).
     */
    @Test
    fun attachedImageNameTaken_isRenamed_forTheRowAndTheNote() {
        val source = newestDatabase()
        SampleNotes.fill(source, Schemas.latest)
        imagesDir.mkdirs()
        for (row in source.rows(Backups.NOTE_IMAGES)) File(imagesDir, row["file"] as String).writeText("image ${row["file"]}")
        val file = source.use { backUp(it, BACKED_UP_TABLES, fastKey("rename password")) }
        imagesDir.deleteRecursively()
        imagesDir.mkdirs()
        val first = "note-20261222-101500-aa11bb22.webp"
        File(imagesDir, first).writeText("someone else's picture")
        newestDatabase().use { db ->
            restore(db, open(file, "rename password"))
            assertEquals("someone else's picture", File(imagesDir, first).readText())
            val renamed = "note-20261222-101500-aa11bb22-restored-1.webp"
            val note = db.rows(Backups.NOTES).single { it["createdAt"] == 1_733_490_000_000L }
            assertEquals(renamed, note["imageFile"])
            assertEquals("Goa trip 🏖️ बिल", note["title"])
            val rows = db.rows(Backups.NOTE_IMAGES).filter { it["noteId"] == note["id"] }
            assertEquals(listOf(renamed, "note-20261222-101600-cc33dd44.webp"), rows.map { it["file"] })
            assertEquals("image $first", File(imagesDir, renamed).readText())
        }
    }

    /** Pins go into a backup and come back out with their time (decision 335). */
    @Test
    fun pinnedNote_keepsItsPinThroughABackup() {
        val source = newestDatabase()
        SampleNotes.fill(source, Schemas.latest)
        val pinnedBefore = source.rows(Backups.NOTES).filter { it["pinnedAt"] != null }.associate { it["text"] to it["pinnedAt"] }
        assertTrue("the fixtures hold a pinned note", pinnedBefore.isNotEmpty())
        val file = source.use { backUp(it, BACKED_UP_TABLES, fastKey("pin password")) }
        newestDatabase().use { db ->
            restore(db, open(file, "pin password"))
            val pinnedAfter = db.rows(Backups.NOTES).filter { it["pinnedAt"] != null }.associate { it["text"] to it["pinnedAt"] }
            assertEquals(pinnedBefore, pinnedAfter)
        }
    }

    /**
     * Backups shaped like versions 1 and 2 (no app on main wrote them, since
     * backups arrived with version 3, but a branch build could have): written
     * here with today's writer, whose format code is unchanged since version 3.
     */
    @Test
    fun v1AndV2ShapedBackups_restoreWithDefaults() {
        for (version in 1..2) {
            val source = TestDatabase().apply { createVersion(version); SampleNotes.fill(this, version) }
            val file = source.use { backUp(it, listOf(Backups.NOTES), fastKey("old shape password")) }
            newestDatabase().use { db ->
                val backup = open(file, "old shape password")
                assertEquals(version, backup.contents.manifest.databaseVersion)
                val result = restore(db, backup)
                val rows = backup.contents.tables.getValue("notes")
                assertEquals(rows.size, result.added)
                rows.zip(db.rows("notes")).forEach { (b, r) -> assertRestoredAs(b, r) }
                assertTrue(db.rows("notes").all { it["transcriptPending"] == 0L }) // NOT NULL DEFAULT 0 filled in
            }
        }
    }

    /**
     * Today's database with every kind of note, every column filled where it
     * can be, conversation segments, recordings and images: through an
     * encrypted backup and into an empty database, nothing is left behind.
     */
    @Test
    fun everyColumnAndTableOfTheNewestSchema_roundTripsThroughABackup() {
        val latest = Schemas.latest
        val source = newestDatabase()
        SampleNotes.fill(source, latest)
        voiceDir.mkdirs()
        imagesDir.mkdirs()
        for (row in source.rows("notes")) {
            (row["audioFile"] as String?)?.let { File(voiceDir, it).writeText("audio of $it") }
            (row["imageFile"] as String?)?.let { File(imagesDir, it).writeText("image $it") }
        }
        for (row in source.rows(Backups.NOTE_IMAGES)) File(imagesDir, row["file"] as String).writeText("image ${row["file"]}")
        val before = source.tables().associateWith { source.rows(it) }
        val file = source.use { backUp(it, BACKED_UP_TABLES, fastKey("today's password")) }

        // A new phone: empty database, empty folders.
        voiceDir.deleteRecursively()
        imagesDir.deleteRecursively()
        newestDatabase().use { db ->
            val backup = open(file, "today's password")
            for (table in BACKED_UP_TABLES) {
                val rows = backup.contents.tables.getValue(table)
                assertEquals("rows of $table in the backup", before.getValue(table).size, rows.size)
                for (row in rows) assertEquals("columns of $table in the backup", Schemas.columns(latest, table).toSet(), row.keys)
            }
            val result = restore(db, backup)
            assertEquals(before.getValue("notes").size, result.added)
            assertTrue(result.recordingsAdded > 0 && result.imagesAdded > 0)

            val notes = db.rows("notes")
            before.getValue("notes").zip(notes).forEach { (b, r) -> assertRestoredAs(b, r) }
            // Segments: same content, pointing at the restored copy of their note (new ids).
            val newIdOfTime = notes.associate { it["createdAt"] to it["id"] }
            val oldTimeOfId = before.getValue("notes").associate { it["id"] to it["createdAt"] }
            val segments = db.rows(Backups.SEGMENTS)
            assertEquals(before.getValue(Backups.SEGMENTS).size, segments.size)
            before.getValue(Backups.SEGMENTS).zip(segments).forEach { (b, r) ->
                assertRestoredAs(b, r, Backups.SEGMENTS, except = setOf("id", "noteId"))
                assertEquals(newIdOfTime[oldTimeOfId[b["noteId"]]], r["noteId"])
            }
            for (row in notes) {
                (row["audioFile"] as String?)?.let { assertEquals("audio of $it", File(voiceDir, it).readText()) }
                (row["imageFile"] as String?)?.let { assertEquals("image $it", File(imagesDir, it).readText()) }
            }
            // Attached images (decision 627): every row, in order, pointing at the restored note, with its file.
            val attached = db.rows(Backups.NOTE_IMAGES)
            assertEquals(before.getValue(Backups.NOTE_IMAGES).size, attached.size)
            before.getValue(Backups.NOTE_IMAGES).zip(attached).forEach { (b, r) ->
                assertRestoredAs(b, r, Backups.NOTE_IMAGES, except = setOf("id", "noteId"))
                assertEquals(newIdOfTime[oldTimeOfId[b["noteId"]]], r["noteId"])
                assertEquals("image ${r["file"]}", File(imagesDir, r["file"] as String).readText())
            }
            // Tasks (decision 672): every one, its note link pointing at the restored note.
            val tasks = db.rows(Backups.TASKS)
            assertEquals(before.getValue(Backups.TASKS).size, tasks.size)
            before.getValue(Backups.TASKS).zip(tasks).forEach { (b, r) ->
                assertRestoredAs(b, r, Backups.TASKS, except = setOf("id", "noteId"))
                assertEquals(b["noteId"]?.let { newIdOfTime[oldTimeOfId[it]] }, r["noteId"])
            }
            assertFalse(stagingDir.exists())
        }
    }

    /**
     * Tasks restored twice add nothing the second time; a task whose note is already on the phone (not added by
     * the restore) links to that note; a task whose note is gone keeps noteCreatedAt with no link (decision 672).
     */
    @Test
    fun tasks_restoreOnce_andLinkToTheNoteOnThisPhone() {
        val source = newestDatabase()
        SampleNotes.fill(source, Schemas.latest)
        source.exec("INSERT INTO tasks (title, done, noteId, noteCreatedAt, createdAt, updatedAt, position) VALUES ('Orphan', 0, 999, 42, 7, 7, 9)")
        val file = source.use { backUp(it, BACKED_UP_TABLES, fastKey("tasks password")) }
        newestDatabase().use { db ->
            SampleNotes.fill(db, Schemas.latest) // the same notes and tasks are already here, ids as in the backup
            db.exec("DELETE FROM tasks WHERE id = 1")
            db.exec("UPDATE notes SET id = 122 WHERE id = 22") // this phone's copy of note 22 has another id
            restore(db, open(file, "tasks password"))
            val tasks = db.rows(Backups.TASKS)
            assertEquals(4, tasks.size) // 2 and 3 were here; 1 and the orphan added
            assertEquals(122L, tasks.single { it["title"] == "Pay taxi bill" }["noteId"])
            val orphan = tasks.single { it["title"] == "Orphan" }
            assertEquals(null, orphan["noteId"])
            assertEquals(42L, orphan["noteCreatedAt"])
            restore(db, open(file, "tasks password"))
            assertEquals(4, db.count(Backups.TASKS))
        }
    }

    /**
     * People, speakers' names and voiceprints, and ★ moments go through a backup (decision 397). Restored
     * into a phone that already knows "Papa", the conversation's speaker joins that same person instead of
     * a second "Papa"; the moment and the "No" come back on the restored conversation.
     */
    @Test
    fun peopleNamesAndMoments_roundTrip_andJoinAPersonOfTheSameName() {
        val source = newestDatabase()
        SampleNotes.fill(source, Schemas.latest)
        val speakersBefore = source.rows(Backups.SPEAKERS)
        val file = source.use { backUp(it, BACKED_UP_TABLES, fastKey("people password")) }
        newestDatabase().use { db ->
            db.exec("INSERT INTO people (id, name, nameKey, createdAt) VALUES (40, 'PAPA', 'papa', 5)")
            restore(db, open(file, "people password"))
            assertEquals("no second Papa", 1, db.count(Backups.PEOPLE))
            val conversation = db.rows(Backups.NOTES).single { it["createdAt"] == 1_733_400_000_000L }["id"]
            val speakers = db.rows(Backups.SPEAKERS)
            assertEquals(speakersBefore.size, speakers.size)
            assertTrue(speakers.all { it["noteId"] == conversation })
            val papa = speakers.single { it["speaker"] == 1L }
            assertEquals(40L, papa["personId"])
            assertTrue((papa["voiceprint"] as ByteArray).contentEquals(speakersBefore.single { it["speaker"] == 1L }["voiceprint"] as ByteArray))
            assertEquals(1L, speakers.single { it["speaker"] == 2L }["suggestDismissed"])
            assertEquals(61_000L, db.rows(Backups.BOOKMARKS).single()["atMs"])
            assertEquals(conversation, db.rows(Backups.BOOKMARKS).single()["noteId"])
        }
        // On a new phone, Papa is added as a person of their own.
        val again = TestDatabase().apply { createVersion(Schemas.latest); SampleNotes.fill(this, Schemas.latest) }
        val file2 = again.use { backUp(it, BACKED_UP_TABLES, fastKey("people password")) }
        newestDatabase().use { db ->
            restore(db, open(file2, "people password"))
            val papa = db.rows(Backups.PEOPLE).single()
            assertEquals("Papa", papa["name"])
            assertEquals(papa["id"], db.rows(Backups.SPEAKERS).single { it["speaker"] == 1L }["personId"])
        }
    }

    /**
     * Every table of the newest schema is in backups (Backups.tables, and
     * restore merges it), or is left out on purpose with a decision. Data
     * kept outside trace.db is not in backups on purpose: vectors.db (#104,
     * rebuilt), inbox.db (#126), the voiceprint (#62), imported models (#39).
     */
    @Test
    fun everyTableIsBackedUp_orLeftOutOnPurpose() {
        val leftOut = emptyMap<String, String>() // table -> decision that leaves it out
        val tables = Schemas.entities(Schemas.latest).keys
        val unknown = tables - BACKED_UP_TABLES.toSet() - leftOut.keys
        assertTrue(
            "Schema ${Schemas.latest} has tables neither backed up nor left out on purpose: $unknown. " +
                "Add each to Backups.tables (and teach Backups.restore to merge it), then to BACKED_UP_TABLES here; " +
                "or add it to leftOut with the decision that says why.",
            unknown.isEmpty(),
        )
    }

    companion object {
        /** Must equal Backups.tables (private there). */
        val BACKED_UP_TABLES = listOf(
            Backups.NOTES, Backups.SEGMENTS, Backups.FIXES, Backups.CORRECTION_EVENTS, Backups.PEOPLE, Backups.SPEAKERS, Backups.BOOKMARKS,
            Backups.NOTE_IMAGES, Backups.TASKS,
        )
    }
}
