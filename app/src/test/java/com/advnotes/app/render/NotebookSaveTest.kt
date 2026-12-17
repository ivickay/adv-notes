package com.advnotes.app.render

import com.advnotes.app.data.AppJson
import com.advnotes.app.data.NotebookRepository
import com.advnotes.app.model.ImageBox
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.Page
import com.advnotes.app.model.Stroke
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.random.Random

/** Saving re-encodes only changed pages, yet writes exactly what encoding the whole notebook would. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotebookSaveTest {
    private val r = Random(7)
    private fun stroke() = Stroke(color = -16777216, width = 3f,
        pts = FloatArray(90) { i -> when (i % 3) { 0 -> r.nextFloat() * 1000f; 1 -> r.nextFloat() * 1414f; else -> r.nextFloat() } })
    private fun page() = Page(strokes = List(60) { stroke() })

    private val ctx = RuntimeEnvironment.getApplication()
    private fun fileOf(id: String) = File(ctx.filesDir, "notebooks/$id.json")
    private fun json(nb: Notebook) = AppJson.encodeToString(Notebook.serializer(), nb)

    @Test fun savesOnlyChangedPagesButSameFile() = runBlocking {
        val repo = NotebookRepository(ctx)
        var nb = Notebook(title = "A \"pages\":[] title", pages = List(12) { page() })
        nb = repo.save(nb)
        assertEquals(json(nb), fileOf(nb.id).readText())

        // write on one page, add a page, then delete one: still the same bytes as a whole encode
        nb = repo.save(nb.copy(pages = nb.pages.mapIndexed { i, p -> if (i == 3) p.copy(strokes = p.strokes + stroke()) else p }))
        assertEquals(json(nb), fileOf(nb.id).readText())
        nb = repo.save(nb.copy(pages = nb.pages + page()))
        assertEquals(json(nb), fileOf(nb.id).readText())
        nb = repo.save(nb.copy(pages = nb.pages.drop(1)))
        assertEquals(json(nb), fileOf(nb.id).readText())

        // reads back (points rounded to 0.01 / 0.001)
        val back = repo.load(nb.id)!!
        assertEquals(json(nb), json(back))
        val a = nb.pages[0].strokes[0].pts; val b = back.pages[0].strokes[0].pts
        for (i in a.indices) assertTrue("point $i: ${a[i]} vs ${b[i]}", kotlin.math.abs(a[i] - b[i]) <= 0.0051f)
    }

    @Test fun oldFullPrecisionFilesStillLoad() = runBlocking {
        val repo = NotebookRepository(ctx)
        val nb = Notebook(title = "old", pages = listOf(Page(strokes = listOf(Stroke(color = 1, width = 2f, pts = floatArrayOf(1.23456789f, 2.3456789f, 0.123456f))))))
        fileOf(nb.id).apply { parentFile!!.mkdirs() }.writeText(
            """{"id":"${nb.id}","title":"old","pages":[{"id":"p","strokes":[{"id":"s","color":1,"width":2.0,"pts":[1.23456789,2.3456789,0.123456]}]}],"futureField":1}""")
        val back = repo.load(nb.id)!!
        assertEquals(1.2345679f, back.pages[0].strokes[0].pts[0], 1e-6f)
        repo.refresh()
        assertEquals("old", repo.summaries.value.single { it.id == nb.id }.title)
    }

    @Test fun nonFiniteValuesDoNotBreakTheSave() = runBlocking {
        val repo = NotebookRepository(ctx)
        val nb = repo.save(Notebook(title = "nan", pages = listOf(Page(strokes = listOf(Stroke(color = 1, width = 2f, pts = floatArrayOf(Float.NaN, 5f, 0.5f)))))))
        assertEquals(0f, repo.load(nb.id)!!.pages[0].strokes[0].pts[0])
    }

    @Test fun libraryAndSyncInfoComeFromCache() = runBlocking {
        val repo = NotebookRepository(ctx)
        val nb = repo.save(Notebook(title = "pics", pages = listOf(Page(images = listOf(ImageBox(asset = "a.png", x = 0f, y = 0f, w = 10f, h = 10f))))))
        repo.refresh()
        assertEquals(1, repo.summaries.value.count { it.id == nb.id })
        assertEquals(listOf("a.png"), repo.assetsOf(nb.id))
        assertEquals("pics", repo.summaryOf(nb.id)!!.title)
    }

    @Test fun libraryListsNotebooksAtStartWithoutReadingThem() = runBlocking {
        val nb = NotebookRepository(ctx).save(Notebook(title = "listed", pages = listOf(page())))
        // A fresh start (new repository): the list is there before any refresh...
        val repo = NotebookRepository(ctx)
        assertEquals("listed", repo.summaries.value.single { it.id == nb.id }.title)
        // ...and refresh trusts the index for unchanged files: a broken file with the same size and
        // time would be dropped if it were read again.
        val f = fileOf(nb.id); val t = f.lastModified(); val n = f.length()
        f.writeText("x".repeat(n.toInt())); f.setLastModified(t)
        repo.refresh()
        assertEquals("listed", repo.summaries.value.single { it.id == nb.id }.title)
        // a deleted notebook leaves the list for good
        repo.delete(nb.id)
        assertTrue(NotebookRepository(ctx).summaries.value.none { it.id == nb.id })
    }

    @Test fun timing() = runBlocking {
        val repo = NotebookRepository(ctx)
        var nb = repo.save(Notebook(title = "big", pages = List(30) { Page(strokes = List(400) { stroke() }) }))
        val t = System.nanoTime()
        repeat(5) { nb = repo.save(nb.copy(pages = nb.pages.mapIndexed { i, p -> if (i == 7) p.copy(strokes = p.strokes + stroke()) else p })) }
        val newMs = (System.nanoTime() - t) / 5_000_000
        val t2 = System.nanoTime()
        repeat(5) { File(ctx.cacheDir, "whole.json").writeText(json(nb)) }
        println("old way (whole notebook as one string): ${(System.nanoTime() - t2) / 5_000_000} ms")
        println("save after writing a stroke: $newMs ms, file ${fileOf(nb.id).length() / 1_000_000} MB")
    }
}
