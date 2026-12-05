package app.trace.android.backup

/**
 * Decides what a restore adds. Pure logic (no database), so it is unit-tested.
 *
 * The rule: a restore only ever ADDS notes. It never deletes or changes a note
 * already in Trace, so it can't lose anything, and restoring the same file
 * twice changes nothing the second time.
 *
 * A note counts as "already in Trace" when a note with the same creation time,
 * type and text exists. Ids are not compared: on a new phone the ids start
 * again from 1, so id 5 there is a different note from id 5 in the backup.
 * Restored notes get new ids.
 *
 * Consequence (accepted): a note edited after the backup was made exists in
 * two versions after a restore, the current one and the backup's. That is a
 * duplicate you can delete, never a lost edit.
 */
object RestorePlanner {

    /** The columns that identify "the same note". All exist since database version 1. */
    val IDENTITY_COLUMNS = listOf("createdAt", "type", "text")

    data class Plan(
        /** Rows to insert, already trimmed to the current table's columns, without their old id. */
        val toInsert: List<Row>,
        /** Backup notes skipped because Trace already has them. */
        val alreadyPresent: Int,
        /** Columns in the backup the current table doesn't have (should be empty; see Backups.checkCompatible). */
        val droppedColumns: Set<String>,
        /** The backup's id of each row in [toInsert] (same order), to re-link its conversation segments. */
        val oldIds: List<Long?> = emptyList(),
    )

    /**
     * @param backupRows the backup's rows of one table
     * @param existingKeys identity keys (values of IDENTITY_COLUMNS, in order) of rows already in the table
     * @param tableColumns the current table's column names
     * @param primaryKey the auto-numbered id column, left out so SQLite assigns a fresh id
     */
    fun plan(
        backupRows: List<Row>,
        existingKeys: Set<List<Any?>>,
        tableColumns: Set<String>,
        primaryKey: String,
    ): Plan {
        // A mutable copy: rows added by this restore count as present too, so
        // the same note twice in one backup is added once.
        val seen = existingKeys.toHashSet()
        val toInsert = mutableListOf<Row>()
        val oldIds = mutableListOf<Long?>()
        val dropped = linkedSetOf<String>()
        var present = 0

        for (row in backupRows) {
            val key = identityKey(row)
            if (!seen.add(key)) { // add() returns false when the key was already there
                present++
                continue
            }
            // filterKeys = a new map with only the entries whose key passes.
            toInsert += row.filterKeys { it != primaryKey && it in tableColumns }
            oldIds += row[primaryKey] as? Long
            dropped += row.keys.filter { it != primaryKey && it !in tableColumns }
        }
        return Plan(toInsert, present, dropped, oldIds)
    }

    /**
     * Rows of a child table (conversation segments) to restore along with their
     * notes. Restored notes get new ids, so each child's [parentColumn] is
     * changed from the backup's note id to the new one ([newIdOf]). Children of
     * notes that weren't restored (already in Trace, so they have their segments)
     * are left out, as are the children's own old ids.
     */
    fun planChildren(
        rows: List<Row>,
        newIdOf: Map<Long, Long>,
        parentColumn: String,
        tableColumns: Set<String>,
        primaryKey: String,
    ): List<Row> = rows.mapNotNull { row ->
        val newParent = (row[parentColumn] as? Long)?.let(newIdOf::get) ?: return@mapNotNull null
        row.filterKeys { it != primaryKey && it in tableColumns } + (parentColumn to newParent)
    }

    fun identityKey(row: Row): List<Any?> = IDENTITY_COLUMNS.map { row[it] }

    /** Move the staged recording [stagedName] into files/voice/ as [targetName]. */
    data class FileMove(val stagedName: String, val targetName: String)

    data class AudioPlan(
        /** The rows to insert, with audioFile changed where a recording got a new name. */
        val rows: List<Row>,
        val moves: List<FileMove>,
    )

    /**
     * Decides where each restored voice note's recording goes.
     *
     *  - Its name is free in files/voice/: it keeps the name.
     *  - A file of that name exists with the same bytes (e.g. restoring on the
     *    phone that made the backup, after deleting the note): reuse it.
     *  - A different file has that name: the recording gets a new name
     *    ("voice-1733393712000-restored-1.wav") and the note points to it.
     *    Nothing in files/voice/ is ever overwritten.
     *  - The backup has no recording for it: the note is restored as it is,
     *    and its player says the audio is missing.
     *
     * @param nameTaken whether files/voice/ already has a file of that name
     * @param sameFile whether that existing file has the same bytes as the staged one
     */
    fun placeAudio(
        rows: List<Row>,
        staged: Set<String>,
        nameTaken: (String) -> Boolean,
        sameFile: (String) -> Boolean,
    ): AudioPlan = placeFiles(rows, Backups.AUDIO_FILE, staged, nameTaken, sameFile)

    /**
     * The same rules as [placeAudio], for the file named in any [column]:
     * screenshot images (`imageFile`, files/screenshots/) use them too.
     */
    fun placeFiles(
        rows: List<Row>,
        column: String,
        staged: Set<String>,
        nameTaken: (String) -> Boolean,
        sameFile: (String) -> Boolean,
    ): AudioPlan {
        val moves = mutableListOf<FileMove>()
        val placed = hashMapOf<String, String>() // staged name → name in files/voice/
        val out = rows.map { row ->
            val name = row[column] as? String
            if (name == null || name !in staged) return@map row // `return@map` = "this row's result is"
            // getOrPut: the earlier answer if this recording was placed already, else work it out now.
            val target = placed.getOrPut(name) {
                when {
                    !nameTaken(name) -> name.also { moves += FileMove(name, it) }
                    sameFile(name) -> name // identical file already there: nothing to move
                    else -> generateSequence(1) { it + 1 }
                        .map { renamed(name, it) }
                        .first { !nameTaken(it) && it !in placed.values }
                        .also { moves += FileMove(name, it) }
                }
            }
            // `row + pair` = a copy of the map with that one value set.
            if (target == name) row else row + (column to target)
        }
        return AudioPlan(out, moves)
    }

    /** "voice-1.wav", 2 → "voice-1-restored-2.wav". */
    private fun renamed(name: String, n: Int): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0) "$name-restored-$n" else name.substring(0, dot) + "-restored-$n" + name.substring(dot)
    }
}
