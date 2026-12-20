package com.advnotes.app.editor

import com.advnotes.app.ui.L
import android.graphics.Bitmap
import android.graphics.RectF
import com.advnotes.app.ui.BarButton
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.advnotes.app.ui.PanelMenu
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
    var showPaper by mutableStateOf(false)
    var showNav by mutableStateOf(false)
    var showRename by mutableStateOf(false)
    var insertPages: () -> Unit = {}
    var export: () -> Unit = {}
    var fit: () -> Unit = {}
    var paste: () -> Unit = {}
    var goTo: (notebookId: String, pageId: String) -> Unit = { _, _ -> }
    /** The page area in window px, without panels beside it. */
    var frame by mutableStateOf(Rect.Zero)

    /** The page view at (x, y) in window px. */
    fun canvasAt(x: Float, y: Float): InkCanvasView? = canvases.firstOrNull { v ->
        if (v == null || !v.isAttachedToWindow) return@firstOrNull false
        val l = IntArray(2).also(v::getLocationInWindow)
        x >= l[0] && y >= l[1] && x < l[0] + v.width && y < l[1] + v.height
    }
}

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

    /** The two halves change places. */
    fun swap() { if (second == null) return; val f = first; first = second; second = f; focus = 1 - focus; fraction = 1 - fraction }

    /** Side by side becomes one above the other, and back. */
    fun turn() { stacked = !stacked; fraction = 0.5f }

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
        // Near the top or bottom of the other half, its pages scroll along.
        val over = panes.entries.firstOrNull { it.key != source }?.value?.canvasAt(dragPos.x, dragPos.y)
        if (over !== scrolling) scrolling?.edgeScrollAt(null)
        scrolling = over
        over?.let { it.edgeScrollAt(dragPos.y - IntArray(2).also(it::getLocationInWindow)[1]) }
    }
    private var scrolling: InkCanvasView? = null

    fun cancelDrag() { drag = null; scrolling?.edgeScrollAt(null); scrolling = null }

    /** Lets go of a dragged selection. True when it landed on the other half, where it is copied to. */
    fun dropSelection(v: InkCanvasView, x: Float, y: Float, scope: kotlinx.coroutines.CoroutineScope): Boolean {
        val d = drag ?: return false
        cancelDrag()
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
    var barAt by remember { mutableStateOf<Offset?>(null) }   // the toolbar, while it is carried to another edge
    var barHidden by rememberSaveable { mutableStateOf(false) }
    val dock = runCatching { Dock.valueOf(settings.toolbarDock) }.getOrDefault(Dock.TOP)
    val handle = ws.panes[ws.focused]
    // One set of bars around the page; they work on the notebook touched last.
    val rail: @Composable () -> Unit = { if (handle != null) EditorRail(handle, dock, area, settings.aiEnabled) { barAt = it } }
    val leave = { ws.panes.values.forEach { it.vm.onLeave() }; onLibrary() }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
            val tabbed = ws.tabs.size > 1
            if (handle != null && (tabbed || !barHidden)) EditorTopBar(handle, settings, !barHidden, onBack = leave, onHide = { barHidden = true }, onSettings = onSettings) {
                if (tabbed) TabStrip(ws, notebooks.associate { it.id to it.title }, area,
                    others = notebooks.filter { it.trashedAt == null && it.id !in ws.tabs }.map { it.id to it.title },
                    onClose = { id -> ws.panes[id]?.vm?.onLeave(); if (!ws.close(id)) onLibrary() })
                else NotebookTitle(handle)
            }
            if (dock == Dock.TOP) rail()
            Row(Modifier.weight(1f).fillMaxWidth()) {
            if (dock == Dock.LEFT) rail()
            Box(Modifier.weight(1f).fillMaxHeight().clipToBounds().background(MaterialTheme.colorScheme.surface).onGloballyPositioned { area = it.boundsInWindow() }) {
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
                                EditorScreen(id, onBack = leave, onSettings = onSettings,
                                    onOpenNotebook = { to -> ws.open(to); ws.panes[to]?.vm?.open(to) }, ws = ws, split = split)
                                if (isFocused) Box(Modifier.fillMaxSize().border(2.5.dp, MaterialTheme.colorScheme.primary))
                            }
                        }
                    }
                    if (split) {
                        var moved by remember { mutableFloatStateOf(0f) }
                        SplitHandle(Modifier.layoutId("handle"), stacked, area, moved, { moved = it }, knob = false)
                        SplitHandle(Modifier.layoutId("knob"), stacked, area, moved, { moved = it }, knob = true)
                    }
                }) { measurables, c ->
                    val w = c.maxWidth; val h = c.maxHeight
                    val gap = if (split) 8.dp.roundToPx() else 0
                    val a = if (!split) (if (stacked) h else w) else (((if (stacked) h else w) - gap) * fraction).roundToInt()
                    val b = (if (stacked) h else w) - gap - a
                    fun size(len: Int) = if (!split) Constraints.fixed(w, h) else if (stacked) Constraints.fixed(w, len) else Constraints.fixed(len, h)
                    val p0 = measurables.first { it.layoutId == 0 }.measure(size(a))
                    val p1 = measurables.firstOrNull { it.layoutId == 1 }?.measure(size(b.coerceAtLeast(0)))
                    val hd = measurables.firstOrNull { it.layoutId == "handle" }?.measure(size(gap))
                    val kn = measurables.firstOrNull { it.layoutId == "knob" }?.measure(Constraints())
                    layout(w, h) {
                        p0.place(0, 0)
                        if (stacked) { p1?.place(0, a + gap); hd?.place(0, a); kn?.place((w - kn.width) / 2, a + (gap - kn.height) / 2) }
                        else { p1?.place(a + gap, 0); hd?.place(a, 0); kn?.place(a + (gap - kn.width) / 2, (h - kn.height) / 2) }
                    }
                }

                if (settings.showMyTools && handle != null) {
                    val frame = if (!split) handle.frame else area
                    if (frame.width > 1f && frame.height > 1f) FloatingTools(handle, frame.translate(-area.left, -area.top), settings)
                }

                if (barHidden) BarButton(L.KeyboardArrowDown, tr("Show top bar"),
                    Modifier.align(Alignment.TopEnd).padding(6.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp))) { barHidden = false }
                barAt?.let { p -> DropHint(nearestSide(p, area), area) }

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
            if (dock == Dock.RIGHT) rail()
            }
            if (dock == Dock.BOTTOM) rail()
        }
    }
}

