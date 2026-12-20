package com.advnotes.app.ink

import com.advnotes.app.AdvNotesApp
import com.advnotes.app.data.AppJson
import com.advnotes.app.i18n.tr
import com.advnotes.app.model.Stroke
import com.advnotes.app.model.newId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Circuit symbols, all drawn to one scale: the two ends of a part are always equally far apart, so loops close. */
enum class Part(private val en: String, internal val draw: Pen.() -> Unit) {
    WIRE("Wire", { line(-40, 0, 40, 0, mark = 'B') }),
    RESISTOR("Resistor", { leads(20); line(-20, -8, 20, -8, 20, 8, -20, 8, -20, -8) }),
    RESISTOR_ZIGZAG("Resistor (zigzag)", { line(-40, 0, -20, 0, -17, -8, -10, 8, -3, -8, 4, 8, 11, -8, 17, 8, 20, 0, 40, 0, mark = 'B') }),
    RESISTOR_VARIABLE("Variable resistor", { leads(20); line(-20, -8, 20, -8, 20, 8, -20, 8, -20, -8); line(-16, 18, 16, -18); head(16, -18, 32, -36) }),
    CAPACITOR("Capacitor", { leads(4); line(-4, -14, -4, 14); line(4, -14, 4, 14) }),
    CAPACITOR_POLAR("Polarised capacitor", { leads(4); line(-4, -14, -4, 14); arc(24, 0, 20, 138, 222); upright(-14, -10) { plus() } }),
    INDUCTOR("Inductor", { coil() }),
    BATTERY("Battery", { leads(12); line(-12, -14, -12, 14); line(-4, -7, -4, 7); line(4, -14, 4, 14); line(12, -7, 12, 7); upright(-20, -11) { plus() } }),
    DC_SOURCE("Voltage source (DC)", { leads(16); circle(16); upright(-8, 0) { plus() }; upright(8, 0) { minus() } }),
    AC_SOURCE("Voltage source (AC)", { leads(16); circle(16); upright(0, 0) { wave() } }),
    CURRENT_SOURCE("Current source", { leads(16); circle(16); line(-10, 0, 10, 0); head(10, 0, 1, 0) }),
    DEPENDENT_VOLTAGE("Dependent voltage source", { leads(18); diamond(); upright(-8, 0) { plus() }; upright(8, 0) { minus() } }),
    DEPENDENT_CURRENT("Dependent current source", { leads(18); diamond(); line(-10, 0, 10, 0); head(10, 0, 1, 0) }),
    GROUND("Ground", { line(0, 0, 0, 14, mark = 'S'); line(-16, 14, 16, 14); line(-10, 20, 10, 20); line(-4, 26, 4, 26) }),
    NODE("Junction dot", { dot() }),
    SWITCH("Switch", { leads(15); circle(2, -13, 0); circle(2, 13, 0); line(-12, -2, 11, -13) }),
    FUSE("Fuse", { line(-40, 0, 40, 0, mark = 'B'); line(-18, -7, 18, -7, 18, 7, -18, 7, -18, -7) }),
    LAMP("Lamp", { leads(16); circle(16); line(-11, -11, 11, 11); line(-11, 11, 11, -11) }),
    DIODE("Diode", { diode(); line(10, -11, 10, 11) }),
    LED("LED", { diode(); line(10, -11, 10, 11); line(-2, -15, 6, -25); head(6, -25, 8, -10); line(7, -15, 15, -25); head(15, -25, 8, -10) }),
    ZENER("Zener diode", { diode(); line(5, -14, 10, -11, 10, 11, 15, 14) }),
    AMMETER("Ammeter", { leads(16); circle(16); upright(0, 0) { line(-7, 8, 0, -8, 7, 8); line(-4, 2, 4, 2) } }),
    VOLTMETER("Voltmeter", { leads(16); circle(16); upright(0, 0) { line(-7, -8, 0, 8, 7, -8) } }),
    MOTOR("Motor", { leads(16); circle(16); upright(0, 0) { line(-8, 8, -8, -8, 0, 4, 8, -8, 8, 8) } }),
    GENERATOR("Generator", { leads(16); circle(16); upright(0, 0) { line(7, -5, 3, -8, -3, -8, -7, -4, -7, 4, -3, 8, 3, 8, 7, 5, 7, 1, 1, 1) } }),
    TRANSFORMER("Transformer", { transformer() }),
    NPN("NPN transistor", { transistor(); head(13, 17, 28, 13) }),
    PNP("PNP transistor", { transistor(); head(0, 11, -28, -13) }),
    MOSFET("MOSFET", { line(-40, 0, -10, 0, mark = 'S'); line(-10, -14, -10, 14); line(-4, -17, -4, 17); line(-4, -11, 20, -11, 20, -40, mark = 'E'); line(-4, 11, 20, 11, 20, 40, mark = 'E'); head(14, 11, 1, 0) }),
    OP_AMP("Op-amp", {
        line(-40, -20, -24, -20, mark = 'S'); line(-40, 20, -24, 20, mark = 'S'); line(24, 0, 40, 0, mark = 'E')
        line(-24, -32, 24, 0, -24, 32, -24, -32); upright(-17, -18) { minus() }; upright(-17, 18) { plus() }
    }),
    AND("AND gate", { inputs(-20); line(20, 0, 40, 0, mark = 'E'); and() }),
    OR("OR gate", { inputs(-15); line(20, 0, 40, 0, mark = 'E'); or() }),
    NOT("NOT gate", { line(-40, 0, -16, 0, mark = 'S'); line(-16, -16, 14, 0, -16, 16, -16, -16); bubble(); line(20, 0, 40, 0, mark = 'E') }),
    NAND("NAND gate", { inputs(-26); and(-6); bubble(); line(20, 0, 40, 0, mark = 'E') }),
    NOR("NOR gate", { inputs(-21); or(-6); bubble(); line(20, 0, 40, 0, mark = 'E') }),
    XOR("XOR gate", { inputs(-20); arc(-43, 0, 26, -38, 38); or(); line(20, 0, 40, 0, mark = 'E') }),
    XNOR("XNOR gate", { inputs(-25); arc(-49, 0, 26, -38, 38); or(-6); bubble(); line(20, 0, 40, 0, mark = 'E') });

