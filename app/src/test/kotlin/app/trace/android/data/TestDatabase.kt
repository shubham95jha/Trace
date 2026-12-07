package app.trace.android.data

import android.database.Cursor
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.Types
import org.json.JSONArray
import org.json.JSONObject

/**
 * A real SQLite database on the PC (sqlite-jdbc, in memory), with the two
 * doors the app's code expects, so the app's own database code runs on it
 * unchanged:
 *
 *  - [connection]: androidx.sqlite's `SQLiteConnection`, what Room 2.8's
 *    generated code talks to (the AutoMigrations, and Room's schema check
 *    `onValidateSchema`, the check the phone runs after every upgrade).
 *  - [support]: the older `SupportSQLiteDatabase`, what our hand-written
 *    migrations (`TraceDatabase.MIGRATION_4_5` ...) and the backup's
 *    `TableAccess` reads use. Only the calls those need are implemented
 *    (execSQL, query); anything else fails loudly.
 *
 * Every statement run through either door is also appended to [log].
 */
class TestDatabase(url: String = "jdbc:sqlite::memory:") : AutoCloseable {

    /** In memory, or a file (SnapshotUpgradeTest opens a copy of a real database). */
    val jdbc: Connection = DriverManager.getConnection(url)
    val log = mutableListOf<String>()

    fun exec(sql: String) {
        log += sql
        jdbc.createStatement().use { it.execute(sql) }
    }

