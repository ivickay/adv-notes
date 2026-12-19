package com.advnotes.app.editor

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.i18n.tr
import com.advnotes.app.ink.InkCanvasView
import com.advnotes.app.model.PAGE_WIDTH
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** What the workspace needs from a notebook on screen. */
class PaneHandle(val vm: EditorViewModel, val canvases: Array<InkCanvasView?>) {
    var pickImage: () -> Unit = {}
    var record: () -> Unit = {}
    var showPages by mutableStateOf(false)

    /** The page view at (x, y) in window px. */
    fun canvasAt(x: Float, y: Float): InkCanvasView? = canvases.firstOrNull { v ->
        if (v == null || !v.isAttachedToWindow) return@firstOrNull false
        val l = IntArray(2).also(v::getLocationInWindow)
        x >= l[0] && y >= l[1] && x < l[0] + v.width && y < l[1] + v.height
    }
}

/** Space the floating bars take on each side of a pane, in px. */
data class PaneInsets(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f)

/** The open notebooks (tabs) and which one or two of them are on screen. */
class Workspace(context: android.content.Context) {
    private val prefs = context.getSharedPreferences("workspace", android.content.Context.MODE_PRIVATE)
    val tabs = mutableStateListOf<String>().apply { addAll(prefs.getString("tabs", null).orEmpty().split(',').filter { it.isNotBlank() }) }
    var first by mutableStateOf<String?>(null); private set
    /** The other half of a split view, right of or below [first]. */
    var second by mutableStateOf<String?>(null); private set
    /** True when the two halves are one above the other. */
    var stacked by mutableStateOf(false); private set
    var fraction by mutableFloatStateOf(0.5f)
    /** Which half the toolbar works on: 0 or 1. */
    var focus by mutableStateOf(0); private set
    val focused: String? get() = if (focus == 1 && second != null) second else first
    val panes = mutableStateMapOf<String, PaneHandle>()

    private fun keep() = prefs.edit().putString("tabs", tabs.joinToString(",")).apply()

    /** Opens a notebook in a tab and shows it. */
    fun open(id: String) { if (id !in tabs) { tabs.add(id); keep() }; show(id) }

    /** Shows a tab: a half that already shows it gets the focus, otherwise it replaces the focused half. */
    fun show(id: String) {
        when {
            id == first -> focus = 0
            id == second -> focus = 1
            focus == 1 && second != null -> second = id
            else -> { first = id; focus = 0 }
        }
    }

    fun focusOn(id: String) { if (id == first) focus = 0 else if (id == second) focus = 1 }

    /** Closes a tab. Returns false when none is left. */
    fun close(id: String): Boolean {
        val i = tabs.indexOf(id)
        tabs.remove(id); keep()
        when (id) {
            second -> { second = null; focus = 0 }
            first -> if (second != null) { first = second; second = null; focus = 0 }
                else first = tabs.getOrNull(i.coerceAtMost(tabs.size - 1))
        }
        return first != null
    }

    /** A tab dropped on one side of the page: it takes that half, what was being worked on takes the other. */
    fun split(id: String, side: Dock) {
        val other = focused?.takeIf { it != id } ?: listOf(first, second).firstOrNull { it != null && it != id } ?: tabs.lastOrNull { it != id } ?: return
        stacked = side == Dock.TOP || side == Dock.BOTTOM
        val leads = side == Dock.LEFT || side == Dock.TOP
        first = if (leads) id else other; second = if (leads) other else id
        focus = if (leads) 0 else 1
        fraction = 0.5f
    }

    /** Back to one notebook, [keep] or the focused one. */
    fun unsplit(keep: String? = focused) { first = keep ?: first; second = null; focus = 0 }

    /** Forgets tabs of notebooks that were deleted meanwhile. */
    fun prune(valid: Set<String>) { if (tabs.any { it !in valid }) tabs.filter { it !in valid }.forEach { close(it) } }

    // ---- dragging a tab ----
    var draggedTab by mutableStateOf<String?>(null)
    var tabPos by mutableStateOf(Offset.Zero)

    // ---- dragging a selection to the other half ----
    class Drag(val source: String, val ghost: ImageBitmap, val width: Float, val height: Float, val grab: Offset, val area: RectF, val picture: Pair<Bitmap, RectF>?)
    var drag by mutableStateOf<Drag?>(null); private set
    var dragPos by mutableStateOf(Offset.Zero); private set

    private fun windowPoint(v: InkCanvasView, x: Float, y: Float): Offset {
        val l = IntArray(2).also(v::getLocationInWindow)
        return Offset(l[0] + x, l[1] + y)
    }

    fun dragSelection(source: String, v: InkCanvasView, x: Float, y: Float) {
        if (second == null) return
        if (drag == null) {
            val outside = x < 0 || y < 0 || x > v.width || y > v.height
            // Print on an imported page can't move on its page, so its copy shows right away.
            if (!outside && !(v.takesPicture && v.selectedCount == 0)) return
            val picture = if (v.takesPicture) v.areaPicture() else null
            val area = picture?.second ?: v.selectionBoundsPage() ?: return
            val bmp = picture?.first ?: v.selectionBitmap(900) ?: return
            val s = v.viewScale
            drag = Drag(source, bmp.asImageBitmap(), area.width() * s, area.height() * s, Offset((v.grabX - area.left) * s, (v.grabY - area.top) * s), area, picture)
        }
        dragPos = windowPoint(v, x, y)
    }

    fun cancelDrag() { drag = null }

    /** Lets go of a dragged selection. True when it landed on the other half, where it is copied to. */
    fun dropSelection(v: InkCanvasView, x: Float, y: Float, scope: kotlinx.coroutines.CoroutineScope): Boolean {
        val d = drag ?: return false
        drag = null
        val from = panes[d.source] ?: return false
        val p = windowPoint(v, x, y)
        val (id, to) = panes.entries.firstOrNull { it.key != d.source && it.value.canvasAt(p.x, p.y) != null }?.toPair() ?: return false
        val canvas = to.canvasAt(p.x, p.y) ?: return false
        val items = if (d.picture == null) v.selectionClip() ?: return false else null
        val grabX = v.grabX - d.area.left; val grabY = v.grabY - d.area.top
        v.clearSelection()
        scope.launch {
            val clip = items ?: from.vm.pictureClip(d.picture!!) ?: return@launch
            val l = IntArray(2).also(canvas::getLocationInWindow)
            canvas.activateAt(p.y - l[1])
            val at = canvas.viewToPage(p.x - l[0], p.y - l[1])
            val page = to.vm.currentPage ?: return@launch
            val left = (at.x - grabX).coerceIn(0f, (PAGE_WIDTH - d.area.width()).coerceAtLeast(0f))
            val top = (at.y - grabY).coerceAtLeast(0f)
            canvas.pendingSelect = to.vm.paste(clip, page.id, left - d.area.left, top - d.area.top)
            focusOn(id)
        }
        return true
    }
}

/** The editor with its notebook tabs on top; one notebook, or two side by side or one above the other. */
@Composable
fun WorkspaceScreen(openId: String, onLibrary: () -> Unit, onSettings: () -> Unit) {
    val app = AdvNotesApp.instance
    val ws = app.workspace
    var started by rememberSaveable { mutableStateOf(false) }
    val notebooks by app.repo.summaries.collectAsState()
    LaunchedEffect(Unit) {
        if (!started || ws.first == null) {
            val known = app.repo.summaries.value.filter { it.trashedAt == null }.map { it.id }.toSet()
            if (known.isNotEmpty()) ws.prune(known + openId)
            if (ws.second != null && openId != ws.first && openId != ws.second) ws.unsplit()
            ws.open(openId); started = true
        }
    }
    if (!started || ws.first == null) return
    val settings by app.settings.state.collectAsState()
    val first = ws.first ?: return
    val second = ws.second
    val split = second != null
    val density = LocalDensity.current

    // Keep the screen on while a notebook is open.
    val hostView = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(hostView) {
        hostView.keepScreenOn = true
        onDispose { hostView.keepScreenOn = false; ws.cancelDrag(); ws.draggedTab = null }
    }

    var area by remember { mutableStateOf(Rect.Zero) }   // where the notebooks are, in window px
    var bar by remember { mutableStateOf(Offset.Zero) }  // size of the shared toolbar while split
    val dock = runCatching { Dock.valueOf(settings.toolbarDock) }.getOrDefault(Dock.TOP)
    val handle = ws.panes[ws.focused]
    val panel = handle?.vm?.panel?.collectAsState()?.value
    // My tools float on the left, or on the right when something else is there.
    val stripRight = dock == Dock.LEFT || (!split && (handle?.showPages == true || (panel?.visible == true && settings.panelSide == "LEFT")))
    val stripW = if (settings.showMyTools && !settings.myToolsFolded) with(density) { 62.dp.toPx() } else 0f
    fun insets(isFirst: Boolean): PaneInsets {
        val left = isFirst || ws.stacked; val right = !isFirst || ws.stacked || !split
        val top = isFirst || !ws.stacked; val bottom = !isFirst || !ws.stacked || !split
        fun side(on: Boolean, d: Dock, size: Float) = if (split && on && dock == d) size else 0f
        return PaneInsets(
            left = side(left, Dock.LEFT, bar.x) + if (left && !stripRight) stripW else 0f,
            top = side(top, Dock.TOP, bar.y),
            right = side(right, Dock.RIGHT, bar.x) + if (right && stripRight) stripW else 0f,
            bottom = side(bottom, Dock.BOTTOM, bar.y),
        )
    }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxSize().then(if (ws.tabs.size > 1) Modifier.windowInsetsPadding(WindowInsets.statusBars) else Modifier)) {
            if (ws.tabs.size > 1) TabStrip(ws, notebooks.associate { it.id to it.title }, area,
                others = notebooks.filter { it.trashedAt == null && it.id !in ws.tabs }.map { it.id to it.title },
                onLibrary = { ws.panes.values.forEach { it.vm.onLeave() }; onLibrary() },
                onClose = { id -> ws.panes[id]?.vm?.onLeave(); if (!ws.close(id)) onLibrary() })
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds().onGloballyPositioned { area = it.boundsInWindow() }) {
                val areaH = maxHeight
                val shown = listOfNotNull(first, second)
                val stacked = ws.stacked; val fraction = ws.fraction
                Layout(content = {
                    shown.forEachIndexed { i, id ->
                        key(id) {
                            val isFocused = split && ws.focused == id
                            Box(
                                Modifier.layoutId(i).clipToBounds()
                                    .pointerInput(id) {
                                        awaitPointerEventScope {
                                            while (true) if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.changedToDown() }) ws.focusOn(id)
                                        }
                                    },
                            ) {
                                EditorScreen(id, onBack = { ws.panes.values.forEach { it.vm.onLeave() }; onLibrary() }, onSettings = onSettings,
                                    onOpenNotebook = { to -> ws.open(to); ws.panes[to]?.vm?.open(to) }, ws = ws, split = split, insets = insets(i == 0))
                                if (isFocused) Box(Modifier.fillMaxSize().border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)))
                            }
                        }
                    }
                    if (split) SplitHandle(Modifier.layoutId("handle"), stacked, area, onFraction = { ws.fraction = it }, onClose = { firstGoes -> ws.unsplit(if (firstGoes) second else first) })
                }) { measurables, c ->
                    val w = c.maxWidth; val h = c.maxHeight
                    val gap = if (split) 12.dp.roundToPx() else 0
                    val a = if (!split) (if (stacked) h else w) else (((if (stacked) h else w) - gap) * fraction).roundToInt()
                    val b = (if (stacked) h else w) - gap - a
                    fun size(len: Int) = if (!split) Constraints.fixed(w, h) else if (stacked) Constraints.fixed(w, len) else Constraints.fixed(len, h)
                    val p0 = measurables.first { it.layoutId == 0 }.measure(size(a))
                    val p1 = measurables.firstOrNull { it.layoutId == 1 }?.measure(size(b.coerceAtLeast(0)))
                    val hd = measurables.firstOrNull { it.layoutId == "handle" }?.measure(size(gap))
                    layout(w, h) {
                        p0.place(0, 0)
                        if (stacked) { p1?.place(0, a + gap); hd?.place(0, a) } else { p1?.place(a + gap, 0); hd?.place(a, 0) }
                    }
                }

                // One toolbar for both halves; it works on the one touched last.
                if (split && handle != null) SharedToolBar(handle, dock, area, settings.aiEnabled, Modifier.align(
                    when (dock) { Dock.TOP -> Alignment.TopCenter; Dock.BOTTOM -> Alignment.BottomCenter; Dock.LEFT -> Alignment.CenterStart; Dock.RIGHT -> Alignment.CenterEnd }
                )) { bar = it }

                if (settings.showMyTools && handle != null) {
                    val tool by handle.vm.tool.collectAsState()
                    Box(Modifier.align(if (stripRight) Alignment.BottomEnd else Alignment.BottomStart).padding(start = 5.dp, end = 5.dp, bottom = if (dock == Dock.BOTTOM) 92.dp else 28.dp)) {
                        MyToolsStrip(
                            remember(settings.savedTools) { SavedTools.parse(settings.savedTools) }, tool, settings.aiEnabled, settings.myToolsFolded, areaH * 0.5f,
                            onTool = handle.vm::setTool,
                            onAction = { b ->
                                when (b) {
                                    BarItem.UNDO -> handle.vm.undo(); BarItem.REDO -> handle.vm.redo()
                                    BarItem.IMAGE -> handle.pickImage(); BarItem.RECORD -> handle.record()
                                    else -> b.tool?.let { handle.vm.setTool(tool.copy(tool = it)) }
                                }
                            },
                            onCollapse = { f -> app.settings.update { it.copy(myToolsFolded = f) } },
                        )
                    }
                }

                // Where a dragged tab would go
                ws.draggedTab?.let { id ->
                    val side = dropSide(ws.tabPos, area)
                    if (side != null) {
                        val half = when (side) {
                            Dock.LEFT -> Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(0.5f)
                            Dock.RIGHT -> Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(0.5f)
                            Dock.TOP -> Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight(0.5f)
                            Dock.BOTTOM -> Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.5f)
                        }
                        Box(half.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)))
                    }
                    Surface(
                        Modifier.offset { IntOffset((ws.tabPos.x - area.left).roundToInt() - 110.dp.roundToPx(), (ws.tabPos.y - area.top).roundToInt() - 20.dp.roundToPx()) }.width(220.dp).alpha(0.9f),
                        shape = RoundedCornerShape(12.dp), shadowElevation = 8.dp, color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) { Text(notebooks.firstOrNull { it.id == id }?.title.orEmpty(), Modifier.padding(12.dp, 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }

                // A selection on its way to the other half
                ws.drag?.let { d ->
                    Image(d.ghost, null, Modifier
                        .offset { IntOffset((ws.dragPos.x - area.left - d.grab.x).roundToInt(), (ws.dragPos.y - area.top - d.grab.y).roundToInt()) }
                        .size(with(density) { d.width.toDp() }, with(density) { d.height.toDp() }).alpha(0.75f).border(1.dp, MaterialTheme.colorScheme.primary))
                }
            }
        }
    }
}

