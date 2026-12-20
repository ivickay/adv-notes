package com.advnotes.app.sync

import com.advnotes.app.i18n.tr

import android.content.Context
import com.advnotes.app.ai.AiException
import com.advnotes.app.ai.Http
import com.advnotes.app.ai.await
import com.advnotes.app.ai.errorMessage
import com.advnotes.app.ai.obj
import com.advnotes.app.ai.str
import com.advnotes.app.data.AppJson
import com.advnotes.app.data.NotebookRepository
import com.advnotes.app.data.SettingsStore
import com.advnotes.app.model.Notebook
import kotlinx.coroutines.async
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.add
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody

sealed interface SyncStatus {
    data object Idle : SyncStatus
    data object Running : SyncStatus
    data class Done(val at: Long, val summary: String) : SyncStatus
    data class Error(val message: String) : SyncStatus
    data object NeedsSignIn : SyncStatus
}

/**
 * Backup of everything to an "Adv Notes backup" folder in the user's Google Drive, and restoring it. Uses the narrow
 * `drive.file` scope: the app can only see files it created.
 *
 * Only ever one way at a time, and never deleting anything on this device: what is on Drive is found by listing it
 * each time, so a folder deleted on Drive means a fresh backup, not deleted notes. Each file goes up on its own and
 * straight from storage, so a backup that is stopped carries on where it was next time.
 */
