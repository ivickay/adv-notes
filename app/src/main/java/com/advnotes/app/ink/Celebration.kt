package com.advnotes.app.ink

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.advnotes.app.model.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** The gold star that says everything is right. It is saved as an ordinary stroke (a ring) whose id starts with [PREFIX]. */
object StarBadge {
    const val PREFIX = "aimark-star-"
    const val COLOR = 0xFFFFB300.toInt()
    /** Radius of the star in page units. */
    const val R = 24f

    fun isStar(s: Stroke) = s.id.startsWith(PREFIX)

    /** The ring that stands for a star at ([x], [y]): wide enough for the eraser and the lasso to find all of it. */
    fun stroke(id: String, x: Float, y: Float): Stroke {
        val n = 24
        return Stroke(id = PREFIX + id, color = COLOR, width = R, pressure = false, pts = FloatArray((n + 1) * 3) { i ->
            val a = (i / 3) * 2 * PI / n
            when (i % 3) { 0 -> x + R / 2 * cos(a).toFloat(); 1 -> y + R / 2 * sin(a).toFloat(); else -> 1f }
        })
    }

    fun place(s: Stroke): Triple<Float, Float, Float> {
        val b = Geometry.bounds(s)
        return Triple(b.centerX(), b.centerY(), (b.width() - 2f) / 2)
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; color = 0xFFE07B00.toInt() }
    private val gloss = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FFFFFF }

    /** A five-pointed star with soft tips. */
    private fun star(r: Float, inner: Float): Path {
        val x = FloatArray(10); val y = FloatArray(10)
        for (i in 0 until 10) { val a = -PI / 2 + i * PI / 5; val q = if (i % 2 == 0) r else inner; x[i] = (cos(a) * q).toFloat(); y[i] = (sin(a) * q).toFloat() }
        return Path().apply {
            for (i in 0 until 10) {
                val p = (i + 9) % 10; val n = (i + 1) % 10; val k = if (i % 2 == 0) 0.26f else 0.12f
                val ax = x[i] + (x[p] - x[i]) * k; val ay = y[i] + (y[p] - y[i]) * k
                if (i == 0) moveTo(ax, ay) else lineTo(ax, ay)
                quadTo(x[i], y[i], x[i] + (x[n] - x[i]) * k, y[i] + (y[n] - y[i]) * k)
            }
            close()
        }
    }
    private val outer = star(1f, 0.52f)
    private val shine = Path().apply { op(star(0.80f, 0.42f), Path().apply { addOval(RectF(-1.1f, -1.35f, 0.75f, 0.02f), Path.Direction.CW) }, Path.Op.INTERSECT) }

    /** [scale] and [turn] (degrees) are for the animation. */
    fun draw(c: Canvas, x: Float, y: Float, r: Float, scale: Float = 1f, turn: Float = 0f) {
        if (scale <= 0.01f) return
        c.save()
        c.translate(x, y); c.rotate(turn - 8f); c.scale(r * scale, r * scale)
        fill.shader = GOLD; edge.strokeWidth = 0.07f
        c.drawPath(outer, fill); c.drawPath(outer, edge); c.drawPath(shine, gloss)
        c.restore()
        // Two glints that belong to it.
        sparkle(c, x + r * 0.98f * scale, y - r * 0.78f * scale, r * 0.30f * scale, 0xFFFFC93C.toInt())
        sparkle(c, x - r * 1.02f * scale, y + r * 0.62f * scale, r * 0.20f * scale, 0xFFFFC93C.toInt())
    }
    private val GOLD = LinearGradient(-0.5f, -1f, 0.5f, 1f, intArrayOf(0xFFFFE985.toInt(), 0xFFFFC328.toInt(), 0xFFFF9A0A.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)

    private val glint = Paint(Paint.ANTI_ALIAS_FLAG)
    fun sparkle(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        glint.color = color
        val p = Path().apply {
            moveTo(x, y - r); quadTo(x, y, x + r, y); quadTo(x, y, x, y + r); quadTo(x, y, x - r, y); quadTo(x, y, x, y - r); close()
        }
        c.drawPath(p, glint)
    }
}

/** What to celebrate: the star on page [pageId] and the working it is for. */
class Party(val pageId: String, val star: Stroke, val ink: Set<String>)

/**
 * About two and a half seconds of joy when all the working is right: gold runs through what was written, the star
 * spins in and lands, and confetti goes off round it. Drawn over the page in page units; nothing to tap away.
 */
class Celebration(val party: Party, work: List<Stroke>, seed: Int = Random.nextInt()) {
    private val rnd = Random(seed)
    private val gold = work.map { it.copy(color = 0xFFFFB300.toInt()) }
    private val area = RectF().also { r -> work.forEach { s -> Geometry.bounds(s).let { if (r.isEmpty) r.set(it) else r.union(it) } } }
    private val word = WORDS[rnd.nextInt(WORDS.size)]
    private val at = StarBadge.place(party.star)