    /** Runs [sql] with [args] bound as SQLite values (Long, Double, String, ByteArray or null). */
    fun exec(sql: String, args: List<Any?>) {
        log += sql
        jdbc.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, v -> bind(st, i + 1, v) }
            st.execute()
        }
    }

    /** Every row of [table] in rowid order, column name -> value, read the same way TableAccess does. */
    fun rows(table: String): List<Map<String, Any?>> = query("SELECT * FROM `$table` ORDER BY rowid").rows

    fun count(table: String): Int = query("SELECT COUNT(*) FROM `$table`").rows.single().values.single().let { (it as Long).toInt() }

    fun tables(): Set<String> =
        query("SELECT name FROM sqlite_master WHERE type = 'table'").rows.map { it["name"] as String }
            .filterNot { it.startsWith("sqlite_") || it == "room_master_table" || it == "android_metadata" }
            .toSet()

    class Result(val columns: List<String>, val rows: List<Map<String, Any?>>)

    fun query(sql: String, args: List<Any?> = emptyList()): Result =
        jdbc.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, v -> bind(st, i + 1, v) }
            st.executeQuery().use { rs ->
                val meta = rs.metaData
                val columns = (1..meta.columnCount).map { meta.getColumnName(it) }
                val rows = buildList {
                    while (rs.next()) add(columns.indices.associate { columns[it] to value(rs, it + 1) }.let(::LinkedHashMap))
                }
                Result(columns, rows)
            }
        }

    override fun close() = jdbc.close()

    // ---------------------------------------------------------------------
    // Building a database of a given version from the committed schema files
    // ---------------------------------------------------------------------

    /** Creates every table and index of schema [version] exactly as Room would on a new install. */
    fun createVersion(version: Int) {
        val db = Schemas.database(version)
        for (e in db.getJSONArray("entities").objects()) {
            val table = e.getString("tableName")
            exec(e.getString("createSql").replace("\${TABLE_NAME}", table))
            for (index in e.optJSONArray("indices")?.objects().orEmpty()) {
                exec(index.getString("createSql").replace("\${TABLE_NAME}", table))
            }
        }
        for (q in db.getJSONArray("setupQueries").strings()) exec(q)
        exec("PRAGMA user_version = $version")
    }

    // ---------------------------------------------------------------------
    // androidx.sqlite SQLiteConnection (Room 2.8's generated code)
    // ---------------------------------------------------------------------

    val connection: SQLiteConnection = object : SQLiteConnection {
        override fun prepare(sql: String): SQLiteStatement {
            log += sql
            return JdbcStatement(jdbc, sql)
        }

        override fun inTransaction(): Boolean = !jdbc.autoCommit

        override fun close() = Unit // the test closes the database itself
    }

    private class JdbcStatement(jdbc: Connection, sql: String) : SQLiteStatement {
        private val st = jdbc.prepareStatement(sql)
        private var rs: ResultSet? = null
        private var executed = false

        override fun bindBlob(index: Int, value: ByteArray) = st.setBytes(index, value)
        override fun bindDouble(index: Int, value: Double) = st.setDouble(index, value)
        override fun bindLong(index: Int, value: Long) = st.setLong(index, value)
        override fun bindText(index: Int, value: String) = st.setString(index, value)
        override fun bindNull(index: Int) = st.setNull(index, Types.NULL)

        override fun step(): Boolean {
            if (!executed) {
                executed = true
                if (!st.execute()) return false // not a query: done in one step
                rs = st.resultSet
            }
            return rs?.next() ?: false
        }

        // SQLiteStatement columns count from 0, JDBC's from 1.
        private fun current() = checkNotNull(rs) { "No row: call step() first" }
        override fun getBlob(index: Int): ByteArray = current().getBytes(index + 1)
        override fun getDouble(index: Int): Double = current().getDouble(index + 1)
        override fun getLong(index: Int): Long = current().getLong(index + 1)
        override fun getText(index: Int): String = current().getString(index + 1)
        override fun isNull(index: Int): Boolean = current().getObject(index + 1) == null
        override fun getColumnCount(): Int = (rs?.metaData ?: st.metaData)?.columnCount ?: 0
        override fun getColumnName(index: Int): String = (rs?.metaData ?: st.metaData).getColumnName(index + 1)
        override fun getColumnType(index: Int): Int = when (current().getObject(index + 1)) {
            null -> 5 // SQLITE_DATA_NULL
            is Int, is Long -> 1 // SQLITE_DATA_INTEGER
            is Float, is Double -> 2 // SQLITE_DATA_FLOAT
            is ByteArray -> 4 // SQLITE_DATA_BLOB
            else -> 3 // SQLITE_DATA_TEXT
        }

        override fun reset() {
            rs?.close()
            rs = null
            executed = false
        }

        override fun clearBindings() = st.clearParameters()

        override fun close() {
            rs?.close()
            st.close()
        }
    }

    // ---------------------------------------------------------------------
    // SupportSQLiteDatabase (hand-written migrations, TableAccess reads)
    // ---------------------------------------------------------------------

    val support: SupportSQLiteDatabase = Proxy.newProxyInstance(
        SupportSQLiteDatabase::class.java.classLoader,
        arrayOf(SupportSQLiteDatabase::class.java),
    ) { _, method, args ->
        val a = args.orEmpty()
        when {
            method.name == "execSQL" && a.size == 1 -> exec(a[0] as String)
            method.name == "execSQL" && a.size == 2 -> exec(a[0] as String, (a[1] as Array<*>).toList())
            method.name == "query" && a.size == 1 && a[0] is String -> cursor(query(a[0] as String))
            method.name == "query" && a.size == 2 && a[0] is String -> cursor(query(a[0] as String, (a[1] as Array<*>?).orEmpty().toList()))
            method.name == "toString" -> "TestDatabase.support"
            method.name == "hashCode" -> System.identityHashCode(this)
            method.name == "equals" -> a[0] === this
            else -> throw UnsupportedOperationException("TestDatabase.support doesn't implement ${method.name}")
        }
    } as SupportSQLiteDatabase

    /** An android.database.Cursor over an already-read result: only what TableAccess calls. */
    private fun cursor(result: Result): Cursor {
        var position = -1
        fun cell(i: Int): Any? = result.rows[position][result.columns[i]]
        return Proxy.newProxyInstance(Cursor::class.java.classLoader, arrayOf(Cursor::class.java)) { _, method, args ->
            val a = args.orEmpty()
            when (method.name) {
                "moveToNext" -> (++position < result.rows.size)
                "moveToFirst" -> { position = 0; result.rows.isNotEmpty() }
                "getCount" -> result.rows.size
                "getColumnCount" -> result.columns.size
                "getColumnName" -> result.columns[a[0] as Int]
                "getColumnNames" -> result.columns.toTypedArray()
                "getColumnIndex" -> result.columns.indexOf(a[0] as String)
                "getColumnIndexOrThrow" -> result.columns.indexOf(a[0] as String).also { require(it >= 0) { "No column ${a[0]}" } }
                "getType" -> when (cell(a[0] as Int)) {
                    null -> Cursor.FIELD_TYPE_NULL
                    is Long -> Cursor.FIELD_TYPE_INTEGER
                    is Double -> Cursor.FIELD_TYPE_FLOAT
                    is ByteArray -> Cursor.FIELD_TYPE_BLOB
                    else -> Cursor.FIELD_TYPE_STRING
                }
                "isNull" -> cell(a[0] as Int) == null
                "getString" -> cell(a[0] as Int)?.toString()
                "getLong" -> (cell(a[0] as Int) as Number).toLong()
                "getInt" -> (cell(a[0] as Int) as Number).toInt()
                "getDouble" -> (cell(a[0] as Int) as Number).toDouble()
                "getBlob" -> cell(a[0] as Int) as ByteArray?
                "close" -> Unit
                "isClosed" -> false
                "toString" -> "TestDatabase.cursor"
                "hashCode" -> System.identityHashCode(result)
                "equals" -> false
                else -> throw UnsupportedOperationException("TestDatabase cursor doesn't implement ${method.name}")
            }
        } as Cursor
    }

    companion object {
        /** SQLite keeps a type per value; give back what Android's Cursor would: Long, Double, String, ByteArray or null. */
        fun value(rs: ResultSet, column: Int): Any? = when (val v = rs.getObject(column)) {
            is Int -> v.toLong()
            is Short -> v.toLong()
            is Float -> v.toDouble()
            else -> v
        }

        fun bind(st: java.sql.PreparedStatement, index: Int, v: Any?) = when (v) {
            null -> st.setNull(index, Types.NULL)
            is Long -> st.setLong(index, v)
            is Int -> st.setLong(index, v.toLong())
            is Boolean -> st.setLong(index, if (v) 1 else 0)
            is Double -> st.setDouble(index, v)
            is String -> st.setString(index, v)
            is ByteArray -> st.setBytes(index, v)
            else -> error("Unsupported value $v")
        }
    }
}