    val label: String get() = tr(en)

    /** Draws in units where the ends of a part are at -40 and 40. Letters and signs inside [upright] never lie on their side. */
    class Pen {
        class Line(val v: FloatArray, val mark: Char, val centre: FloatArray? = null, val dot: Boolean = false)
        val lines = ArrayList<Line>()
        private var centre: FloatArray? = null
        private var signs = 0

        private fun add(v: FloatArray, mark: Char) {
            val c = centre
            lines += if (c == null) Line(v, mark) else Line(FloatArray(v.size) { v[it] + c[it % 2] }, 'u' + (signs - 1), c)
        }
        fun line(vararg v: Int, mark: Char = '-') = add(FloatArray(v.size) { v[it].toFloat() }, mark)
        fun leads(x: Int) { line(-40, 0, -x, 0, mark = 'S'); line(x, 0, 40, 0, mark = 'E') }
        fun inputs(x: Int) { line(-40, -10, x, -10, mark = 'S'); line(-40, 10, x, 10, mark = 'S') }
        fun arc(cx: Int, cy: Int, r: Int, from: Int, to: Int) { val n = max(6, abs(to - from) / 8); add(arcPoints(cx.toFloat(), cy.toFloat(), r.toFloat(), from, to, n), '-') }
        private fun arcPoints(cx: Float, cy: Float, r: Float, from: Int, to: Int, n: Int) = FloatArray((n + 1) * 2) { i ->
            val a = (from + (to - from) * (i / 2) / n.toFloat()) * PI / 180
            if (i % 2 == 0) cx + r * cos(a).toFloat() else cy + r * sin(a).toFloat()
        }
        fun circle(r: Int, cx: Int = 0, cy: Int = 0) = arc(cx, cy, r, 0, 360)
        fun bubble() = circle(3, 17, 0)
        fun upright(x: Int, y: Int, draw: Pen.() -> Unit) { centre = floatArrayOf(x.toFloat(), y.toFloat()); signs++; draw(); centre = null }
        fun plus() { line(-4, 0, 4, 0); line(0, -4, 0, 4) }
        fun minus() = line(-4, 0, 4, 0)
        fun wave() = add(FloatArray(34) { i -> val t = (i / 2) / 16f; if (i % 2 == 0) -10 + 20 * t else -6 * sin(t * 2 * PI).toFloat() }, '-')
        fun diamond() = line(-18, 0, 0, -18, 18, 0, 0, 18, -18, 0)
        fun diode() { leads(10); line(-10, -11, 10, 0, -10, 11, -10, -11) }
        /** An arrow head with its point at (x, y), pointing along (dx, dy). */
        fun head(x: Int, y: Int, dx: Int, dy: Int) {
            val l = hypot(dx.toFloat(), dy.toFloat()); val ux = dx / l; val uy = dy / l
            add(floatArrayOf(x - 6 * ux - 4 * uy, y - 6 * uy + 4 * ux, x.toFloat(), y.toFloat(), x - 6 * ux + 4 * uy, y - 6 * uy - 4 * ux), '-')
        }
        fun coil() {
            val p = ArrayList<Float>(); p += -40f; p += 0f
            for (k in 0 until 4) arcPoints(-15f + 10 * k, 0f, 5f, 180, 360, 8).forEach { p += it }
            p += 40f; p += 0f
            add(p.toFloatArray(), 'B')
        }
        fun dot() { lines += Line(floatArrayOf(0f, 0f), 'B', dot = true) }
        fun and(dx: Int = 0) {
            val a = arcPoints(4f + dx, 0f, 16f, -90, 90, 16)
            add(floatArrayOf(-20f + dx, -16f) + a + floatArrayOf(-20f + dx, 16f, -20f + dx, -16f), '-')
        }
        fun or(dx: Int = 0) {
            // The back is an arc, the two sides bend to the tip.
            fun side(s: Int) = FloatArray(26) { i -> val t = (i / 2) / 12f; val u = 1 - t
                if (i % 2 == 0) u * u * -18 + 2 * u * t * 8 + t * t * 20 + dx else s * (u * u * 16 + 2 * u * t * 16) }
            add(side(-1), '-'); add(side(1), '-'); add(arcPoints(-38.5f + dx, 0f, 26f, -38, 38, 10), '-')
        }
        fun transformer() {
            for (s in intArrayOf(-1, 1)) {
                val m = if (s < 0) 'S' else 'E'
                for (y in intArrayOf(-20, 20)) if (s < 0) line(-40, y, -10, y, mark = m) else line(10, y, 40, y, mark = m)
                val p = ArrayList<Float>()
                for (k in 0 until 4) arcPoints(10f * s, -15f + 10 * k, 5f, -90, if (s < 0) 90 else -270, 8).forEach { p += it }
                add(p.toFloatArray(), '-')
            }
            line(-2, -20, -2, 20); line(2, -20, 2, 20)
        }
        fun transistor() {
            line(-40, 0, -8, 0, mark = 'S'); line(-8, -14, -8, 14); circle(26, 4, 0)
            line(-8, -7, 20, -20, 20, -40, mark = 'E'); line(-8, 7, 20, 20, 20, 40, mark = 'E')
        }
    }
}

