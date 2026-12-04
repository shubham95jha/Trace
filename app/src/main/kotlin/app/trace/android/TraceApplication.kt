package app.trace.android

import android.app.Application
import app.trace.android.data.NoteRepository
import app.trace.android.data.TraceDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Created by Android once, when the app's process starts, before any screen.
 * It lives as long as the process, so it holds the app-wide objects.
 * Registered in AndroidManifest.xml via android:name=".TraceApplication".
 *
 * `class A : B()` = Java's `class A extends B`.
 */
class TraceApplication : Application() {

    /**
     * A coroutine scope that lives as long as the app, for work that must not
     * be cut short when a screen closes (saving a note from the popup).
     * Screens have their own scopes (viewModelScope), which are cancelled when
     * the screen goes away.
     *
     * SupervisorJob: one failed task doesn't cancel the others.
     * Dispatchers.Default: a pool of background threads.
     */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * The single database for the whole app.
     *
     * `by lazy { ... }` = the block runs the first time `database` is read,
     * and the result is reused after that (thread-safe). Startup stays fast,
     * and there is never a second copy of the database open.
     */
    val database: TraceDatabase by lazy { TraceDatabase.create(this) }

    /** What screens use to read and write notes. */
    val notes: NoteRepository by lazy { NoteRepository(database.noteDao(), appScope) }
}
