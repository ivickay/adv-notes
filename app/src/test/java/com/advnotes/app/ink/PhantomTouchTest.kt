package com.advnotes.app.ink

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import com.advnotes.app.model.Page
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Many screens report phantom finger touches while the device charges. A pen that comes down
 * while such a "finger" is on the screen must still write, not pinch-zoom the page.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhantomTouchTest {
    private val t0 = SystemClock.uptimeMillis()

    private fun ev(action: Int, t: Long, pts: List<Triple<Int, Int, FloatArray>>): MotionEvent {
        val props = pts.map { (id, tool, _) -> MotionEvent.PointerProperties().apply { this.id = id; toolType = tool } }.toTypedArray()
        val coords = pts.map { (_, _, xy) -> MotionEvent.PointerCoords().apply { x = xy[0]; y = xy[1]; pressure = 0.6f } }.toTypedArray()
        return MotionEvent.obtain(t0, t0 + t, action, pts.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
    }
    private fun ptrAction(base: Int, index: Int) = base or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    @Test fun penWritesWhilePhantomFingerIsDown() {
        val v = InkCanvasView(RuntimeEnvironment.getApplication())
        v.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 800, 1200)
        v.page = Page()
        v.stylusSeen = true // fingers navigate
        var viewportChanges = 0
        v.listener = object : InkCanvasView.Listener {
            override fun onCommit(page: Page) {}
            override fun onSelectionChanged(info: SelectionInfo?) {}
            override fun onTextRequest(x: Float, y: Float, existing: com.advnotes.app.model.TextBox?, width: Float) {}
            override fun onViewport() { viewportChanges++ }
            override fun onStylusSeen() {}
        }
        val F = MotionEvent.TOOL_TYPE_FINGER; val S = MotionEvent.TOOL_TYPE_STYLUS
        val ghost = Triple(0, F, floatArrayOf(700f, 1100f))
        fun pen(x: Float) = Triple(1, S, floatArrayOf(x, 400f))
        v.onTouchEvent(ev(MotionEvent.ACTION_DOWN, 0, listOf(ghost)))
        v.onTouchEvent(ev(ptrAction(MotionEvent.ACTION_POINTER_DOWN, 1), 10, listOf(ghost, pen(200f))))
        for (i in 1..20) v.onTouchEvent(ev(MotionEvent.ACTION_MOVE, 10L + i * 8, listOf(ghost, pen(200f + i * 10f))))
        v.onTouchEvent(ev(ptrAction(MotionEvent.ACTION_POINTER_UP, 1), 200, listOf(ghost, pen(400f))))
        v.onTouchEvent(ev(MotionEvent.ACTION_UP, 210, listOf(ghost)))

        assertEquals("the pen's line was not written", 1, v.page.strokes.size)
        assertEquals("the pen zoomed or panned the page", 0, viewportChanges)
    }

    // ---- the page stays put under a writing hand ----

    private val F = MotionEvent.TOOL_TYPE_FINGER
    private val S = MotionEvent.TOOL_TYPE_STYLUS

    private fun view(): InkCanvasView {
        val v = InkCanvasView(RuntimeEnvironment.getApplication())
        // Shorter than the page, so it can scroll.
        v.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 800, 600)
        v.page = Page()
        v.stylusSeen = true
        return v
    }
    private fun where(v: InkCanvasView) = v.pageToViewX(0f) to v.pageToViewY(0f)

    /** One finger (or palm) from (x, y) moving by (dx, dy) in [steps], starting at [t]. */
    private fun drag(v: InkCanvasView, t: Long, x: Float, y: Float, dx: Float, dy: Float, steps: Int = 10, lift: Boolean = true): Long {
        v.onTouchEvent(ev(MotionEvent.ACTION_DOWN, t, listOf(Triple(0, F, floatArrayOf(x, y)))))
        for (i in 1..steps) v.onTouchEvent(ev(MotionEvent.ACTION_MOVE, t + i * 16, listOf(Triple(0, F, floatArrayOf(x + dx * i / steps, y + dy * i / steps)))))
        val end = t + steps * 16 + 16
        if (lift) v.onTouchEvent(ev(MotionEvent.ACTION_UP, end, listOf(Triple(0, F, floatArrayOf(x + dx, y + dy)))))
        return end
    }
    private fun penLine(v: InkCanvasView, t: Long, y: Float = 400f): Long {
        v.onTouchEvent(ev(MotionEvent.ACTION_DOWN, t, listOf(Triple(1, S, floatArrayOf(200f, y)))))
        for (i in 1..20) v.onTouchEvent(ev(MotionEvent.ACTION_MOVE, t + i * 8, listOf(Triple(1, S, floatArrayOf(200f + i * 10f, y)))))
        v.onTouchEvent(ev(MotionEvent.ACTION_UP, t + 170, listOf(Triple(1, S, floatArrayOf(400f, y)))))
        return t + 170
    }

    @Test fun restingHandWobbleDoesNotMoveThePage() {
        val v = view(); val start = where(v)
        drag(v, 5_000, 600f, 450f, 7f, -6f)
        assertEquals(start, where(v))
    }

    @Test fun handThatLandsFirstIsPutBackWhenThePenLands() {
        val v = view(); val start = where(v)
        val palm = { x: Float, y: Float -> Triple(0, F, floatArrayOf(x, y)) }
        v.onTouchEvent(ev(MotionEvent.ACTION_DOWN, 5_000, listOf(palm(600f, 450f))))
        for (i in 1..10) v.onTouchEvent(ev(MotionEvent.ACTION_MOVE, 5_000L + i * 16, listOf(palm(600f, 450f - i * 4f))))
        org.junit.Assert.assertNotEquals("the test hand should have moved the page", start, where(v))
        val pen = { x: Float -> Triple(1, S, floatArrayOf(x, 400f)) }
        v.onTouchEvent(ev(ptrAction(MotionEvent.ACTION_POINTER_DOWN, 1), 5_200, listOf(palm(600f, 410f), pen(200f))))
        assertEquals(start, where(v))
        // Writing on, with the hand still sliding and the pen held still at the end of a line.
        for (i in 1..30) v.onTouchEvent(ev(MotionEvent.ACTION_MOVE, 5_200L + i * 8, listOf(palm(600f + i, 410f - i * 3f), pen(200f + minOf(i, 20) * 10f))))
        v.onTouchEvent(ev(ptrAction(MotionEvent.ACTION_POINTER_UP, 1), 5_500, listOf(palm(630f, 580f), pen(400f))))
        for (i in 1..10) v.onTouchEvent(ev(MotionEvent.ACTION_MOVE, 5_500L + i * 16, listOf(palm(630f, 580f - i * 5f))))
        v.onTouchEvent(ev(MotionEvent.ACTION_UP, 5_700, listOf(palm(630f, 530f))))
        assertEquals(start, where(v))
        assertEquals(1, v.page.strokes.size)
    }

    @Test fun handDoesNotMoveThePageWhilePenHoversOrJustAfterWriting() {
        val v = view(); val start = where(v)
        v.onHoverEvent(ev(MotionEvent.ACTION_HOVER_MOVE, 5_000, listOf(Triple(1, S, floatArrayOf(300f, 300f)))))
        drag(v, 5_050, 600f, 450f, 0f, -200f)
        assertEquals("moved while the pen hovered", start, where(v))
        v.onHoverEvent(ev(MotionEvent.ACTION_HOVER_EXIT, 5_400, listOf(Triple(1, S, floatArrayOf(300f, 300f)))))
        val end = penLine(v, 5_500)
        drag(v, end + 300, 600f, 450f, 0f, -200f)
        assertEquals("moved just after writing", start, where(v))
        assertEquals(1, v.page.strokes.size)
    }

    @Test fun smallPanJustBeforeThePenIsUndone() {
        val v = view(); val start = where(v)
        val end = drag(v, 5_000, 600f, 450f, 0f, -40f)
        org.junit.Assert.assertNotEquals(start, where(v))
        penLine(v, end + 200)
        assertEquals(start, where(v))
    }

    @Test fun aRealScrollStillWorks() {
        val v = view(); val start = where(v)
        val end = penLine(v, 5_000)
        drag(v, end + 2_000, 400f, 450f, 0f, -300f)
        org.junit.Assert.assertNotEquals("a finger scroll well after writing should move the page", start.second, where(v).second)
        // Writing a while after a real scroll leaves it where it was scrolled to.
        val scrolled = where(v)
        penLine(v, end + 4_000)
        assertEquals(scrolled, where(v))
    }

    @Test fun palmNeverMovesThePage() {
        val v = view(); val start = where(v)
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = F })
        fun palm(a: Int, t: Long, y: Float) = MotionEvent.obtain(5_000L + t0, t0 + 5_000 + t, a, 1, props,
            arrayOf(MotionEvent.PointerCoords().apply { x = 600f; this.y = y; pressure = 0.6f; touchMajor = 120f }), 0, 0, 1f, 1f, 0, 0, 0, 0)
        v.onTouchEvent(palm(MotionEvent.ACTION_DOWN, 0, 500f))
        for (i in 1..10) v.onTouchEvent(palm(MotionEvent.ACTION_MOVE, i * 16L, 500f - i * 20f))
        v.onTouchEvent(palm(MotionEvent.ACTION_UP, 200, 300f))
        assertEquals(start, where(v))
    }
}
