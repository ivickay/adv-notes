package com.advnotes.app.data

import android.content.Context
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.NotebookSummary
import com.advnotes.app.model.TRASH_MILLIS
import com.advnotes.app.model.summary
import com.advnotes.app.model.assetNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

private const val NO_PAGES = "\"pages\":[]"

val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

/** Sync bookkeeping kept next to the notebooks. */
@Serializable
data class SyncState(
    /** notebookId -> Drive file id */
    val remoteIds: Map<String, String> = emptyMap(),
    /** notebookId -> updatedAt of the version that was last synced */
    val syncedAt: Map<String, Long> = emptyMap(),
    /** notebookIds deleted locally that still need deleting on Drive */
    val tombstones: Set<String> = emptySet(),
    val lastSync: Long = 0,
)

/**
 * Stores each notebook as one JSON file in app-private storage. Writes are atomic
 * (write to temp file, then rename) so a crash never leaves a half-written notebook.
 */
class NotebookRepository(context: Context) {
    private val dir = File(context.filesDir, "notebooks").apply { mkdirs() }
    private val syncFile = File(context.filesDir, "sync_state.json")
    private val mutex = Mutex()

    private val _summaries = MutableStateFlow<List<NotebookSummary>>(emptyList())
    val summaries: StateFlow<List<NotebookSummary>> = _summaries

    private val folderFile = File(context.filesDir, "folders.json")
    private val folderSer = kotlinx.serialization.builtins.ListSerializer(com.advnotes.app.model.Folder.serializer())
    private val _folders = MutableStateFlow(runCatching { AppJson.decodeFromString(folderSer, folderFile.readText()) }.getOrDefault(emptyList()))
    val folders: StateFlow<List<com.advnotes.app.model.Folder>> = _folders

