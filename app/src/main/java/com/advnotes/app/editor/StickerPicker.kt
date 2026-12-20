package com.advnotes.app.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.advnotes.app.i18n.tr
import com.advnotes.app.ink.Geometry
import com.advnotes.app.ink.Part
import com.advnotes.app.ink.StickerBook
import com.advnotes.app.ink.Stickers
import com.advnotes.app.ink.ToolState
import com.advnotes.app.ui.L
import com.advnotes.app.ui.PanelMenu

internal fun stickerName(key: String): String = Part.entries.firstOrNull { it.name == key }?.label ?: tr("My sticker")

/** A sticker drawn small, from the same lines that go on the page. */
@Composable
internal fun StickerPicture(key: String, size: Dp, tint: Color, turn: Int = 0, flip: Boolean = false) {
    val mine by StickerBook.all.collectAsState()
    val lines = remember(key, mine, turn, flip) { Stickers.make(key, 80f, 0, 1f, turn, flip) }
    Canvas(Modifier.size(size)) {
        if (lines.isEmpty()) return@Canvas
        val b = Geometry.bounds(lines[0]); lines.forEach { b.union(Geometry.bounds(it)) }
        val k = if (key.startsWith(Stickers.MINE)) (this.size.minDimension - 3.dp.toPx()) / maxOf(b.width(), b.height(), 1f) else (this.size.minDimension - 2.dp.toPx()) / 82f
        val ox = this.size.width / 2 - b.centerX() * k; val oy = this.size.height / 2 - b.centerY() * k
        for (s in lines) {
            if (s.count == 1) { drawCircle(tint, 2.6.dp.toPx(), Offset(s.x(0) * k + ox, s.y(0) * k + oy)); continue }
            val p = Path().apply { moveTo(s.x(0) * k + ox, s.y(0) * k + oy); for (i in 1 until s.count) lineTo(s.x(i) * k + ox, s.y(i) * k + oy) }
            drawPath(p, tint, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** One sticker to pick. Holding one of the student's own offers to remove it. */
@Composable
private fun StickerButton(key: String, tool: ToolState, named: Boolean, modifier: Modifier = Modifier, onPick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val on = tool.sticker == key
    var menu by remember { mutableStateOf(false) }
    Column(
        modifier.then(if (named) Modifier.width(84.dp) else Modifier.size(42.dp)).clip(RoundedCornerShape(12.dp)).background(if (on) cs.primaryContainer else Color.Transparent)
            .combinedClickable(onClick = onPick, onLongClick = if (key.startsWith(Stickers.MINE)) ({ menu = true }) else null)
            .semantics { contentDescription = stickerName(key) }.padding(vertical = if (named) 6.dp else 0.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        StickerPicture(key, if (named) 44.dp else 34.dp, if (on) cs.primary else cs.onSurface, tool.stickerTurn, tool.stickerFlip)
        if (named) Text(stickerName(key), Modifier.padding(horizontal = 2.dp), fontSize = 10.sp, lineHeight = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, color = if (on) cs.primary else cs.onSurfaceVariant)
        PanelMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text(tr("Remove")) }, leadingIcon = { Icon(L.Delete, null) }, onClick = { menu = false; StickerBook.remove(key.removePrefix(Stickers.MINE)) })
        }
    }
}

/** All stickers in a row or column of the toolbar, the student's own first. */
@Composable
internal fun StickerStrip(tool: ToolState, onChange: (ToolState) -> Unit) {
    val mine by StickerBook.all.collectAsState()
    (mine.map { Stickers.MINE + it.id } + Part.entries.map { it.name }).forEach { k -> StickerButton(k, tool, named = false, Modifier.keepInView(tool.sticker == k, tool.sticker)) { onChange(tool.copy(sticker = k)) } }
}

/** All stickers with their names. */
@Composable
internal fun StickerGrid(tool: ToolState, onPick: (String) -> Unit) {
    val mine by StickerBook.all.collectAsState()
    Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (mine.isNotEmpty()) {
            Text(tr("My stickers"), style = MaterialTheme.typography.labelLarge)
            FlowRow { mine.forEach { m -> (Stickers.MINE + m.id).let { k -> StickerButton(k, tool, named = true) { onPick(k) } } } }
            Text(tr("Circuit parts"), style = MaterialTheme.typography.labelLarge)
        }
        FlowRow { Part.entries.forEach { p -> StickerButton(p.name, tool, named = true) { onPick(p.name) } } }
    }
}