/**
 * Stickers are ordinary ink, so everything that works on handwriting works on them. What belongs together, and where
 * the ends are that other parts snap to, is in the strokes' ids: "ckt~group~number~mark". The mark says which end
 * of the stroke is a connection: S(tart), E(nd), B(oth); u, v, w are signs that stay upright; "-" is neither.
 */
object Stickers {
    private const val PREFIX = "ckt~"
    const val MINE = "my:"
    fun isPart(s: Stroke) = s.id.startsWith(PREFIX)
    private fun group(id: String) = id.substringBeforeLast('~').substringBeforeLast('~')
    private fun mark(id: String) = id.last()
    private fun id(g: String, i: Int, m: Char) = "$PREFIX$g~$i~$m"

    /** A connection at (x, y); (ox, oy) points away from its part, one of the four directions, or 0, 0 for a dot. */
    class End(val x: Float, val y: Float, val ox: Int, val oy: Int) {
        /** 0 right, 1 down, 2 left, 3 up; null for a dot. */
        val way: Int? get() = if (ox > 0) 0 else if (oy > 0) 1 else if (ox < 0) 2 else if (oy < 0) 3 else null
    }

    fun ends(strokes: List<Stroke>): List<End> = strokes.flatMap { s ->
        if (!isPart(s) || s.count == 0) return@flatMap emptyList<End>()
        fun end(i: Int, j: Int): End {
            val dx = s.x(i) - s.x(j); val dy = s.y(i) - s.y(j)
            return if (hypot(dx, dy) < 1e-3f) End(s.x(i), s.y(i), 0, 0) else if (abs(dx) >= abs(dy)) End(s.x(i), s.y(i), if (dx > 0) 1 else -1, 0) else End(s.x(i), s.y(i), 0, if (dy > 0) 1 else -1)
        }
        val n = s.count - 1
        when (mark(s.id)) {
            'S' -> listOf(end(0, min(1, n))); 'E' -> listOf(end(n, max(n - 1, 0)))
            'B' -> if (n == 0) listOf(end(0, 0)) else listOf(end(0, 1), end(n, n - 1))
            else -> emptyList()
        }
    }

