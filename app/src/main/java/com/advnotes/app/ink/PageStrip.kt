package com.advnotes.app.ink

/** The arithmetic of pages laid out one below the other, in page units measured from the top of an active page. */
object PageStrip {
    /** Space between two pages. */
    const val GAP = 14f

    /** Top of page [i] relative to the top of page [active]. */
    inline fun offset(active: Int, i: Int, height: (Int) -> Float): Float {
        var y = 0f
        if (i > active) for (k in active until i) y += height(k) + GAP
        else for (k in i until active) y -= height(k) + GAP
        return y
    }

    /** The page at [y] (relative to the top of page [active]); beyond either end it is the first or last one. */
    inline fun pageAt(y: Float, active: Int, count: Int, height: (Int) -> Float): Int {
        var i = active; var top = 0f
        while (y < top - GAP / 2 && i > 0) { i--; top -= height(i) + GAP }
        while (i < count - 1 && y >= top + height(i) + GAP / 2) { top += height(i) + GAP; i++ }
        return i
    }
}
