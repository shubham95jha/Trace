package app.trace.android.screenshots

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import app.trace.android.data.NoteRepository
import app.trace.android.errors.ErrorLog
import java.io.File
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Screenshot notes: everything between "an image arrived" and "a note with its
 * text is saved". One per app (TraceApplication.screenshots).
 *
 * Images arrive two ways:
 *  - "Import images" (Android's photo picker; no permission: Trace sees only
 *    the images you pick) -> [importPicked];
 *  - auto-import, if you turned it on: [scan] looks for new files in the
 *    Screenshots folder each time Trace comes on screen, and a background job
 *    (ScreenshotWatch) runs it when Android reports new images.
 * Both go through the Inbox, then [processInbox] reads each image and saves the note.
 */
class Screenshots(
    private val context: Context,
    private val notes: NoteRepository,
    private val appScope: CoroutineScope,
    // New screenshot notes may want an AI title (decision 376). Called only while Trace is in use: after
    // "Import images", "Save to Trace" and when Trace comes on screen; never from the background watch or at
    // process start (a background job can start the process too).
    private val onNewNotes: () -> Unit = {},
    /** True while the notes database is freshly damaged: images "without a note" stay (decision 825). */
    private val keepUnused: () -> Boolean = { false },
) {
    val store = ImageStore(File(context.filesDir, "screenshots"))
    private val inbox = Inbox(File(context.filesDir, "screenshots-inbox"))
    val settings = ScreenshotSettings(context)

    // One OCR run at a time (two would double the memory for nothing), and one scan at a time.
    private val processing = Mutex()
    private val scanning = Mutex()

    /** How many images are waiting to be read; 0 when idle. For the status line. */
    private val _waiting = MutableStateFlow(0)
    val waiting: StateFlow<Int> = _waiting

    /** Outcomes worth telling you about (shown as a short message). */
    sealed interface Event {
        data class Imported(val added: Int, val duplicates: Int, val failed: Int) : Event
        data class OcrFailed(val reason: String) : Event
    }

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 8)
    val events: SharedFlow<Event> = _events

    // -----------------------------------------------------------------------
    // Arriving
    // -----------------------------------------------------------------------

    /** Images picked with the photo picker. Copied in at once, then read in the background. */
    fun importPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        appScope.launch(Dispatchers.IO) {
            val queued = mutableListOf<String>()
            var duplicates = 0
            var failed = 0
            for (uri in uris) {
                when (val r = addToInbox(uri, pickerMeta(uri))) {
                    is Inbox.AddResult.Added -> queued += r.hash
                    Inbox.AddResult.Duplicate -> duplicates++
                    Inbox.AddResult.TooLarge, null -> failed++
                }
            }
            // Returns once the inbox is empty, so every queued image has been handled
            // (by this call or one already running); a note exists now for each one that worked.
            processInbox()
            val added = queued.count { notes.hasImageHash(it) }
            _events.tryEmit(Event.Imported(added, duplicates, failed + queued.size - added))
            if (added > 0) onNewNotes()
        }
    }

    /** How [importOne] went. */
    enum class Saved { ADDED, ALREADY, FAILED }

    /**
     * One image from the Ask screen's "Save to Trace" (decision 434): saved exactly like a picked image
     * (same folder, same text reading, dated when it was taken), but waited for, so the screen can say
     * how it went. No message on [events]: the Ask screen says it itself.
     */
    suspend fun importOne(uri: Uri): Saved = withContext(Dispatchers.IO) {
        when (val r = addToInbox(uri, pickerMeta(uri))) {
            is Inbox.AddResult.Added -> {
                processInbox()
                if (notes.hasImageHash(r.hash)) Saved.ADDED.also { onNewNotes() } else Saved.FAILED
            }
            Inbox.AddResult.Duplicate -> Saved.ALREADY
            Inbox.AddResult.TooLarge, null -> Saved.FAILED
        }
    }

    /** How [attachToNote] went. */
    enum class Attached { ATTACHED, NO_TEXT, TOO_LARGE, FAILED }

    /** [attachToNote] in the app-wide scope: it finishes even if the note is closed meanwhile. */
    fun attachInBackground(noteId: Long, uri: Uri): kotlinx.coroutines.Deferred<Attached> =
        appScope.async { attachToNote(noteId, uri) }

    /** Several picked images (decision 624), one after another in the order picked; each one's outcome. */
    fun attachAllInBackground(noteId: Long, uris: List<Uri>): kotlinx.coroutines.Deferred<List<Attached>> =
        appScope.async { uris.map { attachToNote(noteId, it) } }

    /**
     * An image picked in a text note's editor (decision 370): copied into `files/screenshots/` as a WebP,
     * its text read with the same OCR as screenshots, and both put on the note. The typed text is never
     * touched. Waited for, so the editor can say how it went. Goes after the note's other images (decision 624).
     */
    suspend fun attachToNote(noteId: Long, uri: Uri): Attached = withContext(Dispatchers.IO) {
        val copy = File.createTempFile("attach-", ".part", context.cacheDir)
        try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            var size = 0L
            val input = context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("No stream for $uri")
            java.security.DigestInputStream(input, digest).use { source ->
                copy.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        size += n
                        if (size > Inbox.MAX_BYTES) return@withContext Attached.TOO_LARGE
                        out.write(buffer, 0, n)
                    }
                }
            }
            val hash = ScreenshotRules.hex(digest.digest())
            val bitmap = store.decode(copy)
            try {
                // One OCR run at a time, shared with screenshot import (two would double the memory).
                val text = processing.withLock {
                    try {
                        Ocr().use { it.read(bitmap) }
                    } catch (e: Exception) {
                        Log.e(TAG, "OCR failed for an attached image", e)
                        "" // keep the image without text rather than losing it
                    }
                }
                val name = ScreenshotRules.attachedImageFileName(System.currentTimeMillis(), hash, ZoneId.systemDefault())
                store.save(bitmap, name)
                when {
                    // The note was deleted meanwhile: the file goes at the next start's clean-up.
                    !notes.attachImage(noteId, name, hash, text) -> Attached.FAILED
                    text.isBlank() -> Attached.NO_TEXT
                    else -> Attached.ATTACHED
                }
            } finally {
                bitmap.recycle()
            }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't attach an image to a note", e)
            Attached.FAILED
        } finally {
            copy.delete()
        }
    }

    /**
     * Looks for screenshots added since the last scan (auto-import only).
     * Does nothing if auto-import is off or Trace may not see photos.
     */
    suspend fun scan() = withContext(Dispatchers.IO) {
        if (!settings.autoImport || mediaAccess(context) == MediaAccess.NONE) return@withContext
        scanning.withLock {
            val nowSec = System.currentTimeMillis() / 1000
            var state = settings.scanState(nowSec)
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_ADDED,
            )
            try {
                context.contentResolver.query(
                    collection,
                    projection,
                    "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Images.Media.DATE_ADDED} >= ?",
                    arrayOf(ScreenshotRules.PATH_LIKE, state.queryFrom().toString()),
                    "${MediaStore.Images.Media.DATE_ADDED} ASC, ${MediaStore.Images.Media._ID} ASC",
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        val dateAdded = cursor.getLong(4)
                        if (state.isDone(id)) continue
                        if (ScreenshotRules.isScreenshotPath(cursor.getString(2))) {
                            val name = cursor.getString(1)
                            val info = ScreenshotRules.parseName(name, ZoneId.systemDefault())
                            val takenAt = ScreenshotRules.takenAt(
                                dateTakenMs = if (cursor.isNull(3)) null else cursor.getLong(3),
                                nameTime = info.takenAt,
                                dateAddedSec = dateAdded,
                                nowMs = System.currentTimeMillis(),
                            )
                            val result = addToInbox(ContentUris.withAppendedId(collection, id), Inbox.Meta(takenAt, info.app))
                            Log.i(TAG, "Auto-import $name: $result")
                        }
                        state = state.record(id, dateAdded)
                        settings.saveScanState(state)
                    }
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "Screenshot scan: no permission", e) // revoked in Settings meanwhile
            }
            Unit
        }
        processInbox()
    }

    /** Null = couldn't be read (logged). */
    private suspend fun addToInbox(uri: Uri, meta: Inbox.Meta): Inbox.AddResult? = try {
        val input = context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("No stream for $uri")
        inbox.add(input, meta) { hash -> notes.hasImageHash(hash) }
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't import $uri", e)
        ErrorLog.caught(ErrorLog.Feature.SCREENSHOT_IMPORT, e)
        null
    }

    /** What the photo picker tells about an image: its file name (maybe a screenshot's) and date taken. */
    private fun pickerMeta(uri: Uri): Inbox.Meta {
        var name: String? = null
        var dateTaken: Long? = null
        try {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_TAKEN),
                null, null, null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0)
                    dateTaken = if (c.isNull(1)) null else c.getLong(1)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "No details for $uri", e) // the image itself can still be imported
        }
        val info = ScreenshotRules.parseName(name, ZoneId.systemDefault())
        return Inbox.Meta(ScreenshotRules.takenAt(dateTaken, info.takenAt, null, System.currentTimeMillis()), info.app)
    }

    // -----------------------------------------------------------------------
    // Reading
    // -----------------------------------------------------------------------

    /**
     * Reads every waiting image and saves its note. Safe to call any time and
     * from anywhere; a second call while one runs simply waits, then finds the
     * inbox empty.
     */
    suspend fun processInbox() = withContext(Dispatchers.Default) {
        processing.withLock {
            var entries = inbox.entries()
            if (entries.isEmpty()) return@withLock
            var ocr: Ocr? = null
            try {
                while (entries.isNotEmpty()) {
                    for ((index, entry) in entries.withIndex()) {
                        _waiting.value = entries.size - index
                        if (ocr == null) ocr = Ocr()
                        process(entry, ocr)
                    }
                    entries = inbox.entries() // more may have arrived meanwhile
                }
            } finally {
                ocr?.close()
                _waiting.value = 0
            }
        }
    }

    private suspend fun process(entry: Inbox.Entry, ocr: Ocr) {
        if (notes.hasImageHash(entry.hash)) { // saved meanwhile (e.g. picked and auto-imported at once)
            inbox.remove(entry)
            return
        }
        val bitmap = try {
            store.decode(entry.image)
        } catch (e: Exception) {
            Log.w(TAG, "Not a readable image: ${entry.image.name}", e)
            ErrorLog.caught(ErrorLog.Feature.SCREENSHOT_IMPORT, e)
            inbox.remove(entry)
            return
        }
        try {
            val text = try {
                ocr.read(bitmap)
            } catch (e: Exception) {
                // Keep the image as a note without text rather than losing it; say so once.
                Log.e(TAG, "OCR failed for ${entry.image.name}", e)
                ErrorLog.caught(ErrorLog.Feature.OCR, e)
                _events.tryEmit(Event.OcrFailed(e.message ?: e.javaClass.simpleName))
                ""
            }
            val name = ScreenshotRules.imageFileName(entry.meta.takenAt, entry.hash, ZoneId.systemDefault())
            store.save(bitmap, name)
            notes.addScreenshot(name, entry.hash, text, entry.meta.takenAt, entry.meta.sourceApp)
            inbox.remove(entry)
        } finally {
            bitmap.recycle()
        }
    }

    // -----------------------------------------------------------------------
    // Life cycle
    // -----------------------------------------------------------------------

    /** At app start (background): finish images left waiting, delete images of deleted notes. */
    suspend fun recoverAndClean() = withContext(Dispatchers.IO) {
        inbox.cleanLeftovers()
        val referenced = notes.allImageFiles() // before asking keepUnused: reading the notes is what finds the damage
        if (!keepUnused()) store.cleanUnused(referenced, System.currentTimeMillis())
        if (inbox.count() > 0) processInbox()
    }

    /** Each time Trace comes on screen: catch up on screenshots, and make sure the background watch is set. */
    fun onAppVisible() {
        onNewNotes() // screenshots the background watch imported while Trace was away
        if (!settings.autoImport) return
        ScreenshotWatch.arm(context, ScreenshotWatch.Arm.IF_MISSING)
        appScope.launch {
            scan()
            onNewNotes()
        }
    }

    fun enableAutoImport() {
        settings.enable(System.currentTimeMillis() / 1000)
        ScreenshotWatch.arm(context, ScreenshotWatch.Arm.IF_MISSING)
    }

    fun disableAutoImport() {
        settings.disable()
        ScreenshotWatch.cancel(context)
    }

    private companion object {
        const val TAG = "Trace"
    }
}