    suspend fun updateFolders(block: (List<com.advnotes.app.model.Folder>) -> List<com.advnotes.app.model.Folder>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val l = block(_folders.value)
            val tmp = File(folderFile.path + ".tmp")
            tmp.writeText(AppJson.encodeToString(folderSer, l))
            if (!tmp.renameTo(folderFile)) { folderFile.delete(); tmp.renameTo(folderFile) }
            _folders.value = l
        }
    }

    /** Puts notebooks into [folder] (null: top level). Not an edit, so their dates stay as they are. */
    suspend fun moveTo(ids: Collection<String>, folder: String?) = withContext(Dispatchers.IO) {
        for (id in ids) mutex.withLock {
            val f = file(id)
            val nb = if (f.exists()) runCatching { read(f) }.getOrNull() else null
            if (nb != null && nb.folder != folder) store(nb.copy(folder = folder))
        }
    }

    /**
     * Deletes folder [id]. What is in it, folders included, moves up to where it was; with
     * [trashNotebooks] the folders in it go too and all their notebooks move to the trash.
     */
    suspend fun deleteFolder(id: String, trashNotebooks: Boolean) {
        val tree = com.advnotes.app.model.FolderTree(_folders.value)
        val gone = tree.subtree(id); val up = tree[id]?.parent
        // Kept notebooks of inner folders stay where they are: only [id] itself goes.
        val held = _summaries.value.filter { if (trashNotebooks) it.folder in gone else it.folder == id }.map { it.id }
        if (trashNotebooks) held.forEach { n -> if (_summaries.value.firstOrNull { it.id == n }?.trashedAt == null) trash(n) }
        moveTo(held, up)
        updateFolders { l -> if (trashNotebooks) l.filter { it.id !in gone } else l.filter { it.id != id }.map { if (it.parent == id) it.copy(parent = up) else it } }
    }

    private fun file(id: String) = File(dir, "$id.json")

    /** The notebook's file, for uploading it as it is. */
    fun notebookFile(id: String): File? = file(id).takeIf { it.exists() }

    /**
     * What the library and sync need to know about a notebook file, kept until the file changes.
     * Without it, every return to the library parsed every notebook in full (all their ink) just to
     * list the titles, which made the whole app lag once notebooks grew.
     */
    @Serializable
    private class Info(val file: String, val modified: Long, val length: Long, val summary: NotebookSummary, val assets: List<String>)
    private val infos = ConcurrentHashMap<String, Info>()

    /**
     * [infos] kept on disk, so the library lists the notebooks at once when the app starts instead
     * of showing none until every notebook file has been read in full.
     */
    private val indexFile = File(context.filesDir, "notebook_index.json")
    private val indexSer = kotlinx.serialization.builtins.ListSerializer(Info.serializer())

    init {
        runCatching { AppJson.decodeFromString(indexSer, indexFile.readText()) }.getOrNull()?.let { list ->
            list.forEach { infos[it.file] = it }
            _summaries.value = list.map { it.summary }.sortedByDescending { it.updatedAt }
        }
    }

    @Synchronized
    private fun persistIndex() {
        runCatching {
            val tmp = File(indexFile.path + ".tmp")
            tmp.writeText(AppJson.encodeToString(indexSer, infos.values.toList()))
            if (!tmp.renameTo(indexFile)) { indexFile.delete(); tmp.renameTo(indexFile) }
        }
    }

    private fun remember(f: File, nb: Notebook): Info =
        Info(f.name, f.lastModified(), f.length(), nb.summary(), nb.assetNames()).also { infos[f.name] = it }

    private fun info(f: File): Info? {
        infos[f.name]?.let { if (it.modified == f.lastModified() && it.length == f.length()) return it }
        val nb = runCatching { read(f) }.getOrNull() ?: return null
        return remember(f, nb)
    }

    /** Names of the imported files, pictures and recordings a notebook uses. */
    suspend fun assetsOf(id: String): List<String> = withContext(Dispatchers.IO) { info(file(id))?.assets.orEmpty() }

    /** Summary of one notebook (cheap: cached until its file changes). */
    suspend fun summaryOf(id: String): NotebookSummary? = withContext(Dispatchers.IO) { file(id).takeIf { it.exists() }?.let { info(it)?.summary } }

    // Notebooks are streamed to and from their files: building the whole JSON as one string first
    // took several times the notebook's size in memory on every save.
    @OptIn(ExperimentalSerializationApi::class)
    private fun read(f: File): Notebook = f.inputStream().buffered(1 shl 16).use { AppJson.decodeFromStream(Notebook.serializer(), it) }

    @OptIn(ExperimentalSerializationApi::class)
    private fun writeWhole(f: File, nb: Notebook) = f.outputStream().buffered(1 shl 16).use { AppJson.encodeToStream(Notebook.serializer(), nb, it) }

    /**
     * The JSON of each page of the notebook saved last, kept while the page is unchanged (pages are
     * immutable, so "unchanged" is "the same object"). A save while writing then encodes only the
     * page being written on instead of the whole notebook: it was all of it after every pause, which
     * got slower with every stroke. Only touched under [mutex].
     */
    private class PageJson(val page: com.advnotes.app.model.Page, val bytes: ByteArray)
    private var pageJsonFor: String? = null
    private val pageJson = HashMap<String, PageJson>()

    /** Writes [nb] to [f]: the same JSON as encoding it whole, with unchanged pages copied from [pageJson]. */
    private fun write(f: File, nb: Notebook) {
        val head = AppJson.encodeToString(Notebook.serializer(), nb.copy(pages = emptyList()))
        val at = head.indexOf(NO_PAGES)
        // Inside a JSON string every quote is escaped, so this can only be the pages field itself.
        if (at < 0 || head.indexOf(NO_PAGES, at + 1) >= 0) { writeWhole(f, nb); return }
        if (pageJsonFor != nb.id) { pageJson.clear(); pageJsonFor = nb.id }
        val split = at + NO_PAGES.length - 1   // just before the "]"
        f.outputStream().buffered(1 shl 16).use { out ->
            out.write(head.substring(0, split).toByteArray())
            nb.pages.forEachIndexed { i, p ->
                if (i > 0) out.write(','.code)
                val cached = pageJson[p.id]?.takeIf { it.page === p }
                    ?: PageJson(p, AppJson.encodeToString(com.advnotes.app.model.Page.serializer(), p).toByteArray()).also { pageJson[p.id] = it }
                out.write(cached.bytes)
            }
            out.write(head.substring(split).toByteArray())
        }
        if (pageJson.size > nb.pages.size) pageJson.keys.retainAll(nb.pages.map { it.id }.toSet())
    }
    private val assetRoot = File(context.filesDir, "assets").apply { mkdirs() }

    /** Folder holding a notebook's imported files (PDFs, images) and audio recordings. */
    fun assetDir(notebookId: String) = File(assetRoot, notebookId)
    fun assetFile(notebookId: String, name: String) = File(assetDir(notebookId), name)

    suspend fun refresh() = withContext(Dispatchers.IO) {
        val files = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        val before = infos.values.toSet()
        infos.keys.retainAll(files.map { it.name }.toSet())
        val list = files.mapNotNull { f -> info(f)?.summary }
        if (infos.values.toSet() != before) persistIndex()
        _summaries.value = list.sortedByDescending { it.updatedAt }
    }

    suspend fun load(id: String): Notebook? = withContext(Dispatchers.IO) {
        val f = file(id)
        if (!f.exists()) null else runCatching { read(f) }.getOrNull()
    }

    suspend fun loadAll(): List<Notebook> = withContext(Dispatchers.IO) {
        dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { f ->
            runCatching { read(f) }.getOrNull()
        }
    }

    suspend fun save(nb: Notebook, touch: Boolean = true): Notebook = withContext(Dispatchers.IO) {
        mutex.withLock {
            val toSave = if (touch) nb.copy(updatedAt = System.currentTimeMillis()) else nb
            store(toSave)
            toSave
        }
    }

    /** Writes [nb] as it is; call with [mutex] held. */
    private fun store(nb: Notebook) {
        val tmp = File(dir, "${nb.id}.json.tmp")
        write(tmp, nb)
        if (!tmp.renameTo(file(nb.id))) {
            file(nb.id).delete(); tmp.renameTo(file(nb.id))
        }
        val s = remember(file(nb.id), nb).summary
        persistIndex()
        _summaries.value = (_summaries.value.filter { it.id != nb.id } + s).sortedByDescending { it.updatedAt }
    }

    /** Moves a notebook to the trash (it syncs like any edit, so other devices trash it too). */
    suspend fun trash(id: String) { load(id)?.let { save(it.copy(trashedAt = System.currentTimeMillis())) } }

    suspend fun restore(id: String) { load(id)?.let { save(it.copy(trashedAt = null)) } }

    /** Deletes notebooks that have been in the trash for more than [TRASH_DAYS] days. Returns how many. */
    suspend fun purgeTrash(now: Long = System.currentTimeMillis()): Int {
        val old = _summaries.value.filter { s -> s.trashedAt?.let { now - it > TRASH_MILLIS } == true }
        old.forEach { delete(it.id) }
        return old.size
    }

    suspend fun emptyTrash() { _summaries.value.filter { it.trashedAt != null }.forEach { delete(it.id) } }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            file(id).delete()
            assetDir(id).deleteRecursively()
            _summaries.value = _summaries.value.filter { it.id != id }
            infos.remove(file(id).name); persistIndex()
        }
        updateSyncState { st ->
            if (st.remoteIds.containsKey(id)) st.copy(tombstones = st.tombstones + id) else st
        }
    }

    /** Delete without leaving a tombstone (used when the deletion came from Drive). */
    suspend fun deleteLocalOnly(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            file(id).delete()
            assetDir(id).deleteRecursively()
            _summaries.value = _summaries.value.filter { it.id != id }
            infos.remove(file(id).name); persistIndex()
        }
    }

    suspend fun syncState(): SyncState = withContext(Dispatchers.IO) {
        if (!syncFile.exists()) SyncState()
        else runCatching { AppJson.decodeFromString<SyncState>(syncFile.readText()) }.getOrDefault(SyncState())
    }

    suspend fun updateSyncState(block: (SyncState) -> SyncState) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val cur = if (!syncFile.exists()) SyncState()
            else runCatching { AppJson.decodeFromString<SyncState>(syncFile.readText()) }.getOrDefault(SyncState())
            syncFile.writeText(AppJson.encodeToString(SyncState.serializer(), block(cur)))
        }
    }
}
