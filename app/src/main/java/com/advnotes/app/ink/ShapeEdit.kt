package com.advnotes.app.ink

import com.advnotes.app.model.InkKind
import com.advnotes.app.model.Page
import com.advnotes.app.model.Stroke
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * A drawn shape that can be pulled about by its handles. It is worked out from the ink itself, so shapes drawn
 * long ago, moved, scaled or turned with their page can all be reshaped, and nothing extra is stored.
 * [v] holds x, y pairs: the ends of a line or arrow, the corners of a polygon, left top and right bottom of an ellipse.
 */
class ShapeEdit(val kind: ShapeKind, val strokes: List<Stroke>, val v: FloatArray) {
    val ids: Set<String> get() = strokes.mapTo(HashSet()) { it.id }

    /** Where the handles are, as x, y pairs. */
    val handles: FloatArray get() = if (kind != ShapeKind.ELLIPSE) v else {
        val cx = (v[0] + v[2]) / 2; val cy = (v[1] + v[3]) / 2
        floatArrayOf(cx, v[1], v[2], cy, cx, v[3], v[0], cy)
    }

    private val round: Boolean get() = abs((v[2] - v[0]) - (v[3] - v[1])) < 0.02f * max(v[2] - v[0], v[3] - v[1])

    /** The shape with handle [i] pulled to ([x], [y]). Line width never changes. */
    fun pulled(i: Int, x: Float, y: Float): ShapeEdit {
        val n = v.copyOf()
        when (kind) {
            ShapeKind.LINE, ShapeKind.ARROW -> {
                val ox = v[2 - i * 2]; val oy = v[3 - i * 2]
                val d = hypot(x - ox, y - oy); val ang = atan2(y - oy, x - ox)
                // Level, upright and diagonal lines click into place.
                val snap = (Math.round(ang / (PI / 4)) * (PI / 4)).toFloat()
                val a = if (abs(ang - snap) < 0.05f) snap else ang
                n[i * 2] = ox + cos(a) * max(d, 4f); n[i * 2 + 1] = oy + sin(a) * max(d, 4f)
            }
            ShapeKind.RECT -> {
                // The opposite corner stays, its two neighbours follow.
                val o = (i + 2) % 4
                val px = if (abs(x - v[o * 2]) < 6f) v[o * 2] + (if (x < v[o * 2]) -6f else 6f) else x
                val py = if (abs(y - v[o * 2 + 1]) < 6f) v[o * 2 + 1] + (if (y < v[o * 2 + 1]) -6f else 6f) else y
                for (k in listOf((i + 1) % 4, (i + 3) % 4)) {
                    // Which of its two coordinates a neighbour shares with the pulled corner.
                    if (abs(v[k * 2] - v[i * 2]) < abs(v[k * 2 + 1] - v[i * 2 + 1])) n[k * 2] = px else n[k * 2 + 1] = py
                }
                n[i * 2] = px; n[i * 2 + 1] = py
            }
            ShapeKind.ELLIPSE -> {
                val cx = (v[0] + v[2]) / 2; val cy = (v[1] + v[3]) / 2
                var rx = (v[2] - v[0]) / 2; var ry = (v[3] - v[1]) / 2
                if (round) { rx = max(hypot(x - cx, y - cy), 4f); ry = rx }
                else if (i % 2 == 0) ry = max(abs(y - cy), 4f) else rx = max(abs(x - cx), 4f)
                n[0] = cx - rx; n[1] = cy - ry; n[2] = cx + rx; n[3] = cy + ry
            }
            else -> { n[i * 2] = x; n[i * 2 + 1] = y }
        }
        val lines = when (kind) {
            ShapeKind.LINE -> listOf(ShapeFactory.poly(n))
            ShapeKind.ARROW -> ShapeFactory.arrow(n[0], n[1], n[2], n[3])
            ShapeKind.ELLIPSE -> listOf(ShapeFactory.ellipse((n[0] + n[2]) / 2, (n[1] + n[3]) / 2, (n[2] - n[0]) / 2, (n[3] - n[1]) / 2))
            else -> listOf(ShapeFactory.poly(n + n.copyOfRange(0, 2)))
        }
        return ShapeEdit(kind, strokes.mapIndexed { k, s ->
            val xy = lines[k]
            s.copy(pts = FloatArray(xy.size / 2 * 3) { j -> when (j % 3) { 0 -> xy[j / 3 * 2]; 1 -> xy[j / 3 * 2 + 1]; else -> 1f } })
        }, n)
    }

