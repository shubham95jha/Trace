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
            dropped += row.keys.filter { it != primaryKey && it !in tableColumns }
        }
        return Plan(toInsert, present, dropped)
    }

    fun identityKey(row: Row): List<Any?> = IDENTITY_COLUMNS.map { row[it] }
}
