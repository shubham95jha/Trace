package app.trace.android.backup

import android.content.ContentValues
import android.database.Cursor
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Reads and writes whole rows of a table without knowing its columns in
 * advance. This is what lets the backup follow the Note entity automatically:
 * whatever columns Room created for it are the columns that get copied.
 *
 * Works on Room's own connection (`openHelper.writableDatabase`), so it sees
 * exactly the database the app uses. Table names come only from our own
 * constants, never from a file, so building SQL with them is safe.
 */
internal class TableAccess(private val db: SupportSQLiteDatabase) {

    data class Column(val name: String, val isPrimaryKey: Boolean)

    /** The table's columns, from SQLite's own description of it. */
    fun columns(table: String): List<Column> =
        db.query("PRAGMA table_info(`$table`)").use { c ->
            val name = c.getColumnIndexOrThrow("name")
            val pk = c.getColumnIndexOrThrow("pk")
            buildList { while (c.moveToNext()) add(Column(c.getString(name), c.getInt(pk) > 0)) }
        }

    /** Every row, oldest first, every column. */
    fun readAll(table: String, orderBy: String): List<Row> =
        db.query("SELECT * FROM `$table` ORDER BY $orderBy").use { c ->
            buildList { while (c.moveToNext()) add(rowAt(c)) }
        }

    /** The identity keys (see RestorePlanner) of every row in [table]. */
    fun identityKeys(table: String, columns: List<String>): Set<List<Any?>> {
        val select = columns.joinToString { "`$it`" }
        return db.query("SELECT $select FROM `$table`").use { c ->
            buildSet { while (c.moveToNext()) add(columns.indices.map { valueAt(c, it) }) }
        }
    }

    /** Whether [table] exists (a database from before it was added doesn't have it). */
    fun hasTable(table: String): Boolean =
        db.query("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf<Any?>(table)).use { it.moveToFirst() }

    /** Runs one SQL statement of our own (never text from a backup), e.g. TraceDatabase.ADOPT_ATTACHED_IMAGES_SQL. */
    fun exec(sql: String) = db.execSQL(sql)

    /** Inserts one row and returns its new id; throws if SQLite refuses it (e.g. a required column is missing). */
    fun insert(table: String, row: Row): Long {
        val values = ContentValues(row.size)
        for ((column, value) in row) {
            when (value) {
                null -> values.putNull(column)
                is Long -> values.put(column, value)
                is Double -> values.put(column, value)
                is String -> values.put(column, value)
                is ByteArray -> values.put(column, value)
                else -> error("Unsupported value type in column $column")
            }
        }
        val id = db.insert(table, SQLiteDatabase.CONFLICT_ABORT, values)
        if (id == -1L) throw SQLException("Insert into $table refused")
        return id
    }

    private fun rowAt(c: Cursor): Row {
        val row = linkedMapOf<String, Any?>()
        for (i in 0 until c.columnCount) row[c.getColumnName(i)] = valueAt(c, i)
        return row
    }

    /** SQLite stores a type per value, not per column; keep whatever is there. */
    private fun valueAt(c: Cursor, i: Int): Any? = when (c.getType(i)) {
        Cursor.FIELD_TYPE_NULL -> null
        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
        Cursor.FIELD_TYPE_BLOB -> c.getBlob(i)
        else -> c.getString(i)
    }
}
