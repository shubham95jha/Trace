package app.trace.android.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * The database: which tables exist (entities) and the schema version.
 *
 * `abstract class`: Room generates the concrete subclass (TraceDatabase_Impl).
 *
 * version = 1. When a table changes, the version goes up and Room needs a
 * migration. We will never use fallbackToDestructiveMigration(), which
 * "fixes" a version mismatch by deleting every note.
 */
@Database(entities = [Note::class], version = 1)
abstract class TraceDatabase : RoomDatabase() {

    abstract fun noteDao(): NoteDao

    /**
     * `companion object` = Kotlin's home for what Java would make `static`.
     * Called as TraceDatabase.create(context).
     */
    companion object {
        fun create(context: Context): TraceDatabase =
            // File: /data/data/<applicationId>/databases/trace.db
            // (app-private; other apps cannot read it)
            Room.databaseBuilder(context, TraceDatabase::class.java, "trace.db").build()
    }
}