    /** Ends nothing is joined to yet. */
    fun free(ends: List<End>) = ends.filter { e -> ends.count { hypot(it.x - e.x, it.y - e.y) < 1.5f } == 1 }

    private fun turn(x: Float, y: Float, q: Int): Pair<Float, Float> = when (((q % 4) + 4) % 4) { 0 -> x to y; 1 -> -y to x; 2 -> -x to -y; else -> y to -x }

    /** The sticker [key] (a [Part]'s name, or one of the student's own) around (0, 0), turned by [q] quarters and mirrored with [flip]. */
    fun make(key: String, size: Float, color: Int, width: Float, q: Int = 0, flip: Boolean = false): List<Stroke> {
        val g = newId().take(8)
        if (key.startsWith(MINE)) {
            val mine = StickerBook.all.value.firstOrNull { MINE + it.id == key } ?: return emptyList()
            return rotated(mine.strokes.mapIndexed { i, s ->
                s.copy(id = id(g, i, if (isPart(s)) mark(s.id) else '-'), pts = FloatArray(s.pts.size) { if (it % 3 == 0 && flip) -s.pts[it] else s.pts[it] })
            }, q, 0f, 0f)
        }
        val part = Part.entries.firstOrNull { it.name == key } ?: Part.RESISTOR
        val k = size / 80f
        return Part.Pen().apply(part.draw).lines.mapIndexed { i, l ->
            val xy = FloatArray(l.v.size)
            val c = l.centre
            val (cx, cy) = if (c == null) 0f to 0f else turn(if (flip) -c[0] else c[0], c[1], q)
            for (j in 0 until l.v.size / 2) {
                val x = l.v[j * 2]; val y = l.v[j * 2 + 1]
                val p = if (c != null) (cx + x - c[0]) to (cy + y - c[1]) else turn(if (flip) -x else x, y, q)
                xy[j * 2] = p.first * k; xy[j * 2 + 1] = p.second * k
            }
            val d = if (l.dot) xy else ShapeFactory.poly(xy)
            Stroke(id = id(g, i, l.mark), color = color, width = if (l.dot) max(12f * k, width * 2.4f) else width, pressure = false,
                pts = FloatArray(d.size / 2 * 3) { j -> if (j % 3 == 2) 1f else d[j / 3 * 2 + j % 3] })
        }
    }

    /** [strokes] turned by [q] quarters about (cx, cy), with the letters and signs of parts still the right way up. */
    fun rotated(strokes: List<Stroke>, q: Int, cx: Float, cy: Float): List<Stroke> {
        val signs = strokes.filter { isPart(it) && mark(it.id) in 'u'..'w' }.groupBy { group(it.id) + mark(it.id) }
        val shift = HashMap<String, Pair<Float, Float>>()
        for (l in signs.values) {
            val b = android.graphics.RectF(); var first = true
            for (s in l) for (i in 0 until s.count) if (first) { b.set(s.x(i), s.y(i), s.x(i), s.y(i)); first = false } else b.union(s.x(i), s.y(i))
            val mx = (b.left + b.right) / 2; val my = (b.top + b.bottom) / 2
            val (x, y) = turn(mx - cx, my - cy, q)
            for (s in l) shift[s.id] = (cx + x - mx) to (cy + y - my)
        }
        return strokes.map { s ->
            shift[s.id]?.let { (dx, dy) -> return@map s.translated(dx, dy) }
            val n = s.pts.copyOf()
            for (i in 0 until s.count) { val (x, y) = turn(s.x(i) - cx, s.y(i) - cy, q); n[i * 3] = cx + x; n[i * 3 + 1] = cy + y }
            s.copy(pts = n)
        }
    }