/** The schema files Room writes at every build (app/schemas/, committed). Tests run in the app/ folder. */
object Schemas {
    val dir = File("schemas/app.trace.android.data.TraceDatabase")

    /** The newest schema version that exists as a file: the version current main ships. */
    val latest: Int
        get() = dir.listFiles().orEmpty().mapNotNull { it.name.removeSuffix(".json").toIntOrNull() }.max()

    fun database(version: Int): JSONObject = JSONObject(File(dir, "$version.json").readText()).getJSONObject("database")

    fun entities(version: Int): Map<String, JSONObject> =
        database(version).getJSONArray("entities").objects().associateBy { it.getString("tableName") }

    /** Column names of [table] in schema [version], in table order; empty if the table doesn't exist then. */
    fun columns(version: Int, table: String): List<String> =
        entities(version)[table]?.getJSONArray("fields")?.objects()?.map { it.getString("columnName") }.orEmpty()

    /** The value SQLite gives an existing row for [column] when the column is added later. */
    fun defaultValue(version: Int, table: String, column: String): Any? {
        val field = entities(version).getValue(table).getJSONArray("fields").objects().single { it.getString("columnName") == column }
        val text = if (field.has("defaultValue")) field.getString("defaultValue") else return null
        return when (field.getString("affinity")) {
            "INTEGER" -> text.toLong()
            "REAL" -> text.toDouble()
            else -> text.removeSurrounding("'")
        }
    }
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }
