package com.advnotes.app.editor

import androidx.compose.ui.graphics.graphicsLayer
import com.advnotes.app.ui.L
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.vector.path
import androidx.compose.material3.AlertDialog
import com.advnotes.app.ui.PanelMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.data.AppJson
import com.advnotes.app.i18n.tr
import com.advnotes.app.ink.Tool
import com.advnotes.app.ink.ToolState
import com.advnotes.app.model.newId
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlin.math.roundToInt

/** Everything that can sit on the toolbar (and be saved to My tools), in its original order. */
enum class BarItem(private val en: String, val icon: ImageVector, val tool: Tool? = null) {
    UNDO("Undo", L.Undo),
    REDO("Redo", L.Redo),
    PEN("Pen", L.Draw, Tool.PEN),
    HIGHLIGHTER("Highlighter", L.BorderColor, Tool.HIGHLIGHTER),
    ERASER("Eraser", L.Eraser, Tool.ERASER),
    LASSO("Lasso", L.Gesture, Tool.LASSO),
    AI_LASSO("AI lasso", L.AutoAwesome, Tool.AI_LASSO),
    LINE("Line", L.HorizontalRule, Tool.LINE),
    SHAPE("Shapes", L.Category, Tool.SHAPE),
    TEXT("Text", L.TextFields, Tool.TEXT),
    STICKER("Stickers", L.Sticker, Tool.STICKER),
    IMAGE("Insert image", L.AddPhotoAlternate),
    RECORD("Record class audio", L.Mic);

    /** Shown to the user, in the app language. */
    val label: String get() = tr(en)
    /** Always at the start of the bar, where it never scrolls away. */
    val pinned get() = this == UNDO || this == REDO
}

data class BarSlot(val item: BarItem, val shown: Boolean = true)

/** The user's toolbar: order and visibility, stored as "PEN,-LINE,…" (a minus hides the item). */
object ToolbarLayout {
    fun parse(s: String): List<BarSlot> {
        val known = s.split(',').mapNotNull { k ->
            val item = BarItem.entries.firstOrNull { it.name == k.trim().removePrefix("-") } ?: return@mapNotNull null
            BarSlot(item, !k.trim().startsWith("-"))
        }.distinctBy { it.item }
        // Items added by an update appear at the end instead of staying invisible.
        return known + BarItem.entries.filter { e -> known.none { it.item == e } }.map { BarSlot(it) }
    }

    fun write(slots: List<BarSlot>): String = slots.joinToString(",") { (if (it.shown) "" else "-") + it.item.name }

    fun <T> moved(list: List<T>, from: Int, to: Int): List<T> =
        if (from !in list.indices || to !in list.indices) list else list.toMutableList().apply { add(to, removeAt(from)) }
}

/** One entry of My tools: any toolbar item; for tools, [state] holds the colour, size and shape it was saved with. */
@Serializable
data class SavedTool(val item: String, val state: ToolState? = null, val id: String = newId()) {
    val bar: BarItem? get() = BarItem.entries.firstOrNull { it.name == item }
}

object SavedTools {
    /** A few pens to start with. */
    val START = listOf(0xFF1A1A1A.toInt(), 0xFFD62828.toInt(), 0xFF1F3FBF.toInt()).mapIndexed { i, c ->
        SavedTool(BarItem.PEN.name, ToolState(tool = Tool.PEN, penColor = c), "start$i")
    }

    fun parse(s: String?): List<SavedTool> = if (s == null) START else
        runCatching { AppJson.decodeFromString(ListSerializer(SavedTool.serializer()), s) }.getOrDefault(START).filter { it.bar != null }

    fun write(l: List<SavedTool>): String = AppJson.encodeToString(ListSerializer(SavedTool.serializer()), l)