    /** What to turn [strokes] about: the middle of their connections, so they stay in line with their neighbours. */
    fun middle(strokes: List<Stroke>): Pair<Float, Float> {
        val e = ends(strokes)
        if (e.size > 1) return (e.minOf { it.x } + e.maxOf { it.x }) / 2 to (e.minOf { it.y } + e.maxOf { it.y }) / 2
        if (e.size == 1) return e[0].x to e[0].y
        val b = android.graphics.RectF()
        strokes.forEachIndexed { i, s -> val r = Geometry.bounds(s); if (i == 0) b.set(r) else b.union(r) }
        return b.centerX() to b.centerY()
    }

    class Placed(val strokes: List<Stroke>, /** Where it has joined something, as x, y pairs. */ val joins: List<Pair<Float, Float>>)

    /**
     * Where a sticker goes for a pen that came down at (sx, sy) and is at (x, y) now. Put down on a connection it
     * carries on from there, straight on or towards where the pen is pulled; anywhere else it is under the pen and
     * snaps to connections within [reach].
     */
    fun place(t: ToolState, others: List<End>, sx: Float, sy: Float, x: Float, y: Float, reach: Float, color: Int = t.penColor): Placed {
        fun near(px: Float, py: Float, r: Float, but: End? = null) = others.filter { but == null || hypot(it.x - but.x, it.y - but.y) > 1.5f }.minByOrNull { hypot(it.x - px, it.y - py) }?.takeIf { hypot(it.x - px, it.y - py) < r }
        val from = near(sx, sy, reach * 1.3f)
        val pulled = hypot(x - sx, y - sy) > reach
        fun towards(dx: Float, dy: Float) = if (abs(dx) >= abs(dy)) (if (dx >= 0) 0 else 2) else if (dy >= 0) 1 else 3
        /** Straight on from [e], unless something is there already. */
        fun onward(e: End): Int {
            val taken = others.filter { hypot(it.x - e.x, it.y - e.y) < 1.5f }.mapNotNull { o -> o.way?.let { (it + 2) % 4 } }
            val w = e.way ?: 0
            return listOf(w, (w + 1) % 4, (w + 3) % 4, (w + 2) % 4).firstOrNull { it !in taken } ?: w
        }
        if (t.sticker == Part.WIRE.name) {
            val ax = from?.x ?: sx; val ay = from?.y ?: sy
            val joins = ArrayList<Pair<Float, Float>>(); if (from != null) joins += ax to ay
            val v: FloatArray
            if (!pulled) {
                val (dx, dy) = turn(t.stickerSize, 0f, from?.let(::onward) ?: t.stickerTurn)
                v = if (from != null) floatArrayOf(ax, ay, ax + dx, ay + dy) else floatArrayOf(ax - dx / 2, ay - dy / 2, ax + dx / 2, ay + dy / 2)
            } else {
                val to = near(x, y, reach, from)
                var bx = to?.x ?: x; var by = to?.y ?: y
                if (to != null) joins += bx to by else { if (abs(by - ay) < reach) by = ay; if (abs(bx - ax) < reach && by != ay) bx = ax }
                v = if (min(abs(bx - ax), abs(by - ay)) < 4f) floatArrayOf(ax, ay, bx, by)
                else if (from?.way?.let { it % 2 == 0 } ?: (abs(bx - ax) >= abs(by - ay))) floatArrayOf(ax, ay, bx, ay, bx, by) else floatArrayOf(ax, ay, ax, by, bx, by)
            }
            val d = ShapeFactory.poly(v)
            return Placed(listOf(Stroke(id = id(newId().take(8), 0, 'B'), color = color, width = t.penWidth, pressure = false, pts = FloatArray(d.size / 2 * 3) { j -> if (j % 3 == 2) 1f else d[j / 3 * 2 + j % 3] })), joins)
        }
        fun built(q: Int) = make(t.sticker, t.stickerSize, color, t.penWidth, q, t.stickerFlip)
        fun moved(l: List<Stroke>, dx: Float, dy: Float) = l.map { it.translated(dx, dy) }
        if (from != null && hypot(x - from.x, y - from.y) < t.stickerSize * 2.2f) {
            val e = ends(built(0))
            val lead = if (t.stickerFlip && e.size == 2) e.minBy { it.x } else e.firstOrNull()
            if (lead != null) {
                val inward = lead.way?.let { (it + 2) % 4 } ?: 0
                val q = if (pulled) towards(x - from.x, y - from.y) - inward else if (e.size == 1) t.stickerTurn else onward(from) - inward
                val (lx, ly) = turn(lead.x, lead.y, q)
                val s = moved(built(q), from.x - lx, from.y - ly)
                return Placed(s, ends(s).filter { o -> others.any { hypot(it.x - o.x, it.y - o.y) < 1.5f } }.map { it.x to it.y })
            }
        }
        val s = moved(built(t.stickerTurn), x, y)
        val (dx, dy, joined) = snap(ends(s), others, reach)
        return Placed(moved(s, dx, dy), if (joined == null) emptyList() else listOf(joined))
    }