/** The side of [area] nearest to [p], or null outside it (still over the tabs). */
internal fun dropSide(p: Offset, area: Rect): Dock? {
    if (!area.contains(p) || area.width <= 0f || area.height <= 0f) return null
    val x = (p.x - area.left) / area.width; val y = (p.y - area.top) / area.height
    return listOf(Dock.LEFT to x, Dock.RIGHT to 1 - x, Dock.TOP to y, Dock.BOTTOM to 1 - y).minBy { it.second }.first
}

@Composable
private fun TabStrip(ws: Workspace, titles: Map<String, String>, area: Rect, others: List<Pair<String, String>>, onLibrary: () -> Unit, onClose: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onLibrary) { Icon(Icons.Default.Home, tr("All notebooks")) }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            ws.tabs.toList().forEach { id ->
                key(id) {
                    val title = titles[id].orEmpty()
                    val on = id == ws.focused; val visible = on || id == ws.first || id == ws.second
                    var at by remember { mutableStateOf<LayoutCoordinates?>(null) }
                    val now by androidx.compose.runtime.rememberUpdatedState(area)
                    Row(
                        Modifier.widthIn(min = 120.dp, max = 250.dp).clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                            .background(if (on) MaterialTheme.colorScheme.surface else if (visible) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerHigh)
                            .onGloballyPositioned { at = it }
                            // Pulling a tab down onto the page opens it beside the current one; sideways scrolls the tabs.
                            .pointerInput(id) {
                                detectVerticalDragGestures(
                                    onDragStart = { o -> at?.let { ws.tabPos = it.localToWindow(o); ws.draggedTab = id } },
                                    onDragCancel = { ws.draggedTab = null },
                                    onDragEnd = { dropSide(ws.tabPos, now)?.let { ws.split(id, it) }; ws.draggedTab = null },
                                ) { change, _ -> change.consume(); at?.let { ws.tabPos = it.localToWindow(change.position) } }
                            }
                            .clickable { ws.show(id) }
                            .semantics { contentDescription = tr("Tab: {0}", title) }
                            .padding(start = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge,
                            color = if (visible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton({ onClose(id) }, Modifier.size(38.dp)) { Icon(Icons.Default.Close, tr("Close {0}", title), Modifier.size(16.dp)) }
                    }
                }
            }
            if (others.isNotEmpty()) Box {
                var open by remember { mutableStateOf(false) }
                IconButton({ open = true }) { Icon(Icons.Default.Add, tr("Open another notebook")) }
                DropdownMenu(open, { open = false }) {
                    others.take(40).forEach { (id, title) -> DropdownMenuItem(text = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = { open = false; ws.open(id) }) }
                }
            }
        }
        if (ws.second != null) IconButton({ ws.unsplit() }) { Icon(Icons.Default.Fullscreen, tr("Close split view")) }
    }
}