class DriveSync(
    private val context: Context,
    private val repo: NotebookRepository,
    private val settings: SettingsStore,
) {
    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val FOLDER_NAME = "Adv Notes backup"
        /** Copies of notebooks deleted on this device are kept this long. */
        private const val KEEP_GONE = 30L * 24 * 3600 * 1000
        /** Preferences that come along: everything about how the app looks and works, nothing about accounts. */
        private val PREFS = listOf("settings", "custom_colors", "tool_state", "lesson_links", "last_page")
        private val PRIVATE = Regex("(?i)provider|model|drive|autosync|token|secret|account|apikey|mcp")
        private const val API = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        private val JSON = "application/json".toMediaType()
    }

    private val _status = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val status: StateFlow<SyncStatus> = _status
    private val mutex = Mutex()

    val authRequest: AuthorizationRequest = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(SCOPE)))
        .build()

    /** If the result has a resolution the UI must launch it (consent screen). */
    suspend fun authorize(): AuthorizationResult =
        Identity.getAuthorizationClient(context).authorize(authRequest).await()

    /** For tests: the connection to Drive, and the sign-in. */
    @androidx.annotation.VisibleForTesting internal var client: okhttp3.OkHttpClient = Http.client
    @androidx.annotation.VisibleForTesting internal var tokenOverride: (suspend () -> String?)? = null

    /** Done and all of what is being backed up or restored now; null when nothing is. */
    private val _progress = MutableStateFlow<Pair<Int, Int>?>(null)
    val progress: StateFlow<Pair<Int, Int>?> = _progress
    /** Backups go on when the screen that asked for one is left. */
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val stateFile = java.io.File(context.filesDir, "backup_state.json")
    @kotlinx.serialization.Serializable private class Local(val gone: Map<String, Long> = emptyMap())

    private suspend fun token(): String? = tokenOverride?.invoke() ?: runCatching {
        val r = authorize()
        if (r.hasResolution()) null else r.accessToken
    }.getOrNull()

    suspend fun disconnect() {
        token()?.let { t ->
            runCatching {
                Http.client.newCall(
                    Request.Builder().url("https://oauth2.googleapis.com/revoke?token=$t")
                        .post("".toRequestBody(null)).build()
                ).await().close()
            }
        }
        settings.update { it.copy(driveAccount = null, autoSync = false) }
        settings.setSecret("backup_folder", null)
        repo.updateSyncState { com.advnotes.app.data.SyncState() }
        SyncWorker.schedule(context, false)
        _status.value = SyncStatus.Idle
    }

    /** Backs up what changed. With [budgetMs] it stops after about that long, to be carried on with the next one. */
    suspend fun sync(budgetMs: Long = Long.MAX_VALUE): SyncStatus = scope.async { mutex.withLock { run(budgetMs) { backup(it, budgetMs) } } }.await()

    /** Brings back from Drive what isn't on this device: notebooks, their files, folders, stickers and settings. */
    suspend fun restore(): SyncStatus = scope.async { mutex.withLock { run(Long.MAX_VALUE) { restoreFrom(it) } } }.await()

    /** Whether the last [sync] left something for next time. */
    @Volatile var unfinished = false; private set

    private suspend fun run(budgetMs: Long, work: suspend (String) -> String): SyncStatus {
        if (settings.state.value.driveAccount == null) return SyncStatus.Idle
        _status.value = SyncStatus.Running
        val result = try {
            val t = token()
            if (t == null) SyncStatus.NeedsSignIn else SyncStatus.Done(System.currentTimeMillis(), work(t))
        } catch (e: Exception) {
            SyncStatus.Error(e.message ?: e.toString())
        } finally { _progress.value = null }
        _status.value = result
        return result
    }

    private data class Remote(val fileId: String, val kind: String, val notebookId: String?, val asset: String?, val props: Map<String, String>)

    private suspend fun backup(token: String, budgetMs: Long): String {
        val started = System.currentTimeMillis()
        fun late() = System.currentTimeMillis() - started > budgetMs
        val folder = folderId(token)!!
        val remote = listRemote(token, folder)
        val notebooks = remote.filter { it.kind == "notebook" }.associateBy { it.notebookId }
        val assets = remote.filter { it.kind == "asset" }.associateBy { it.notebookId + "/" + it.asset }
        repo.refresh()
        val local = repo.summaries.value.sortedByDescending { it.updatedAt }
        // What has to go up: notebooks whose file isn't the one on Drive, then the files they use.
        val todo = ArrayList<suspend () -> Unit>()
        for (nb in local) {
            val f = repo.notebookFile(nb.id) ?: continue
            val r = notebooks[nb.id]
            val m = f.lastModified(); val l = f.length()
            if (r == null || r.props["modified"] != m.toString() || r.props["length"] != l.toString()) todo += {
                put(token, folder, r?.fileId, "${nb.title.replace('/', '-')}.advnote.json", f, "application/json",
                    mapOf("kind" to "notebook", "notebookId" to nb.id, "modified" to m.toString(), "length" to l.toString(), "updatedAt" to nb.updatedAt.toString()))
            }
        }
        for (nb in local) for (name in repo.assetsOf(nb.id)) {
            val f = repo.assetFile(nb.id, name)
            if (f.exists() && "${nb.id}/$name" !in assets) todo += {
                put(token, folder, null, "$name.advnote-asset", f, "application/octet-stream", mapOf("kind" to "asset", "notebookId" to nb.id, "asset" to name))
            }
        }
        var done = 0
        _progress.value = 0 to todo.size
        for (step in todo) {
            if (late()) break
            // A dropped connection is tried again a few times before giving up.
            var tries = 0
            while (true) {
                try { step(); break } catch (e: java.io.IOException) { if (++tries >= 4) throw e; kotlinx.coroutines.delay(2000L * tries) }
            }
            done++; _progress.value = done to todo.size
        }
        unfinished = done < todo.size
        // The rest: folders, stickers and settings, and which notebooks there were.
        val extras = extras(local.map { it.id })
        val old = remote.firstOrNull { it.kind == "extras" }
        if (old?.props?.get("hash") != extras.hashCode().toString()) {
            val f = java.io.File.createTempFile("extras", ".json", context.cacheDir)
            try { f.writeText(extras); put(token, folder, old?.fileId, "Folders, stickers and settings.json", f, "application/json", mapOf("kind" to "extras", "hash" to extras.hashCode().toString(), "at" to System.currentTimeMillis().toString(), "notebooks" to local.size.toString())) }
            finally { f.delete() }
        }
        // Copies of notebooks no longer here are kept a while, in case.
        val here = local.mapTo(HashSet()) { it.id }
        val now = System.currentTimeMillis()
        val was = runCatching { AppJson.decodeFromString(Local.serializer(), stateFile.readText()).gone }.getOrDefault(emptyMap())
        val gone = notebooks.keys.filterNotNull().filter { it !in here }.associateWith { was[it] ?: now }
        var cleared = 0
        if (!unfinished) for ((id, since) in gone) if (now - since > KEEP_GONE) {
            deleteRemote(token, notebooks[id]!!.fileId); remote.filter { it.kind == "asset" && it.notebookId == id }.forEach { deleteRemote(token, it.fileId) }; cleared++
        }
        stateFile.writeText(AppJson.encodeToString(Local.serializer(), Local(gone.filter { now - it.value <= KEEP_GONE })))
        return when {
            unfinished -> tr("{0} of {1} backed up, the rest follows", done, todo.size)
            done == 0 -> tr("Everything is backed up")
            else -> tr("{0} backed up", done)
        }
    }

    @kotlinx.serialization.Serializable
    private class Extras(
        val notebooks: List<String>, val folders: List<com.advnotes.app.model.Folder>,
        val stickers: String? = null, val prefs: Map<String, Map<String, kotlinx.serialization.json.JsonElement>> = emptyMap(),
    )

    private fun extras(ids: List<String>): String {
        val prefs = PREFS.associateWith { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE).all.filterKeys { !PRIVATE.containsMatchIn(it) }.mapNotNull { (k, v) ->
                val e = when (v) {
                    is Boolean -> buildJsonObject { put("b", v) }; is Int -> buildJsonObject { put("i", v) }; is Long -> buildJsonObject { put("l", v) }
                    is Float -> buildJsonObject { put("f", v) }; is String -> buildJsonObject { put("s", v) }
                    is Set<*> -> buildJsonObject { putJsonArray("set") { v.forEach { add(it.toString()) } } }
                    else -> null
                }
                e?.let { k to it }
            }.toMap()
        }
        val stickers = java.io.File(context.filesDir, "stickers.json").takeIf { it.exists() }?.readText()
        return AppJson.encodeToString(Extras.serializer(), Extras(ids.sorted(), repo.folders.value, stickers, prefs))
    }

    private suspend fun restoreFrom(token: String): String {
        val folder = folderId(token, create = false) ?: throw AiException(tr("There's no backup on this Google Drive yet."))
        val remote = listRemote(token, folder)
        val extras = remote.firstOrNull { it.kind == "extras" }?.let { r ->
            runCatching { AppJson.decodeFromString(Extras.serializer(), call(token, Request.Builder().url("$API/files/${r.fileId}?alt=media"))) }.getOrNull()
        }
        repo.refresh()
        val here = repo.summaries.value.mapTo(HashSet()) { it.id }
        // The notebooks there were at the last backup; without that list, all there are.
        val wanted = extras?.notebooks?.toSet()
        val missing = remote.filter { it.kind == "notebook" && it.notebookId !in here && (wanted == null || it.notebookId in wanted) }
        val files = remote.filter { it.kind == "asset" && (it.notebookId in here || missing.any { m -> m.notebookId == it.notebookId }) }
            .filter { !repo.assetFile(it.notebookId!!, it.asset!!).exists() }
        var done = 0; val total = missing.size + files.size
        _progress.value = 0 to total
        var books = 0
        for (r in missing) {
            val nb = runCatching { AppJson.decodeFromString(Notebook.serializer(), call(token, Request.Builder().url("$API/files/${r.fileId}?alt=media"))) }.getOrNull()
            if (nb != null) { repo.save(nb, touch = false); books++ }
            _progress.value = ++done to total
        }
        for (r in files) { downloadTo(token, r.fileId, repo.assetFile(r.notebookId!!, r.asset!!)); _progress.value = ++done to total }
        if (extras != null) {
            repo.updateFolders { now -> now + extras.folders.filter { f -> now.none { it.id == f.id } } }
            extras.stickers?.let { com.advnotes.app.ink.StickerBook.merge(it) }
            for ((name, values) in extras.prefs) {
                val e = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
                for ((k, v) in values) {
                    if (PRIVATE.containsMatchIn(k)) continue
                    val o = v as? kotlinx.serialization.json.JsonObject ?: continue
                    val p = o.values.firstOrNull() as? kotlinx.serialization.json.JsonPrimitive
                    when (o.keys.firstOrNull()) {
                        "b" -> p?.content?.toBooleanStrictOrNull()?.let { e.putBoolean(k, it) }
                        "i" -> p?.content?.toIntOrNull()?.let { e.putInt(k, it) }
                        "l" -> p?.content?.toLongOrNull()?.let { e.putLong(k, it) }
                        "f" -> p?.content?.toFloatOrNull()?.let { e.putFloat(k, it) }
                        "s" -> p?.content?.let { e.putString(k, it) }
                        "set" -> e.putStringSet(k, o["set"]!!.jsonArray.map { it.str()!! }.toSet())
                    }
                }
                e.commit()
            }
            settings.reload()
            com.advnotes.app.ui.CustomColors.reload()
        }
        return tr("{0} notebooks and {1} files restored", books, files.size)
    }

    private suspend fun call(token: String, b: Request.Builder): String {
        val r = client.newCall(b.header("Authorization", "Bearer $token").build()).await()
        r.use {
            val body = it.body?.string().orEmpty()
            if (!it.isSuccessful) throw AiException(tr("Drive: ") + errorMessage(it.code, body))
            return body
        }
    }

    private suspend fun folderId(token: String, create: Boolean = true): String? {
        settings.secret("backup_folder")?.let { id ->
            val ok = runCatching {
                val body = call(token, Request.Builder().url("$API/files/$id?fields=id,trashed"))
                Http.json.parseToJsonElement(body).jsonObject["trashed"].str() != "true"
            }.getOrDefault(false)
            if (ok) return id
        }
        val q = "name = '$FOLDER_NAME' and mimeType = 'application/vnd.google-apps.folder' and trashed = false"
        val url = "$API/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", q).addQueryParameter("fields", "files(id)").addQueryParameter("spaces", "drive").build()
        val found = Http.json.parseToJsonElement(call(token, Request.Builder().url(url))).jsonObject["files"]
            ?.jsonArray?.firstOrNull()?.obj()?.get("id").str()
        if (found == null && !create) return null
        val id = found ?: run {
            val meta = buildJsonObject { put("name", FOLDER_NAME); put("mimeType", "application/vnd.google-apps.folder") }
            val body = call(token, Request.Builder().url("$API/files?fields=id").post(meta.toString().toRequestBody(JSON)))
            Http.json.parseToJsonElement(body).jsonObject["id"].str()!!
        }
        settings.setSecret("backup_folder", id)
        return id
    }

    private suspend fun put(token: String, folder: String, existing: String?, name: String, file: java.io.File, mime: String, props: Map<String, String>): String {
        val meta = buildJsonObject {
            put("name", name)
            if (existing == null) putJsonArray("parents") { add(folder) }
            putJsonObject("appProperties") { props.forEach { (k, v) -> put(k, v) } }
        }
        // A resumable upload: the file is sent straight from storage, however big.
        val start = Request.Builder()
            .url(if (existing == null) "$UPLOAD/files?uploadType=resumable&fields=id" else "$UPLOAD/files/$existing?uploadType=resumable&fields=id")
            .header("X-Upload-Content-Type", mime).header("X-Upload-Content-Length", file.length().toString())
            .method(if (existing == null) "POST" else "PATCH", meta.toString().toRequestBody(JSON))
            .header("Authorization", "Bearer $token").build()
        val at = client.newCall(start).await().use {
            if (!it.isSuccessful) throw AiException(tr("Drive: ") + errorMessage(it.code, it.body?.string().orEmpty()))
            it.header("Location") ?: throw AiException(tr("Drive: ") + "no upload address")
        }
        val body = call(token, Request.Builder().url(at).put(file.asRequestBody(mime.toMediaType())))
        return Http.json.parseToJsonElement(body).jsonObject["id"].str() ?: existing!!
    }

    private suspend fun listRemote(token: String, folder: String): List<Remote> {
        val out = ArrayList<Remote>()
        var pageToken: String? = null
        do {
            val url = "$API/files".toHttpUrl().newBuilder()
                .addQueryParameter("q", "'$folder' in parents and trashed = false")
                .addQueryParameter("fields", "nextPageToken,files(id,appProperties)")
                .addQueryParameter("pageSize", "1000")
                .apply { pageToken?.let { addQueryParameter("pageToken", it) } }
                .build()
            val o = Http.json.parseToJsonElement(call(token, Request.Builder().url(url))).jsonObject
            o["files"]?.jsonArray?.forEach { f ->
                val fo = f.obj() ?: return@forEach
                val props = fo["appProperties"].obj()?.mapValues { it.value.str().orEmpty() } ?: return@forEach
                out += Remote(fo["id"].str()!!, props["kind"] ?: "notebook", props["notebookId"], props["asset"], props)
            }
            pageToken = o["nextPageToken"].str()
        } while (pageToken != null)
        return out
    }

    private suspend fun downloadTo(token: String, fileId: String, dest: java.io.File) {
        val r = client.newCall(
            Request.Builder().url("$API/files/$fileId?alt=media").header("Authorization", "Bearer $token").build()
        ).await()
        r.use {
            if (!it.isSuccessful) throw AiException(tr("Drive: ") + errorMessage(it.code, it.body?.string().orEmpty()))
            dest.parentFile?.mkdirs()
            val tmp = java.io.File(dest.path + ".part")
            it.body!!.byteStream().use { input -> tmp.outputStream().use { o -> input.copyTo(o) } }
            if (!tmp.renameTo(dest)) { dest.delete(); tmp.renameTo(dest) }
        }
    }

    private suspend fun deleteRemote(token: String, fileId: String) {
        runCatching { call(token, Request.Builder().url("$API/files/$fileId").delete()) }
    }
}