    /** How far to shift [ends] so that the closest one joins one of [others], or at least lines up with it; and where they join. */
    fun snap(ends: List<End>, others: List<End>, reach: Float): Triple<Float, Float, Pair<Float, Float>?> {
        var best = reach; var dx = 0f; var dy = 0f; var at: Pair<Float, Float>? = null
        for (e in ends) for (o in others) { val d = hypot(o.x - e.x, o.y - e.y); if (d < best) { best = d; dx = o.x - e.x; dy = o.y - e.y; at = o.x to o.y } }
        if (at != null) return Triple(dx, dy, at)
        var bx = reach * 0.5f; var by = reach * 0.5f
        for (e in ends) for (o in others) { if (abs(o.x - e.x) < abs(bx)) { bx = o.x - e.x; dx = bx }; if (abs(o.y - e.y) < abs(by)) { by = o.y - e.y; dy = by } }
        return Triple(dx, dy, null)
    }

    /** [ids] and everything that belongs to the same stickers. */
    fun whole(strokes: List<Stroke>, ids: Set<String>): Set<String> {
        val g = ids.filter { it.startsWith(PREFIX) }.mapTo(HashSet()) { group(it) }
        return if (g.isEmpty()) ids else ids + strokes.filter { isPart(it) && group(it.id) in g }.map { it.id }
    }

    /** New ids for copies. Copies of stickers stay stickers of their own. */
    fun fresh(strokes: List<Stroke>): List<Stroke> {
        val g = HashMap<String, String>()
        return strokes.map { s -> if (!isPart(s)) s.copy(id = newId()) else s.copy(id = PREFIX + g.getOrPut(group(s.id)) { newId().take(8) } + s.id.removePrefix(group(s.id))) }
    }
}

/** The student's own stickers, kept on this device. */
object StickerBook {
    @Serializable class Mine(val id: String, val strokes: List<Stroke>)
    private val ser = ListSerializer(Mine.serializer())
    private val file get() = File(AdvNotesApp.instance.filesDir, "stickers.json")
    private val state by lazy { MutableStateFlow(runCatching { AppJson.decodeFromString(ser, file.readText()) }.getOrDefault(emptyList())) }
    val all: StateFlow<List<Mine>> get() = state

    private fun set(l: List<Mine>) {
        state.value = l
        val tmp = File(file.path + ".tmp")
        runCatching { tmp.writeText(AppJson.encodeToString(ser, l)); if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) } }
    }

    fun add(strokes: List<Stroke>): String {
        val (cx, cy) = Stickers.middle(strokes)
        val m = Mine(newId().take(8), strokes.map { it.translated(-cx, -cy) })
        set(state.value + m)
        return Stickers.MINE + m.id
    }
    /** Adds the ones in [json] (a copy of the file) that aren't here. */
    fun merge(json: String) {
        val more = runCatching { AppJson.decodeFromString(ser, json) }.getOrDefault(emptyList())
        set(state.value + more.filter { m -> state.value.none { it.id == m.id } })
    }
    fun remove(id: String) = set(state.value.filter { it.id != id })
}