    /** [now] with the saved tool picked up: only what belongs to that tool changes. */
    fun apply(now: ToolState, saved: ToolState): ToolState = when (saved.tool) {
        Tool.PEN, Tool.LINE, Tool.TEXT -> now.copy(tool = saved.tool, penColor = saved.penColor, penWidth = saved.penWidth)
        Tool.SHAPE -> now.copy(tool = saved.tool, penColor = saved.penColor, penWidth = saved.penWidth, shape = saved.shape)
        Tool.HIGHLIGHTER -> now.copy(tool = saved.tool, hlColor = saved.hlColor, hlWidth = saved.hlWidth, hlStraight = saved.hlStraight)
        Tool.ERASER -> now.copy(tool = saved.tool, eraserMode = saved.eraserMode, eraserSize = saved.eraserSize)
        Tool.STICKER -> now.copy(tool = saved.tool, sticker = saved.sticker, stickerTurn = saved.stickerTurn, stickerFlip = saved.stickerFlip)
        Tool.LASSO, Tool.AI_LASSO -> now.copy(tool = saved.tool, lassoRect = saved.lassoRect)
    }

    fun inUse(now: ToolState, saved: SavedTool): Boolean = saved.state != null && saved.state.tool == now.tool && apply(now, saved.state) == now
}

private fun updateSaved(block: (List<SavedTool>) -> List<SavedTool>) =
    AdvNotesApp.instance.settings.update { it.copy(savedTools = SavedTools.write(block(SavedTools.parse(it.savedTools)))) }

// ---- scrolling hints ----------------------------------------------------------------------

