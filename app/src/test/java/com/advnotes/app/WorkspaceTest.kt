package com.advnotes.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.advnotes.app.editor.BarItem
import com.advnotes.app.editor.Dock
import com.advnotes.app.editor.SavedTool
import com.advnotes.app.editor.SavedTools
import com.advnotes.app.editor.ToolbarLayout
import com.advnotes.app.editor.Workspace
import com.advnotes.app.editor.dropSide
import com.advnotes.app.ink.PageStrip
import com.advnotes.app.ink.Tool
import com.advnotes.app.ink.ToolState
import com.advnotes.app.model.rotated
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WorkspaceTest {
    /** Shapes are recognised from their ink alone, at any size, and handwriting never is. */
    @Test fun shapesFromInk() {
        fun st(xy: FloatArray, id: String = com.advnotes.app.model.newId(), pressure: Boolean = false) = com.advnotes.app.model.Stroke(id = id, color = 1, width = 4f, pressure = pressure,
            pts = FloatArray(xy.size / 2 * 3) { if (it % 3 == 2) 1f else Math.round(xy[it / 3 * 2 + it % 3] * 100) / 100f })
        fun of(vararg s: com.advnotes.app.model.Stroke) = com.advnotes.app.ink.ShapeEdit.of(com.advnotes.app.model.Page(strokes = s.toList()), s[0])
        val F = com.advnotes.app.ink.ShapeFactory; val K = com.advnotes.app.ink.ShapeKind.entries.associateBy { it.name }
        assertEquals(K["LINE"], of(st(F.poly(floatArrayOf(10f, 10f, 437f, 211f))))!!.kind)
        for (r in listOf(15f, 60f, 199f, 203f, 320f, 450f)) assertEquals("radius $r", K["ELLIPSE"], of(st(F.ellipse(500f, 500f, r, r * 0.8f)))!!.kind)
        assertEquals(K["RECT"], of(st(F.make(K["RECT"]!!, 10f, 10f, 333f, 222f)[0]))!!.kind)
        assertEquals(3, of(st(F.make(K["TRIANGLE"]!!, 10f, 10f, 333f, 222f)[0]))!!.handles.size / 2)
        assertEquals(6, of(st(F.poly(floatArrayOf(0f, 50f, 40f, 0f, 120f, 0f, 160f, 50f, 120f, 100f, 40f, 100f, 0f, 50f))))!!.handles.size / 2)
        val a = F.arrow(50f, 50f, 300f, 120f).map { st(it) }
        assertEquals(K["ARROW"], of(a[0], a[1])!!.kind); assertEquals(K["ARROW"], of(a[1], a[0])!!.kind)
        val longer = of(a[0], a[1])!!.pulled(1, 500f, 400f)
        assertEquals(500f, longer.strokes[0].x(longer.strokes[0].count - 1), 0.5f); assertEquals(4f, longer.strokes[0].width, 0f)
        assertNull(of(st(F.poly(floatArrayOf(10f, 10f, 437f, 211f)), pressure = true)))
        assertNull(of(com.advnotes.app.ink.StarBadge.stroke("s", 100f, 100f)))
    }

    /** Four quarter turns bring a page back to where it was, pictures and crops included. */
    @Test fun turningPages() {
        val st = com.advnotes.app.model.Stroke(color = 1, width = 4f, pts = floatArrayOf(100f, 200f, 1f, 300f, 900f, 0.5f))
        val im = com.advnotes.app.model.ImageBox(asset = "a", x = 100f, y = 50f, w = 400f, h = 200f, crop = listOf(0.1f, 0.2f, 0.7f, 0.9f))
        val p = com.advnotes.app.model.Page(strokes = listOf(st), images = listOf(im), background = com.advnotes.app.model.PageBackground("b"))
        fun com.advnotes.app.model.Page.turn() = rotated { 20f }
        val one = p.turn()
        assertEquals(707.2f, one.height, 0.1f)
        // What was at the bottom left is at the top left.
        assertEquals((1414f - 200f) * 1000f / 1414f, one.strokes[0].x(0), 0.1f); assertEquals(100f * 1000f / 1414f, one.strokes[0].y(0), 0.1f)
        val r = one.images[0]; assertEquals(90, r.rot); assertEquals(0.1f, r.crop!![0], 1e-4f); assertEquals(0.1f, r.crop!![1], 1e-4f)
        val four = one.turn().turn().turn()
        assertEquals(1414f, four.height, 0.5f); assertEquals(0, four.images[0].rot); assertEquals(0, four.background!!.rotation)
        for (i in st.pts.indices) assertEquals(st.pts[i], four.strokes[0].pts[i], 0.2f)
        for (i in 0..3) assertEquals(im.crop!![i], four.images[0].crop!![i], 1e-4f)
        assertEquals(im.x, four.images[0].x, 0.2f); assertEquals(im.w, four.images[0].w, 0.2f)
    }

    /** 15 levels and no more, also when a folder is moved with others inside it; never into itself. */
    @Test fun folderDepth() {
        fun f(id: String, parent: String?) = com.advnotes.app.model.Folder(id, id, parent)
        val chain = (1..15).map { f("$it", if (it == 1) null else "${it - 1}") }
        val t = com.advnotes.app.model.FolderTree(chain + f("a", null) + f("b", "a") + f("lost", "gone"))
        assertEquals(15, t.depth("15")); assertTrue(t.canCreateIn("14")); assertFalse(t.canCreateIn("15")); assertTrue(t.canCreateIn(null))
        assertTrue(t.canMove("a", "13")); assertFalse("b would be the 16th", t.canMove("a", "14")); assertTrue(t.canMove("b", "14"))
        assertFalse(t.canMove("3", "3")); assertFalse(t.canMove("3", "9")); assertTrue(t.canMove("3", null))
        assertEquals(listOf("1", "a", "lost"), t.children(null).map { it.id })
        assertEquals(18, t.flat().size)
    }

    private val ws get() = Workspace(RuntimeEnvironment.getApplication())

    @Test fun tabsOpenOnceAndCloseToANeighbour() {
        val w = ws
        listOf("a", "b", "c", "a").forEach(w::open)
        assertEquals(listOf("a", "b", "c"), w.tabs.toList())
        assertEquals("a", w.focused)
        w.close("a"); assertEquals("b", w.focused)
        w.close("c"); assertEquals("b", w.focused)
        assertFalse(w.close("b"))
    }

    @Test fun tabsAreRemembered() {
        ws.apply { open("a"); open("b") }
        assertEquals(listOf("a", "b"), ws.tabs.toList())
    }

    @Test fun droppedTabTakesThatHalf() {
        val w = ws
        listOf("a", "b", "c").forEach(w::open)
        w.split("a", Dock.RIGHT)
        assertEquals("c" to "a", w.first to w.second); assertFalse(w.stacked); assertEquals("a", w.focused)
        w.split("b", Dock.TOP)
        assertEquals("b" to "a", w.first to w.second); assertTrue(w.stacked)
        // Dropping the tab being worked on keeps the other one on screen.
        w.split("b", Dock.BOTTOM)
        assertEquals("a" to "b", w.first to w.second)
    }

    @Test fun splitNeverShowsTheSameNotebookTwice() {
        val w = ws
        w.open("a"); w.split("a", Dock.LEFT)
        assertNull(w.second)
        w.open("b"); w.split("a", Dock.LEFT); w.show("b")
        assertEquals("a" to "b", w.first to w.second)
        w.show("a"); assertEquals("a", w.focused)
        w.close("a"); assertEquals("b", w.first); assertNull(w.second)
    }

    @Test fun swappingKeepsTheSameNotebookInHand() {
        val w = ws
        w.open("a"); w.open("b"); w.split("a", Dock.LEFT); w.fraction = 0.3f
        w.swap()
        assertEquals("b" to "a", w.first to w.second); assertEquals("a", w.focused); assertEquals(0.7f, w.fraction, 0.001f)
        w.turn(); assertTrue(w.stacked)
        w.unsplit(); assertEquals("a", w.first); assertNull(w.second)
    }

    @Test fun dropSideIsTheNearestEdge() {
        val r = Rect(0f, 100f, 1000f, 700f)
        assertEquals(Dock.RIGHT, dropSide(Offset(800f, 350f), r))
        assertEquals(Dock.TOP, dropSide(Offset(500f, 200f), r))
        assertEquals(Dock.BOTTOM, dropSide(Offset(500f, 650f), r))
        assertNull("still over the tabs", dropSide(Offset(500f, 50f), r))
    }

    @Test fun pagesInAColumn() {
        val h = listOf(100f, 200f, 50f)
        val g = PageStrip.GAP
        assertEquals(0f, PageStrip.offset(1, 1) { h[it] }, 0f)
        assertEquals(200f + g, PageStrip.offset(1, 2) { h[it] }, 0f)
        assertEquals(-(100f + g), PageStrip.offset(1, 0) { h[it] }, 0f)
        assertEquals(0, PageStrip.pageAt(-50f, 1, 3) { h[it] })
        assertEquals(1, PageStrip.pageAt(199f, 1, 3) { h[it] })
        assertEquals(2, PageStrip.pageAt(199f + g, 1, 3) { h[it] })
        assertEquals("beyond the end", 2, PageStrip.pageAt(9999f, 0, 3) { h[it] })
    }

    @Test fun toolbarOrderAndHiding() {
        val all = ToolbarLayout.parse("")
        assertEquals(BarItem.entries.toList(), all.map { it.item }); assertTrue(all.all { it.shown })
        val mine = ToolbarLayout.parse("PEN,-LINE,NONSENSE,PEN")
        assertEquals(listOf(BarItem.PEN, BarItem.LINE), mine.take(2).map { it.item })
        assertFalse(mine[1].shown)
        assertEquals("new tools still appear", BarItem.entries.size, mine.size)
        assertEquals(mine, ToolbarLayout.parse(ToolbarLayout.write(mine)))
        assertEquals(listOf("b", "c", "a"), ToolbarLayout.moved(listOf("a", "b", "c"), 0, 2))
    }

    @Test fun savedToolChangesOnlyItsOwnSettings() {
        val now = ToolState(tool = Tool.ERASER, hlWidth = 30f, penColor = 1)
        val red = SavedTool("PEN", ToolState(tool = Tool.PEN, penColor = 7, penWidth = 9f, hlWidth = 12f))
        val after = SavedTools.apply(now, red.state!!)
        assertEquals(Tool.PEN, after.tool); assertEquals(7, after.penColor); assertEquals(9f, after.penWidth, 0f)
        assertEquals("the highlighter keeps its size", 30f, after.hlWidth, 0f)
        assertTrue(SavedTools.inUse(after, red)); assertFalse(SavedTools.inUse(after.copy(penColor = 8), red))
        assertEquals(listOf(red), SavedTools.parse(SavedTools.write(listOf(red))))
        assertEquals(3, SavedTools.parse(null).size)
    }
}
