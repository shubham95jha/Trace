package app.trace.android.models

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.trace.ai.AiModels
import app.trace.android.TraceApplication
import app.trace.android.ai.AiServices
import app.trace.android.conversation.Conversations
import app.trace.android.errors.ErrorLog
import app.trace.android.voice.TranscriptionQueue
import app.trace.speech.ModelCatalog
import app.trace.speech.ModelFile
import app.trace.speech.ModelPack
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One model's line on the screen. */
data class PackStatus(val pack: ModelPack, val installed: Boolean)

data class ModelsState(
    val packs: List<PackStatus> = emptyList(),
    /** What's happening now, e.g. "Checking decoder.int8.onnx"; null = idle. */
    val busy: String? = null,
    /** 0..1 while copying, null otherwise. */
    val progress: Float? = null,
    /** Outcome of the last import, one line per model or problem. */
    val report: List<String> = emptyList(),
)

/**
 * Every model the screen can import: the speech packs, then the two AI models
 * (decision 100). An AI model is one `.litertlm` file, described as a one-file
 * pack so the same checked, hash-while-copying installer handles it.
 */
val importablePacks: List<ModelPack> = ModelCatalog.all + AiModels.all.map { model ->
    ModelPack(model.folder, model.title, listOf(ModelFile(model.fileName, model.sizeBytes, model.sha256)))
}

/**
 * The Speech models screen's logic: shows which models are installed, and
 * imports picked files. The file-picking happens on the screen (Android's
 * picker returns `content://` links, Uris); this class turns them into
 * [PickedFile]s and hands them to [ModelInstaller], which does the checking.
 */
class ModelsViewModel(
    private val installer: ModelInstaller,
    private val contentResolver: ContentResolver,
    private val transcription: TranscriptionQueue,
    private val conversations: Conversations,
    private val ai: AiServices,
) : ViewModel() {

    private var importJob: Job? = null

    private val _state = MutableStateFlow(ModelsState())
    val state: StateFlow<ModelsState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { importablePacks.forEach(installer::recover) }
            refresh()
        }
    }

    /** The user picked a folder (ACTION_OPEN_DOCUMENT_TREE). Its subfolders are searched too. */
    fun importFolder(treeUri: Uri) = runImport { listTree(treeUri) }

    /** The user picked one or more files (ACTION_OPEN_DOCUMENT, multiple). */
    fun importFiles(uris: List<Uri>) = runImport { uris.mapNotNull(::describe) }

    private fun runImport(findFiles: () -> List<PickedFile>) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = "Looking at the files…", report = emptyList()) }
        importJob = viewModelScope.launch {
            val report = mutableListOf<String>()
            try {
                val picked = withContext(Dispatchers.IO) { findFiles() }
                val plan = installer.match(importablePacks, picked)
                if (plan.complete.isEmpty() && plan.incomplete.isEmpty()) {
                    report += "No model files found there. Trace looks for: " +
                        importablePacks.flatMap { pack -> pack.files.map { it.name } }.joinToString()
                }
                for ((pack, sources) in plan.complete) {
                    try {
                        withContext(Dispatchers.IO) {
                            installer.install(pack, sources) { copied ->
                                val mb = "${ModelInstaller.megabytes(copied)} of ${ModelInstaller.megabytes(pack.totalBytes)} MB"
                                _state.update {
                                    it.copy(busy = "Copying and checking ${pack.title}… $mb", progress = copied.toFloat() / pack.totalBytes)
                                }
                            }
                        }
                        report += "✓ ${pack.title}: imported and checked."
                    } catch (e: ModelImportException) {
                        report += "✗ ${pack.title}: ${e.message}"
                    }
                }
                for ((pack, missing) in plan.incomplete) {
                    report += "✗ ${pack.title}: also needs ${missing.joinToString()} (same folder or same pick)."
                }
                for (name in plan.wrongSize) {
                    report += "✗ $name: wrong size. A half-copied file, or a different model's file with the same name."
                }
                if (plan.complete.isNotEmpty()) {
                    report += "You can now delete the copy you imported from (e.g. in Download)."
                    transcription.modelsChanged() // waiting voice notes get transcribed now
                    conversations.kickIfPending() // and waiting conversations (this screen is on top, so the service may start)
                    ai.modelsChanged() // search starts indexing; Ask finds Gemma
                }
            } catch (e: CancellationException) {
                // Cancel button or screen closed: the installer has already removed its
                // half-copied temporary folder; the previous model (if any) is untouched.
                report += "Import cancelled. Nothing was changed."
                throw e
            } catch (e: Exception) {
                // IOException (storage), SecurityException (access to the picked file withdrawn)...
                Log.e(TAG, "Import failed", e)
                ErrorLog.caught(ErrorLog.Feature.MODEL_IMPORT, e)
                report += "✗ Import failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                _state.update { it.copy(busy = null, progress = null, report = report) }
                refresh()
            }
        }
    }

    private suspend fun refresh() {
        val packs = withContext(Dispatchers.IO) {
            importablePacks.map { PackStatus(it, installer.isInstalled(it)) }
        }
        _state.update { it.copy(packs = packs) }
    }

    /** Name and size of one picked file. */
    private fun describe(uri: Uri): PickedFile? {
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            val name = cursor.getString(0) ?: return null
            val size = if (cursor.isNull(1)) -1L else cursor.getLong(1)
            return PickedFile(name, size) { open(uri) }
        }
        return null
    }

    /**
     * Every file in the picked folder and its subfolders (up to 3 levels, enough
     * for `models/hinglish-swift/tokens.txt`). A tree Uri can't be listed like a
     * normal folder: we ask its provider for each folder's children by document id.
     */
    private fun listTree(treeUri: Uri): List<PickedFile> {
        val found = mutableListOf<PickedFile>()
        fun walk(documentId: String, depth: Int) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
            )
            contentResolver.query(children, columns, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val name = cursor.getString(1) ?: continue
                    if (cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (depth < 3 && !name.startsWith(".")) walk(id, depth + 1)
                    } else {
                        val size = if (cursor.isNull(3)) -1L else cursor.getLong(3)
                        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                        found += PickedFile(name, size) { open(uri) }
                    }
                }
            }
        }
        walk(DocumentsContract.getTreeDocumentId(treeUri), depth = 1)
        return found
    }

    /** Stops a running import (a 2.6 GB copy takes a minute or more). */
    fun cancelImport() {
        importJob?.cancel()
    }

    private fun open(uri: Uri) = contentResolver.openInputStream(uri) ?: throw FileNotFoundException("Can't open $uri")

    companion object {
        private const val TAG = "Trace"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as TraceApplication
                ModelsViewModel(ModelInstaller(app.speechModels.root), app.contentResolver, app.transcription, app.conversations, app.ai)
            }
        }
    }
}