/** Small arrows at the ends of a bar that has more tools than fit; they disappear at either end. */
@Composable
internal fun BoxScope.MoreHints(scroll: ScrollState, vertical: Boolean) {
    @Composable fun hint(icon: ImageVector, align: Alignment) = Box(
        Modifier.align(align).padding(2.dp).size(16.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
    if (scroll.canScrollBackward) hint(if (vertical) L.KeyboardArrowUp else L.KeyboardArrowLeft, if (vertical) Alignment.TopCenter else Alignment.CenterStart)
    if (scroll.canScrollForward) hint(if (vertical) L.KeyboardArrowDown else L.KeyboardArrowRight, if (vertical) Alignment.BottomCenter else Alignment.CenterEnd)
}

// ---- My tools ------------------------------------------------------------------------------

/**
 * A saved pen: the same line icon as in the toolbar, over a short stroke in the pen's own colour and about its
 * thickness, so two pens that differ only in width still look different.
 */
@Composable
private fun PenPicture(color: Int, width: Float, highlighter: Boolean) {
    val c = Color(color)
    val cs = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(if (highlighter) BarItem.HIGHLIGHTER.icon else BarItem.PEN.icon, null, Modifier.size(20.dp), tint = cs.onSurface)
        Canvas(Modifier.padding(top = 3.dp).size(20.dp, 7.dp)) {
            val t = (if (highlighter) 3.5f + width / 8f else 1.6f + width * 0.55f).coerceIn(1.6f, 6.5f).dp.toPx()
            val y = size.height / 2
            // A thin edge keeps a dark ink visible on a dark bar, and a light one on a light bar.
            drawLine(cs.onSurface.copy(alpha = 0.3f), Offset(t / 2, y), Offset(size.width - t / 2, y), t + 1.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(c, Offset(t / 2, y), Offset(size.width - t / 2, y), t, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}

private fun sizeLabel(s: ToolState): String = when (s.tool) {
    Tool.HIGHLIGHTER -> "${s.hlWidth.roundToInt()}"
    Tool.ERASER -> "${s.eraserSize.roundToInt()}"
    Tool.LASSO, Tool.AI_LASSO, Tool.STICKER -> ""
    else -> "%.1f".format(java.util.Locale.ROOT, s.penWidth)
}

/** What a saved tool looks like, in the strip and in the list that arranges them. */
@Composable
private fun SavedToolPicture(t: SavedTool, mirror: Boolean = false) {
    val bar = t.bar ?: return
    val s = t.state
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        when {
            s != null && s.tool == Tool.PEN -> PenPicture(s.penColor, s.penWidth, highlighter = false)
            s != null && s.tool == Tool.HIGHLIGHTER -> PenPicture(s.hlColor, s.hlWidth, highlighter = true)
            s != null && s.tool == Tool.STICKER -> StickerPicture(s.sticker, 34.dp, MaterialTheme.colorScheme.onSurface, s.stickerTurn, s.stickerFlip)
            else -> Icon(bar.icon, null, Modifier.size(22.dp),
                tint = if (s != null && s.tool in listOf(Tool.LINE, Tool.SHAPE, Tool.TEXT)) Color(s.penColor) else MaterialTheme.colorScheme.onSurface)
        }
        val label = s?.takeIf { it.tool != Tool.PEN && it.tool != Tool.HIGHLIGHTER }?.let(::sizeLabel).orEmpty()
        if (label.isNotEmpty()) Text(label, fontSize = 9.sp, lineHeight = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun savedName(t: SavedTool): String = listOfNotNull(t.state?.takeIf { it.tool == Tool.STICKER }?.let { stickerName(it.sticker) } ?: t.bar?.label, t.state?.let(::sizeLabel)?.ifEmpty { null }).joinToString(" ")

/**
 * The small floating box of saved tools. Its first button folds it and, dragged, moves it along any edge of
 * the page; it is only as long as what it holds. Tap a tool to pick it up, hold it to change or remove it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MyToolsStrip(
    saved: List<SavedTool>,
    tool: ToolState,
    aiOn: Boolean,
    folded: Boolean,
    /** The edge it sits on; null while it is carried. */
    edge: Dock?,
    vertical: Boolean,
    maxLength: androidx.compose.ui.unit.Dp,
    onTool: (ToolState) -> Unit,
    onAction: (BarItem) -> Unit,
    onFold: (Boolean) -> Unit,
    /** Goes on the first button: dragging it moves the box. */
    mover: Modifier,
) {
    // Grown out of the edge: only the corners towards the page are round.
    val r = 16.dp; val o = 0.dp
    val shape = when (edge) {
        Dock.LEFT -> RoundedCornerShape(o, r, r, o); Dock.RIGHT -> RoundedCornerShape(r, o, o, r)
        Dock.TOP -> RoundedCornerShape(o, o, r, r); Dock.BOTTOM -> RoundedCornerShape(r, r, o, o); null -> RoundedCornerShape(r)
    }
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 6.dp, tonalElevation = 0.dp) {
        val scroll = rememberScrollState()
        val head: @Composable () -> Unit = {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).then(mover).combinedClickable(onClick = { onFold(!folded) })
                    .semantics { contentDescription = if (folded) tr("Open My tools") else tr("Fold My tools away") },
                contentAlignment = Alignment.Center,
            ) { Icon(MyToolsIcon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        val entries: @Composable () -> Unit = {
            saved.forEachIndexed { i, t ->
                if (t.state?.tool == Tool.AI_LASSO && !aiOn) return@forEachIndexed
                key(t.id) { SavedToolButton(t, i, saved.size, tool, edge == Dock.RIGHT, onTool, onAction) }
            }
        }
        val add: @Composable () -> Unit = { AddToMyTools(tool, aiOn) { IconButton(onClick = it, Modifier.size(38.dp)) { Icon(L.Add, tr("Add to My tools"), Modifier.size(20.dp)) } } }
        if (vertical) Column(Modifier.width(46.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            head()
            if (!folded) {
                Box {
                    Column(Modifier.heightIn(max = maxLength).verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) { entries() }
                    MoreHints(scroll, vertical = true)
                }
                add()
            }
        } else Row(Modifier.height(46.dp), verticalAlignment = Alignment.CenterVertically) {
            head()
            if (!folded) {
                Box {
                    Row(Modifier.widthIn(max = maxLength).horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) { entries() }
                    MoreHints(scroll, vertical = false)
                }
                add()
            }
        }
    }
}

/** Two pens pointing opposite ways. */
private val MyToolsIcon: ImageVector by lazy {
    fun androidx.compose.ui.graphics.vector.PathBuilder.pen(y: Float, right: Boolean) {
        fun x(v: Float) = if (right) v else 24f - v
        moveTo(x(3f), y - 2.6f); lineTo(x(15.5f), y - 2.6f); lineTo(x(21f), y); lineTo(x(15.5f), y + 2.6f); lineTo(x(3f), y + 2.6f); close()
        moveTo(x(15.5f), y - 2.6f); lineTo(x(15.5f), y + 2.6f)
    }
    ImageVector.Builder("MyTools", 24.dp, 24.dp, 24f, 24f).path(
        stroke = androidx.compose.ui.graphics.SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
    ) { pen(7.5f, true); pen(16.5f, false) }.build()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SavedToolButton(t: SavedTool, i: Int, count: Int, tool: ToolState, mirror: Boolean, onTool: (ToolState) -> Unit, onAction: (BarItem) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val on = SavedTools.inUse(tool, t)
    Box(
        Modifier.padding(1.dp).size(44.dp, 40.dp).clip(RoundedCornerShape(11.dp))
            .background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .combinedClickable(
                onClick = { if (t.state != null) onTool(SavedTools.apply(tool, t.state)) else t.bar?.let(onAction) },
                onLongClick = { menu = true },
            )
            .semantics { contentDescription = tr("My tools: {0}", savedName(t)) },
        contentAlignment = Alignment.Center,
    ) {
        SavedToolPicture(t, mirror)
        PanelMenu(menu, { menu = false }) {
            val st = t.state
            if (st != null && st.tool == tool.tool && !on) DropdownMenuItem(
                text = { Text(tr("Change to the colour and size in use now")) },
                onClick = { menu = false; updateSaved { l -> l.map { if (it.id == t.id) it.copy(state = tool) else it } } })
            if (i > 0) DropdownMenuItem(text = { Text(tr("Move towards the start")) }, onClick = { menu = false; updateSaved { ToolbarLayout.moved(it, i, i - 1) } })
            if (i < count - 1) DropdownMenuItem(text = { Text(tr("Move towards the end")) }, onClick = { menu = false; updateSaved { ToolbarLayout.moved(it, i, i + 1) } })
            DropdownMenuItem(text = { Text(tr("Remove")) }, leadingIcon = { Icon(L.Delete, null) },
                onClick = { menu = false; updateSaved { l -> l.filter { it.id != t.id } } })
        }
    }
}

/** A button ([anchor]) whose menu saves the tool in use, or anything else from the toolbar. */
@Composable
private fun AddToMyTools(tool: ToolState, aiOn: Boolean, anchor: @Composable (onClick: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        anchor { open = true }
        PanelMenu(open, { open = false }) {
            val current = BarItem.entries.first { it.tool == tool.tool }
            fun add(b: BarItem) { open = false; updateSaved { it + SavedTool(b.name, if (b.tool != null) tool.copy(tool = b.tool) else null) } }
            DropdownMenuItem(
                text = { Text(tr("Save what I'm using now")) },
                leadingIcon = { Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) { SavedToolPicture(SavedTool(current.name, tool, "now")) } },
                onClick = { add(current) },
            )
            HorizontalDivider()
            BarItem.entries.filter { it != current && (aiOn || it != BarItem.AI_LASSO) }.forEach { b ->
                DropdownMenuItem(text = { Text(b.label) }, leadingIcon = { Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) { Icon(b.icon, null) } }, onClick = { add(b) })
            }
        }
    }
}

// ---- arranging -----------------------------------------------------------------------------

private val ROW = 52.dp

/** Rows of equal height that can be dragged into a new order by the handle passed to [row]. */
@Composable
private fun <T> ReorderList(items: List<T>, id: (T) -> Any, onMove: (Int, Int) -> Unit, row: @Composable (T, Modifier) -> Unit) {
    val rowPx = with(LocalDensity.current) { ROW.toPx() }
    val now by rememberUpdatedState(items)
    val move by rememberUpdatedState(onMove)
    var held by remember { mutableStateOf<Any?>(null) }
    var dy by remember { mutableFloatStateOf(0f) }
    Column {
        items.forEach { t ->
            val k = id(t)
            key(k) {
                val handle = Modifier.pointerInput(k) {
                    detectVerticalDragGestures(
                        onDragStart = { held = k; dy = 0f }, onDragEnd = { held = null; dy = 0f }, onDragCancel = { held = null; dy = 0f },
                    ) { change, d ->
                        change.consume()
                        dy += d
                        val i = now.indexOfFirst { id(it) == k }
                        if (dy > rowPx / 2 && i in 0 until now.size - 1) { dy -= rowPx; move(i, i + 1) }
                        else if (dy < -rowPx / 2 && i > 0) { dy += rowPx; move(i, i - 1) }
                    }
                }
                Box(
                    Modifier.offset { IntOffset(0, if (held == k) dy.roundToInt() else 0) }.fillMaxWidth().height(ROW)
                        .background(if (held == k) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.CenterStart,
                ) { row(t, handle) }
            }
        }
    }
}

/** The gear on the toolbar: what it shows and in which order, and the same for My tools. */
@Composable
internal fun CustomiseDialog(tool: ToolState, onDismiss: () -> Unit) {
    val app = AdvNotesApp.instance
    val s by app.settings.state.collectAsState()
    var part by remember { mutableStateOf(0) }
    val mine = part == 1
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Customise tools")) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(part == 0, { part = 0 }, label = { Text(tr("Toolbar")) })
                    FilterChip(part == 1, { part = 1 }, label = { Text(tr("My tools")) })
                    FilterChip(part == 2, { part = 2 }, label = { Text(tr("Theme")) })
                }
                if (part == 2) { Spacer(Modifier.height(12.dp)); com.advnotes.app.ui.ThemePicker(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())); return@Column }
                Text(tr("Drag the dots to change the order."), Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    @Composable fun Handle(m: Modifier, what: String) = Box(m.size(44.dp), contentAlignment = Alignment.Center) {
                        Icon(L.DragIndicator, tr("Move {0}", what), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!mine) {
                        val slots = ToolbarLayout.parse(s.toolbarItems).filter { !it.item.pinned }
                        fun save(l: List<BarSlot>) = app.settings.update { it.copy(toolbarItems = ToolbarLayout.write(l)) }
                        ReorderList(slots, { it.item }, { a, b -> save(ToolbarLayout.moved(ToolbarLayout.parse(app.settings.state.value.toolbarItems).filter { !it.item.pinned }, a, b)) }) { slot, handle ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Handle(handle, slot.item.label)
                                Icon(slot.item.icon, null); Spacer(Modifier.width(14.dp))
                                Text(slot.item.label, Modifier.weight(1f))
                                Switch(slot.shown, { on -> save(slots.map { if (it.item == slot.item) it.copy(shown = on) else it }) },
                                    Modifier.semantics { contentDescription = tr("Show {0}", slot.item.label) })
                            }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("Show My tools on the page"), Modifier.weight(1f))
                            Switch(s.showMyTools, { on -> app.settings.update { it.copy(showMyTools = on) } })
                        }
                        val saved = SavedTools.parse(s.savedTools)
                        ReorderList(saved, { it.id }, { a, b -> updateSaved { ToolbarLayout.moved(it, a, b) } }) { t, handle ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Handle(handle, savedName(t))
                                Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) { SavedToolPicture(t) }
                                Spacer(Modifier.width(10.dp))
                                Text(t.bar?.label.orEmpty(), Modifier.weight(1f))
                                IconButton({ updateSaved { l -> l.filter { it.id != t.id } } }) { Icon(L.Delete, tr("Remove")) }
                            }
                        }
                        AddToMyTools(tool, s.aiEnabled) { open -> TextButton(open) { Icon(L.Add, null); Spacer(Modifier.width(8.dp)); Text(tr("Add a tool")) } }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("Done")) } },
        dismissButton = { if (part == 0) TextButton({ app.settings.update { it.copy(toolbarItems = "") } }) { Text(tr("Reset")) } },
    )
}
