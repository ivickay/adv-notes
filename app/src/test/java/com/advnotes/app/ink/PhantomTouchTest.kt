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
}
