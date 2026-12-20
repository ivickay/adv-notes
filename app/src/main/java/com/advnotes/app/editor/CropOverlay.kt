package com.advnotes.app.editor

import com.advnotes.app.model.source
import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.advnotes.app.i18n.tr
import com.advnotes.app.ink.Backgrounds
import com.advnotes.app.ink.InkCanvasView
import com.advnotes.app.model.ImageBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Crops a placed picture: the whole picture is shown, the part outside the crop dimmed; drag the
 * corners or edges to change the crop, or drag inside to move it. Works in page units so it lines up
 * with the page at any zoom.
 */
@Composable
fun CropOverlay(im: ImageBox, notebookId: String, v: InkCanvasView, onDone: (ImageBox) -> Unit, onCancel: () -> Unit) {
    val full = remember(im.id) { im.fullRect() }
    var crop by remember(im.id) { mutableStateOf(RectF(im.x, im.y, im.x + im.w, im.y + im.h)) }
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(im.asset) { bmp = withContext(Dispatchers.IO) { Backgrounds.renderNow(notebookId, im.source) } }
    val d = LocalDensity.current
    val grab = with(d) { 28.dp.toPx() }
    val s = v.viewScale
    fun vx(x: Float) = v.pageToViewX(x)
    fun vy(y: Float) = v.pageToViewY(y)
    val minSide = 24f

    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier.fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .pointerInput(im.id) {
                    // Raw pointer handling (no touch slop), so the edge follows the pen exactly.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val p = down.position
                        val c0 = RectF(crop)
                        val l = kotlin.math.abs(p.x - vx(c0.left)) < grab; val r = kotlin.math.abs(p.x - vx(c0.right)) < grab
                        val t = kotlin.math.abs(p.y - vy(c0.top)) < grab; val b = kotlin.math.abs(p.y - vy(c0.bottom)) < grab
                        val inside = p.x in vx(c0.left)..vx(c0.right) && p.y in vy(c0.top)..vy(c0.bottom)
                        val move = !(l || r || t || b) && inside
                        if (!(l || r || t || b || move)) return@awaitEachGesture
                        down.consume()
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) { ch.consume(); break }
                            ch.consume()
                            val dx = (ch.position.x - p.x) / s; val dy = (ch.position.y - p.y) / s
                            val c = RectF(c0)
                            if (move) {
                                c.offset(dx.coerceIn(full.left - c.left, full.right - c.right), dy.coerceIn(full.top - c.top, full.bottom - c.bottom))
                            } else {
                                if (l) c.left = (c0.left + dx).coerceIn(full.left, c.right - minSide)
                                if (r) c.right = (c0.right + dx).coerceIn(c.left + minSide, full.right)
                                if (t) c.top = (c0.top + dy).coerceIn(full.top, c.bottom - minSide)
                                if (b) c.bottom = (c0.bottom + dy).coerceIn(c.top + minSide, full.bottom)
                            }
                            crop = c
                        }
                    }
                },
        ) {
            val fl = vx(full.left); val ft = vy(full.top)
            val fw = full.width() * s; val fh = full.height() * s
            bmp?.let { drawImage(it.asImageBitmap(), dstOffset = IntOffset(fl.toInt(), ft.toInt()), dstSize = IntSize(fw.toInt(), fh.toInt())) }
            // Dim everything but the crop.
            drawRect(Color.Black.copy(alpha = 0.55f))
            val cl = vx(crop.left); val ct = vy(crop.top); val cw = crop.width() * s; val ch = crop.height() * s
            drawRect(Color.Transparent, Offset(cl, ct), Size(cw, ch), blendMode = BlendMode.Clear)
            bmp?.let {
                // Redraw the kept part at full strength (the clear above punched through to the page).
                val src = IntOffset(((crop.left - full.left) / full.width() * it.width).toInt(), ((crop.top - full.top) / full.height() * it.height).toInt())
                val srcSize = IntSize((crop.width() / full.width() * it.width).toInt().coerceAtLeast(1), (crop.height() / full.height() * it.height).toInt().coerceAtLeast(1))
                drawImage(it.asImageBitmap(), srcOffset = src, srcSize = srcSize, dstOffset = IntOffset(cl.toInt(), ct.toInt()), dstSize = IntSize(cw.toInt(), ch.toInt()))
            }
            val line = 2.dp.toPx()
            drawRect(Color.White, Offset(cl, ct), Size(cw, ch), style = Stroke(line))
            // Rule-of-thirds guides and corner handles.
            for (k in 1..2) {
                drawLine(Color.White.copy(alpha = 0.5f), Offset(cl + cw * k / 3, ct), Offset(cl + cw * k / 3, ct + ch), 1.dp.toPx())
                drawLine(Color.White.copy(alpha = 0.5f), Offset(cl, ct + ch * k / 3), Offset(cl + cw, ct + ch * k / 3), 1.dp.toPx())
            }
            val hl = 18.dp.toPx(); val hw = 4.dp.toPx()
            for ((x, y, sx, sy) in listOf(Quad(cl, ct, 1f, 1f), Quad(cl + cw, ct, -1f, 1f), Quad(cl, ct + ch, 1f, -1f), Quad(cl + cw, ct + ch, -1f, -1f))) {
                drawLine(Color.White, Offset(x, y), Offset(x + sx * hl, y), hw)
                drawLine(Color.White, Offset(x, y), Offset(x, y + sy * hl), hw)
            }
        }
        Surface(Modifier.align(Alignment.BottomCenter).padding(16.dp), shape = RoundedCornerShape(26.dp), tonalElevation = 6.dp, shadowElevation = 6.dp) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ crop = RectF(full) }) { Text(tr("Reset")) }
                TextButton(onCancel) { Text(tr("Cancel")) }
                Button({
                    val c = crop
                    val f = listOf((c.left - full.left) / full.width(), (c.top - full.top) / full.height(),
                        (c.right - full.left) / full.width(), (c.bottom - full.top) / full.height()).map { it.coerceIn(0f, 1f) }
                    val whole = f[0] < 0.002f && f[1] < 0.002f && f[2] > 0.998f && f[3] > 0.998f
                    onDone(im.copy(x = c.left, y = c.top, w = c.width(), h = c.height(), crop = if (whole) null else f))
                }) { Text(tr("Done")) }
            }
        }
    }
}

private data class Quad(val a: Float, val b: Float, val c: Float, val d: Float)
