package com.advnotes.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** The theme whose scenery is drawn around the app; null without one, or when it is switched off. */
val LocalScenery = staticCompositionLocalOf<AppTheme?> { null }

/** In dark themes the sun makes way for the moon from six to six. */
internal fun isNight(hour: Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) = hour >= 18 || hour < 6

/**
 * Scenery is painted once into a picture and only copied from then on, so it costs next to nothing while
 * scrolling. Everything keeps close to the colour it stands on: it must never compete with the notes.
 */
object Scenery {
    private var lastDesk: Pair<String, android.graphics.Bitmap>? = null

    private fun paint(w: Int, h: Int, density: Density, draw: DrawScope.() -> Unit): ImageBitmap =
        ImageBitmap(w, h).also { CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(it), Size(w.toFloat(), h.toFloat()), draw) }

    /** What lies behind the pages: a sky with its sun at the top right, the landscape along the bottom. */
    fun desk(t: AppTheme, w: Int, h: Int, density: Float, night: Boolean = isNight()): android.graphics.Bitmap {
        val key = "${t.key} $w $h $night"
        lastDesk?.let { if (it.first == key) return it.second }
        val img = paint(w, h, Density(density)) {
            drawRect(Color(t.bg))
            sky(t, night, Offset(size.width * 0.925f, size.height * 0.115f), minOf(size.width * 0.028f, 34.dp.toPx()))
            ground(t, minOf(size.height * 0.34f, 330.dp.toPx()), if (t.lightInk) 0.7f else 0.55f)
        }
        val bmp = img.asAndroidBitmap()
        lastDesk = key to bmp
        return bmp
    }

    /** One wide landscape behind a screen whose sidebar is [side] px wide. */
    fun screen(t: AppTheme, w: Int, h: Int, density: Density, side: Float, night: Boolean = isNight()): ImageBitmap = paint(w, h, density) {
        drawRect(Color(t.rail)); drawRect(Color(t.bg), Offset(side, 0f), Size(size.width - side, size.height))
        val tall = minOf(size.height * 0.36f, 270.dp.toPx())
        clipRect(left = side) {
            sky(t, night, null, 0f, top = size.height * 0.4f)
            ground(t, tall, if (t.lightInk) 0.75f else 0.42f)   // lists scroll over it
        }
        // The sun keeps to the sidebar, where nothing has to be read in front of it.
        if (side > 0f) clipRect(right = side) { ground(t, tall, 1f); sun(t, night, Offset(side * 0.7f, size.height - tall * 1.08f), side * 0.085f) }
    }

    private fun DrawScope.faded(alpha: Float, draw: DrawScope.() -> Unit) = drawIntoCanvas {
        it.saveLayer(Rect(Offset.Zero, size), Paint().apply { this.alpha = alpha }); draw(); it.restore()
    }

    /** The landscape of the theme, [tall] px high along the bottom. */
    private fun DrawScope.ground(t: AppTheme, tall: Float, alpha: Float) = faded(alpha) {
        val glow = Color(t.sceneColors[0])
        drawRect(Brush.verticalGradient(listOf(glow.copy(alpha = 0f), glow.copy(alpha = 0.55f)), startY = size.height - tall * 1.5f, endY = size.height - tall * 0.2f), Offset(0f, size.height - tall * 1.5f), Size(size.width, tall * 1.5f))
        inset(0f, size.height - tall, 0f, 0f) { landscape(t, sky = false) }
    }

    private fun DrawScope.sky(t: AppTheme, night: Boolean, at: Offset?, r: Float, top: Float = 0f) {
        val light = Color(t.sceneColors[4]); val glow = Color(t.sceneColors[0])
        val dark = night && t.lightInk
        val room = size.height * 0.62f - top
        if (dark || t.scene == Scene.MOUNTAINS) for (i in 0 until 70) {
            val at = Offset(size.width * rnd(i, 11), top + room * rnd(i, 12))
            drawCircle(light.copy(alpha = 0.2f + 0.5f * rnd(i, 14)), (0.6f + 1.1f * rnd(i, 13)).dp.toPx(), at)
        }
        if (t.scene == Scene.BLOSSOM) for (i in 0 until 46) {
            val at = Offset(size.width * rnd(i, 1), top + (size.height - top) * 0.85f * rnd(i, 2)); val s = (5f + 4f * rnd(i, 6)).dp.toPx()
            rotate(360f * rnd(i, 3), at) { drawOval((if (i % 3 != 0) light else Color(t.sceneColors[1])).copy(alpha = 0.35f + 0.35f * rnd(i, 5)), at - Offset(s, s * 0.55f), Size(2 * s, 1.1f * s)) }
        }
        // Clouds near the edges, where pages leave room.
        if (!dark) for ((x, y, k) in listOf(Triple(0.075f, 0.15f, 1f), Triple(0.95f, 0.30f, 0.8f), Triple(0.05f, 0.42f, 0.65f))) {
            if (size.height * y < top) continue
            cloud(Offset(size.width * x, size.height * y), 34.dp.toPx() * k, glow.copy(alpha = 0.38f))
        }
        if (at != null) sun(t, night, at, r)
    }

    private fun DrawScope.sun(t: AppTheme, night: Boolean, sun: Offset, r: Float) {
        val light = Color(t.sceneColors[4])
        if (night && t.lightInk) {
            drawCircle(light.copy(alpha = 0.08f), r * 2f, sun)
            val full = Path().apply { addOval(Rect(sun, r)) }; val bite = Path().apply { addOval(Rect(sun + Offset(r * 0.5f, -r * 0.28f), r * 0.86f)) }
            drawPath(Path().apply { op(full, bite, PathOperation.Difference) }, light.copy(alpha = 0.92f))
        } else {
            drawCircle(light.copy(alpha = 0.12f), r * 2.3f, sun); drawCircle(light.copy(alpha = 0.2f), r * 1.6f, sun); drawCircle(light.copy(alpha = 0.95f), r, sun)
        }
    }

    private fun DrawScope.cloud(at: Offset, s: Float, color: Color) {
        val p = Path().apply {
            addOval(Rect(at + Offset(-s * 0.75f, s * 0.1f), s * 0.42f)); addOval(Rect(at + Offset(-s * 0.1f, -s * 0.12f), s * 0.6f)); addOval(Rect(at + Offset(s * 0.65f, s * 0.08f), s * 0.45f))
        }
        val base = Path().apply { addRect(Rect(at.x - s * 1.3f, at.y - s, at.x + s * 1.3f, at.y + s * 0.36f)) }
        val all = Path().apply { fillType = androidx.compose.ui.graphics.PathFillType.NonZero; op(p, base, PathOperation.Intersect) }
        drawPath(all, color)
    }

    /** What grows along the foot of a tab, [ink] just off the tab's own colour. [seed] makes every tab a little different. */
    fun DrawScope.foot(t: AppTheme, ink: Color, seed: Int) {
        val w = size.width; val h = size.height; val d = 1.dp.toPx()
        val from = w * 0.34f; val step = 21f * d
        val n = ((w - from) / step).toInt().coerceIn(1, 60)
        for (i in 0 until n) {
            if (rnd(i + seed * 7, 21) < 0.22f) continue   // a clearing
            val x = from + step * (i + 0.2f + 0.6f * rnd(i + seed * 7, 22)); val s = h * (0.42f + 0.3f * rnd(i + seed * 7, 23)) * (0.55f + 0.45f * (i + 1f) / n)
            when (t.scene) {
                Scene.PINES -> pine(x, h, s * 1.1f, ink)
                Scene.MOUNTAINS -> drawPath(Path().apply { moveTo(x - s * 0.95f, h); lineTo(x - s * 0.1f, h - s); lineTo(x + s * 0.2f, h - s * 0.7f); lineTo(x + s * 0.4f, h - s * 0.82f); lineTo(x + s, h); close() }, ink)
                Scene.HILLS, Scene.BLOSSOM -> {
                    drawRect(ink, Offset(x - d * 0.9f, h - s * 0.5f), Size(d * 1.8f, s * 0.5f))
                    drawPath(Path().apply { addOval(Rect(Offset(x - s * 0.17f, h - s * 0.58f), s * 0.24f)); addOval(Rect(Offset(x + s * 0.17f, h - s * 0.56f), s * 0.23f)); addOval(Rect(Offset(x, h - s * 0.75f), s * 0.27f)) }, ink)
                }
                Scene.DUNES -> cactus(x, h, s, ink)
                Scene.WAVES, Scene.SEA -> if (i % 4 == seed % 4) {
                    val b = h - d * 5
                    drawPath(Path().apply { moveTo(x - s * 0.42f, b - s * 0.2f); lineTo(x + s * 0.42f, b - s * 0.2f); lineTo(x + s * 0.28f, b); lineTo(x - s * 0.28f, b); close() }, ink)
                    drawPath(Path().apply { moveTo(x - d * 0.5f, b - s * 0.26f); lineTo(x - d * 0.5f, b - s); lineTo(x - s * 0.36f, b - s * 0.26f); close(); moveTo(x + d, b - s * 0.26f); lineTo(x + d, b - s * 0.85f); lineTo(x + s * 0.3f, b - s * 0.26f); close() }, ink)
                }
            }
        }
        if (t.scene == Scene.WAVES || t.scene == Scene.SEA) {
            val p = Path().apply { moveTo(from, h); var x = from; val q = 9 * d; var up = true; lineTo(x, h - 3 * d)
                while (x < w) { quadraticTo(x + q / 2, h - (if (up) 7 else 1) * d, x + q, h - 3 * d + 0f); x += q; up = !up }; lineTo(w, h); close() }
            drawPath(p, ink)
        }
    }

    internal fun DrawScope.cactus(x: Float, y: Float, s: Float, color: Color) {
        val r = s * 0.11f
        fun arm(side: Int, at: Float, up: Float) {
            drawPath(Path().apply { moveTo(x, y - s * at); lineTo(x + side * s * 0.28f, y - s * at); lineTo(x + side * s * 0.28f, y - s * up) }, color,
                style = Stroke(r * 1.35f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
        drawRoundRect(color, Offset(x - r, y - s), Size(2 * r, s * 1.04f), androidx.compose.ui.geometry.CornerRadius(r)); arm(-1, 0.38f, 0.66f); arm(1, 0.5f, 0.8f)
    }
}

/** Puts the theme's landscape behind a whole screen; without one, the two plain colours. [side] is the width of the sidebar. */
@Composable
fun Modifier.scenery(side: Dp = 0.dp): Modifier {
    val t = LocalScenery.current
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    return drawWithCache {
        val px = side.toPx()
        val w = size.width.toInt(); val h = size.height.toInt()
        val img = if (t != null && w > 0 && h > 0) Scenery.screen(t, w, h, this, px) else null
        onDrawBehind {
            if (img != null) drawImage(img, blendMode = BlendMode.Src)
            else { drawRect(cs.surfaceContainer); drawRect(cs.surface, Offset(px, 0f), Size(size.width - px, size.height)) }
        }
    }
}
