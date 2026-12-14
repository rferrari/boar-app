package team.sopa.boar.documents

import team.sopa.boar.app.safeScope

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import team.sopa.boar.app.BoarServices
import team.sopa.boar.engine.rag.DocumentImport
import team.sopa.boar.engine.rag.KnowledgeBase

data class DocumentsState(
    val collections: List<KnowledgeBase.Collection> = emptyList(),
    /** null, "reading", "chunking" or "embedding". */
    val stage: String? = null,
    val done: Int = 0,
    val total: Int = 0,
    val error: String? = null,
    /** The collection just imported, for "Ask about them" (Personal Files); null once dismissed or on the next import. */
    val imported: String? = null,
    /** The collection being added now, and those waiting (adam, Nov 12): name and file count. */
    val running: String? = null,
    val waiting: List<Triple<Long, String, Int>> = emptyList(),
)

/** My imports (port of PersonalDocumentsManager.tsx): import files, each as its own import; read its stored text, remove it. */
class DocumentsViewModel(app: Application) : AndroidViewModel(app) {
    private val services = BoarServices.get(app)
    private val reader = DocumentReader(app)
    private val _state = MutableStateFlow(DocumentsState())
    val state: StateFlow<DocumentsState> = _state

    init { refresh() }

    fun dismissImported() = _state.update { it.copy(imported = null) }

    fun refresh() = _state.update { it.copy(collections = services.knowledgeBase.collections()) }

    private val queue = team.sopa.boar.engine.rag.ImportQueue<List<Uri>>()

    /**
     * Each picked file is its own import, named after the file (adam, Dec 14: no collection name, no collections). While one
     * pick is being added, the next waits its turn (up to five); otherwise it starts now.
     */
    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        // Also while one waits: between an import's end and the next start, a new one joins the end instead of running
        // beside the waiting one (validator D-3).
        if (_state.value.stage != null || !queue.waiting.isEmpty()) {
            // It joins the queue now, in order; its first file's name is read from the provider on IO, then shown
            // (CodeRabbit on PR 195: never a provider query on the main thread).
            if (!queue.add("…", uris.size, uris)) {
                _state.update { it.copy(error = team.sopa.boar.ui.I18n.t(getApplication(), "native.docs.queueFull")) }
                return
            }
            val id = queue.waiting.last().id
            publishQueue()
            safeScope.launch(Dispatchers.IO) {
                val first = runCatching { reader.nameAndSize(uris.first()).first }.getOrDefault("document")
                kotlinx.coroutines.withContext(Dispatchers.Main) { if (queue.rename(id, first)) publishQueue() }
            }
            return
        }
        start(uris)
    }

    fun removeWaiting(id: Long) { queue.remove(id); publishQueue() }

    private fun publishQueue() = _state.update { it.copy(waiting = queue.waiting.map { w -> Triple(w.id, w.name, w.files) }) }

    private fun runNextImport() {
        val next = queue.next() ?: return
        publishQueue()
        start(next.payload)
    }

    /**
     * The saved imports, read inside the state update that publishes them: an update that lost to a removal's refresh is
     * computed again and reads again, so an older list never brings a removed import back (CodeRabbit on PR 195).
     */
    private fun saved() = runCatching { services.knowledgeBase.collections() }.getOrNull()

    private fun start(uris: List<Uri>) {
        _state.update { it.copy(stage = "reading", error = null, done = 0, total = 0, imported = null, running = null) }
        safeScope.launch(Dispatchers.IO) {
            val added = ArrayList<String>()
            val errors = ArrayList<String>()
            try {
                for (uri in uris) {
                    var name = runCatching { reader.nameAndSize(uri).first }.getOrDefault("document")
                    try {
                        _state.update { it.copy(stage = "reading", running = name, done = 0, total = 0) }
                        val file = reader.read(uri)
                        name = team.sopa.boar.engine.rag.ImportNames.unique(file.name, services.knowledgeBase.collections().map { it.name })
                        _state.update { it.copy(stage = "chunking", running = name) }
                        DocumentImport.import(services.knowledgeBase, services::embed, listOf(file), name, onProgress = { d, t ->
                            _state.update { it.copy(stage = "embedding", done = d, total = t) }
                        })
                        services.vault.record { f -> f.copy(documents = f.documents + 1) }
                        added += name
                        // Each one shows in the list as it finishes, not when the whole pick has.
                        _state.update { it.copy(collections = saved() ?: it.collections) }
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) {
                        // One file that can't be read doesn't stop the others.
                        errors += "$name: " + reader.messageFor(e)
                    }
                }
            } finally {
                // The list is published with the cleared name, so a finished import's name is never free for the next one
                // (CodeRabbit on PR 195).
                val imported = added.firstOrNull()?.let { if (added.size == 1) it else "$it +${added.size - 1}" }
                _state.update { it.copy(stage = null, running = null, collections = saved() ?: it.collections, imported = imported, error = errors.joinToString("\n").ifEmpty { null }) }
                // Worked or failed, the next waiting pick starts (on the main thread, which owns the queue).
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) { runNextImport() }
            }
        }
    }

    /** exportCollection: the collection's passages as JSON, handed to the share sheet. */
    suspend fun exportIntent(col: KnowledgeBase.Collection): android.content.Intent = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        // A folder per export: the file keeps the collection's name, and a later export can't overwrite one still being shared.
        val dir = java.io.File(app.cacheDir, "exports/${System.currentTimeMillis()}").apply { mkdirs() }
        val file = java.io.File(dir, DocumentImport.slug(col.name).ifEmpty { "collection" } + ".json")
        file.writeText(DocumentImport.exportJson(services.knowledgeBase.collectionDocs(col.id)))
        services.vault.record { f -> f.copy(exports = f.exports + 1) }
        val uri = androidx.core.content.FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, team.sopa.boar.ui.I18n.t(app, "native.documents.shareTitle", "name" to col.name))
    }

    /** An import's stored text, passage by passage (the inspect page). */
    suspend fun passages(id: String): List<team.sopa.boar.engine.rag.CollectionDoc> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        services.knowledgeBase.collectionPassages(id)
    }

    fun remove(id: String) {
        safeScope.launch(Dispatchers.IO) { services.knowledgeBase.deleteCollection(id); refresh() }
    }
}