    private class Bit(val angle: Float, val speed: Float, val size: Float, val color: Int, val spin: Float, val kind: Int, val born: Float)
    private val bits = List(110) { i ->
        // Two bursts: a full one as the star lands, a smaller one just after it.
        val second = i >= 78
        Bit(if (second) (-PI / 2 + (rnd.nextFloat() - 0.5f) * 1.5f).toFloat() else rnd.nextFloat() * 2 * PI.toFloat(),
            (if (second) 380f else 190f) + rnd.nextFloat() * 480f, 8f + rnd.nextFloat() * 10f, COLORS[rnd.nextInt(COLORS.size)], (rnd.nextFloat() - 0.5f) * 1400f, rnd.nextInt(4), if (second) LAND + 0.16f else LAND)
    }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = TextFonts.typeface("CAVEAT"); isFakeBoldText = true }

    /** Draws the moment [ms] after the start; false once it is over. */
    fun draw(c: Canvas, ms: Long, renderer: StrokeRenderer): Boolean {
        val t = ms / 1000f
        if (t > LENGTH) return false
        val (x, y, r) = at
        // Gold runs through the working from left to right.
        val run = (t / 0.62f).coerceIn(0f, 1.35f)
        if (run < 1.35f && !area.isEmpty) {
            val w = max(90f, area.width() * 0.35f); val head = area.left - w + (area.width() + w) * min(run, 1.35f)
            c.save(); c.clipRect(head, area.top - 8f, head + w, area.bottom + 8f)
            for (s in gold) renderer.draw(c, s)
            c.restore()
        }
        // The star spins in, overshoots and settles.
        val s = ((t - LAND + 0.30f) / 0.62f).coerceIn(0f, 1f)
        val size = if (s <= 0f) 0f else 1f + 3.4f * (s - 1f).pow(3) + 2.4f * (s - 1f).pow(2)
        val turn = -200f * exp(-5.5f * s) * (1f - s)
        val after = t - LAND
        if (after > 0f) {
            // Light behind it and two rings running out.
            val g = exp(-2.6f * after)
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(x, y, r * 4.2f, intArrayOf(Color.argb((150 * g).toInt(), 255, 205, 70), Color.argb(0, 255, 205, 70)), null, Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r * 4.2f, p); p.shader = null
            p.style = Paint.Style.STROKE
            for (k in 0..1) {
                val q = ((after - k * 0.12f) / 0.6f); if (q !in 0f..1f) continue
                p.color = if (k == 0) 0xFFFFC328.toInt() else 0xFF7C5CFF.toInt(); p.alpha = (200 * (1 - q)).toInt(); p.strokeWidth = 6f * (1 - q) + 0.5f
                c.drawCircle(x, y, r * (1f + 4.2f * (1 - (1 - q) * (1 - q))), p)
            }
            p.style = Paint.Style.FILL
            for (b in bits) {
                val a = t - b.born; if (a <= 0f) continue
                // Thrown out, slowed by the air, then drifting down.
                val d = b.speed * (1 - exp(-3.2f * a)) / 3.2f * 1.5f
                val bx = x + cos(b.angle) * d + sin(a * 5f + b.spin) * 5f * a; val by = y + sin(b.angle) * d + 120f * a * a
                p.color = b.color; p.alpha = (255 * ((LENGTH - t) / 0.7f).coerceIn(0f, 1f)).toInt()
                c.save(); c.translate(bx, by); c.rotate(b.spin * a)
                when (b.kind) {
                    0 -> c.drawCircle(0f, 0f, b.size * 0.42f, p)
                    1 -> { c.scale(1f, cos(a * 9f + b.spin)); c.drawRect(-b.size * 0.5f, -b.size * 0.3f, b.size * 0.5f, b.size * 0.3f, p) }
                    2 -> { c.scale(cos(a * 8f + b.spin), 1f); c.drawRoundRect(-b.size * 0.18f, -b.size * 0.7f, b.size * 0.18f, b.size * 0.7f, 2f, 2f, p) }
                    else -> { val k = p.alpha; StarBadge.sparkle(c, 0f, 0f, b.size * 0.8f, (b.color and 0xFFFFFF) or (k shl 24)) }
                }
                c.restore()
            }
        }
        val beat = if (after in 0f..0.5f) 1f + 0.10f * sin(after / 0.5f * PI.toFloat() * 2) * (1 - after / 0.5f) else 1f
        StarBadge.draw(c, x, y, r, size * beat, turn)
        // A word, written next to it, that floats up and is gone.
        val w = after - 0.10f
        if (w > 0f) {
            val inn = (w / 0.28f).coerceIn(0f, 1f); val pop = 1f + 3f * (inn - 1f).pow(3) + 2f * (inn - 1f).pow(2)
            text.textSize = 46f
            val half = text.measureText(word) / 2
            c.save()
            c.translate((x).coerceIn(half + 10f, com.advnotes.app.model.PAGE_WIDTH - half - 10f), y - r * 1.7f - 26f * (1 - exp(-1.4f * w)))
            c.scale(pop, pop); c.rotate(-5f)
            val alpha = (255 * min(inn, ((LENGTH - 0.25f - t) / 0.5f).coerceIn(0f, 1f))).toInt()
            text.style = Paint.Style.STROKE; text.strokeWidth = 9f; text.strokeJoin = Paint.Join.ROUND; text.color = Color.WHITE; text.alpha = alpha
            c.drawText(word, 0f, 0f, text)
            text.style = Paint.Style.FILL; text.color = 0xFF6A3DE8.toInt(); text.alpha = alpha
            c.drawText(word, 0f, 0f, text)
            c.restore()
        }
        return true
    }

    companion object {
        /** Seconds until the star lands, and the whole thing. */
        private const val LAND = 0.62f
        const val LENGTH = 2.7f
        private val COLORS = intArrayOf(0xFFFFC328.toInt(), 0xFFFF5D8F.toInt(), 0xFF7C5CFF.toInt(), 0xFF2EC4F1.toInt(), 0xFF2FD180.toInt(), 0xFFFF8A34.toInt())
        private val WORDS get() = listOf(com.advnotes.app.i18n.tr("Nailed it!"), com.advnotes.app.i18n.tr("Spot on!"), com.advnotes.app.i18n.tr("Flawless!"), com.advnotes.app.i18n.tr("Smashed it!"), com.advnotes.app.i18n.tr("Perfect!"))
    }
}