    companion object {
        /** The shape [s] is (part of), or null when it is handwriting, a piece of something or an AI mark. */
        fun of(page: Page, s: Stroke): ShapeEdit? {
            if (s.pressure || s.count < 2 || Stickers.isPart(s) || s.id.startsWith("aimark")) return null
            val c = corners(s) ?: return null
            if (c.size == 4) {
                if (s.kind == InkKind.PEN) arrowHead(page, s, c)?.let { return it }
                return ShapeEdit(ShapeKind.LINE, listOf(s), c)
            }
            // The head of an arrow stands for the whole arrow.
            if (c.size == 6 && !closed(s)) page.strokes.firstOrNull { o -> o.id != s.id && !o.pressure && o.count >= 2 && o.color == s.color && corners(o)?.size == 4 && arrowHead(page, o, corners(o)!!)?.ids?.contains(s.id) == true }
                ?.let { return arrowHead(page, it, corners(it)!!) }
            if (!closed(s)) return null
            ellipse(s)?.let { return it }   // before counting corners: a large circle is made of very slight ones
            val n = c.size / 2
            return if (n in 3..8) ShapeEdit(if (n == 4 && upright(c)) ShapeKind.RECT else if (n == 3) ShapeKind.TRIANGLE else ShapeKind.POLYGON, listOf(s), c) else null
        }

        /** The shape these strokes make up together and nothing else. */
        fun of(page: Page, ids: Set<String>): ShapeEdit? {
            if (ids.size !in 1..2) return null
            val s = page.strokes.firstOrNull { it.id in ids } ?: return null
            return of(page, s)?.takeIf { it.ids == ids }
        }

        private fun closed(s: Stroke) = s.count > 3 && hypot(s.x(0) - s.x(s.count - 1), s.y(0) - s.y(s.count - 1)) < 1f

        private fun upright(c: FloatArray) = (0 until 4).all { i ->
            val k = (i + 1) % 4
            min(abs(c[i * 2] - c[k * 2]), abs(c[i * 2 + 1] - c[k * 2 + 1])) < 0.6f
        }

        /** Points where the line turns sharply, with both ends of an open one. Null for a curve. */
        private fun corners(s: Stroke): FloatArray? {
            val out = ArrayList<Float>()
            fun add(i: Int) { out += s.x(i); out += s.y(i) }
            val shut = closed(s)
            val n = s.count - if (shut) 1 else 0
            if (!shut) add(0)
            for (i in (if (shut) 0 else 1) until (if (shut) n else n - 1)) {
                val a = (i - 1 + n) % n; val b = (i + 1) % n
                val a1 = atan2(s.y(i) - s.y(a), s.x(i) - s.x(a)); val a2 = atan2(s.y(b) - s.y(i), s.x(b) - s.x(i))
                var d = abs(a1 - a2); if (d > PI) d = (2 * PI - d).toFloat()
                // Rounding to 0.01 when saving turns a straight line by far less than this, and a drawn ellipse's steps are many.
                if (d > 0.02f) add(i)
                if (out.size > 40) return FloatArray(80)
            }
            if (!shut) add(n - 1)
            return out.toFloatArray()
        }

        private fun ellipse(s: Stroke): ShapeEdit? {
            var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
            for (i in 0 until s.count) { l = min(l, s.x(i)); r = max(r, s.x(i)); t = min(t, s.y(i)); b = max(b, s.y(i)) }
            val cx = (l + r) / 2; val cy = (t + b) / 2; val rx = (r - l) / 2; val ry = (b - t) / 2
            if (rx < 2f || ry < 2f) return null
            for (i in 0 until s.count) if (abs(hypot((s.x(i) - cx) / rx, (s.y(i) - cy) / ry) - 1f) > 0.04f) return null
            return ShapeEdit(ShapeKind.ELLIPSE, listOf(s), floatArrayOf(l, t, r, b))
        }

        private fun arrowHead(page: Page, shaft: Stroke, c: FloatArray): ShapeEdit? {
            for (h in page.strokes) {
                if (h.id == shaft.id || h.pressure || h.color != shaft.color || h.count !in 3..40) continue
                val k = corners(h) ?: continue
                if (k.size != 6 || closed(h)) continue
                if (hypot(k[2] - c[2], k[3] - c[3]) < 1f) return ShapeEdit(ShapeKind.ARROW, listOf(shaft, h), c)
            }
            return null
        }

        /** Distance from a point to the drawn line of [s]. */
        fun distance(s: Stroke, x: Float, y: Float): Float {
            var d = if (s.count > 0) hypot(s.x(0) - x, s.y(0) - y) else Float.MAX_VALUE
            for (i in 1 until s.count) d = min(d, Geometry.distToSegment(x, y, s.x(i - 1), s.y(i - 1), s.x(i), s.y(i)))
            return d
        }
    }
}
