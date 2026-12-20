package com.advnotes.app

import android.app.Activity
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent

/**
 * Keeps the system's "swipe in from the edge = back" for fingers only. While the pen hovers, the strip of both
 * edges around it is taken out of that gesture, so a stroke starting there is written; and a back that still
 * comes right after the pen touched the screen is ignored.
 */
object PenGuard {
    private var penDown = 0L
    private var excludedAt = -1f

    private fun pen(e: MotionEvent) = e.getToolType(0).let { it == MotionEvent.TOOL_TYPE_STYLUS || it == MotionEvent.TOOL_TYPE_ERASER }

    /** Every touch and hover of the window passes through here first. */
    fun see(a: Activity, e: MotionEvent) {
        val pen = pen(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { penDown = if (pen) SystemClock.uptimeMillis() else 0L; if (pen) exclude(a, e.y) else exclude(a, -1f) }
            MotionEvent.ACTION_MOVE -> if (pen) penDown = SystemClock.uptimeMillis()
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> if (pen) exclude(a, e.y)
        }
    }

    /** True when a back gesture was made by the pen and should do nothing. */
    fun backIsFromPen(): Boolean = penDown != 0L && SystemClock.uptimeMillis() - penDown < 1200

    private fun exclude(a: Activity, y: Float) {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        val root = a.window.decorView
        val d = a.resources.displayMetrics.density
        if (y < 0) { if (excludedAt >= 0) { excludedAt = -1f; root.systemGestureExclusionRects = emptyList() }; return }
        if (excludedAt >= 0 && kotlin.math.abs(y - excludedAt) < 30 * d) return
        excludedAt = y
        // Android honours 200 dp per edge: enough when it follows the pen.
        val top = (y - 99 * d).toInt().coerceAtLeast(0); val bottom = (y + 99 * d).toInt().coerceAtMost(root.height); val w = (48 * d).toInt()
        root.systemGestureExclusionRects = listOf(Rect(0, top, w, bottom), Rect(root.width - w, top, root.width, bottom))
    }
}
