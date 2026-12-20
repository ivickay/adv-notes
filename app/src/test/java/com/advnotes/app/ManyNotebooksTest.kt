package com.advnotes.app

import com.advnotes.app.editor.backlinks
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.Page
import com.advnotes.app.model.PageLink
import com.advnotes.app.model.Stroke
import com.advnotes.app.model.TextBox
import com.advnotes.app.search.SearchIndex
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** What the app does all the time must not get slower with the number of notebooks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ManyNotebooksTest {
    private val app get() = AdvNotesApp.instance
    private fun ink(n: Int) = List(n) { s -> Stroke(color = -0x1000000, width = 3f, pts = FloatArray(180) { (it * 7 + s) % 900 + 0.37f }) }

    private fun fill(books: Int, strokes: Int) = runBlocking {
        val target = Page(id = "target")
        repeat(books) { i ->
            val links = if (i == 3) listOf(PageLink(x = 0f, y = 0f, notebookId = "main", pageId = "target", label = "x")) else emptyList()
            val texts = if (i == 5) listOf(TextBox(x = 0f, y = 0f, width = 300f, text = "Kirchhoff's law")) else emptyList()
            app.repo.save(Notebook(id = "b$i", title = "Book $i", pages = listOf(Page(strokes = ink(strokes)), Page(id = "p$i", strokes = ink(2), links = links, texts = texts))))
        }
        app.repo.save(Notebook(id = "main", title = "Main", pages = listOf(target, Page())))
    }

    @Test fun turningPagesReadsNoNotebooks() = runBlocking {
        fill(40, 5)
        val main = app.repo.load("main")!!
        val before = app.repo.reads
        val found = backlinks("target", main)
        assertEquals("b3", found.single().from.notebookId); assertEquals(1, found.single().from.pageIndex)
        assertTrue(backlinks(main.pages[1].id, main).isEmpty())
        assertEquals("b5", SearchIndex.search("kirchhoff").single().notebookId)
        assertEquals(before, app.repo.reads)
    }

    /** Notebooks from before there were outlines get theirs once, and links work as soon as they have. */
    @Test fun olderNotebooksGetOutlinesOnce() = runBlocking {
        fill(8, 5)
        File(app.filesDir, "outlines").deleteRecursively(); File(app.filesDir, "outlines").mkdirs()
        val repo = com.advnotes.app.data.NotebookRepository(app)
        repo.refresh()
        assertTrue(repo.outlines(make = false).isEmpty())
        val a = repo.reads
        repo.prepareOutlines()
        assertEquals(a + 9, repo.reads)
        repo.prepareOutlines()
        assertEquals(a + 9, repo.reads)
        assertEquals(1, repo.outlines(make = false).sumOf { (_, o) -> o.pages.sumOf { it.links.size } })
        repo.delete("b3")
        assertEquals(8, repo.outlines(make = false).size)
    }
}