/** The side of [area] nearest to [p], or null outside it (still over the tabs). */
internal fun dropSide(p: Offset, area: Rect): Dock? {
    if (!area.contains(p) || area.width <= 0f || area.height <= 0f) return null
    val x = (p.x - area.left) / area.width; val y = (p.y - area.top) / area.height
    return listOf(Dock.LEFT to x, Dock.RIGHT to 1 - x, Dock.TOP to y, Dock.BOTTOM to 1 - y).minBy { it.second }.first
}

/** A tiny screen with one half filled in. */
@Composable
private fun HalfPicture(first: Boolean, stacked: Boolean, color: Color) = androidx.compose.foundation.Canvas(Modifier.padding(end = 8.dp).size(17.dp, 13.dp)) {
    val w = size.width; val h = size.height
    val half = if (stacked) androidx.compose.ui.geometry.Size(w, h / 2) else androidx.compose.ui.geometry.Size(w / 2, h)
    drawRect(color, topLeft = if (first) Offset.Zero else if (stacked) Offset(0f, h / 2) else Offset(w / 2, 0f), size = half)
    drawRect(color, style = androidx.compose.ui.graphics.drawscope.Stroke(1.3.dp.toPx()))
}

/** The slim bar above the page. [content]: the title or the tabs; without [full] there is nothing else on it. */
@Composable
private fun EditorTopBar(
    h: PaneHandle, settings: com.advnotes.app.data.AppSettings, full: Boolean, onBack: () -> Unit, onHide: () -> Unit, onSettings: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val app = AdvNotesApp.instance
    val vm = h.vm
    val ui by vm.ui.collectAsState()
    val panel by vm.panel.collectAsState()
    val nb = ui.notebook
    val arrows = settings.pageNav == "ARROWS"
    Row(Modifier.fillMaxWidth().height(46.dp).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        BarButton(L.ArrowBack, tr("Back"), onClick = onBack)
        if (full) BarButton(L.ViewSidebar, tr("Page list"), selected = h.showPages) { h.showPages = !h.showPages }
        content()
        if (full) {
            if (arrows) BarButton(L.KeyboardArrowLeft, tr("Previous page"), enabled = ui.pageIndex > 0) { vm.goTo(ui.pageIndex - 1) }
            Text("${ui.pageIndex + 1}/${nb?.pages?.size ?: 1}", Modifier.padding(horizontal = if (arrows) 2.dp else 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (arrows) BarButton(L.KeyboardArrowRight, tr("Next page"), enabled = nb != null && ui.pageIndex < nb.pages.size - 1) { vm.goTo(ui.pageIndex + 1) }
            if (arrows && nb?.lockPages != true) BarButton(L.NoteAdd, tr("Add page")) { vm.addPage() }
            val page = nb?.pages?.getOrNull(ui.pageIndex)
            if (nb != null && page != null) LinksButton(page, nb, onGo = { n, p -> h.goTo(n, p) }, onRemove = { vm.removeLink(it.id) })
            BarButton(L.Widgets, tr("Tools"), selected = panel.visible) { if (panel.open.isEmpty() && !panel.visible) vm.showPicker() else vm.togglePanel() }
            Box {
                var menu by remember { mutableStateOf(false) }
                BarButton(L.More, tr("More")) { menu = true }
                PanelMenu(menu, { menu = false }) {
                    @Composable fun item(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, danger: Boolean = false, trailing: (@Composable () -> Unit)? = null, f: () -> Unit) =
                        com.advnotes.app.ui.PanelItem(label, icon, danger, trailing) { menu = false; f() }
                    if (InkClipboard.clip != null) item(tr("Paste"), L.ContentPaste) { h.paste() }
                    item(tr("Paper style…"), L.GridOn) { h.showPaper = true }
                    item(tr("Page navigation…"), L.Pages) { h.showNav = true }
                    item(tr("Fit page to screen"), L.Fullscreen) { h.fit() }
                    item(tr("Rename…"), L.Edit) { h.showRename = true }
                    item(tr("Export PDF"), L.Export) { h.export() }
                    item(tr("Insert pages from file…"), L.Import) { h.insertPages() }
                    if (nb?.lockPages != true) {
                        item(tr("New page before this one"), L.AddPage) { vm.insertPage(before = true) }
                        item(tr("New page after this one"), L.AddPage) { vm.insertPage(before = false) }
                    }
                    item(if (nb?.lockPages == true) tr("Allow adding pages") else tr("Don't allow adding pages"), L.Lock) { vm.setLockPages(nb?.lockPages != true) }
                    if (settings.aiEnabled) item(tr("Check math as I write"), L.Check, trailing = { androidx.compose.material3.Checkbox(settings.mathCheck, null) }) {
                        app.settings.update { it.copy(mathCheck = !it.mathCheck) }
                    }
                    item(tr("Settings"), L.Gear, f = onSettings)
                    item(tr("Delete this page"), L.Trash, danger = true) { vm.deletePage() }
                }
            }
            BarButton(L.KeyboardArrowUp, tr("Hide top bar"), onClick = onHide)
        }
    }
}

/** The name of the only notebook open; tap it to rename. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.NotebookTitle(h: PaneHandle) {
    val ui by h.vm.ui.collectAsState()
    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        Text(ui.notebook?.title.orEmpty(), Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = ui.notebook != null, onClickLabel = tr("Rename notebook")) { h.showRename = true }
            .padding(horizontal = 12.dp, vertical = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.TabStrip(ws: Workspace, titles: Map<String, String>, area: Rect, others: List<Pair<String, String>>, onClose: (String) -> Unit) {
    Row(Modifier.weight(1f).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            ws.tabs.toList().forEach { id ->
                key(id) {
                    val title = titles[id].orEmpty()
                    val on = id == ws.focused; val visible = on || id == ws.first || id == ws.second
                    val c = MaterialTheme.colorScheme
                    val ink = if (on) c.onPrimary else if (visible) c.primary else c.onSurfaceVariant
                    var at by remember { mutableStateOf<LayoutCoordinates?>(null) }
                    val now by androidx.compose.runtime.rememberUpdatedState(area)
                    Row(
                        Modifier.height(36.dp).widthIn(min = 110.dp, max = 230.dp).clip(RoundedCornerShape(11.dp))
                            .background(if (on) c.primary else if (visible) c.primaryContainer else c.onSurface.copy(alpha = 0.07f))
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
                        // In a split view the tab shows which half is its own.
                        if (visible && ws.second != null) HalfPicture(first = id == ws.first, stacked = ws.stacked, ink)
                        Text(title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge, color = ink)
                        IconButton({ onClose(id) }, Modifier.size(34.dp)) { Icon(L.Close, tr("Close {0}", title), Modifier.size(15.dp), tint = ink) }
                    }
                }
            }
            if (others.isNotEmpty()) Box {
                var open by remember { mutableStateOf(false) }
                BarButton(L.Add, tr("Open another notebook")) { open = true }
                PanelMenu(open, { open = false }) {
                    others.take(40).forEach { (id, title) -> com.advnotes.app.ui.PanelItem(title, L.Book) { open = false; ws.open(id) } }
                }
            }
        }
        if (ws.second != null) BarButton(L.Fullscreen, tr("Close split view")) { ws.unsplit() }
    }
}

/**
 * The line between the halves, and the [knob] in its middle: drag either to resize (almost to an edge closes
 * that half); tap the knob to swap the halves, turn the split, or end it.
 */
@Composable
private fun SplitHandle(modifier: Modifier, stacked: Boolean, area: Rect, moved: Float, onMoved: (Float) -> Unit, knob: Boolean) {
    val ws = AdvNotesApp.instance.workspace
    var menu by remember { mutableStateOf(false) }
    val total = if (stacked) area.height else area.width
    val now by androidx.compose.runtime.rememberUpdatedState(moved)
    val drag = Modifier.pointerInput(stacked, total) {
        detectDragGestures(
            onDragStart = { onMoved(0f) }, onDragCancel = { onMoved(0f) },
            onDragEnd = {
                val f = ws.fraction + if (total > 0) now / total else 0f
                onMoved(0f)
                when { f < 0.14f -> ws.unsplit(ws.second); f > 0.86f -> ws.unsplit(ws.first); else -> ws.fraction = f.coerceIn(0.25f, 0.75f) }
            },
        ) { change, o -> change.consume(); onMoved(now + if (stacked) o.y else o.x) }
    }
    // The pages are laid out again only on letting go: resizing them at every step would stutter.
    val place = modifier.offset { if (stacked) IntOffset(0, moved.roundToInt()) else IntOffset(moved.roundToInt(), 0) }
    val held = moved != 0f
    if (!knob) {
        Box(place.background(if (held) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant).then(drag))
        return
    }
    Box(place) {
        Surface(
            if (stacked) Modifier.size(72.dp, 26.dp) else Modifier.size(26.dp, 72.dp),
            shape = RoundedCornerShape(13.dp), shadowElevation = 4.dp, color = if (held || menu) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
        ) {
            Box(Modifier.fillMaxSize().then(drag).clickable { menu = true }.semantics { contentDescription = tr("Split view options") }, contentAlignment = Alignment.Center) {
                Box((if (stacked) Modifier.size(30.dp, 4.dp) else Modifier.size(4.dp, 30.dp))
                    .background(if (held || menu) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, RoundedCornerShape(2.dp)))
            }
        }
        PanelMenu(menu, { menu = false }) {
            Row(Modifier.padding(horizontal = 6.dp)) {
                IconButton({ menu = false; ws.swap() }) { Icon(if (stacked) L.SwapVert else L.SwapHoriz, tr("Swap the two notebooks")) }
                IconButton({ menu = false; ws.turn() }) { Icon(if (stacked) SideBySideIcon else StackedIcon, if (stacked) tr("Put them side by side") else tr("Put them one above the other")) }
                IconButton({ menu = false; ws.unsplit() }) { Icon(L.Close, tr("End split view"), tint = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/** Places My tools on an edge of [frame] (px within the workspace) and lets its first button carry it to another. */
@Composable
private fun FloatingTools(h: PaneHandle, frame: Rect, settings: com.advnotes.app.data.AppSettings) {
    val app = AdvNotesApp.instance
    val tool by h.vm.tool.collectAsState()
    val edge = runCatching { Dock.valueOf(settings.myToolsEdge) }.getOrDefault(Dock.LEFT)
    val vertical = edge == Dock.LEFT || edge == Dock.RIGHT
    val density = LocalDensity.current
    var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var held by remember { mutableStateOf<Offset?>(null) }   // top left while it is carried
    val m = with(density) { 8.dp.toPx() }
    val length = if (vertical) frame.height else frame.width
    val along = (settings.myToolsAt * length).coerceIn(m, (length - (if (vertical) size.height else size.width) - m).coerceAtLeast(m))
    val home = when (edge) {
        Dock.LEFT -> Offset(frame.left, frame.top + along); Dock.RIGHT -> Offset(frame.right - size.width, frame.top + along)
        Dock.TOP -> Offset(frame.left + along, frame.top); Dock.BOTTOM -> Offset(frame.left + along, frame.bottom - size.height)
    }
    val homeNow by androidx.compose.runtime.rememberUpdatedState(home)
    val frameNow by androidx.compose.runtime.rememberUpdatedState(frame)
    val at = held ?: home
    Box(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }.onGloballyPositioned { size = it.size }.alpha(if (held != null) 0.85f else 1f)) {
        MyToolsStrip(
            remember(settings.savedTools) { SavedTools.parse(settings.savedTools) }, tool, settings.aiEnabled, settings.myToolsFolded, if (held != null) null else edge, vertical,
            maxLength = with(density) { (length * 0.6f).toDp() },
            onTool = h.vm::setTool,
            onAction = { b ->
                when (b) {
                    BarItem.UNDO -> h.vm.undo(); BarItem.REDO -> h.vm.redo()
                    BarItem.IMAGE -> h.pickImage(); BarItem.RECORD -> h.record()
                    else -> b.tool?.let { h.vm.setTool(tool.copy(tool = it)) }
                }
            },
            onFold = { f -> app.settings.update { it.copy(myToolsFolded = f) } },
            mover = Modifier.pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { held = homeNow }, onDragCancel = { held = null },
                    onDragEnd = {
                        held?.let { p ->
                            val f = frameNow; val grip = 21.dp.toPx()
                            // It settles on the edge nearest to the button being held.
                            val side = dropSide(Offset((p.x + grip).coerceIn(f.left, f.right - 1), (p.y + grip).coerceIn(f.top, f.bottom - 1)), f) ?: Dock.LEFT
                            val v = side == Dock.LEFT || side == Dock.RIGHT
                            val t = if (v) (p.y - f.top) / f.height else (p.x - f.left) / f.width
                            app.settings.update { it.copy(myToolsEdge = side.name, myToolsAt = t.coerceIn(0f, 1f)) }
                        }
                        held = null
                    },
                ) { change, d -> change.consume(); held = (held ?: homeNow) + d }
            },
        )
    }
}

/** The toolbar along [dock]; its dots carry it to another edge. */
@Composable
private fun EditorRail(h: PaneHandle, dock: Dock, area: Rect, aiOn: Boolean, onAt: (Offset?) -> Unit) {
    val app = AdvNotesApp.instance
    val ui by h.vm.ui.collectAsState()
    val tool by h.vm.tool.collectAsState()
    val now by androidx.compose.runtime.rememberUpdatedState(area)
    val last = remember { arrayOfNulls<Offset>(1) }   // not [at]: the last move may not have been drawn yet when the pen lifts
    ToolBar(
        tool, onChange = h.vm::setTool, dock = dock,
        grip = {
            DragGrip(tr("Move toolbar (drag to an edge)"), onTap = {}, onDragStart = { last[0] = it; onAt(it) }, onDrag = { last[0] = it; onAt(it) },
                onDragEnd = { last[0]?.let { p -> nearestSide(p, now).let { s -> app.settings.update { it.copy(toolbarDock = s.name) } } }; onAt(null) },
                rotate = dock == Dock.TOP || dock == Dock.BOTTOM)
        },
        canUndo = ui.canUndo, canRedo = ui.canRedo, onUndo = h.vm::undo, onRedo = h.vm::redo,
        onImage = { h.pickImage() }, onRecord = { h.record() }, aiLasso = aiOn,
    )
}

private fun nearestSide(p: Offset, a: Rect): Dock =
    listOf(Dock.LEFT to p.x - a.left, Dock.RIGHT to a.right - p.x, Dock.TOP to p.y - a.top, Dock.BOTTOM to a.bottom - p.y).minBy { it.second }.first
