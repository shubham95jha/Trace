package app.trace.android.backup

import app.trace.android.backup.BackupException.Reason
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONException
import org.json.JSONObject

/**
 * One database row, column name → value. Values are what SQLite stores:
 * Long (INTEGER), Double (REAL), String (TEXT), ByteArray (BLOB) or null.
 *
 * `typealias` = just another name for an existing type, for readability.
 *
 * Rows are generic on purpose: the backup copies whatever columns the table
 * has, so when a new column is added to Note (voice notes will add some), it
 * is backed up without any change here.
 */
typealias Row = Map<String, Any?>

/** Facts about a backup, stored inside it as manifest.json. */
data class BackupManifest(
    /** When it was made, ms since 1970 UTC. */
    val createdAt: Long,
    /** "app.trace.android" or "app.trace.android.debug". */
    val appId: String,
    val appVersion: String,
    /** The Room database version the rows came from (2 today). */
    val databaseVersion: Int,
    /** Row count per table. */
    val tableRows: Map<String, Int>,
    /** How many files (voice recordings) the backup holds. 0 in backups without any. */
    val fileCount: Int = 0,
)

/**
 * A file to put into a backup, e.g. a recording. [path] is its name inside
 * the backup ("voice/voice-1733393712000.wav"); [open] is called once, while
 * writing, so the file is streamed rather than loaded into memory.
 */
class PayloadFile(val path: String, val open: () -> InputStream)

/** Everything inside a backup, decrypted (files are handed out separately, see BackupPayload.read). */
data class BackupContents(
    val manifest: BackupManifest,
    val tables: Map<String, List<Row>>,
    /** Paths of the files the backup held (e.g. "voice/voice-1733393712000.wav"), as read. */
    val files: List<String> = emptyList(),
)

/**
 * What goes inside the encryption: a plain zip file holding
 *
 *     manifest.json          BackupManifest
 *     tables/notes.jsonl     one JSON object per line, one line per note, every column
 *     tables/conversation_segments.jsonl   who said what (database version 4 and later)
 *     tables/fixes.jsonl, tables/correction_events.jsonl   fix list and corrections (version 8 and later)
 *     files/voice/<name>     each voice note's and conversation's recording, byte for byte
 *
 * Why a zip: it's a standard container Java and Android read and write
 * themselves, it can hold the audio files that are coming, and text compresses
 * well. Why JSON Lines: readable with any tool once decrypted, and one line per
 * row can be written and read without holding a giant JSON tree in memory.
 * JSON comes from org.json, which is part of Android (no library in the app).
 */
object BackupPayload {

    const val PAYLOAD_VERSION = 1
    private const val MANIFEST = "manifest.json"
    private const val TABLE_PREFIX = "tables/"
    private const val TABLE_SUFFIX = ".jsonl"
    private const val FILE_PREFIX = "files/"

    /**
     * File paths we accept: one folder name, one file name, letters, digits,
     * dot, dash and underscore only. Anything else (like "../../databases/trace.db")
     * is ignored, so a crafted backup can't write outside the restore folder.
     */
    private val SAFE_PATH = Regex("[A-Za-z0-9_-]+/[A-Za-z0-9_-][A-Za-z0-9._-]*")

    fun isSafePath(path: String): Boolean = SAFE_PATH.matches(path) && ".." !in path

