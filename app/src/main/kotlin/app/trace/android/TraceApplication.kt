package app.trace.android

import android.app.Application
import app.trace.android.data.TraceDatabase

/**
 * Created by Android once, when the app's process starts, before any screen.
 * It lives as long as the process, so it holds the app-wide objects.
 * Registered in AndroidManifest.xml via android:name=".TraceApplication".
 *
 * `class A : B()` = Java's `class A extends B`.
 */
class TraceApplication : Application() {

    /**
     * The single database for the whole app.
     *
     * `by lazy { ... }` = the block runs the first time `database` is read,
     * and the result is reused after that (thread-safe). Startup stays fast,
     * and there is never a second copy of the database open.
     */
    val database: TraceDatabase by lazy { TraceDatabase.create(this) }
}
