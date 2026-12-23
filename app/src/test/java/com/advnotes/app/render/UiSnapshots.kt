package com.advnotes.app.render

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.MainActivity
import com.advnotes.app.ink.InkCanvasView
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.PaperColor
import com.advnotes.app.model.PaperStyle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onRoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.sin

/**
 * Drives the real app UI with simulated S Pen input and saves screenshots to build/snapshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w800dp-h1280dp-xhdpi")
class UiSnapshots {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val out = File(System.getProperty("user.dir"), "build/snapshots").apply { mkdirs() }

    @org.junit.Before fun fakeKeystore() {
        com.advnotes.app.data.SettingsStore.secretsOverride = { it.getSharedPreferences("test-secrets", 0) }
        // Most tests here work on one page at a time with nothing floating over it.
        AdvNotesApp.instance.settings.update { it.copy(pageNav = "ARROWS", showMyTools = false) }
    }

    private fun finger(v: InkCanvasView, pts: List<Pair<Float, Float>>) {
        rule.runOnUiThread {
            fun e(a: Int, p: Pair<Float, Float>): MotionEvent {
                val now = SystemClock.uptimeMillis(); if (a == MotionEvent.ACTION_DOWN) downTime = now
                return MotionEvent.obtain(downTime, now, a, 1, arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }),
                    arrayOf(MotionEvent.PointerCoords().apply { x = p.first; y = p.second; pressure = 1f; size = 0.1f }), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            }
            v.dispatchTouchEvent(e(MotionEvent.ACTION_DOWN, pts[0]))
            for (p in pts.drop(1)) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS); v.dispatchTouchEvent(e(MotionEvent.ACTION_MOVE, p)) }
            // Rest before lifting, so it is a drag and not a fling.
            repeat(12) { ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS); v.dispatchTouchEvent(e(MotionEvent.ACTION_MOVE, pts.last())) }
            v.dispatchTouchEvent(e(MotionEvent.ACTION_UP, pts.last()))
        }
        settle()
    }
    private fun line(x0: Float, y0: Float, x1: Float, y1: Float) = (0..30).map { i -> val t = i / 30f; (x0 + (x1 - x0) * t) to (y0 + (y1 - y0) * t) }

    /** All pages in one long column: scrolling changes page, the pen writes on the page under it, pulling past the end adds one. */
    @Test fun continuousScrolling() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL", showMyTools = true, fingerMode = com.advnotes.app.data.FingerMode.NAVIGATE) }
        val nbId = runBlocking { app.repo.save(Notebook(title = "Long", paper = PaperStyle.GRID, pages = List(3) { com.advnotes.app.model.Page() })) }.id
        rule.waitForIdle(); rule.onNodeWithText("Long").performClick(); settle()
        val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
        assertEquals(0, v.activeIndex)
        // Scroll until the gap between pages 1 and 2 is on screen, then write just below it.
        val h = v.height.toFloat()
        val gap = v.pageToViewY(v.page.height)
        finger(v, line(400f, h * 0.8f, 400f, h * 0.8f - (gap - h * 0.5f)))
        snap("120_between_pages")
        val y2 = rule.runOnUiThread { v.pageToViewY(v.page.height * (1 - v.activeIndex)) } + 60f
        pen(v, wave(300f, y2 + 40f, 500f, 10f, 12f), { 0.6f }); settle()
        var saved = runBlocking { app.repo.load(nbId) }!!
        assertEquals("written on page 2 only", listOf(0, 1, 0), saved.pages.map { it.strokes.size })
        assertTrue("near its top: ${saved.pages[1].strokes[0].y(0)}", saved.pages[1].strokes[0].y(0) in 0f..250f)
        assertEquals(1, v.activeIndex)
        // To the end, then pull up past it.
        repeat(4) { finger(v, line(400f, h * 0.9f, 400f, h * 0.1f)) }
        assertTrue(v.activeIndex == 2 || saved.pages.size == 3)
        repeat(2) { finger(v, line(400f, h * 0.9f, 400f, h * 0.05f)) }
        saved = runBlocking { app.repo.load(nbId) }!!
        assertTrue("pulling up adds a page: ${saved.pages.size}", saved.pages.size >= 4)
        snap("121_added_page")
    }

    /** Two notebooks open as tabs, one dropped beside the other, and a question carried from the PDF side to the notes side. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun tabsSplitAndDrag() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL", showMyTools = true) }
        val paperId = com.advnotes.app.model.newId()
        app.repo.assetFile(paperId, "p.png").apply { parentFile?.mkdirs() }.outputStream().use { sampleImage().compress(Bitmap.CompressFormat.PNG, 100, it) }
        val notesId = runBlocking {
            app.repo.save(Notebook(id = paperId, title = "Past paper", pages = listOf(com.advnotes.app.model.Page(background = com.advnotes.app.model.PageBackground("p.png")))))
            app.repo.save(Notebook(title = "Attempt", paper = PaperStyle.GRID)).id
        }
        rule.waitForIdle(); rule.onNodeWithText("Past paper").performClick(); settle()
        assertTrue("one notebook needs no tabs", rule.onAllNodesWithContentDescription("Tab: Past paper").fetchSemanticsNodes().isEmpty())
        rule.runOnUiThread { app.workspace.open(notesId) }; settle()
        snap("122_tabs")
        // Pull the paper's tab down to the right half.
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Tab: Past paper")).performTouchInput {
            down(center); repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(200f, 90f)) }; up()
        }
        settle()
        assertEquals(notesId, app.workspace.first); assertEquals(paperId, app.workspace.second); assertTrue(!app.workspace.stacked)
        waitForPictures()
        snap("123_split")
        val from = rule.runOnUiThread { app.workspace.panes[paperId]!!.canvases[0]!! }
        val to = rule.runOnUiThread { app.workspace.panes[notesId]!!.canvases[0]!! }
        rule.onNodeWithContentDescriptionCompat("Lasso")
        val cx = from.pageToViewX(400f); val cy = from.pageToViewY(300f)
        pen(from, box(cx, cy, 120f, 80f), { 0.5f })
        assertTrue("the print is selected", from.hasSelection() && from.canTakePicture)
        // Carry it over the divider; the view keeps getting the pen's position outside its own bounds.
        pen(from, line(cx, cy, cx - 1300f, cy + 60f), { 0.5f })
        settle(); waitForPictures()
        assertTrue("stays in the paper", from.page.images.isEmpty())
        val im = to.page.images.single()
        assertTrue("a picture of its own in the notes", app.repo.assetFile(notesId, im.asset).exists())
        assertEquals("as large as it was", 240f / from.viewScale, im.w, 8f)
        assertEquals("the notes have the toolbar now", notesId, app.workspace.focused)
        snap("124_dropped")
        // The knob on the divider: swap, turn, end.
        fun divider(what: String) { rule.onNodeWithContentDescriptionCompat("Split view options"); rule.onNodeWithContentDescriptionCompat(what); settle() }
        divider("Swap the two notebooks")
        assertEquals(paperId, app.workspace.first); assertEquals(notesId, app.workspace.second); assertEquals(notesId, app.workspace.focused)
        divider("Put them one above the other")
        assertTrue(app.workspace.stacked)
        waitForPictures(); snap("127_stacked")
        divider("End split view")
        assertEquals(null, app.workspace.second); assertEquals(notesId, app.workspace.first)
    }

    /** A finger picks up a picture and offers a menu on empty paper; a picture carried to the bottom edge takes the pages along. */
    @Test fun fingerTapsAndCarryingAcrossPages() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL", fingerMode = com.advnotes.app.data.FingerMode.NAVIGATE) }
        val id = com.advnotes.app.model.newId()
        app.repo.assetFile(id, "q.png").apply { parentFile?.mkdirs() }.outputStream().use { sampleImage().compress(Bitmap.CompressFormat.PNG, 100, it) }
        runBlocking { app.repo.save(Notebook(id = id, title = "Carry", paper = PaperStyle.GRID, pages = listOf(
            com.advnotes.app.model.Page(images = listOf(com.advnotes.app.model.ImageBox(id = "q", asset = "q.png", x = 200f, y = 200f, w = 400f, h = 200f))), com.advnotes.app.model.Page()))) }
        rule.waitForIdle(); rule.onNodeWithText("Carry").performClick(); settle()
        val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
        val vm = rule.runOnUiThread { app.workspace.panes[id]!!.vm }
        fun tap(x: Float, y: Float) {
            rule.runOnUiThread {
                for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val now = SystemClock.uptimeMillis(); if (a == MotionEvent.ACTION_DOWN) downTime = now
                    v.dispatchTouchEvent(MotionEvent.obtain(downTime, now, a, 1, arrayOf(MotionEvent.PointerProperties().apply { toolType = MotionEvent.TOOL_TYPE_FINGER }),
                        arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 0.1f }), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0))
                    ShadowLooper.idleMainLooper(40, TimeUnit.MILLISECONDS)
                }
            }
            settle()
        }
        val x = v.pageToViewX(400f); val y = v.pageToViewY(300f)
        tap(x, y)
        assertEquals("the finger selects the picture", listOf("q"), v.selectedImages().map { it.id })
        tap(v.pageToViewX(400f), v.pageToViewY(700f))
        assertTrue("a tap beside it only lets go", !v.hasSelection())
        assertTrue(rule.onAllNodesWithText("Insert picture").fetchSemanticsNodes().isEmpty())
        tap(v.pageToViewX(400f), v.pageToViewY(700f))
        rule.onNodeWithText("Insert picture").assertIsDisplayed()
        snap("128_quick_menu")
        click("Select all")
        assertTrue(v.hasSelection())
        // Hold it at the bottom edge: the pages keep moving under it without letting go.
        // (Robolectric otherwise jumps its clock ahead at every frame, and "until it's idle" would never come.)
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
        try {
        rule.runOnUiThread {
            v.dispatchTouchEvent(ev(MotionEvent.ACTION_DOWN, x, y, 0.5f))
            for (i in 1..20) { ShadowLooper.idleMainLooper(8, TimeUnit.MILLISECONDS); v.dispatchTouchEvent(ev(MotionEvent.ACTION_MOVE, x, y + (v.height - 12f - y) * i / 20f, 0.5f)) }
        }
        val before = rule.runOnUiThread { v.pageToViewY(0f) }
        repeat(6) { rule.runOnUiThread { ShadowLooper.idleMainLooper(250, TimeUnit.MILLISECONDS) } }
        val after = rule.runOnUiThread { v.pageToViewY(0f) }
        assertTrue("keeps scrolling while held: $before -> $after", after < before - 500f)
        rule.runOnUiThread {
            // Let go well inside page 2.
            val target = v.pageToViewY(v.page.height) + 500f
            for (i in 1..10) { ShadowLooper.idleMainLooper(8, TimeUnit.MILLISECONDS); v.dispatchTouchEvent(ev(MotionEvent.ACTION_MOVE, x, target, 0.5f)) }
            v.dispatchTouchEvent(ev(MotionEvent.ACTION_UP, x, target, 0f))
        }
        } finally {
            org.robolectric.shadows.ShadowChoreographer.setPaused(false)
            org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(1))
        }
        settle()
        fun pages() = vm.ui.value.notebook!!.pages
        assertEquals("moved to page 2", listOf(0, 1), pages().take(2).map { it.images.size })
        val im = pages()[1].images.single()
        assertTrue("whole on its page: ${im.y}", im.y >= 0f && im.y + im.h <= pages()[1].height)
        assertEquals("still selected (page ${v.activeIndex}, tool ${v.tool.tool}, ${v.page.images.map { it.id }}, any ${v.hasSelection()})", 1, v.selectedImages().size)
        rule.runOnUiThread { vm.undo() }; settle()
        assertEquals("one undo brings it back", listOf(1, 0), pages().take(2).map { it.images.size })
        assertEquals(200f, pages()[0].images.single().y, 0.01f)
    }

    /** Folders hold notebooks and folders; notebooks move in, and deleting a folder can keep them. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun folders() {
        val app = AdvNotesApp.instance
        val id = runBlocking { app.repo.save(Notebook(title = "Statics", paper = PaperStyle.GRID)) }.id
        rule.waitForIdle()
        rule.onNodeWithContentDescriptionCompat("Create"); click("New folder")
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("Year 1")
        snap("130_new_folder")
        click("Create", last = true); settle()
        val folder = app.repo.folders.value.single()
        rule.onNodeWithContentDescriptionCompat("More about Statics"); click("Move to a folder")
        snap("131_move_to_folder")
        click("Year 1", last = true); settle()
        assertEquals(folder.id, runBlocking { app.repo.load(id) }!!.folder)
        assertTrue("not on the top level any more", rule.onAllNodesWithText("Statics").fetchSemanticsNodes().isEmpty())
        snap("132_folders")
        click("Year 1"); settle()
        rule.onNodeWithText("Statics").assertIsDisplayed()
        snap("133_in_folder")
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; settle()
        assertTrue(rule.onAllNodesWithText("Statics").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithContentDescriptionCompat("More about Year 1"); click("Delete folder"); click("Keep notebooks"); settle()
        assertTrue(app.repo.folders.value.isEmpty())
        rule.onNodeWithText("Statics").assertIsDisplayed()
    }

    private fun savePicture(nbId: String, name: String, w: Int = 600, h: Int = 400) {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); c.drawColor(-1)
        c.drawBitmap(sampleImage(), null, android.graphics.RectF(0f, 0f, w.toFloat(), w * 2f / 3), null)
        AdvNotesApp.instance.repo.assetFile(nbId, name).apply { parentFile?.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Zoomed out over many imported pages, each is rendered a couple of times and that is it. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun manyPagesSettle() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL", fingerMode = com.advnotes.app.data.FingerMode.NAVIGATE) }
        val id = com.advnotes.app.model.newId()
        for (i in 0 until 10) savePicture(id, "p$i.png", 1700, 2400)
        runBlocking { app.repo.save(Notebook(id = id, title = "Exam", paper = PaperStyle.GRID, pages = List(10) { com.advnotes.app.model.Page(background = com.advnotes.app.model.PageBackground("p$it.png")) })) }
        rule.waitForIdle(); rule.onNodeWithText("Exam").performClick(); settle()
        val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
        // Pinch all the way out.
        rule.runOnUiThread {
            val t = SystemClock.uptimeMillis()
            fun e(a: Int, n: Int, gap: Float) = MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, n, Array(n) { k -> MotionEvent.PointerProperties().apply { this.id = k; toolType = MotionEvent.TOOL_TYPE_FINGER } },
                Array(n) { k -> MotionEvent.PointerCoords().apply { x = 1200f + if (k == 0) -gap else gap; y = 500f; pressure = 1f } }, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            v.dispatchTouchEvent(e(MotionEvent.ACTION_DOWN, 1, 600f)); v.dispatchTouchEvent(e(MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), 2, 600f))
            for (g in 590 downTo 60 step 10) { ShadowLooper.idleMainLooper(8, TimeUnit.MILLISECONDS); v.dispatchTouchEvent(e(MotionEvent.ACTION_MOVE, 2, g.toFloat())) }
            v.dispatchTouchEvent(e(MotionEvent.ACTION_POINTER_UP or (1 shl 8), 2, 60f)); v.dispatchTouchEvent(e(MotionEvent.ACTION_UP, 1, 60f))
        }
        repeat(6) { snap("140_zoomed_out"); waitForPictures() }
        val n = com.advnotes.app.ink.Backgrounds.renders
        Thread.sleep(1700)
        repeat(6) { rule.runOnUiThread { v.themeDeskColor = v.themeDeskColor!! xor 1 }; snap("140_zoomed_out"); waitForPictures() }
        assertEquals("nothing is rendered again", n, com.advnotes.app.ink.Backgrounds.renders)
    }

    private fun ink(id: String, vararg p: Float) = com.advnotes.app.model.Stroke(id = id, color = 0xFF1A1A1A.toInt(), width = 4f, pts = FloatArray(p.size / 2 * 3) { if (it % 3 == 2) 0.7f else p[it / 3 * 2 + it % 3] })

    /** The moment everything is right, frame by frame. */
    @Test fun celebrationFrames() {
        val work = listOf(ink("a", 80f, 260f, 110f, 300f, 140f, 260f), ink("b", 170f, 280f, 220f, 280f), ink("c", 250f, 255f, 290f, 265f, 250f, 300f, 300f, 300f), ink("d", 330f, 260f, 330f, 305f), ink("e", 80f, 340f, 320f, 350f))
        val star = com.advnotes.app.ink.StarBadge.stroke("x", 390f, 320f)
        val party = com.advnotes.app.ink.Celebration(com.advnotes.app.ink.Party("p", star, emptySet()), work, 7)
        val times = listOf(200L, 400L, 560L, 680L, 800L, 1000L, 1300L, 1700L, 2200L, 2690L, 5000L)
        val sheet = Bitmap.createBitmap(4 * 800, 3 * 620, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(sheet)
        val draw = com.advnotes.app.ink.StrokeRenderer(1f)
        times.forEachIndexed { i, t ->
            c.save(); c.translate(i % 4 * 800f, i / 4 * 620f); c.clipRect(0f, 0f, 790f, 610f); c.drawColor(-1)
            work.forEach { draw.draw(c, it) }
            assertEquals(t < 2700, party.draw(c, t, draw)); if (t > 2700) draw.draw(c, star)
            c.restore()
        }
        File(out, "160_celebration.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Shapes keep handles: pulling one reshapes without thickening, a finger brings them back, and writing beside goes on. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun shapeHandles() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL", fingerMode = com.advnotes.app.data.FingerMode.NAVIGATE, holdToShape = true) }
        val id = runBlocking { app.repo.save(Notebook(title = "Shapes!", paper = PaperStyle.GRID)) }.id
        rule.waitForIdle(); rule.onNodeWithText("Shapes!").performClick(); settle()
        val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
        fun X(x: Float) = v.pageToViewX(x)
        fun Y(y: Float) = v.pageToViewY(y)
        // A wobbly line, held.
        pen(v, (0..30).map { i -> X(150f + i * 8f) to Y(150f) + sin(i * 1.2f) * 3f }, { 0.6f }, holdAtEnd = true); settle()
        var h = v.shapeHandles!!; assertEquals(4, h.size)
        val width = v.page.strokes.single().width
        snap("161_line_handles")
        assertTrue("no menu for a shape just drawn", rule.onAllNodesWithText("Copy").fetchSemanticsNodes().isEmpty())
        pen(v, line(X(h[2]), Y(h[3]), X(640f), Y(h[1])), { 0.5f }); settle()
        val s = v.page.strokes.single()
        assertEquals(640f, s.x(s.count - 1), 3f); assertEquals("the other end stays", h[0], s.x(0), 0.1f); assertEquals(width, s.width, 0f)
        // Writing right under the line writes.
        pen(v, wave(X(300f), Y(185f), 120f, 8f, 9f), { 0.6f }); settle()
        assertEquals(2, v.page.strokes.size); assertTrue(!v.hasSelection())
        // A box, its corner pulled; then found again by a finger.
        pen(v, listOf(200f to 300f, 202f to 420f, 200f to 520f, 320f to 518f, 450f to 521f, 449f to 400f, 451f to 300f, 330f to 302f, 203f to 301f).zipWithNext().flatMap { (a, b) -> (0..9).map { X(a.first + (b.first - a.first) * it / 10f) to Y(a.second + (b.second - a.second) * it / 10f) } } + listOf(X(203f) to Y(301f)), { 0.6f }, holdAtEnd = true); settle()
        h = v.shapeHandles!!; assertEquals("corners: ${h.toList()}", 8, h.size)
        val k = (0..3).maxBy { h[it * 2] + h[it * 2 + 1] }
        pen(v, line(X(h[k * 2]), Y(h[k * 2 + 1]), X(560f), Y(600f)), { 0.5f }); settle()
        val box = com.advnotes.app.ink.Geometry.bounds(v.page.strokes.last())
        assertEquals(563f, box.right, 4f); assertEquals(603f, box.bottom, 4f)
        finger(v, listOf(X(800f) to Y(700f), X(800f) to Y(700f))); settle()
        rule.runOnUiThread { v.clearSelection() }
        fun tap(x: Float, y: Float) {
            rule.runOnUiThread {
                for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val now = SystemClock.uptimeMillis(); if (a == MotionEvent.ACTION_DOWN) downTime = now
                    v.dispatchTouchEvent(MotionEvent.obtain(downTime, now, a, 1, arrayOf(MotionEvent.PointerProperties().apply { toolType = MotionEvent.TOOL_TYPE_FINGER }),
                        arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 0.1f }), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0))
                    ShadowLooper.idleMainLooper(40, TimeUnit.MILLISECONDS)
                }
            }
            settle()
        }
        tap(X(200f), Y(450f))
        assertEquals(8, v.shapeHandles!!.size); rule.onNodeWithText("Copy").assertIsDisplayed()
        snap("162_box_by_finger")
        // A circle pulled larger stays a circle.
        pen(v, loop(X(760f), Y(330f), (X(850f) - X(760f)), (Y(420f) - Y(330f)), 2f), { 0.6f }, holdAtEnd = true); settle()
        h = v.shapeHandles!!; assertEquals(8, h.size)
        pen(v, line(X(h[2]), Y(h[3]), X(900f), Y(h[3])), { 0.5f }); settle()
        val round = com.advnotes.app.ink.Geometry.bounds(v.page.strokes.last()); assertEquals(round.width(), round.height(), 2f); assertTrue(round.width() > 250f)
        snap("163_circle")
        assertEquals(4, runBlocking { app.repo.load(id) }!!.pages[0].strokes.size)
    }

    /** An equation with a held fraction bar moves in one piece, also when the bar sticks out of the loop. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun fractionMovesTogether() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL") }
        runBlocking { app.repo.save(Notebook(title = "Fraction", paper = PaperStyle.GRID, pages = listOf(com.advnotes.app.model.Page(strokes = listOf(
            ink("top", 300f, 160f, 320f, 200f, 340f, 160f), ink("low", 300f, 260f, 320f, 300f, 340f, 260f)))))) }
        rule.waitForIdle(); rule.onNodeWithText("Fraction").performClick(); settle()
        val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
        fun X(x: Float) = v.pageToViewX(x)
        fun Y(y: Float) = v.pageToViewY(y)
        rule.onNodeWithContentDescriptionCompat("Pen"); settle()
        pen(v, (0..30).map { i -> X(240f + i * 160f / 30) to Y(230f) + sin(i * 1.1f) * 2f }, { 0.6f }, holdAtEnd = true); settle()
        val bar = v.page.strokes.last().id
        rule.onNodeWithContentDescriptionCompat("Lasso"); settle()
        fun y(id: String) = v.page.strokes.first { it.id == id }.y(0)
        for ((rx, dy) in listOf(140f to 60f, 45f to 90f, 100f to -40f)) {
            val was = listOf("top", bar, "low").map { y(it) }
            rule.runOnUiThread { v.clearSelection() }
            val mid = was[1]
            pen(v, box(X(320f), Y(mid), X(rx) - X(0f), Y(90f) - Y(0f)), { 0.5f }); settle()
            assertEquals("all of it with a loop $rx to each side", 3, v.selectedCount)
            pen(v, line(X(320f), Y(mid + 20f), X(320f), Y(mid + 20f + dy)), { 0.5f }); settle()
            listOf("top", bar, "low").forEachIndexed { i, id -> assertEquals("$id moved along", was[i] + dy, y(id), 1.5f) }
        }
        snap("164_fraction")
    }

    /** Tapping on where the back button was, while a screen is still fading out, must not close the one behind it as well. */
    @Test fun impatientBack() {
        runBlocking { AdvNotesApp.instance.repo.save(Notebook(title = "Twice")) }
        fun hammer() {
            rule.mainClock.autoAdvance = false
            val back = androidx.compose.ui.test.hasContentDescription("Back")
            repeat(8) { if (rule.onAllNodes(back).fetchSemanticsNodes().isNotEmpty()) rule.onAllNodes(back)[0].performClick(); rule.mainClock.advanceTimeBy(64) }
            rule.mainClock.autoAdvance = true; settle()
            rule.onNode(androidx.compose.ui.test.hasContentDescription("Create")).assertIsDisplayed()
        }
        rule.waitForIdle(); rule.onNodeWithText("Twice").performClick(); settle(); hammer()
        rule.onNodeWithContentDescriptionCompat("Settings"); settle(); hammer()
        rule.onNodeWithContentDescriptionCompat("Trash"); settle(); hammer()
        // And two quick taps open a notebook once.
        rule.mainClock.autoAdvance = false
        repeat(2) { rule.onNodeWithText("Twice").performClick(); rule.mainClock.advanceTimeBy(32) }
        rule.mainClock.autoAdvance = true; settle()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; settle()
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Create")).assertIsDisplayed()
    }

    /** The padlock on a selection locks it: no lasso, finger or eraser touches it until the padlock is tapped again. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun lockInPlace() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL", fingerMode = com.advnotes.app.data.FingerMode.NAVIGATE) }
        val id = com.advnotes.app.model.newId(); savePicture(id, "q.png")
        runBlocking { app.repo.save(Notebook(id = id, title = "Locks", paper = PaperStyle.GRID, pages = listOf(com.advnotes.app.model.Page(images = listOf(com.advnotes.app.model.ImageBox(id = "q", asset = "q.png", x = 150f, y = 150f, w = 600f, h = 300f)))))) }
        rule.waitForIdle(); rule.onNodeWithText("Locks").performClick(); settle()
        val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
        rule.onNodeWithContentDescriptionCompat("Lasso")
        val cx = v.pageToViewX(450f); val cy = v.pageToViewY(300f)
        fun tapPen(x: Float, y: Float) { pen(v, listOf(x to y, x + 1f to y), { 0.5f }); settle() }
        tapPen(cx, cy); assertTrue(v.hasSelection()); waitForPictures(); snap("141_unlocked")
        v.padlock!!.let { tapPen(it.x, it.y) }
        assertEquals(listOf("q"), v.page.locked.single().items); assertTrue(!v.hasSelection())
        snap("142_locked")
        tapPen(cx, cy); assertTrue("a tap no longer selects it", !v.hasSelection())
        pen(v, box(cx, cy, 700f, 320f), { 0.5f }); settle(); assertTrue("nor does a loop", !v.hasSelection())
        v.padlock!!.let { tapPen(it.x, it.y) }
        assertTrue(v.page.locked.isEmpty()); assertEquals("unlocked and in hand", listOf("q"), v.selectedImages().map { it.id })
        click("Lock"); settle()
        assertEquals(1, v.page.locked.size)
        assertEquals(1, runBlocking { app.repo.load(id) }!!.pages[0].locked.size)
    }

    /** Pictures for the project page: neutral names, a few themes, a circuit built from stickers. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun readmeShots() {
        org.junit.Assume.assumeTrue("README_FILMS not set", System.getenv("README_FILMS") != null)  // heavy: only when making the project page
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(appName = "My Notes", pageNav = "VERTICAL", showMyTools = true, toolbarDock = "RIGHT", editorTheme = "forest") }
        val k = 2.2f
        fun part(p: String, x: Float, y: Float, q: Int = 0) = com.advnotes.app.ink.Stickers.make(p, 80f * k, 0xFF1A1A1A.toInt(), 3.2f, q).map { it.translated(x, y) }
        // A loop: source on the left, resistor and inductor along the top, capacitor down the right, lamp back along the bottom.
        val x0 = 260f; val y0 = 380f; val l = 80f * k
        val circuit = part("AC_SOURCE", x0, y0 + l / 2, 1) + part("RESISTOR", x0 + l / 2, y0) + part("INDUCTOR", x0 + 1.5f * l, y0) +
            part("CAPACITOR", x0 + 2 * l, y0 + l / 2, 1) + part("LAMP", x0 + 1.5f * l, y0 + l) + part("WIRE", x0 + l / 2, y0 + l) +
            part("AMMETER", x0 + 2 * l + l / 2, y0, 0).let { emptyList() }
        val folders = listOf("Circuits and Systems", "Engineering Maths", "Thermodynamics").mapIndexed { i, n -> com.advnotes.app.model.Folder(name = n, color = listOf(0xFF3FA66B, 0xFFE0A030, 0xFF4A7BE0)[i].toInt()) }
        runBlocking {
            app.repo.updateFolders { folders }
            listOf("Lab report", "Formula sheet", "Revision plan").forEach { app.repo.save(Notebook(title = it, paper = PaperStyle.GRID)) }
        }
        val id = runBlocking { app.repo.save(Notebook(title = "RLC circuits", paper = PaperStyle.LEGAL, pages = listOf(com.advnotes.app.model.Page(strokes = circuit)))).id }
        val others = runBlocking { listOf("Fourier series", "Heat engines").map { app.repo.save(Notebook(title = it, paper = PaperStyle.GRID)).id } }
        rule.waitForIdle(); settle()
        for (t in listOf("forest", "sakura", "twilight", "sunset")) { app.settings.update { it.copy(editorTheme = t) }; settle(); snap("readme_home_$t") }
        app.settings.update { it.copy(editorTheme = "forest", listView = true) }; settle(); snap("readme_list")
        app.settings.update { it.copy(listView = false) }; settle()
        rule.onNodeWithText("Lab report").performClick(); settle()
        rule.runOnUiThread { others.forEach { app.workspace.open(it) }; app.workspace.open(id) }; settle()
        for (t in listOf("forest", "twilight", "ocean")) { app.settings.update { it.copy(editorTheme = t) }; settle(); snap("readme_desk_$t") }
        app.settings.update { it.copy(appName = com.advnotes.app.data.DEFAULT_NAME, toolbarDock = "TOP", editorTheme = "ocean") }
        runBlocking { app.repo.updateFolders { emptyList() } }
    }

    /** Circuit parts: pick one, tap the page, tap its end for the next; select, turn and erase them whole. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun stickers() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL", showMyTools = true, toolbarDock = "RIGHT", editorTheme = "forest") }
        // Every part, as it is drawn.
        val all = com.advnotes.app.ink.Part.entries.flatMapIndexed { i, p ->
            com.advnotes.app.ink.Stickers.make(p.name, 110f, 0xFF1A1A1A.toInt(), 3f).map { it.translated(110f + i % 6 * 155f, 90f + i / 6 * 130f) }
        }
        val ids = runBlocking { listOf(
            app.repo.save(Notebook(title = "All parts", paper = PaperStyle.PLAIN, pages = listOf(com.advnotes.app.model.Page(strokes = all)))).id,
            app.repo.save(Notebook(title = "Circuit", paper = PaperStyle.PLAIN)).id, app.repo.save(Notebook(title = "Power systems", paper = PaperStyle.PLAIN)).id) }
        rule.waitForIdle(); rule.onNodeWithText("All parts").performClick(); settle()
        rule.runOnUiThread { app.workspace.open(ids[2]); app.workspace.open(ids[0]) }; settle()
        snap("160_all_parts")
        rule.runOnUiThread { app.workspace.open(ids[1]) }; settle()
        rule.onNodeWithContentDescriptionCompat("Stickers"); settle()
        snap("161_picker")
        rule.onAllNodesWithContentDescription("Battery").let { it[it.fetchSemanticsNodes().size - 1] }.performClick(); settle()
        assertEquals("the list closes once one is picked", 1, rule.onAllNodesWithContentDescription("Battery").fetchSemanticsNodes().size)
        val v = rule.runOnUiThread { app.workspace.panes[ids[1]]!!.canvases[0]!! }
        fun at(x: Float, y: Float) = v.pageToViewX(x) to v.pageToViewY(y)
        fun put(k: String, x: Float, y: Float, dx: Float = 0f, dy: Float = 0f) {
            rule.runOnUiThread { val vm = app.workspace.panes[ids[1]]!!.vm; vm.setTool(vm.tool.value.copy(sticker = k)) }; settle()
            val (a, b) = at(x, y); val (c, d) = at(x + dx, y + dy)
            pen(v, if (dx == 0f && dy == 0f) line(a, b, a + 1f, b) else line(a, b, c, d), { 0.5f }); settle()
        }
        put("BATTERY", 300f, 300f); put("RESISTOR", 340f, 300f); put("AMMETER", 420f, 300f); put("INDUCTOR", 500f, 300f, 0f, 50f)
        put("CAPACITOR", 500f, 380f, -50f, 0f); put("LAMP", 420f, 380f); put("SWITCH", 340f, 380f); put("WIRE", 260f, 380f, 0f, -78f); put("GROUND", 260f, 380f)
        val ends = com.advnotes.app.ink.Stickers.ends(v.page.strokes)
        assertEquals("all joined up", 0, com.advnotes.app.ink.Stickers.free(ends).size)
        snap("162_circuit")
        val before = v.page.strokes.size
        rule.onNodeWithContentDescriptionCompat("Lasso"); settle()
        val (rx, ry) = at(380f, 300f)
        pen(v, box(rx, ry, 45f, 45f), { 0.5f }); settle()
        assertEquals("the whole resistor", 3, v.selectedCount)
        snap("163_selected")
        rule.onNodeWithText("More").performClick(); settle(); snap("164_more")
        click("Save as a sticker"); settle()
        assertEquals(1, com.advnotes.app.ink.StickerBook.all.value.size)
        val (mx, my) = at(700f, 600f); pen(v, line(mx, my, mx + 1f, my), { 0.5f }); settle()
        assertEquals(before + 3, v.page.strokes.size)
        rule.onNodeWithContentDescriptionCompat("Eraser"); settle()
        pen(v, line(mx, my - 30f, mx, my + 30f), { 0.5f }); settle()
        assertEquals("gone in one go", before, v.page.strokes.size)
        rule.runOnUiThread { com.advnotes.app.ink.StickerBook.remove(com.advnotes.app.ink.StickerBook.all.value[0].id) }
        app.settings.update { it.copy(toolbarDock = "TOP", editorTheme = "ocean") }
    }

    /** Changing tabs goes from one page straight to the next: never another size, never a page without its notebook. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun tabsChangeInOneStep() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL", showMyTools = true, toolbarDock = "RIGHT") }
        val ids = runBlocking { listOf("A", "B", "C").map { t ->
            app.repo.save(Notebook(title = t, paper = PaperStyle.GRID, pages = List(3) { com.advnotes.app.model.Page(strokes = com.advnotes.app.ink.Stickers.make("LAMP", 80f, -0x1000000, 3f).map { s -> s.translated(300f, 300f) }) })).id } }
        rule.waitForIdle(); rule.onNodeWithText("A").performClick(); settle()
        // One tab was opened before, the other one never: it is only in the bar.
        rule.runOnUiThread { app.workspace.open(ids[1]) }; settle()
        rule.runOnUiThread { app.workspace.tabs.add(ids[2]) }; settle()
        val seen = LinkedHashSet<String>()
        fun look(v: android.view.View) {
            if (v is com.advnotes.app.ink.InkCanvasView && v.isShown) seen += "${v.width}x${v.height} ${if (v.page.strokes.isEmpty()) "nothing" else "page"}"
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) look(v.getChildAt(i))
        }
        val root = rule.activity.window.decorView
        rule.runOnUiThread { root.viewTreeObserver.addOnPreDrawListener { look(root); true } }
        for (id in listOf(ids[0], ids[2], ids[1], ids[0])) {
            rule.runOnUiThread { app.workspace.show(id) }; settle()
            assertEquals(setOf(id), app.workspace.panes.keys.toSet())
        }
        // Back to a tab before the one asked for was ready.
        rule.runOnUiThread { app.workspace.show(ids[1]) }; rule.waitForIdle(); rule.runOnUiThread { app.workspace.show(ids[0]) }; settle()
        assertTrue(app.workspace.panes[ids[0]]!!.canvases[0] != null)
        assertEquals("$seen", 1, seen.size)
        app.settings.update { it.copy(toolbarDock = "TOP") }
    }

    /** Every theme's scenery behind a page, its tabs and the home screen. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun scenery() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL", showMyTools = true, myToolsEdge = "TOP", toolbarDock = "RIGHT", editorTheme = "forest") }
        val ids = runBlocking { listOf("Boolean Algebra", "Chapter 10", "Exam 2024").map { app.repo.save(Notebook(title = it, paper = PaperStyle.LEGAL)).id } }
        rule.waitForIdle(); settle()
        for (t in com.advnotes.app.ui.APP_THEMES) { app.settings.update { it.copy(editorTheme = t.key) }; settle(); snap("170_home_${t.key}") }
        rule.onNodeWithContentDescriptionCompat("Settings"); settle(); snap("174_settings")
        rule.onNodeWithContentDescriptionCompat("Back"); settle()
        rule.onNodeWithText("Chapter 10").performClick(); settle()
        rule.runOnUiThread { app.workspace.open(ids[0]); app.workspace.open(ids[2]); app.workspace.open(ids[1]) }; settle()
        for (t in com.advnotes.app.ui.APP_THEMES) { app.settings.update { it.copy(editorTheme = t.key) }; settle(); snap("171_desk_${t.key}") }
        for (k in listOf("forest", "midnight")) com.advnotes.app.ui.Scenery.desk(com.advnotes.app.ui.APP_THEMES.first { it.key == k }, 2400, 1500, 2f, night = true)
            .let { b -> File("build/snapshots/173_night_$k.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        // Off means off: one plain colour again.
        app.settings.update { it.copy(editorTheme = "forest", scenery = false) }; settle()
        val v = rule.runOnUiThread { app.workspace.panes[ids[1]]!!.canvases[0]!! }
        assertTrue(v.scenery == null); snap("172_plain")
        app.settings.update { it.copy(toolbarDock = "TOP", editorTheme = "ocean", scenery = true, myToolsEdge = "LEFT") }
    }

    /** Home as pictures and as a list that has room for whole names. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun homeAsAList() {
        val app = AdvNotesApp.instance
        val f = com.advnotes.app.model.Folder(name = "Power Systems and Electrical Machines", color = 0xFF3FA66B.toInt())
        runBlocking { app.repo.updateFolders { listOf(f) }; app.repo.save(Notebook(title = "B31GA Electrical Power Systems Exam 2024 with questions and worked answers")); app.repo.save(Notebook(title = "In it", folder = f.id)) }
        app.settings.update { it.copy(editorTheme = "forest") }
        rule.waitForIdle(); settle()
        rule.onNodeWithText("Peter's Notes").assertExists()
        snap("165_home")
        rule.onNodeWithContentDescriptionCompat("Show as a list"); settle()
        snap("166_list")
        rule.onNodeWithText(f.name).performClick(); settle()
        rule.onNodeWithText("In it").assertExists()
        rule.onNodeWithContentDescriptionCompat("Show as pictures"); settle()
        runBlocking { app.repo.updateFolders { emptyList() } }
        app.settings.update { it.copy(editorTheme = "ocean") }
    }

    /** Tabs share the bar equally and change places; the divider carries both halves along and opens up. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun tabsAndDivider() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL") }
        val ids = runBlocking { listOf("One", "Two", "Three").map { t -> app.repo.save(Notebook(title = t, paper = PaperStyle.GRID)).id } }
        rule.waitForIdle(); rule.onNodeWithText("One").performClick(); settle()
        rule.runOnUiThread { app.workspace.open(ids[1]); app.workspace.open(ids[2]) }; settle()
        fun tab(t: String) = rule.onNode(androidx.compose.ui.test.hasContentDescription("Tab: $t")).fetchSemanticsNode().boundsInRoot
        assertEquals(tab("One").width, tab("Three").width, 2f); assertTrue("wide: ${tab("One")}", tab("One").width * 3 > 1600f)
        snap("143_tabs")
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Tab: One")).performTouchInput { down(center); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(100f, 0f)) }; up() }
        settle()
        assertEquals(listOf(ids[1], ids[2], ids[0]), app.workspace.tabs.toList())
        rule.runOnUiThread { app.workspace.split(ids[0], com.advnotes.app.editor.Dock.RIGHT) }; settle()
        val left = rule.runOnUiThread { app.workspace.panes[app.workspace.first]!!.canvases[0]!! }
        val was = left.width; val scale = left.viewScale
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Split view options")).performTouchInput { down(center); repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(-40f, 0f)) } }
        rule.waitForIdle()
        assertTrue("follows before letting go: $was -> ${left.width}", left.width < was - 200)
        assertEquals("the page shrinks with it", left.width / was.toFloat(), left.viewScale / scale, 0.06f)
        snap("144_resizing")
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Split view options")).performTouchInput { up() }; settle()
        rule.onNodeWithContentDescriptionCompat("Split view options"); settle()
        snap("145_knob")
        fun at(d: String) = rule.onNode(androidx.compose.ui.test.hasContentDescription(d)).fetchSemanticsNode().boundsInRoot
        assertTrue(at("End split view").center.y < at("Split view options").center.y && at("Swap the two notebooks").center.y > at("Split view options").center.y)
        assertEquals(at("End split view").center.x, at("Swap the two notebooks").center.x, 1f)
        rule.onNodeWithContentDescriptionCompat("Put them one above the other"); settle()
        rule.onNodeWithContentDescriptionCompat("Split view options"); settle()
        snap("146_knob_stacked")
        rule.onNodeWithContentDescriptionCompat("End split view"); settle()
        assertEquals(null, app.workspace.second)
    }

    /** The page count opens the pages on the right: turn, copy, move, delete, and undo all of it. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun pageManager() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL") }
        val id = com.advnotes.app.model.newId(); savePicture(id, "p.png", 700, 990)
        runBlocking { app.repo.save(Notebook(id = id, title = "Manage", paper = PaperStyle.GRID, pages = listOf(
            com.advnotes.app.model.Page(id = "a", background = com.advnotes.app.model.PageBackground("p.png")), com.advnotes.app.model.Page(id = "b"), com.advnotes.app.model.Page(id = "c")))) }
        rule.waitForIdle(); rule.onNodeWithText("Manage").performClick(); settle()
        val vm = rule.runOnUiThread { app.workspace.panes[id]!!.vm }
        fun pages() = vm.ui.value.notebook!!.pages
        rule.onNodeWithContentDescriptionCompat("Page list"); settle(); waitForPictures()
        snap("147_pages")
        rule.onNodeWithContentDescriptionCompat("Options for page 1"); snap("148_page_menu"); click("Rotate"); settle()
        assertEquals(707f, pages()[0].height, 1f); assertEquals(90, pages()[0].background!!.rotation)
        waitForPictures(); snap("149_rotated")
        rule.onNodeWithContentDescriptionCompat("Options for page 2"); click("Duplicate"); settle()
        assertEquals(4, pages().size)
        rule.runOnUiThread { vm.undo() }; settle()
        assertEquals(listOf("a", "b", "c"), pages().map { it.id })
        // Hold page 1 and carry it to page 2.
        val one = rule.onNode(androidx.compose.ui.test.hasContentDescription("Page 1")).fetchSemanticsNode().boundsInRoot; val two = rule.onNode(androidx.compose.ui.test.hasContentDescription("Page 2")).fetchSemanticsNode().boundsInRoot
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Page 1")).performTouchInput { down(center); advanceEventTime(700); repeat(10) { moveBy((two.center - one.center) / 9f) } }
        rule.waitForIdle(); snap("150_moving_page")
        rule.onRoot().performTouchInput { up() }; settle()
        assertEquals(listOf("b", "a", "c"), pages().map { it.id })
        rule.runOnUiThread { vm.deletePages(setOf("a", "b")) }; settle(); assertEquals(1, pages().size)
        rule.runOnUiThread { vm.undo(); vm.undo(); vm.undo() }; settle()
        assertEquals(listOf("a", "b", "c"), pages().map { it.id }); assertEquals(0, pages()[0].background!!.rotation)
        rule.runOnUiThread { vm.redo(); vm.redo(); vm.redo() }; settle()
        assertEquals(listOf("c"), pages().map { it.id })
    }

    /** Hold a notebook and drop it on a folder. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun dragIntoFolder() {
        val app = AdvNotesApp.instance
        val f = com.advnotes.app.model.Folder(name = "Year 2"); val g = com.advnotes.app.model.Folder(name = "Archive", color = 0xFF3FA66B.toInt())
        val id = runBlocking { app.repo.updateFolders { listOf(f, g) }; app.repo.save(Notebook(title = "Circuits")).id }
        settle()
        fun drag(what: String, to: String, name: String) {
            val a = rule.onNodeWithText(what).fetchSemanticsNode().boundsInRoot; val b = rule.onNodeWithText(to).fetchSemanticsNode().boundsInRoot
            rule.onNodeWithText(what).performTouchInput { down(center); advanceEventTime(700); repeat(10) { moveBy((b.center - a.center + androidx.compose.ui.geometry.Offset(0f, -60f)) / 10f) } }
            rule.waitForIdle(); snap(name)
            rule.onRoot().performTouchInput { up() }; settle()
        }
        drag("Circuits", "Year 2", "151_drag_to_folder")
        assertEquals(f.id, runBlocking { app.repo.load(id) }!!.folder)
        drag("Year 2", "Archive", "152_drag_folder")
        assertEquals(g.id, app.repo.folders.value.first { it.id == f.id }.parent)
        runBlocking { app.repo.updateFolders { emptyList() } }
    }

    /** A back gesture right after the pen touched the screen is a stroke from the edge; a finger's goes back. */
    @Test fun penNeverGoesBack() {
        runBlocking { AdvNotesApp.instance.repo.save(Notebook(title = "Edge")) }
        rule.waitForIdle(); rule.onNodeWithText("Edge").performClick(); settle()
        fun back(stylus: Boolean) {
            rule.runOnUiThread {
                val now = SystemClock.uptimeMillis()
                fun e(a: Int) = MotionEvent.obtain(now, now, a, 1, arrayOf(MotionEvent.PointerProperties().apply { toolType = if (stylus) MotionEvent.TOOL_TYPE_STYLUS else MotionEvent.TOOL_TYPE_FINGER }),
                    arrayOf(MotionEvent.PointerCoords().apply { x = 2f; y = 900f; pressure = 0.5f }), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                rule.activity.dispatchTouchEvent(e(MotionEvent.ACTION_DOWN)); rule.activity.dispatchTouchEvent(e(MotionEvent.ACTION_CANCEL))
                rule.activity.onBackPressedDispatcher.onBackPressed()
            }
            settle()
        }
        back(stylus = true)
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Page list")).assertIsDisplayed()
        back(stylus = false)
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Create")).assertIsDisplayed()
    }

    /** The gear hides tools and the strip keeps pens; both survive as settings. */
    @Test fun customiseToolbar() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(showMyTools = true) }
        runBlocking { app.repo.save(Notebook(title = "Mine")) }
        rule.waitForIdle(); rule.onNodeWithText("Mine").performClick(); settle()
        val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
        rule.onAllNodesWithContentDescription("My tools: Pen 3.5")[1].performClick(); rule.waitForIdle()
        assertEquals(0xFFD62828.toInt(), v.tool.penColor)
        rule.onNodeWithContentDescriptionCompat("Add to My tools")
        rule.onNodeWithText("Eraser").performClick(); rule.waitForIdle()
        assertEquals(4, com.advnotes.app.editor.SavedTools.parse(app.settings.state.value.savedTools).size)
        rule.onNodeWithContentDescriptionCompat("Customise tools")
        rule.onNodeWithText("Theme").performClick(); rule.onNodeWithText("Midnight").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals("midnight", app.settings.state.value.editorTheme)
        snap("125_themes")
        rule.onNodeWithText("Toolbar").performClick(); rule.waitForIdle()
        snap("125_customise")
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Show Line")).performScrollTo().performClick(); rule.waitForIdle()
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Move Pen")).performScrollTo().performTouchInput {
            down(center); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(0f, 12f)) }; up()
        }
        rule.waitForIdle()
        val bar = com.advnotes.app.editor.ToolbarLayout.parse(app.settings.state.value.toolbarItems)
        assertTrue("Line is hidden", !bar.single { it.item == com.advnotes.app.editor.BarItem.LINE }.shown)
        assertTrue("Pen moved down", bar.indexOfFirst { it.item == com.advnotes.app.editor.BarItem.PEN } == 1)
        rule.onNodeWithText("Done").performClick(); rule.waitForIdle()
        assertTrue(rule.onAllNodesWithContentDescription("Line").fetchSemanticsNodes().isEmpty())
        // The box moves to another edge by its first button, and folds.
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Fold My tools away")).performTouchInput {
            down(center); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(150f, 10f)) }; up()
        }
        rule.waitForIdle()
        assertEquals("RIGHT", app.settings.state.value.myToolsEdge)
        snap("126_my_tools")
        rule.onNodeWithContentDescriptionCompat("Fold My tools away")
        assertTrue(app.settings.state.value.myToolsFolded)
    }

    private fun snap(name: String) {
        rule.waitForIdle()
        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        rule.waitForIdle()
        grab(name)
    }

    /** The screen as it is now, without letting any time pass. */
    private fun grab(name: String) {
        rule.runOnUiThread {
            val main = rule.activity.window.decorView
            val w = main.width; val h = main.height
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            // main window, then any dialog / bottom-sheet windows on top (centred like the real WM does)
            val wmgClass = Class.forName("android.view.WindowManagerGlobal")
            val wmg: Any = wmgClass.getMethod("getInstance").invoke(null)!!
            val rootImpls = wmgClass.getDeclaredField("mRoots").apply { isAccessible = true }.get(wmg) as List<*>
            val roots: List<View> = rootImpls.mapNotNull { r -> r?.let { it::class.java.getMethod("getView").invoke(it) as? View } }
            for (v in roots) {
                if (v.width == 0 || v.height == 0) continue
                c.save()
                val plp = v.layoutParams as? android.view.WindowManager.LayoutParams
                if (v !== main && plp != null && plp.type in 1000..1999) {
                    // pop-up menus (sub-windows) sit where the window manager placed them, without dimming
                    c.translate(plp.x.toFloat(), plp.y.toFloat())
                } else if (v !== main) {
                    c.drawColor(0x55000000)
                    val lp = plp
                    val bottom = lp != null && (lp.gravity and android.view.Gravity.BOTTOM) == android.view.Gravity.BOTTOM
                    c.translate((w - v.width) / 2f, if (bottom) (h - v.height).toFloat() else (h - v.height) / 2f)
                }
                v.draw(c)
                c.restore()
            }
            File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun findCanvas(v: View): InkCanvasView? {
        if (v is InkCanvasView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findCanvas(v.getChildAt(i))?.let { return it }
        return null
    }

    private var downTime = 0L
    private fun ev(action: Int, x: Float, y: Float, p: Float, buttons: Int = 0): MotionEvent {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = p; size = 0.1f })
        return MotionEvent.obtain(downTime, now, action, 1, props, coords, 0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0)
    }

    /** Draws a pen stroke through [pts] (view px) with the given pressure curve. */
    private fun pen(v: InkCanvasView, pts: List<Pair<Float, Float>>, pressure: (Float) -> Float, holdAtEnd: Boolean = false, buttons: Int = 0) {
        rule.runOnUiThread {
            v.dispatchTouchEvent(ev(MotionEvent.ACTION_DOWN, pts[0].first, pts[0].second, pressure(0f), buttons))
            for (i in 1 until pts.size) {
                ShadowLooper.idleMainLooper(8, TimeUnit.MILLISECONDS)
                v.dispatchTouchEvent(ev(MotionEvent.ACTION_MOVE, pts[i].first, pts[i].second, pressure(i / (pts.size - 1f)), buttons))
            }
            if (holdAtEnd) ShadowLooper.idleMainLooper(700, TimeUnit.MILLISECONDS)
            val l = pts.last()
            v.dispatchTouchEvent(ev(MotionEvent.ACTION_UP, l.first, l.second, 0f, buttons))
        }
        rule.waitForIdle()
    }

    private fun wave(x0: Float, y0: Float, len: Float, amp: Float, freq: Float) =
        (0..80).map { i -> val t = i / 80f; (x0 + t * len) to (y0 + sin(t * freq) * amp) }

    private fun loop(cx: Float, cy: Float, rx: Float, ry: Float, wobble: Float = 0f) =
        (0..90).map { i -> val a = i / 90f * 6.4f; (cx + cos(a) * rx + sin(a * 7) * wobble) to (cy + sin(a) * ry) }

    /** Drags the rectangular lasso over the same area as [loop]. */
    private fun box(cx: Float, cy: Float, rx: Float, ry: Float) =
        (0..20).map { i -> val t = i / 10f - 1f; (cx + rx * t) to (cy + ry * t) }

    @Test fun walkthrough() {
        val app = AdvNotesApp.instance
        runBlocking {
            app.repo.save(Notebook(title = "Calculus II", paper = PaperStyle.NARROW_GRID, cover = 0xFF2D4BD8.toInt()))
            app.repo.save(Notebook(title = "Physics lab", paper = PaperStyle.OXFORD, cover = 0xFF0F8B6F.toInt()))
            app.repo.save(Notebook(title = "Sketches", paper = PaperStyle.PLAIN, paperColor = PaperColor.CREAM, cover = 0xFFD9480F.toInt()))
            app.repo.save(Notebook(title = "Linear algebra", paper = PaperStyle.GRID, cover = 0xFF9C36B5.toInt()))
        }
        rule.waitForIdle()
        snap("01_library")

        rule.onNodeWithContentDescriptionCompat("Create")
        snap("01b_create")
        click("New notebook")
        snap("02_new_notebook")
        rule.onNodeWithText("Cancel").performClick()

        rule.onNodeWithText("Calculus II").performClick()
        rule.waitForIdle()
        val canvas = findCanvas(rule.activity.window.decorView)!!

        // handwriting-like pressure strokes
        pen(canvas, wave(120f, 260f, 900f, 30f, 14f), { 0.15f + 0.85f * sin(it * 3.14f) })
        pen(canvas, wave(120f, 380f, 700f, 22f, 22f), { 0.6f })
        // a wobbly circle, held at the end -> should snap to a clean ellipse
        pen(canvas, loop(400f, 750f, 180f, 140f, wobble = 6f), { 0.7f }, holdAtEnd = true)
        // a rough line, held -> straight line
        pen(canvas, (0..40).map { i -> (750f + i * 12f) to (650f + i * 9f + sin(i * 1.3f) * 6f) }, { 0.7f }, holdAtEnd = true)
        snap("03_editor_ink")

        val strokesBefore = canvas.page.strokes.size
        assertTrue("strokes were committed", strokesBefore >= 4)

        // S Pen side button held -> temporary eraser across the second wave
        pen(canvas, (0..30).map { i -> (450f + i * 2f) to (330f + i * 3.5f) }, { 0.5f }, buttons = MotionEvent.BUTTON_STYLUS_PRIMARY)
        assertTrue("side-button erase removed a stroke", canvas.page.strokes.size < strokesBefore)

        // lasso around the first wave: pick the lasso tool, then circle it
        rule.onNodeWithContentDescriptionCompat("Lasso")
        pen(canvas, box(570f, 260f, 520f, 90f), { 0.5f })
        assertTrue("selection made", canvas.hasSelection())
        snap("04_editor_lasso")

        rule.onNodeWithText("Solve", useUnmergedTree = true).performClick()
        snap("05_ai_sheet")
    }

    @Test fun settings() {
        rule.onNodeWithContentDescriptionCompat("Settings")
        snap("06_settings")
    }

    private fun click(text: String, last: Boolean = false) {
        val all = rule.onAllNodesWithText(text, useUnmergedTree = true)
        all[if (last) all.fetchSemanticsNodes().size - 1 else 0].performClick()
        rule.waitForIdle()
    }

    @Test fun toolsAndImport() {
        val app = AdvNotesApp.instance
        // Import a real Samsung Notes file through the importer (same code path as the Import button)
        val sdocx = File.createTempFile("res", "s.sdocx")
        javaClass.getResourceAsStream("/import/sample2.sdocx")!!.use { i -> sdocx.outputStream().use { i.copyTo(it) } }
        runBlocking {
            val (nb, _) = com.advnotes.app.importer.SamsungNotes.import(com.advnotes.app.model.newId(), "Graph notes (Samsung Notes)", sdocx)
            app.repo.save(nb)
            app.repo.save(Notebook(title = "Chemistry", paper = PaperStyle.OXFORD, cover = 0xFF0F8B6F.toInt()))
        }
        rule.waitForIdle()
        snap("10_library_import")

        rule.onNodeWithText("Graph notes (Samsung Notes)").performClick()
        rule.waitForIdle()
        snap("11_imported_samsung_notes")
        rule.activity.onBackPressedDispatcher.onBackPressed()
        rule.waitForIdle()

        rule.onNodeWithText("Chemistry").performClick()
        rule.waitForIdle()
        val canvas = findCanvas(rule.activity.window.decorView)!!
        pen(canvas, wave(120f, 260f, 500f, 22f, 16f), { 0.2f + 0.8f * sin(it * 3.14f) })

        // Tools panel -> picker -> calculator
        rule.onNodeWithContentDescriptionCompat("Tools")
        snap("12_tool_picker")
        click("Scientific calculator")
        for (k in listOf("√", "8", ")", "+", "1", "÷", "3", "=")) click(k)
        snap("13_calculator")

        click("Equation")
        snap("14_calculator_equation")

        // AI chat tool
        rule.onNodeWithContentDescriptionCompat("Open a tool")
        click("AI chat")
        snap("15_ai_chat")

        // Solver sheet with subjects
        rule.onNodeWithContentDescriptionCompat("Hide panel")
        rule.onNodeWithContentDescriptionCompat("Lasso")
        pen(canvas, box(420f, 260f, 330f, 90f), { 0.5f })
        assertTrue(canvas.hasSelection())
        snap("16_selection_bar")
        rule.onNodeWithText("Solve", useUnmergedTree = true).performClick()
        snap("17_solver_subjects")
    }

    @Test fun movableBars() {
        val app = AdvNotesApp.instance
        runBlocking { app.repo.save(Notebook(title = "Lab", paper = PaperStyle.GRID)) }
        rule.waitForIdle()
        rule.onNodeWithText("Lab").performClick()
        rule.waitForIdle()
        // hold the toolbar and pull it to the left edge
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Toolbar (hold and drag to move it)")).performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(700)
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Toolbar (hold and drag to move it)")).performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(-40f, 300f)); moveBy(androidx.compose.ui.geometry.Offset(-700f, 300f)); up() }
        rule.waitForIdle()
        assertEquals("LEFT", app.settings.state.value.toolbarDock)
        // open the calculator and drag the panel to the left side
        rule.onNodeWithContentDescriptionCompat("Tools")
        click("Scientific calculator")
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Move panel (drag left or right, or tap to swap sides)")).performTouchInput {
            down(center); moveBy(androidx.compose.ui.geometry.Offset(-200f, 0f)); moveBy(androidx.compose.ui.geometry.Offset(-1000f, 0f)); up()
        }
        rule.waitForIdle()
        assertEquals("LEFT", app.settings.state.value.panelSide)
        snap("18_moved_bars")
        // and the toolbar to the bottom
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Toolbar (hold and drag to move it)")).performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(700)
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Toolbar (hold and drag to move it)")).performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(300f, 1000f)); moveBy(androidx.compose.ui.geometry.Offset(100f, 1500f)); up() }
        rule.waitForIdle()
        assertEquals("BOTTOM", app.settings.state.value.toolbarDock)
        snap("19_toolbar_bottom")
    }

    /** A sketch to place on the page as a picture: axes and a curve, like a pasted graph. */
    private fun sampleImage(): Bitmap {
        val b = Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        c.drawColor(0xFFFFFFFF.toInt())
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 5f; style = android.graphics.Paint.Style.STROKE; color = 0xFF1A1A1A.toInt() }
        c.drawLine(40f, 360f, 580f, 360f, p); c.drawLine(40f, 360f, 40f, 20f, p)
        p.color = 0xFF2D4BD8.toInt()
        val path = android.graphics.Path(); path.moveTo(40f, 340f)
        for (x in 0..540 step 6) path.lineTo(40f + x, 340f - 300f * (1 - kotlin.math.exp(-x / 120f)))
        c.drawPath(path, p)
        return b
    }

    /** Pictures load on a background thread; give it time and let the redraw callback run. */
    /** Lets the editor's delayed save (800 ms) run before reading the notebook file. */
    private fun settle() {
        repeat(8) { ShadowLooper.idleMainLooper(250, TimeUnit.MILLISECONDS); rule.waitForIdle(); Thread.sleep(50) }
    }

    private fun waitForPictures() {
        repeat(4) { Thread.sleep(400); ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS); rule.waitForIdle() }
    }

    /** The newer editor features on a landscape tablet: two pages, a picture, pop-out tool options, page list, paper scope. */
    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun tabletFeatures() {
        val app = AdvNotesApp.instance
        val nbId = com.advnotes.app.model.newId()
        val asset = "img-sample.png"
        app.repo.assetFile(nbId, asset).apply { parentFile?.mkdirs() }.outputStream().use { sampleImage().compress(Bitmap.CompressFormat.PNG, 100, it) }
        runBlocking {
            app.settings.update { it.copy(pageNav = "TWO_PAGE") }
            val first = com.advnotes.app.model.Page(images = listOf(com.advnotes.app.model.ImageBox(asset = asset, x = 520f, y = 760f, w = 390f, h = 260f)))
            app.repo.save(Notebook(id = nbId, title = "Chemistry", paper = PaperStyle.NARROW_GRID, cover = 0xFF0F8B6F.toInt(),
                pages = listOf(first, com.advnotes.app.model.Page(paper = PaperStyle.GRID), com.advnotes.app.model.Page())))
            app.repo.save(Notebook(title = "Calculus II", paper = PaperStyle.NARROW_GRID, cover = 0xFF2D4BD8.toInt()))
            app.repo.save(Notebook(title = "Physics lab", paper = PaperStyle.OXFORD, cover = 0xFF9C36B5.toInt()))
        }
        rule.waitForIdle()
        // warm the picture cache so the first editor frame already shows the picture
        val bg = com.advnotes.app.model.PageBackground(asset)
        for (i in 0 until 40) {
            if (com.advnotes.app.ink.Backgrounds.get(nbId, bg) {} != null) break
            Thread.sleep(100); ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS)
        }
        snap("30_library_tablet")

        rule.onNodeWithText("Chemistry").performClick()
        rule.waitForIdle()
        val canvas = findCanvas(rule.activity.window.decorView)!!
        pen(canvas, wave(60f, 200f, 420f, 22f, 16f), { 0.2f + 0.8f * sin(it * 3.14f) })
        pen(canvas, wave(60f, 300f, 360f, 18f, 20f), { 0.6f })
        pen(canvas, loop(220f, 520f, 120f, 80f, wobble = 5f), { 0.7f }, holdAtEnd = true)
        waitForPictures(); snap("31_two_pages_with_picture")

        rule.onNodeWithContentDescriptionCompat("Pen")          // already selected: opens its options next to the icon
        snap("32_pen_options_popout")

        rule.onNodeWithContentDescriptionCompat("Shapes")
        rule.onNodeWithContentDescriptionCompat("Shapes")
        snap("33_shape_options")

        rule.onNodeWithContentDescriptionCompat("Pen")
        rule.onNodeWithContentDescriptionCompat("Page list")
        waitForPictures(); snap("34_page_list")
        rule.onNodeWithContentDescriptionCompat("Close pages")

        rule.onNodeWithContentDescriptionCompat("More")
        click("Paper style…")
        snap("35_paper_style")
        click("Cancel")

        rule.onNodeWithContentDescriptionCompat("Hide top bar")
        snap("36_top_bar_hidden")
    }

    /** Switching the app language: settings and library in Brazilian Portuguese. */
    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun portuguese() {
        val app = AdvNotesApp.instance
        runBlocking { app.repo.save(Notebook(title = "Química", paper = PaperStyle.NARROW_GRID, cover = 0xFF0F8B6F.toInt())) }
        com.advnotes.app.i18n.I18n.set("pt-BR")
        rule.waitForIdle()
        snap("40_library_pt_BR")
        rule.onNodeWithContentDescriptionCompat("Criar")
        rule.onNodeWithText("Novo caderno", useUnmergedTree = true).assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        click("Novo caderno"); click("Cancelar")
        rule.onNodeWithContentDescriptionCompat("Configurações")
        snap("41_settings_pt_BR")
        com.advnotes.app.i18n.I18n.set("")
    }

    /** Text tool: drag out a box, type straight onto the page, finish; then tap the text to edit it in place. */
    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun textBoxes() {
        val app = AdvNotesApp.instance
        runBlocking { app.repo.save(Notebook(title = "Notes", paper = PaperStyle.NARROW_GRID)) }
        rule.waitForIdle()
        rule.onNodeWithText("Notes").performClick()
        rule.waitForIdle()
        val canvas = findCanvas(rule.activity.window.decorView)!!
        rule.onNodeWithContentDescriptionCompat("Text")
        // drag a box from (200,300) to (900,340) in view pixels
        pen(canvas, (0..20).map { i -> (200f + i * 35f) to (300f + i * 2f) }, { 0.5f })
        rule.waitForIdle()
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("Photosynthesis turns light into chemical energy")
        snap("50_text_box_typing")
        rule.onNodeWithContentDescriptionCompat("Done")
        rule.waitForIdle()
        val t = canvas.page.texts.single()
        assertEquals("Photosynthesis turns light into chemical energy", t.text)
        assertTrue("box width follows the drag (${t.width})", t.width > 150f && t.width < 900f)
        snap("51_text_box_done")
        // tap the text to edit it in place
        val vx = canvas.pageToViewX(t.x + 20f); val vy = canvas.pageToViewY(t.y + 10f)
        pen(canvas, listOf(vx to vy, vx + 1f to vy), { 0.5f })
        rule.waitForIdle()
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput(" (in chloroplasts)")
        rule.onNodeWithContentDescriptionCompat("Done")
        rule.waitForIdle()
        assertEquals(1, canvas.page.texts.size)
        assertTrue(canvas.page.texts.single().text.endsWith("(in chloroplasts)"))

        // lasso: a tap on the box selects it…
        rule.onNodeWithContentDescriptionCompat("Lasso")
        val box = canvas.page.texts.single()
        val cx = canvas.pageToViewX(box.x + box.width / 2); val cy = canvas.pageToViewY(box.y + 8f)
        pen(canvas, listOf(cx to cy, cx + 1f to cy), { 0.5f })
        assertEquals(listOf(box.id), canvas.selectedTexts().map { it.id })
        canvas.clearSelection()
        // …and so does a small loop around just its first line
        val lx = canvas.pageToViewX(box.x); val ly = canvas.pageToViewY(box.y)
        pen(canvas, box(lx + 60f, ly + 14f, 90f, 30f), { 0.5f })
        assertEquals(listOf(box.id), canvas.selectedTexts().map { it.id })
        snap("52_text_box_selected")
    }

    /** Five colours: the one in use opens the picker and is replaced there; extra colours are kept in it; palettes change all five. */
    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun fiveColours() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(toolbarDock = "RIGHT", editorTheme = "forest") }
        runBlocking { app.repo.save(Notebook(title = "Colours", paper = PaperStyle.PLAIN)) }
        rule.waitForIdle(); rule.onNodeWithText("Colours").performClick(); settle()
        val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
        fun dot(hex: String) = rule.onNode(androidx.compose.ui.test.hasContentDescription("Colour $hex"))
        dot("#D62828").performClick(); settle()
        assertEquals(0xFFD62828.toInt(), v.tool.penColor)
        assertTrue("one tap only takes it", rule.onAllNodes(androidx.compose.ui.test.hasText("Pick a colour")).fetchSemanticsNodes().isEmpty())
        dot("#D62828").performClick(); settle()
        rule.onNode(androidx.compose.ui.test.hasText("Hex", substring = true).and(androidx.compose.ui.test.hasSetTextAction())).performTextReplacement("#E91E63")
        rule.onNodeWithContentDescriptionCompat("Store this colour"); settle()
        snap("55_color_picker")
        click("Select"); settle()
        assertEquals(0xFFE91E63.toInt(), v.tool.penColor)
        assertEquals(listOf(0xFF1A1A1A, 0xFF1F3FBF, 0xFFE91E63, 0xFF138A36, 0xFF7B2CBF).map { it.toInt() }, com.advnotes.app.ui.Palettes.now(app.settings.state.value, false))
        assertEquals(0xFFE91E63.toInt(), com.advnotes.app.ui.CustomColors.list.first())
        // All five at once, after keeping the ones made here.
        rule.onNodeWithContentDescriptionCompat("Colour palettes"); settle(); snap("175_palettes")
        rule.onNodeWithText("Keep my five as a palette").performClick(); settle()
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Palette: Autumn")).performScrollTo().performClick(); settle()
        assertEquals(com.advnotes.app.ui.Palettes.PEN.first { it.label == "Autumn" }.colors[2], v.tool.penColor)
        rule.onNodeWithContentDescriptionCompat("Colour palettes"); settle()
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Palette: Mine 1")).performClick(); settle()
        assertEquals(0xFFE91E63.toInt(), v.tool.penColor)
        // The highlighter has its own five, all see-through.
        rule.onNodeWithContentDescriptionCompat("Highlighter"); settle(); snap("176_marker")
        assertTrue(com.advnotes.app.ui.Palettes.now(app.settings.state.value, true).all { it ushr 24 == 0x66 })
        assertTrue(com.advnotes.app.ui.Palettes.PEN.size >= 10 && com.advnotes.app.ui.Palettes.MARKERS.size >= 10)
        (com.advnotes.app.ui.Palettes.PEN + com.advnotes.app.ui.Palettes.MARKERS).forEach { assertEquals(it.label, 5, it.colors.toSet().size) }
        app.settings.update { it.copy(toolbarDock = "TOP", editorTheme = "ocean", penColors = "", markerColors = "", myPalettes = "") }
        rule.runOnUiThread { com.advnotes.app.ui.CustomColors.remove(0xFFE91E63.toInt()) }
    }

    /** Whatever tool is picked stays in sight although its options take room, and undo and redo never move. */
    @Test
    @Config(sdk = [34], qualifiers = "w1000dp-h560dp-land-xhdpi")
    fun pickedToolStaysInSight() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(toolbarDock = "RIGHT") }
        runBlocking { app.repo.save(Notebook(title = "Short", paper = PaperStyle.PLAIN)) }
        rule.waitForIdle(); rule.onNodeWithText("Short").performClick(); settle()
        fun at(d: String) = rule.onNode(androidx.compose.ui.test.hasContentDescription(d)).fetchSemanticsNode().boundsInRoot
        val undo = at("Undo"); val redo = at("Redo")
        assertTrue(undo.bottom <= redo.top + 1f)
        for (t in listOf("Stickers", "Shapes", "Text", "Line", "Highlighter", "Pen", "Lasso", "Stickers", "Pen")) {
            rule.onNode(androidx.compose.ui.test.hasContentDescription(t)).performScrollTo().performClick(); settle()
            val b = at(t)   // clipped to what can be seen
            assertEquals("$t is all there: $b", 80f, b.height, 1f)
            assertTrue("$t below redo", b.top >= redo.bottom - 1f)
            assertEquals(undo, at("Undo")); assertEquals(redo, at("Redo"))
            if (t == "Stickers") { snap("177_short_stickers"); rule.onAllNodesWithContentDescription("Lamp").let { it[it.fetchSemanticsNodes().size - 1] }.performScrollTo().performClick(); settle() }
        }
        snap("178_short_pen")
        app.settings.update { it.copy(toolbarDock = "TOP") }
    }

    /** Appearance: dark theme, a preset palette and a bundled font apply to the whole app. */
    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun appearance() {
        val app = AdvNotesApp.instance
        runBlocking {
            app.repo.save(Notebook(title = "Química", paper = PaperStyle.NARROW_GRID, cover = 0xFF0F8B6F.toInt()))
            app.repo.save(Notebook(title = "History essay", paper = PaperStyle.COLLEGE_RULED, cover = 0xFFD9480F.toInt()))
        }
        app.settings.update { it.copy(themeMode = "DARK", themeSeed = com.advnotes.app.ui.THEME_SEEDS[1], appFont = "LORA") }
        rule.waitForIdle()
        snap("60_theme_dark_green_lora")
        rule.onNodeWithContentDescriptionCompat("Settings")
        snap("61_settings_appearance")
        app.settings.update { it.copy(themeMode = "LIGHT", themeSeed = com.advnotes.app.ui.THEME_SEEDS[3], appFont = "NUNITO") }
        rule.waitForIdle()
        snap("62_theme_light_pink_nunito")
        app.settings.update { it.copy(themeMode = "SYSTEM", themeSeed = 0, appFont = "SYSTEM") }
    }

    /** Editor themes (Monokai, Rosé Pine, …) recolour the whole app; light/dark variants follow the theme mode. */
    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun editorThemes() {
        val app = AdvNotesApp.instance
        runBlocking {
            app.repo.save(Notebook(title = "Algorithms", paper = PaperStyle.GRID, cover = 0xFF7B4BD8.toInt()))
            app.repo.save(Notebook(title = "Lab notes", paper = PaperStyle.DOTTED, cover = 0xFF0C8599.toInt()))
        }
        for (t in com.advnotes.app.ui.APP_THEMES) {
            app.settings.update { it.copy(editorTheme = t.key) }
            snap("69_theme_${t.key}")
        }
        for ((key, mode) in listOf("monokai" to "DARK", "dracula" to "DARK", "rosepine" to "DARK", "rosepine" to "LIGHT",
                "gruvbox" to "DARK", "gruvbox" to "LIGHT", "catppuccin" to "DARK", "catppuccin" to "LIGHT", "nord" to "DARK", "tokyonight" to "DARK")) {
            app.settings.update { it.copy(editorTheme = key, themeMode = mode) }
            rule.waitForIdle()
            snap("70_theme_${key}_${mode.lowercase()}")
        }
        rule.onNodeWithText("Algorithms").performClick()
        rule.waitForIdle()
        snap("71_editor_rosepine_dark_in_notebook")
        app.settings.update { it.copy(editorTheme = "", themeMode = "SYSTEM") }
    }

    /** Text boxes keep their own font, chosen from the Aa menu in the text bar. */
    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun textBoxFonts() {
        val app = AdvNotesApp.instance
        runBlocking { app.repo.save(Notebook(title = "Fonts", paper = PaperStyle.COLLEGE_RULED)) }
        rule.waitForIdle()
        rule.onNodeWithText("Fonts").performClick()
        rule.waitForIdle()
        val canvas = findCanvas(rule.activity.window.decorView)!!
        rule.onNodeWithContentDescriptionCompat("Text")
        var y = 260f
        for ((key, label) in listOf("CAVEAT" to "Caveat (handwriting)", "LORA" to "Lora (book)", "MONO" to "JetBrains Mono", "NUNITO" to "Nunito (rounded)")) {
            pen(canvas, (0..20).map { i -> (160f + i * 40f) to y }, { 0.5f })
            rule.waitForIdle()
            click("Aa"); click(label)
            rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("The quick brown fox in $label")
            rule.onNodeWithContentDescriptionCompat("Done")
            rule.waitForIdle()
            assertEquals(key, canvas.page.texts.last().font)
            y += 150f
        }
        snap("53_text_box_fonts")
    }

    /** Settings → AI tools (Python, MCP servers) and the developer screens. */
    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun aiToolsAndDeveloperMode() {
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(developerMode = true, pythonTool = true) }
        com.advnotes.app.mcp.McpHub.add(com.advnotes.app.mcp.McpServerConfig(name = "DeepWiki", url = "http://127.0.0.1:9/mcp"), null)
        com.advnotes.app.ai.DevLog.add("ai", "→ claude-sonnet-5-5 (round 1, 2 tools)")
        com.advnotes.app.ai.DevLog.add("tool", "Python/run_python ok in 412 ms")
        rule.waitForIdle()
        rule.onNodeWithContentDescriptionCompat("Settings")
            click("AI")
        rule.onNodeWithText("Tools for the AI (MCP)").performScrollTo()
        snap("80_settings_ai_tools")
        click("Developer")
        rule.onNodeWithText("MCP inspector").performScrollTo().performClick()
        rule.waitForIdle()
        snap("81_mcp_inspector")
        rule.activity.onBackPressedDispatcher.onBackPressed()
        rule.waitForIdle()
        rule.onNodeWithText("Logs").performScrollTo().performClick()
        rule.waitForIdle()
        click("All")
        snap("82_dev_logs")
        app.settings.update { it.copy(developerMode = false) }
    }

    /** 2.0 study features: lesson prompt, widget, practice test tool, links, Study settings. */
    @Test fun studyFeatures() {
        val app = AdvNotesApp.instance
        val bells = (0..23).joinToString(",") { h -> "{\"s\":\"%02d:00\",\"e\":\"%02d:50\"}".format(h, h) }
        val row = (0..23).joinToString(",") { h -> if (h % 2 == 0) "{\"sub\":\"Física\",\"room\":\"21\",\"teacher\":\"Nowak\"}" else "{\"sub\":\"Química\",\"room\":\"Lab 2\"}" }
        val tt = com.advnotes.app.tools.ToolStorage.of(app, "timetable")
        tt.set("tt", "{\"bells\":[$bells],\"days\":[1,2,3,4,5,6,7],\"grid\":{" + (1..7).joinToString(",") { "\"$it\":[$row]" } + "},\"first\":1}")
        val tomorrow = java.time.LocalDate.now().plusDays(1)
        tt.set("events", "[{\"id\":\"e1\",\"type\":\"exam\",\"sub\":\"Física\",\"date\":\"$tomorrow\",\"title\":\"Kinematics\"}]")
        val target = com.advnotes.app.model.Page(texts = listOf(com.advnotes.app.model.TextBox(x = 60f, y = 60f, width = 800f, text = "Kinematics summary", size = 30f)))
        val nb = runBlocking {
            val other = app.repo.save(Notebook(title = "Química", pages = listOf(target)))
            app.repo.save(Notebook(title = "Física", pages = listOf(com.advnotes.app.model.Page(
                texts = listOf(com.advnotes.app.model.TextBox(x = 60f, y = 60f, width = 800f, text = "Velocity and acceleration", size = 30f)),
                links = listOf(com.advnotes.app.model.PageLink(x = 600f, y = 140f, notebookId = other.id, pageId = target.id, label = "Química · Kinematics summary")),
            ))))
        }
        // The prompt appears when the app comes to the front during a lesson.
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        rule.waitForIdle()
        snap("90_lesson_prompt")
        click("Continue where I left off")
        rule.waitForIdle()
        snap("91_editor_with_link")
        rule.onNodeWithContentDescriptionCompat("Tools")
        click("Practice test")
        snap("92_practice_test")

        rule.runOnUiThread {
            val (views, _) = com.advnotes.app.timetable.TimetableWidget.build(rule.activity, java.time.LocalDateTime.now())
            val frame = android.widget.FrameLayout(rule.activity)
            val v = views.apply(rule.activity, frame)
            val w = (300 * rule.activity.resources.displayMetrics.density).toInt(); val h = (200 * rule.activity.resources.displayMetrics.density).toInt()
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, w, h)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(bmp).also { it.drawColor(0xFF6B7FA8.toInt()); v.draw(it) }
            File(out, "93_widget.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assert(nb.title == "Física")
        // Storage instances live for the whole process: don't leave a timetable (and its prompt) for later tests.
        tt.set("tt", null); tt.set("events", null)
    }

    /** Select a picture, crop it by dragging a corner, and check the crop is kept as fractions of the picture. */
    @Test fun cropPicture() {
        val app = AdvNotesApp.instance
        val nbId = com.advnotes.app.model.newId()
        val asset = "img-crop.png"
        app.repo.assetFile(nbId, asset).apply { parentFile?.mkdirs() }.outputStream().use { sampleImage().compress(Bitmap.CompressFormat.PNG, 100, it) }
        val im = com.advnotes.app.model.ImageBox(id = "pic", asset = asset, x = 200f, y = 300f, w = 600f, h = 400f)
        runBlocking { app.repo.save(Notebook(id = nbId, title = "Crop", pages = listOf(com.advnotes.app.model.Page(images = listOf(im))))) }
        rule.waitForIdle()
        val bg = com.advnotes.app.model.PageBackground(asset)
        for (i in 0 until 40) { if (com.advnotes.app.ink.Backgrounds.get(nbId, bg) {} != null) break; Thread.sleep(100); ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS) }
        rule.onNodeWithText("Crop").performClick()
        rule.waitForIdle()
        val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
        rule.runOnUiThread { v.pendingSelectImage = "pic"; v.page = v.page.copy() }
        waitForPictures()
        click("Crop", last = true)
        waitForPictures()
        // Drag the top-left corner in by a quarter of the picture.
        val loc = IntArray(2); rule.runOnUiThread { v.getLocationInWindow(loc) }
        val sx = v.pageToViewX(200f) + loc[0]; val sy = v.pageToViewY(300f) + loc[1]
        val ex = v.pageToViewX(350f) + loc[0]; val ey = v.pageToViewY(400f) + loc[1]
        rule.onRoot().performTouchInput {
            down(androidx.compose.ui.geometry.Offset(sx, sy)); repeat(10) { k -> moveTo(androidx.compose.ui.geometry.Offset(sx + (ex - sx) * (k + 1) / 10, sy + (ey - sy) * (k + 1) / 10)) }; up()
        }
        snap("95_crop")
        click("Done")
        waitForPictures()
        snap("96_cropped")
        val cropped = runBlocking { kotlinx.coroutines.delay(1500); app.repo.load(nbId) }!!.pages[0].images[0]
        val c = cropped.crop!!
        assert(kotlin.math.abs(c[0] - 0.25f) < 0.03f && kotlin.math.abs(c[1] - 0.25f) < 0.03f && c[2] == 1f && c[3] == 1f) { "crop $c" }
        assert(kotlin.math.abs(cropped.x - 350f) < 12f && kotlin.math.abs(cropped.w - 450f) < 12f) { "box $cropped" }
    }

    /** The AI lasso's own AI choice: the AIs set up in Settings, switchable without leaving the page. */
    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun aiChoiceInTheToolbar() {
        val app = AdvNotesApp.instance
        val st = app.settings
        st.setApiKey(com.advnotes.app.data.ProviderType.GEMINI, "AIza-test")
        st.setModel(com.advnotes.app.data.ProviderType.GEMINI, "gemini-4-hydrogen")
        st.setBaseUrl(com.advnotes.app.data.ProviderType.CUSTOM_OPENAI, "https://api.deepseek.com")
        st.setModel(com.advnotes.app.data.ProviderType.CUSTOM_OPENAI, "deepseek-flash")
        st.update { it.copy(provider = com.advnotes.app.data.ProviderType.GEMINI, pageNav = "VERTICAL", toolbarDock = "TOP") }
        runBlocking { app.repo.save(Notebook(title = "Control", paper = PaperStyle.GRID)) }
        rule.waitForIdle(); rule.onNodeWithText("Control").performClick(); settle()
        rule.onNodeWithContentDescription("AI lasso").performClick(); settle()
        rule.onNodeWithText("Gemini · Hydrogen", substring = true).assertExists()
        rule.onNodeWithContentDescription("Choose the AI").performClick(); settle()
        snap("ai_choice")
        rule.onNodeWithText("DeepSeek · Flash", substring = true).performClick(); settle()
        assertEquals(com.advnotes.app.data.ProviderType.CUSTOM_OPENAI, st.state.value.provider)
        rule.onNodeWithText("DeepSeek · Flash", substring = true).assertExists()
        st.update { it.copy(provider = com.advnotes.app.data.ProviderType.OPENAI) }
        st.setApiKey(com.advnotes.app.data.ProviderType.GEMINI, ""); st.setBaseUrl(com.advnotes.app.data.ProviderType.CUSTOM_OPENAI, "")
    }

    /** Films a scene for the project page: frames, and where taps and the pen were, for the overlays. */
    private inner class Film(val prefix: String) {
        var frame = 0
        val log = StringBuilder()
        init { out.listFiles { f -> f.name.startsWith(prefix + "_") }?.forEach { it.delete() } }
        fun shot(n: Int = 1, step: Long = 100) = repeat(n) { if (step > 0) { ShadowLooper.idleMainLooper(step, TimeUnit.MILLISECONDS); rule.waitForIdle() }; grab("${prefix}_%04d".format(frame++)) }
        fun tap(node: androidx.compose.ui.test.SemanticsNodeInteraction) {
            val b = node.fetchSemanticsNode().boundsInRoot
            log.append("tap $frame ${b.center.x} ${b.center.y}\n")
            shot(2, 60); node.performClick(); rule.waitForIdle(); shot(3, 90)
        }
        fun tap(desc: String) = tap(rule.onAllNodes(androidx.compose.ui.test.hasContentDescription(desc)).let { it[it.fetchSemanticsNodes().size - 1] })
        fun tapText(text: String) = tap(rule.onAllNodes(androidx.compose.ui.test.hasText(text)).let { it[it.fetchSemanticsNodes().size - 1] })
        /** The pen through points in the view's own pixels. */
        fun penView(v: InkCanvasView, pts: List<Pair<Float, Float>>, every: Int = 2) {
            val loc = IntArray(2); rule.runOnUiThread { v.getLocationInWindow(loc) }
            rule.runOnUiThread { v.dispatchTouchEvent(ev(MotionEvent.ACTION_DOWN, pts[0].first, pts[0].second, 0.55f)) }
            for (i in 1 until pts.size) {
                rule.runOnUiThread { ShadowLooper.idleMainLooper(12, TimeUnit.MILLISECONDS); v.dispatchTouchEvent(ev(MotionEvent.ACTION_MOVE, pts[i].first, pts[i].second, 0.55f)) }
                if (i % every == 0 || i == pts.size - 1) { log.append("pen $frame ${pts[i].first + loc[0]} ${pts[i].second + loc[1]}\n"); grab("${prefix}_%04d".format(frame++)) }
            }
            rule.runOnUiThread { val l = pts.last(); v.dispatchTouchEvent(ev(MotionEvent.ACTION_UP, l.first, l.second, 0f)) }
            rule.waitForIdle()
        }
        fun pen(v: InkCanvasView, page: List<Pair<Float, Float>>, every: Int = 2) = penView(v, page.map { v.pageToViewX(it.first) to v.pageToViewY(it.second) }, every)
        /** Writes [strokes] stroke by stroke, as a hand would. */
        fun write(v: InkCanvasView, strokes: List<com.advnotes.app.model.Stroke>, every: Int = 4) = strokes.forEach { s -> pen(v, (0 until s.count).map { s.x(it) to s.y(it) }, every) }
        /** A finger dragging [node] by steps, filmed. */
        fun drag(node: androidx.compose.ui.test.SemanticsNodeInteraction, steps: List<androidx.compose.ui.geometry.Offset>) {
            val b = node.fetchSemanticsNode().boundsInRoot
            var at = b.center
            node.performTouchInput { down(center) }
            log.append("finger $frame ${at.x} ${at.y}\n"); shot(2, 120)
            for (d in steps) { node.performTouchInput { moveBy(d) }; at += d; log.append("finger $frame ${at.x} ${at.y}\n"); shot(1, 40) }
            node.performTouchInput { up() }; rule.waitForIdle()
        }
        fun done() = File(out, "${prefix}_log.txt").writeText(log.toString())
    }

    private fun demoInk(k: String, color: Int = 0xFF1A1A1A.toInt()): List<com.advnotes.app.model.Stroke> {
        val ink = org.json.JSONObject(javaClass.getResource("/demo_ink2.json")!!.readText())
        return ink.getJSONArray(k).let { a -> (0 until a.length()).map { i ->
            val xy = a.getJSONArray(i)
            com.advnotes.app.model.Stroke(id = "$k$i", color = color, width = 3.2f, pts = FloatArray(xy.length() / 2 * 3) { j -> if (j % 3 == 2) 0.55f + 0.1f * kotlin.math.sin(j / 7f) else xy.getDouble(j / 3 * 2 + j % 3).toFloat() })
        } }
    }

    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun readmeStickersFilm() {
        org.junit.Assume.assumeTrue("README_FILMS not set", System.getenv("README_FILMS") != null)  // heavy: only when making the project page
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL", showMyTools = false, toolbarDock = "TOP", editorTheme = "forest") }
        runBlocking { app.repo.save(Notebook(title = "Circuit analysis", paper = PaperStyle.PLAIN, pages = listOf(com.advnotes.app.model.Page(strokes = demoInk("c_title"))))) }
        rule.waitForIdle(); rule.onNodeWithText("Circuit analysis").performClick(); settle()
        val f = Film("stk")
        val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
        rule.runOnUiThread { val vm = app.workspace.panes.values.first().vm; vm.setTool(vm.tool.value.copy(stickerSize = 120f)) }
        f.shot(8)
        fun part(name: String) { f.tap("Stickers"); f.shot(4); f.tap(name); f.shot(2) }
        fun at(x: Float, y: Float, tx: Float = x, ty: Float = y) {
            val pts = if (tx == x && ty == y) listOf(x to y, x + 0.4f to y) else (0..10).map { k -> (x + (tx - x) * k / 10) to (y + (ty - y) * k / 10) }
            f.pen(v, pts, every = 1); f.shot(4)
        }
        part("Voltage source (AC)"); at(250f, 330f)
        part("Resistor"); at(310f, 330f)
        part("Inductor"); at(430f, 330f)
        part("Capacitor"); at(550f, 330f, 552f, 400f)
        part("Lamp"); at(550f, 450f, 490f, 452f)
        part("Switch"); at(430f, 450f)
        part("Wire"); at(310f, 450f, 190f, 333f)
        assertEquals("closed", 0, com.advnotes.app.ink.Stickers.free(com.advnotes.app.ink.Stickers.ends(v.page.strokes)).size)
        f.tap("Pen"); f.shot(25)
        f.done()
        app.settings.update { it.copy(toolbarDock = "TOP", editorTheme = "ocean") }
    }

    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun readmePalettesFilm() {
        org.junit.Assume.assumeTrue("README_FILMS not set", System.getenv("README_FILMS") != null)  // heavy: only when making the project page
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL", showMyTools = false, toolbarDock = "TOP", editorTheme = "forest", penColors = "", myPalettes = "") }
        runBlocking { app.repo.save(Notebook(title = "Thermodynamics", paper = PaperStyle.GRID)) }
        rule.waitForIdle(); rule.onNodeWithText("Thermodynamics").performClick(); settle()
        val f = Film("pal")
        val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
        f.shot(6)
        f.write(v, demoInk("p1"))
        f.shot(4)
        f.tap("Colour palettes"); f.shot(6); f.tap("Palette: Ocean"); f.shot(5)
        f.tap("Colour #1167B1"); f.write(v, demoInk("p2"))
        f.tap("Colour palettes"); f.shot(5); f.tap("Palette: Sunset"); f.shot(5)
        f.tap("Colour #D1345B"); f.write(v, demoInk("p3"))
        f.tap("Colour #E89A1C"); f.write(v, demoInk("p4"))
        f.shot(25)
        f.done()
        app.settings.update { it.copy(toolbarDock = "TOP", editorTheme = "ocean", penColors = "") }
    }

    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun readmeThemesFilm() {
        org.junit.Assume.assumeTrue("README_FILMS not set", System.getenv("README_FILMS") != null)  // heavy: only when making the project page
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(pageNav = "VERTICAL", showMyTools = true, toolbarDock = "RIGHT", editorTheme = "forest") }
        val k = 2.2f
        fun part(p: String, x: Float, y: Float, q: Int = 0) = com.advnotes.app.ink.Stickers.make(p, 80f * k, 0xFF1A1A1A.toInt(), 3f, q).map { it.translated(x, y) }
        val c = part("DC_SOURCE", 150f, 700f, 1) + part("RESISTOR", 238f, 612f) + part("RESISTOR", 326f, 700f, 1) + part("WIRE", 238f, 788f)
        val ink = demoInk("n_title") + demoInk("n_line") + demoInk("n1") + demoInk("n2") + demoInk("n3") + demoInk("n4") + c
        val id = runBlocking { app.repo.save(Notebook(title = "Ohm's law", paper = PaperStyle.LEGAL, pages = listOf(com.advnotes.app.model.Page(strokes = ink)))).id }
        val others = runBlocking { listOf("Signals and systems", "Thermodynamics").map { app.repo.save(Notebook(title = it, paper = PaperStyle.GRID)).id } }
        rule.waitForIdle(); rule.onNodeWithText("Ohm's law").performClick(); settle()
        rule.runOnUiThread { others.forEach { app.workspace.open(it) }; app.workspace.open(id) }; settle()
        val f = Film("thm")
        for (t in com.advnotes.app.ui.APP_THEMES) {
            app.settings.update { it.copy(editorTheme = t.key) }; settle()
            f.log.append("theme ${f.frame} ${t.name}\n"); f.shot(1, 0)
        }
        f.done()
        app.settings.update { it.copy(toolbarDock = "TOP", editorTheme = "ocean") }
    }

    @Test @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun readmeTabsFilm() {
        org.junit.Assume.assumeTrue("README_FILMS not set", System.getenv("README_FILMS") != null)  // heavy: only when making the project page
        val app = AdvNotesApp.instance
        app.settings.update { it.copy(appName = "My Notes", pageNav = "VERTICAL", showMyTools = false, toolbarDock = "TOP", editorTheme = "forest", listView = false) }
        val circuits = com.advnotes.app.model.Folder(name = "Circuit analysis", color = 0xFF3FA66B.toInt())
        val paperId = com.advnotes.app.model.newId()
        app.repo.assetFile(paperId, "p.png").apply { parentFile?.mkdirs() }.outputStream().use { o -> javaClass.getResourceAsStream("/demo_paper.png")!!.copyTo(o) }
        runBlocking {
            app.repo.updateFolders { listOf(circuits, com.advnotes.app.model.Folder(name = "Signals and systems", color = 0xFFE0A030.toInt()), com.advnotes.app.model.Folder(name = "Thermodynamics", color = 0xFF4A7BE0.toInt()), com.advnotes.app.model.Folder(name = "Engineering maths", color = 0xFFB0508F.toInt())) }
            app.repo.save(Notebook(id = paperId, title = "Past paper 2025", folder = circuits.id, pages = listOf(com.advnotes.app.model.Page(background = com.advnotes.app.model.PageBackground("p.png")))))
            app.repo.save(Notebook(title = "Q3 attempt", folder = circuits.id, paper = PaperStyle.GRID, pages = listOf(com.advnotes.app.model.Page(strokes = demoInk("a_title")))))
            app.repo.save(Notebook(title = "Lecture 7 - Thevenin and Norton equivalents", folder = circuits.id, paper = PaperStyle.LEGAL))
            app.repo.save(Notebook(title = "Revision timetable", paper = PaperStyle.GRID))
        }
        rule.waitForIdle(); settle()
        val f = Film("tab")
        f.shot(10)
        f.tap("Show as a list"); f.shot(8)
        f.tapText("Circuit analysis"); f.shot(8)
        f.tapText("Past paper 2025"); waitForPictures(); f.shot(6)
        f.tap("Back"); f.shot(3)
        f.tapText("Q3 attempt"); waitForPictures(); f.shot(8)
        // Pull the paper's tab down to the right half.
        f.drag(rule.onNode(androidx.compose.ui.test.hasContentDescription("Tab: Past paper 2025")), List(10) { androidx.compose.ui.geometry.Offset(190f, 85f) })
        settle(); waitForPictures(); f.shot(8)
        val paperId2 = app.workspace.second!!
        val from = rule.runOnUiThread { app.workspace.panes[paperId2]!!.canvases[0]!! }
        val to = rule.runOnUiThread { app.workspace.panes[app.workspace.first!!]!!.canvases[0]!! }
        // Lasso the question with its circuit, and carry it to the notes.
        f.tap("Lasso")
        val l = 80f; val t = 120f; val r = 940f; val b = 610f
        f.pen(from, (0..18).map { q -> (l + (r - l) * q / 18) to (t + (b - t) * q / 18) })
        f.shot(6)
        val fl = IntArray(2); val tl = IntArray(2); rule.runOnUiThread { from.getLocationInWindow(fl); to.getLocationInWindow(tl) }
        val sx = from.pageToViewX(510f); val sy = from.pageToViewY(365f)
        val ex = to.pageToViewX(520f) + tl[0] - fl[0]; val ey = to.pageToViewY(490f) + tl[1] - fl[1]
        f.penView(from, (0..20).map { q -> (sx + (ex - sx) * q / 20) to (sy + (ey - sy) * q / 20) }, every = 1)
        settle(); waitForPictures(); f.shot(6)
        f.tap("Pen")
        f.write(to, demoInk("a1")); f.write(to, demoInk("a2")); f.write(to, demoInk("a3"))
        f.shot(25)
        f.done()
        runBlocking { app.repo.updateFolders { emptyList() } }
        app.settings.update { it.copy(appName = com.advnotes.app.data.DEFAULT_NAME, toolbarDock = "TOP", editorTheme = "ocean", listView = false) }
    }

    /** The animation for the project page: popular questions, the AI lasso picked from the toolbar and drawn round them. */
    @Test fun readmeLassoDemo() {
        org.junit.Assume.assumeTrue("README_FILMS not set", System.getenv("README_FILMS") != null)  // heavy: only when making the project page
        val app = AdvNotesApp.instance
        val ink = org.json.JSONObject(javaClass.getResource("/demo_ink.json")!!.readText())
        fun strokes(k: String, color: Int = 0xFF1A1A1A.toInt()) = ink.getJSONArray(k).let { a -> (0 until a.length()).map { i ->
            val xy = a.getJSONArray(i)
            com.advnotes.app.model.Stroke(id = "$k$i", color = color, width = 3.2f, pts = FloatArray(xy.length() / 2 * 3) { j -> if (j % 3 == 2) 0.55f + 0.1f * kotlin.math.sin(j / 7f) else xy.getDouble(j / 3 * 2 + j % 3).toFloat() })
        } }
        val start = strokes("q1") + strokes("w1") + strokes("w2") + strokes("bad") + strokes("q2")
        val nbId = runBlocking { app.repo.save(Notebook(title = "Exam practice", paper = PaperStyle.GRID, pages = listOf(com.advnotes.app.model.Page(strokes = start)))) }.id
        val replies = ArrayList<String>()
        val bodies = java.util.Collections.synchronizedList(ArrayList<String>())
        val server = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        kotlin.concurrent.thread(isDaemon = true) {
            while (!server.isClosed) {
                val c = runCatching { server.accept() }.getOrNull() ?: break
                c.use {
                    val inp = c.getInputStream()
                    fun readLine(): String { val sb = StringBuilder(); while (true) { val b = inp.read(); if (b < 0 || b == 10) break; if (b != 13) sb.append(b.toChar()) }; return sb.toString() }
                    var len = 0
                    while (true) { val l = readLine(); if (l.isEmpty()) break; if (l.startsWith("content-length:", true)) len = l.substringAfter(':').trim().toInt() }
                    bodies += String(inp.readNBytes(len))
                    Thread.sleep(1600)   // thinking
                    val text = kotlinx.serialization.json.JsonPrimitive(replies[(bodies.size - 1).coerceAtMost(replies.size - 1)]).toString()
                    val out = listOf("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":$text}}""",
                        """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""").joinToString("") { "data: $it\n\n" }.toByteArray()
                    c.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
                }
            }
        }
        // The worked solution, written in the app's handwriting font.
        com.advnotes.app.editor.SolutionRenderer.override = { _, w ->
            val k = w / 1000f; val h = (300 * k).toInt()
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            val font = androidx.core.content.res.ResourcesCompat.getFont(app, com.advnotes.app.R.font.caveat)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = 46 * k }
            val red = 0xFFD62828.toInt(); val ink2 = 0xFF1A1A1A.toInt()
            fun t(x: Float, y: Float, s: String, col: Int = ink2, size: Float = 46f) { p.color = col; p.textSize = size * k; c.drawText(s, x * k, y * k, p) }
            t(60f, 60f, "Product rule:  u = x²,  v = sin x", red)
            t(60f, 125f, "dy/dx  =  u′v + uv′")
            t(60f, 195f, "dy/dx  =  2x sin x + x² cos x")
            val bw = p.measureText("2x sin x + x² cos x") / k
            p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = 3 * k; p.color = ink2
            val bx = 60f + p.apply { style = android.graphics.Paint.Style.FILL }.measureText("dy/dx  =  ") / k
            p.style = android.graphics.Paint.Style.STROKE
            c.drawRect((bx - 10) * k, 150 * k, (bx + bw + 12) * k, 212 * k, p); p.style = android.graphics.Paint.Style.FILL
            t(60f, 265f, "The slope of the curve at any x.", red, 40f)
            com.advnotes.app.editor.SolutionRenderer.Sheet(java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(), 300f)
        }
        val provider = com.advnotes.app.data.ProviderType.CUSTOM_ANTHROPIC
        val log = StringBuilder()
        var frame = 0
        fun shot(n: Int = 1, step: Long = 0) = repeat(n) { if (step > 0) { ShadowLooper.idleMainLooper(step, TimeUnit.MILLISECONDS); rule.waitForIdle() }; grab("demo_%04d".format(frame++)) }
        try {
            app.settings.setBaseUrl(provider, "http://127.0.0.1:${server.localPort}/")
            app.settings.setModel(provider, "claude-test")
            app.settings.update { it.copy(provider = provider, aiEnabled = true, pythonTool = false, editorTheme = "forest", toolbarDock = "TOP", showMyTools = false) }
            rule.waitForIdle()
            rule.onNodeWithText("Exam practice").performClick(); settle()
            val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
            val loc = IntArray(2); rule.runOnUiThread { v.getLocationInWindow(loc) }
            fun vx(x: Float) = v.pageToViewX(x)
            fun vy(y: Float) = v.pageToViewY(y)
            fun tap(desc: String) {
                val b = rule.onNode(androidx.compose.ui.test.hasContentDescription(desc)).fetchSemanticsNode().boundsInRoot
                log.append("tap $frame ${b.center.x} ${b.center.y}\n")
                shot(2, 60)
                rule.onNode(androidx.compose.ui.test.hasContentDescription(desc)).performClick(); rule.waitForIdle()
                shot(3, 80)
            }
            /** A pen movement through page points, filmed every [every] moves. */
            fun move(pts: List<Pair<Float, Float>>, every: Int = 2, pressure: Float = 0.55f) {
                rule.runOnUiThread { v.dispatchTouchEvent(ev(MotionEvent.ACTION_DOWN, vx(pts[0].first), vy(pts[0].second), pressure)) }
                for (i in 1 until pts.size) {
                    rule.runOnUiThread { ShadowLooper.idleMainLooper(12, TimeUnit.MILLISECONDS); v.dispatchTouchEvent(ev(MotionEvent.ACTION_MOVE, vx(pts[i].first), vy(pts[i].second), pressure)) }
                    if (i % every == 0) { log.append("pen $frame ${vx(pts[i].first) + loc[0]} ${vy(pts[i].second) + loc[1]}\n"); grab("demo_%04d".format(frame++)) }
                }
                rule.runOnUiThread { val l = pts.last(); v.dispatchTouchEvent(ev(MotionEvent.ACTION_UP, vx(l.first), vy(l.second), 0f)) }
                rule.waitForIdle()
            }
            fun box(l: Float, t: Float, r: Float, b: Float, n: Int = 22) = (0..n).map { i -> val q = i / n.toFloat(); (l + (r - l) * q) to (t + (b - t) * q) }
            fun marks() = v.page.strokes.filter { com.advnotes.app.editor.AiLasso.isMark(it) }
            fun waitAndFilm(what: String, done: () -> Boolean) {
                repeat(80) { if (rule.runOnUiThread { done() }) return; Thread.sleep(60); shot(1, 100) }
                throw AssertionError("$what never came")
            }
            // Where the wrong "−3" is, in the picture the AI is sent.
            val all = v.page.strokes.filter { it.id.startsWith("q1") || it.id.startsWith("w") || it.id.startsWith("bad") }
            val region = android.graphics.RectF(com.advnotes.app.ink.Geometry.bounds(all[0])).apply { all.forEach { union(com.advnotes.app.ink.Geometry.bounds(it)) } }
            val bad = android.graphics.RectF(com.advnotes.app.ink.Geometry.bounds(strokes("bad")[0])).apply { strokes("bad").forEach { union(com.advnotes.app.ink.Geometry.bounds(it)) } }
            val sc = minOf((1400 - 56) / (region.width() + 24), (1400 - 34) / (region.height() + 24), 2.5f)
            fun ix(x: Float) = ((x - (region.left - 12)) * sc + 56).toInt()
            replies += "ACTION: MISTAKE lines=3 x=${ix(bad.left) - 4}-${ix(bad.right) + 4}"
            replies += "ACTION: TICK"
            replies += "ACTION: SOLVE\n<p>dy/dx = 2x sin x + x² cos x</p>"

            shot(8, 100)
            tap("AI lasso")
            move(box(region.left - 30, region.top - 30, region.right + 40, region.bottom + 30))
            waitAndFilm("the red circle") { marks().isNotEmpty() }
            shot(14, 100)
            // Put it right: erase the "−3", write a 3.
            tap("Eraser")
            move(listOf(bad.left - 6 to bad.centerY() - 14, bad.right + 6 to bad.centerY() + 4, bad.left - 6 to bad.centerY() + 10, bad.right + 8 to bad.centerY() - 8).let { p -> p.zipWithNext().flatMap { (a, b) -> (0..6).map { k -> (a.first + (b.first - a.first) * k / 6) to (a.second + (b.second - a.second) * k / 6) } } }, every = 2)
            shot(2, 80)
            tap("Pen")
            for (s in strokes("good")) move((0 until s.count).map { s.x(it) to s.y(it) }, every = 3)
            shot(5, 100)
            tap("AI lasso")
            move(box(region.left - 30, region.top - 30, region.right + 40, region.bottom + 30))
            waitAndFilm("the star") { marks().any(com.advnotes.app.ink.StarBadge::isStar) }
            shot(36, 80)
            shot(10, 100)
            // A question not tried yet: solved under it, in handwriting.
            val q2 = strokes("q2"); val qb = android.graphics.RectF(com.advnotes.app.ink.Geometry.bounds(q2[0])).apply { q2.forEach { union(com.advnotes.app.ink.Geometry.bounds(it)) } }
            tap("AI lasso")
            move(box(qb.left - 30, qb.top - 25, qb.right + 30, qb.bottom + 25))
            waitAndFilm("the solution") { v.page.images.isNotEmpty() }
            waitForPictures(); shot(30, 100)
            File(out, "demo_log.txt").writeText(log.toString())
        } finally {
            server.close(); com.advnotes.app.editor.SolutionRenderer.override = null
        }
        bodies.forEachIndexed { n, b -> File(out, "request_$n.json").writeText(b) }
    }

    /** Circle with the AI lasso → the answer lands on the page: red circle, then (re-circled) green tick, then a solution. */
    @Test fun aiLasso() {
        val app = AdvNotesApp.instance
        fun line(vararg xy: Float) = com.advnotes.app.model.Stroke(color = 0xFF1A1A1A.toInt(), width = 4f, pressure = false,
            pts = FloatArray(xy.size / 2 * 3) { i -> if (i % 3 == 2) 1f else xy[i / 3 * 2 + i % 3] })
        // "x + 3 = 7" and underneath "x = 10", in straight pen strokes.
        fun x(l: Float, t: Float) = listOf(line(l, t, l + 24f, t + 34f), line(l + 24f, t, l, t + 34f))
        fun eq(l: Float, t: Float) = listOf(line(l, t + 12f, l + 26f, t + 12f), line(l, t + 24f, l + 26f, t + 24f))
        val ink = x(200f, 300f) + listOf(line(245f, 317f, 271f, 317f), line(258f, 304f, 258f, 330f),
            line(290f, 300f, 312f, 300f, 300f, 315f, 313f, 326f, 290f, 334f)) + eq(335f, 300f) + listOf(line(385f, 300f, 410f, 300f, 392f, 334f)) +
            x(200f, 370f) + eq(335f, 370f) + listOf(line(385f, 370f, 385f, 404f), line(402f, 370f, 422f, 370f, 422f, 404f, 402f, 404f, 402f, 370f))
        val nbId = runBlocking { app.repo.save(Notebook(title = "Circle me", paper = PaperStyle.GRID, pages = listOf(com.advnotes.app.model.Page(strokes = ink)))) }.id
        val replies = listOf("I get x = 4.\nACTION: MISTAKE lines=2 x=530-650", "ACTION: TICK", "ACTION: SOLVE\n<p>x = 7 − 3 = <span class=\"b\">4</span></p>", "ACTION: SOLVE\n<p>x = 4</p>")
        val bodies = java.util.Collections.synchronizedList(ArrayList<String>())
        val server = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        kotlin.concurrent.thread(isDaemon = true) {
            while (!server.isClosed) {
                val c = runCatching { server.accept() }.getOrNull() ?: break
                c.use {
                    val inp = c.getInputStream()
                    fun readLine(): String { val sb = StringBuilder(); while (true) { val b = inp.read(); if (b < 0 || b == 10) break; if (b != 13) sb.append(b.toChar()) }; return sb.toString() }
                    var len = 0
                    while (true) { val l = readLine(); if (l.isEmpty()) break; if (l.startsWith("content-length:", true)) len = l.substringAfter(':').trim().toInt() }
                    bodies += String(inp.readNBytes(len))
                    val text = kotlinx.serialization.json.JsonPrimitive(replies[(bodies.size - 1).coerceAtMost(3)]).toString()
                    val out = listOf("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":$text}}""",
                        """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}""").joinToString("") { "data: $it\n\n" }.toByteArray()
                    c.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(out); flush() }
                }
            }
        }
        val provider = com.advnotes.app.data.ProviderType.CUSTOM_ANTHROPIC
        val before = app.settings.state.value
        val drawn = ArrayList<String>()
        com.advnotes.app.editor.SolutionRenderer.override = { html, w ->
            drawn += html
            val bmp = Bitmap.createBitmap(w, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0x332F9E44) }
            com.advnotes.app.editor.SolutionRenderer.Sheet(java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(), 200f)
        }
        try {
            app.settings.setBaseUrl(provider, "http://127.0.0.1:${server.localPort}/")
            app.settings.setModel(provider, "claude-test")
            app.settings.update { it.copy(provider = provider, aiEnabled = true, pythonTool = false, aiLassoInstructions = "Edexcel A-level Maths") }
            rule.waitForIdle()
            rule.onNodeWithText("Circle me").performClick()
            rule.waitForIdle()
            rule.onNodeWithContentDescriptionCompat("AI lasso")
            val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
            fun arm() { if (v.tool.tool != com.advnotes.app.ink.Tool.AI_LASSO) { rule.onNodeWithContentDescriptionCompat("AI lasso"); settle() } }
            fun circle(freehand: Boolean = false) {
                arm()
                val a = v.pageToViewX(310f) to v.pageToViewY(352f)
                val rx = v.pageToViewX(490f) - a.first; val ry = v.pageToViewY(462f) - a.second
                pen(v, if (freehand) loop(a.first, a.second, rx, ry) else box(a.first, a.second, rx, ry), { 0.5f })
                assertEquals("back to what was in hand", com.advnotes.app.ink.Tool.PEN, v.tool.tool)
            }
            fun waitFor(what: String, done: () -> Boolean) {
                repeat(100) { if (rule.runOnUiThread { done() }) return; Thread.sleep(100); ShadowLooper.idleMainLooper(60, TimeUnit.MILLISECONDS); rule.waitForIdle() }
                throw AssertionError("$what never came; loops=${v.aiLoops.map { it.note }} requests=${bodies.size}")
            }
            fun marks() = v.page.strokes.filter { com.advnotes.app.editor.AiLasso.isMark(it) }

            circle()
            assertTrue("nothing to tap: no selection, no sheet", !v.hasSelection())
            waitFor("the red circle") { marks().size == 1 }
            assertEquals(com.advnotes.app.editor.AiLasso.RED, marks()[0].color)
            assertTrue("no words with a mistake", v.page.texts.isEmpty())
            val r = com.advnotes.app.ink.Geometry.bounds(marks()[0])
            assertTrue("round the 10, not the x: $r", r.left > 226f && r.contains(402f, 387f) && r.top > 334f)
            assertTrue(bodies[0].contains("Edexcel A-level Maths") && bodies[0].contains("image/png"))
            snap("110_ai_lasso_mistake")

            circle()
            waitFor("the star") { marks().singleOrNull()?.let(com.advnotes.app.ink.StarBadge::isStar) == true }
            waitFor("the celebration ends") { !v.celebrating.also { v.draw(android.graphics.Canvas(Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888))) } }
            snap("111_ai_lasso_star")

            arm(); rule.onNode(androidx.compose.ui.test.hasContentDescription("Freehand")).performScrollTo().performClick()
            settle()
            assertTrue("Freehand is on", !v.tool.lassoRect)
            circle(freehand = true)
            waitFor("the solution") { v.page.images.size == 1 }
            assertTrue("drawn from the AI's page", drawn.single().contains("class=\"b\""))
            assertTrue("under the question", v.page.images[0].y > 404f && v.page.texts.isEmpty())
            waitForPictures()
            snap("112_ai_lasso_solution")
            // Reaching the lasso choice may have scrolled the toolbar.
            rule.onNode(androidx.compose.ui.test.hasContentDescription("Undo")).performClick()
            waitFor("undo") { v.page.images.isEmpty() }

            // Drawing fails: the answer still arrives, as text without tags.
            com.advnotes.app.editor.SolutionRenderer.override = { _, _ -> throw IllegalStateException("no WebView") }
            arm(); rule.onNode(androidx.compose.ui.test.hasContentDescription("Rectangle")).performScrollTo().performClick()
            settle()
            assertTrue("Rectangle is on", v.tool.lassoRect)
            circle()
            waitFor("the plain solution") { v.page.texts.size == 1 }
            assertEquals("x = 4", v.page.texts[0].text)
            settle()
            assertEquals(ink.size + 1, runBlocking { app.repo.load(nbId) }!!.pages[0].strokes.size)
        } finally {
            server.close()
            com.advnotes.app.editor.SolutionRenderer.override = null
            app.settings.update { before }
        }
    }

    /** Lasso → Move to page sends ink to another page; Copy + Paste puts a copy back in the same place. */
    @Test fun moveAndPasteBetweenPages() {
        val app = AdvNotesApp.instance
        val stroke = com.advnotes.app.model.Stroke(id = "s1", color = 0xFF2D4BD8.toInt(), width = 4f,
            pts = floatArrayOf(200f, 300f, 1f, 400f, 360f, 1f, 600f, 300f, 1f))
        val nbId = runBlocking { app.repo.save(Notebook(title = "Move", pages = listOf(com.advnotes.app.model.Page(strokes = listOf(stroke)), com.advnotes.app.model.Page()))) }.id
        rule.waitForIdle()
        rule.onNodeWithText("Move").performClick()
        rule.waitForIdle()
        val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
        rule.runOnUiThread { v.pendingSelect = setOf("s1"); v.page = v.page.copy() }
        waitForPictures()
        rule.onNodeWithContentDescriptionCompat("More actions")
        click("Move to page…")
        snap("97_move_to_page")
        click("2")
        waitForPictures()
        val after = run { settle(); runBlocking { app.repo.load(nbId) } }!!
        assert(after.pages[0].strokes.isEmpty()) { "page 1 still has ${after.pages[0].strokes.size}" }
        assert(after.pages[1].strokes.size == 1 && after.pages[1].strokes[0].x(0) == 200f) { "page 2: ${after.pages[1].strokes}" }
        // Copy it from page 2 and paste on page 1.
        rule.runOnUiThread { v.pendingSelect = setOf(after.pages[1].strokes[0].id); v.page = v.page.copy() }
        waitForPictures()
        click("Copy")
        rule.runOnUiThread { v.clearSelection() }
        rule.onNodeWithContentDescriptionCompat("Previous page")
        waitForPictures()
        rule.onNodeWithContentDescriptionCompat("More")
        snap("98_paste")
        click("Paste")
        waitForPictures()
        val pasted = run { settle(); runBlocking { app.repo.load(nbId) } }!!
        assert(pasted.pages[0].strokes.size == 1 && pasted.pages[0].strokes[0].x(0) == 200f) { "page 1 after paste: ${pasted.pages[0].strokes}" }
        com.advnotes.app.editor.InkClipboard.clip = null
    }

    /** A recorded class placed on the page as a player: the card is drawn, tapping play starts it, lasso-tapping selects it. */
    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-xhdpi")
    fun audioPlayer() {
        val app = AdvNotesApp.instance
        val nbId = com.advnotes.app.model.newId()
        // The clip's bytes don't matter here: MediaPlayer is shadowed, the card only needs the file to exist.
        app.repo.assetFile(nbId, "rec-lesson.m4a").apply { parentFile?.mkdirs() }.writeBytes(ByteArray(2048))
        runBlocking {
            app.repo.save(Notebook(id = nbId, title = "Audio", paper = PaperStyle.NARROW_GRID,
                pages = listOf(com.advnotes.app.model.Page(
                    strokes = listOf(com.advnotes.app.model.Stroke(color = 0xFF2D4BD8.toInt(), width = 4f,
                        pts = floatArrayOf(150f, 300f, 1f, 500f, 350f, 1f, 800f, 280f, 1f))),
                    audios = listOf(com.advnotes.app.model.AudioBox(id = "rec1", asset = "rec-lesson.m4a",
                        x = 120f, y = 860f, w = 420f, h = 84f, title = "Forces · lesson 12", durationMs = 754_000)),
                ))))
        }
        rule.waitForIdle()
        rule.onNodeWithText("Audio").performClick()
        rule.waitForIdle()
        val v = rule.runOnUiThread { findCanvas(rule.activity.window.decorView)!! }
        snap("99_audio_player")

        // The shadowed MediaPlayer needs the clip registered before it can be "played".
        val info = org.robolectric.shadows.ShadowMediaPlayer.MediaInfo()
        info.duration = 754_000
        org.robolectric.shadows.ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(app.repo.assetFile(nbId, "rec-lesson.m4a").path), info)

        // Tap the play button: playback starts (shadowed MediaPlayer), the card shows the pause icon.
        val card = v.page.audios.single()
        val play = rule.runOnUiThread { com.advnotes.app.ink.AudioCards.playRect(card) }
        // The card's layout: the button sits inside the card on its left, the track right of it.
        assert(play.left >= card.x && play.right <= card.x + card.w && play.top >= card.y && play.bottom <= card.y + card.h) { "play button inside the card: $play" }
        val track = rule.runOnUiThread { com.advnotes.app.ink.AudioCards.trackHitRect(card)!! }
        assert(track.left > play.right && track.right < card.x + card.w) { "track between the button and the card edge: $track" }
        val px = rule.runOnUiThread { v.pageToViewX(play.centerX()) }
        val py = rule.runOnUiThread { v.pageToViewY(play.centerY()) }
        pen(v, listOf(px to py, px + 1f to py), { 0.5f })
        ShadowLooper.idleMainLooper(600, TimeUnit.MILLISECONDS)
        rule.waitForIdle()
        assertEquals("rec1", rule.runOnUiThread { v.playingAudio })
        assertEquals("a tap on the card must not draw ink", 1, v.page.strokes.size)
        snap("99_audio_playing")

        // Lasso-tap the card body (not a control) to select it: the selection bar appears.
        rule.onNodeWithContentDescriptionCompat("Lasso")
        val tx = rule.runOnUiThread { v.pageToViewX(300f) }
        val ty = rule.runOnUiThread { v.pageToViewY(880f) }
        pen(v, listOf(tx to ty, tx + 1f to ty), { 0.5f })
        rule.waitForIdle()
        rule.onNode(androidx.compose.ui.test.hasContentDescription("More actions")).assertExists()
        snap("99_audio_selected")
    }

    /** While recording, the sheet can be hidden to keep taking notes; the floating chip reopens it. */
    @Test fun recordingKeepsRunningWhenSheetHidden() {
        val app = AdvNotesApp.instance
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        runBlocking { app.repo.save(Notebook(title = "Rec", pages = listOf(com.advnotes.app.model.Page()))) }
        rule.waitForIdle()
        rule.onNodeWithText("Rec").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescriptionCompat("Record class audio")
        rule.mainClock.autoAdvance = false // the pulsing dot never lets Compose go idle
        rule.onNodeWithText("Start recording").performClick()
        rule.mainClock.advanceTimeBy(1000)
        assert(com.advnotes.app.editor.ClassRecorder.recording)
        assertEquals(com.advnotes.app.editor.RecordingService::class.java.name,
            org.robolectric.Shadows.shadowOf(app).nextStartedService.component!!.className)
        rule.onNodeWithText("Keep recording and take notes").performClick()
        rule.mainClock.advanceTimeBy(2000)
        assert(com.advnotes.app.editor.ClassRecorder.recording)
        rule.onNodeWithText("Stop and place on page").assertDoesNotExist()
        rule.onNodeWithText("Recording ·", substring = true).assertIsDisplayed().performClick()
        // The sheet is a new window: let the main looper lay it out, then run its slide-in.
        repeat(20) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); rule.mainClock.advanceTimeBy(100) }
        rule.onNodeWithText("Stop and place on page").assertIsDisplayed()
        rule.onNodeWithText("Discard").performClick()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assert(!com.advnotes.app.editor.ClassRecorder.recording)
    }

    @Test fun studySettings() {
        rule.onNodeWithContentDescriptionCompat("Settings")
            click("Study")
        rule.onNodeWithText("Check math as I write").performScrollTo()
        snap("94_settings_study")
    }

    /** Regression: SHIFT legends pushed key labels out of the keys with big fonts. */
    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi", fontScale = 1.3f)
    fun calculatorKeysWithLargeFont() {
        runBlocking { AdvNotesApp.instance.repo.save(Notebook(title = "Calc", paper = PaperStyle.GRID)) }
        rule.waitForIdle()
        rule.onNodeWithText("Calc").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescriptionCompat("Tools")
        click("Scientific calculator")
        rule.onNodeWithContentDescriptionCompat("Toggle keyboard") // hide…
        rule.onNodeWithContentDescriptionCompat("Toggle keyboard") // …and show again
        snap("20_calculator_large_font")
    }

    @Test fun localModelSearch() {
        com.advnotes.app.ai.LlamaBridge.forceAvailable = true
        AdvNotesApp.instance.settings.update { it.copy(provider = com.advnotes.app.data.ProviderType.LOCAL) }
        rule.onNodeWithContentDescriptionCompat("Settings")
            click("AI")
        // let the (live) trending search finish
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Trending vision models", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(4000); rule.waitForIdle()
        rule.onNodeWithText("Hugging Face token (only for gated models, e.g. Gemma)", useUnmergedTree = true).performScrollTo()
        rule.waitForIdle()
        snap("21_hf_search")
        // open the Qwen2.5-VL repo via search
        rule.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasText("e.g. qwen vl, gemma, smolvlm, minicpm", substring = true))
            .performTextInput("Qwen2.5-VL-3B-Instruct-GGUF")
        rule.waitUntil(20_000) { rule.onAllNodesWithText("ggml-org/Qwen2.5-VL-3B-Instruct-GGUF", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("ggml-org/Qwen2.5-VL-3B-Instruct-GGUF", useUnmergedTree = true)[0].performScrollTo().performClick()
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Vision projector", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        snap("22_hf_files")
        rule.onNode(androidx.compose.ui.test.hasText("Download") and androidx.compose.ui.test.hasClickAction(), useUnmergedTree = false).assertIsEnabled()
    }

    @Test fun openRouterModelPicker() {
        AdvNotesApp.instance.settings.update { it.copy(provider = com.advnotes.app.data.ProviderType.OPENROUTER) }
        rule.onNodeWithContentDescriptionCompat("Settings")
            click("AI")
        rule.onAllNodesWithText("Model", useUnmergedTree = true)[0].performScrollTo()
        snap("23a_model_field")
        rule.onAllNodesWithText("Model", useUnmergedTree = true)[0].performClick()
        rule.waitUntil(30_000) { rule.onAllNodesWithText("per 1M tokens", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size > 3 }
        rule.waitForIdle()
        snap("23_model_picker")
        rule.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasText("Search, or type a model id", substring = true)).performTextInput("claude")
        rule.waitForIdle()
        snap("24_model_picker_search")
    }

    @Test fun marketplace() = FakeMarketplace().use { m ->
        com.advnotes.app.tools.market.Marketplace.baseUrl = m.baseUrl
        try {
            rule.onNodeWithContentDescriptionCompat("Settings")
            click("Tools")
            rule.onNodeWithText("Browse marketplace").performScrollTo().performClick()
            rule.waitUntil(10_000) { rule.onAllNodesWithText("Periodic table", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            snap("25_marketplace")
            rule.onAllNodesWithText("Install")[1].performClick()
            rule.waitUntil(10_000) { rule.onAllNodesWithText("Installed", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            snap("26_marketplace_installed")
            assertTrue(AdvNotesApp.instance.tools.tools.value.any { it.id == "periodic" })
            AdvNotesApp.instance.tools.uninstall("periodic")
        } finally {
            com.advnotes.app.tools.market.Marketplace.baseUrl = com.advnotes.app.tools.market.Marketplace.DEFAULT_BASE
        }
    }

    private fun androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>.onNodeWithContentDescriptionCompat(desc: String) {
        val n = onNode(androidx.compose.ui.test.hasContentDescription(desc))
        // A tool may be further along the toolbar than fits.
        runCatching { n.performScrollTo() }
        n.performClick()
        waitForIdle()
    }
}