/** The line between the halves: drag to resize; dragged almost to an edge it closes that half. */
@Composable
private fun SplitHandle(modifier: Modifier, stacked: Boolean, area: Rect, onFraction: (Float) -> Unit, onClose: (firstGoes: Boolean) -> Unit) {
    var d by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    val total = if (stacked) area.height else area.width
    Box(
        modifier
            // The pages are laid out again only on letting go: resizing them at every step would stutter.
            .offset { if (stacked) IntOffset(0, d.roundToInt()) else IntOffset(d.roundToInt(), 0) }
            .background(if (held) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
            .semantics { contentDescription = tr("Resize split view") }
            .pointerInput(stacked, total) {
                detectDragGestures(
                    onDragStart = { held = true; d = 0f }, onDragCancel = { held = false; d = 0f },
                    onDragEnd = {
                        held = false
                        val f = AdvNotesApp.instance.workspace.fraction + if (total > 0) d / total else 0f
                        d = 0f
                        when { f < 0.14f -> onClose(true); f > 0.86f -> onClose(false); else -> onFraction(f.coerceIn(0.25f, 0.75f)) }
                    },
                ) { change, o -> change.consume(); d += if (stacked) o.y else o.x }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box((if (stacked) Modifier.size(44.dp, 4.dp) else Modifier.size(4.dp, 44.dp)).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(2.dp)))
    }
}

@Composable
private fun SharedToolBar(h: PaneHandle, dock: Dock, area: Rect, aiOn: Boolean, modifier: Modifier, onSize: (Offset) -> Unit) {
    val app = AdvNotesApp.instance
    val ui by h.vm.ui.collectAsState()
    val tool by h.vm.tool.collectAsState()
    var at by remember { mutableStateOf<Offset?>(null) }
    val now by androidx.compose.runtime.rememberUpdatedState(area)
    val pad = with(LocalDensity.current) { 20.dp.toPx() }
    Box(modifier.padding(10.dp).onGloballyPositioned { onSize(Offset(it.size.width + pad, it.size.height + pad)) }) {
        ToolBar(
            tool, onChange = h.vm::setTool, dock = dock,
            grip = {
                DragGrip(tr("Move toolbar (drag to an edge)"), onTap = {}, onDragStart = { at = it }, onDrag = { at = it },
                    onDragEnd = { at?.let { p -> nearestSide(p, now).let { s -> app.settings.update { it.copy(toolbarDock = s.name) } } }; at = null },
                    rotate = dock == Dock.TOP || dock == Dock.BOTTOM)
            },
            canUndo = ui.canUndo, canRedo = ui.canRedo, onUndo = h.vm::undo, onRedo = h.vm::redo,
            onImage = { h.pickImage() }, onRecord = { h.record() }, aiLasso = aiOn,
        )
    }
}

private fun nearestSide(p: Offset, a: Rect): Dock =
    listOf(Dock.LEFT to p.x - a.left, Dock.RIGHT to a.right - p.x, Dock.TOP to p.y - a.top, Dock.BOTTOM to a.bottom - p.y).minBy { it.second }.first