    fun write(out: OutputStream, contents: BackupContents, files: List<PayloadFile> = emptyList()) {
        // ZipOutputStream.close() also closes `out`, which (for an
        // EncryptingStream) writes the last segment.
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(manifestJson(contents.manifest).toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            for ((table, rows) in contents.tables) {
                zip.putNextEntry(ZipEntry(TABLE_PREFIX + table + TABLE_SUFFIX))
                val writer = zip.bufferedWriter(Charsets.UTF_8)
                for (row in rows) {
                    writer.write(rowJson(row).toString())
                    writer.write("\n")
                }
                writer.flush() // not close(): that would close the whole zip
                zip.closeEntry()
            }

            // Recordings: WAV barely compresses, so use the fastest level.
            zip.setLevel(1)
            for (file in files) {
                require(isSafePath(file.path)) { "Unsafe path ${file.path}" }
                zip.putNextEntry(ZipEntry(FILE_PREFIX + file.path))
                file.open().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /**
     * Reads a decrypted payload. Each file is handed to [onFile] with its path
     * and a stream of its bytes (read it, don't close it); by default files are
     * skipped. Unknown or unsafe zip entries are skipped too.
     */
    fun read(
        input: InputStream,
        onFile: (path: String, bytes: InputStream) -> Unit = { _, _ -> },
    ): BackupContents {
        var manifest: BackupManifest? = null
        val tables = linkedMapOf<String, List<Row>>()
        val files = mutableListOf<String>()
        try {
            ZipInputStream(input).use { zip ->
                // generateSequence calls the lambda until it returns null:
                // here, "every entry in the zip".
                for (entry in generateSequence { zip.nextEntry }) {
                    val name = entry.name
                    when {
                        name == MANIFEST -> {
                            manifest = readManifest(String(zip.readBytes(), Charsets.UTF_8))
                        }
                        name.startsWith(TABLE_PREFIX) && name.endsWith(TABLE_SUFFIX) -> {
                            val table = name.removePrefix(TABLE_PREFIX).removeSuffix(TABLE_SUFFIX)
                            // Not `use`: closing this reader would close the zip.
                            val reader = BufferedReader(InputStreamReader(zip, Charsets.UTF_8))
                            tables[table] = reader.lineSequence()
                                .filter { it.isNotBlank() }
                                .map { parseRow(JSONObject(it)) }
                                .toList()
                        }
                        name.startsWith(FILE_PREFIX) && isSafePath(name.removePrefix(FILE_PREFIX)) -> {
                            val path = name.removePrefix(FILE_PREFIX)
                            onFile(path, zip)
                            files += path
                        }
                        else -> Unit // unknown entry: skip
                    }
                }
            }
        } catch (e: JSONException) {
            throw BackupException(Reason.DAMAGED, "Unreadable data inside the backup", e)
        }
        val m = manifest ?: throw BackupException(Reason.DAMAGED, "Backup has no manifest")
        return BackupContents(m, tables, files)
    }

    private fun manifestJson(m: BackupManifest) = JSONObject().apply {
        put("payloadVersion", PAYLOAD_VERSION)
        put("createdAt", m.createdAt)
        put("app", JSONObject().put("id", m.appId).put("version", m.appVersion))
        put("database", JSONObject().put("version", m.databaseVersion))
        put("files", m.fileCount)
        put("tables", JSONObject().apply {
            for ((table, count) in m.tableRows) put(table, JSONObject().put("rows", count))
        })
    }

    private fun readManifest(text: String): BackupManifest {
        val json = JSONObject(text)
        val version = json.getInt("payloadVersion")
        if (version > PAYLOAD_VERSION) {
            throw BackupException(Reason.NEWER_FORMAT, "Payload version $version is newer than $PAYLOAD_VERSION")
        }
        val tables = json.getJSONObject("tables")
        return BackupManifest(
            createdAt = json.getLong("createdAt"),
            appId = json.getJSONObject("app").getString("id"),
            appVersion = json.getJSONObject("app").getString("version"),
            databaseVersion = json.getJSONObject("database").getInt("version"),
            tableRows = tables.keys().asSequence().associateWith { tables.getJSONObject(it).getInt("rows") },
            fileCount = json.optInt("files", 0),
        )
    }

    /**
     * One row → JSON. null must be written as JSONObject.NULL: org.json's
     * put(key, null) would remove the key instead.
     * A BLOB becomes {"base64": "..."}, since JSON has no bytes type.
     */
    private fun rowJson(row: Row) = JSONObject().apply {
        for ((column, value) in row) {
            put(
                column,
                when (value) {
                    null -> JSONObject.NULL
                    is Long, is Double, is String -> value
                    is Int -> value.toLong()
                    is ByteArray -> JSONObject().put("base64", Base64.getEncoder().encodeToString(value))
                    else -> throw IllegalArgumentException("Column $column has unsupported type ${value::class}")
                },
            )
        }
    }

    /** The reverse of rowJson. Numbers come back as Long when whole, else Double. */
    private fun parseRow(json: JSONObject): Row {
        val row = linkedMapOf<String, Any?>()
        for (column in json.keys()) {
            row[column] = when (val value = json.get(column)) {
                JSONObject.NULL -> null
                is String -> value
                is Int -> value.toLong()
                is Long -> value
                is Number -> value.toDouble()
                is JSONObject -> Base64.getDecoder().decode(value.getString("base64"))
                else -> throw BackupException(Reason.DAMAGED, "Unexpected value in column $column")
            }
        }
        return row
    }
}
