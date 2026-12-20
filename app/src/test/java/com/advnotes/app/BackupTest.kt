package com.advnotes.app

import com.advnotes.app.model.Folder
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.Page
import com.advnotes.app.model.Stroke
import com.advnotes.app.sync.SyncStatus
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A Google Drive kept in memory: the few calls the backup makes, answered the way Drive answers them. */
class FakeDrive : Interceptor {
    class F(val id: String, var name: String, val parents: List<String>, var props: Map<String, String>, var data: ByteArray = ByteArray(0), var trashed: Boolean = false, val folder: Boolean = false)
    val files = LinkedHashMap<String, F>()
    private var n = 0
    private val pending = HashMap<String, Pair<String?, JSONObject>>()
    /** Upload calls; one that is reached when this is 0 fails. */
    var uploadsLeft = Int.MAX_VALUE
    var uploads = 0

    private fun ok(r: okhttp3.Request, body: String, code: Int = 200, location: String? = null) = Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code).message("x")
        .apply { location?.let { header("Location", it) } }.body(body.toResponseBody("application/json".toMediaType())).build()

    override fun intercept(chain: Interceptor.Chain): Response {
        val r = chain.request(); val u = r.url; val path = u.encodedPath
        fun body() = Buffer().also { r.body?.writeTo(it) }.readByteArray()
        fun json(f: F) = JSONObject().put("id", f.id).put("trashed", f.trashed).put("appProperties", JSONObject(f.props))
        when {
            path.startsWith("/upload-session/") -> {
                if (uploadsLeft-- <= 0) return ok(r, """{"error":{"message":"network gone"}}""", 503)
                val (existing, meta) = pending.remove(path)!!
                val f = existing?.let { files[it]!! } ?: F("f${++n}", meta.getString("name"), listOf(meta.getJSONArray("parents").getString(0)), emptyMap()).also { files[it.id] = it }
                meta.optJSONObject("appProperties")?.let { p -> f.props = p.keys().asSequence().associateWith { p.getString(it) } }
                f.data = body(); uploads++
                return ok(r, json(f).toString())
            }
            path.startsWith("/upload/drive/v3/files") -> {
                val s = "/upload-session/${++n}"
                pending[s] = path.removePrefix("/upload/drive/v3/files").removePrefix("/").ifEmpty { null } to JSONObject(String(body()))
                return ok(r, "{}", location = "https://fake$s")
            }
            path == "/drive/v3/files" && r.method == "POST" -> {
                val m = JSONObject(String(body())); val f = F("d${++n}", m.getString("name"), emptyList(), emptyMap(), folder = true); files[f.id] = f
                return ok(r, json(f).toString())
            }
            path == "/drive/v3/files" -> {
                val q = u.queryParameter("q")!!
                val l = if (q.startsWith("name =")) files.values.filter { it.folder && !it.trashed && q.contains("'${it.name}'") }
                else { val parent = q.substringAfter("'").substringBefore("'"); files.values.filter { parent in it.parents && !it.trashed } }
                return ok(r, JSONObject().put("files", JSONArray(l.map(::json))).toString())
            }
            path.startsWith("/drive/v3/files/") -> {
                val f = files[path.substringAfterLast('/')] ?: return ok(r, """{"error":{"message":"not found"}}""", 404)
                if (r.method == "DELETE") { files.remove(f.id); return ok(r, "") }
                if (u.queryParameter("alt") == "media") return Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("x").body(f.data.toResponseBody(null)).build()
                return ok(r, json(f).toString())
            }
        }
        return ok(r, """{"error":{"message":"unknown $path"}}""", 400)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupTest {
    private val app get() = AdvNotesApp.instance
    private val drive = FakeDrive()

    @Before fun setUp() {
        com.advnotes.app.data.SettingsStore.secretsOverride = { it.getSharedPreferences("test-secrets", 0) }
        app.drive.client = OkHttpClient.Builder().addInterceptor(drive).build()
        app.drive.tokenOverride = { "t" }
        app.settings.update { it.copy(driveAccount = "me@example.com") }
    }
    @After fun tearDown() { app.drive.tokenOverride = null; app.settings.update { it.copy(driveAccount = null) } }

    private fun ink() = List(30) { Stroke(color = -0x1000000, width = 3f, pts = FloatArray(60) { i -> i * 3f + it }) }
    private fun fill() = runBlocking {
        com.advnotes.app.ink.StickerBook.all.value.forEach { com.advnotes.app.ink.StickerBook.remove(it.id) }
        val f = Folder(name = "Year 3"); val g = Folder(name = "Power Systems", parent = f.id)
        app.repo.updateFolders { listOf(f, g) }
        repeat(5) { app.repo.save(Notebook(id = "n$it", title = "Notes $it", folder = if (it < 3) g.id else null, pages = listOf(Page(strokes = ink())))) }
        File(app.repo.assetDir("n1").apply { mkdirs() }, "lecture.pdf").writeBytes(ByteArray(300_000) { (it % 251).toByte() })
        app.repo.save(app.repo.load("n1")!!.let { it.copy(pages = it.pages + Page(background = com.advnotes.app.model.PageBackground("lecture.pdf", 0))) })
        app.settings.update { it.copy(appName = "Peter's Notes", penColors = "ff112233.ff223344.ff334455.ff445566.ff556677") }
        com.advnotes.app.ink.StickerBook.add(ink().take(2))
        f to g
    }
    private fun wipe() = runBlocking {
        app.repo.summaries.value.forEach { app.repo.deleteLocalOnly(it.id) }
        app.repo.updateFolders { emptyList() }
        com.advnotes.app.ink.StickerBook.all.value.forEach { com.advnotes.app.ink.StickerBook.remove(it.id) }
        app.settings.update { it.copy(appName = "Blank", penColors = "") }
    }

    @Test fun backupAndRestoreBringBackEverything() = runBlocking {
        val (f, g) = fill()
        val r = app.drive.sync()
        assertTrue("$r", r is SyncStatus.Done)
        assertEquals("5 notebooks, a PDF and the rest", 7, drive.files.values.count { !it.folder })
        // Again: nothing changed, nothing goes up.
        val before = drive.uploads
        app.drive.sync(); assertEquals(before, drive.uploads)
        // One changes: only that one.
        app.repo.save(app.repo.load("n4")!!.copy(title = "Changed")); app.drive.sync()
        assertEquals("only that notebook", before + 1, drive.uploads)

        wipe()
        assertTrue(app.drive.restore() is SyncStatus.Done)
        app.repo.refresh()
        assertEquals(5, app.repo.summaries.value.size)
        assertEquals("Changed", app.repo.load("n4")!!.title)
        assertEquals(g.id, app.repo.load("n0")!!.folder)
        assertEquals(setOf(f, g), app.repo.folders.value.toSet())
        assertEquals(300_000L, app.repo.assetFile("n1", "lecture.pdf").length())
        assertEquals(1, com.advnotes.app.ink.StickerBook.all.value.size)
        assertEquals("Peter's Notes", app.settings.state.value.appName)
        assertTrue(app.settings.state.value.penColors.startsWith("ff112233"))
        assertEquals("still connected", "me@example.com", app.settings.state.value.driveAccount)
    }

    @Test fun anInterruptedBackupCarriesOn() = runBlocking {
        fill()
        drive.uploadsLeft = 3
        assertTrue(app.drive.sync() is SyncStatus.Error)
        assertEquals(3, drive.files.values.count { !it.folder })
        drive.uploadsLeft = Int.MAX_VALUE
        app.drive.sync()
        assertEquals(7, drive.files.values.count { !it.folder })
        assertEquals("nothing twice", 5, drive.files.values.count { it.props["kind"] == "notebook" })
        // With a time limit it stops and says so.
        repeat(4) { app.repo.save(app.repo.load("n$it")!!.copy(title = "Again $it")) }
        app.drive.sync(budgetMs = 0); assertTrue(app.drive.unfinished)
        app.drive.sync(); assertTrue(!app.drive.unfinished)
    }

    /** The old sync took a deleted folder on Drive for notes deleted elsewhere, and deleted them here. */
    @Test fun nothingHereIsEverDeleted() = runBlocking {
        fill(); app.drive.sync()
        drive.files.values.filter { it.folder }.forEach { it.trashed = true }
        app.drive.sync()
        app.repo.refresh()
        assertEquals(5, app.repo.summaries.value.size)
        assertEquals("a fresh backup instead", 7, drive.files.values.count { !it.folder && it.parents.none { p -> drive.files[p]!!.trashed } })
        // Deleted here: its copy on Drive stays.
        app.repo.deleteLocalOnly("n2"); app.drive.sync()
        assertTrue(drive.files.values.any { it.props["notebookId"] == "n2" && !drive.files[it.parents[0]]!!.trashed })
    }
}

/** Back up now runs as a job of its own, which finishes and leaves everything on Drive. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupJobTest {
    @Test fun backUpNowAsAJob() = runBlocking {
        val app = AdvNotesApp.instance
        com.advnotes.app.data.SettingsStore.secretsOverride = { it.getSharedPreferences("test-secrets", 0) }
        val drive = FakeDrive()
        app.drive.client = OkHttpClient.Builder().addInterceptor(drive).build(); app.drive.tokenOverride = { "t" }
        app.settings.update { it.copy(driveAccount = "me@example.com") }
        repeat(3) { app.repo.save(Notebook(id = "j$it", title = "J $it")) }
        val w = androidx.work.testing.TestListenableWorkerBuilder<com.advnotes.app.sync.SyncWorker>(app).setInputData(androidx.work.workDataOf("job" to "backup")).build()
        val r = w.doWork()
        assertEquals(androidx.work.ListenableWorker.Result.success(), r)
        assertEquals(3, drive.files.values.count { it.props["kind"] == "notebook" })
        app.drive.tokenOverride = null; app.settings.update { it.copy(driveAccount = null) }
    }
}
