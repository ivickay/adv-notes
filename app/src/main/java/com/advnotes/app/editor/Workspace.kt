package com.advnotes.app.editor

import androidx.compose.ui.zIndex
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.luminance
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
    /** The divider is being dragged: both halves follow it. */
    var resizing by mutableStateOf(false)
    /** The divider's knob is opened up to its buttons. */
    var knobOpen by mutableStateOf(false)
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
    fun unsplit(keep: String? = focused) { knobOpen = false; resizing = false; first = keep ?: first; second = null; focus = 0 }

    /** Forgets tabs of notebooks that were deleted meanwhile. */
    fun prune(valid: Set<String>) { if (tabs.any { it !in valid }) tabs.filter { it !in valid }.forEach { close(it) } }

    /** Moves a tab to another place in the bar. */
    fun moveTab(id: String, to: Int) {
        val i = tabs.indexOf(id)
        if (i < 0 || to !in tabs.indices || i == to) return
        tabs.add(to, tabs.removeAt(i)); keep()
    }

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
    // What is asked for, and what is on screen: a notebook comes to the front only once it can be drawn, so changing
    // tabs is one step from page to page with nothing in between.
    val asked = listOfNotNull(ws.first, ws.second).distinct()
    var front by remember { mutableStateOf<Map<String, PaneHandle>>(emptyMap()) }
    val handles = asked.associateWith { id -> key(id) { val vm: EditorViewModel = androidx.lifecycle.viewmodel.compose.viewModel(key = "editor-$id"); 
        // One that is still on screen keeps its handle, also when its tab is picked again before the other one was ready.
        front[id]?.takeIf { it.vm === vm } ?: remember(vm) { PaneHandle(vm, arrayOfNulls(2)) } } }
    LaunchedEffect(asked) {
        handles.forEach { (id, h) -> h.vm.open(id) }
        val width = front.values.firstNotNullOfOrNull { it.canvases[0] }?.let { (it.viewScale * PAGE_WIDTH).toInt() }
        if (width != null) kotlinx.coroutines.withTimeoutOrNull(1500) { handles.values.forEach { it.vm.awaitReady(width) } }
        front = handles
    }
    val shownHandles = if (front.isEmpty() || front.keys.toList() == asked) handles else front
    val first = shownHandles.keys.first()
    val second = shownHandles.keys.drop(1).firstOrNull()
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
    val lastFrame = remember { arrayOf(Rect.Zero) }
    val dock = runCatching { Dock.valueOf(settings.toolbarDock) }.getOrDefault(Dock.TOP)
    val handle = shownHandles[ws.focused] ?: shownHandles.values.first()
    // One set of bars around the page; they work on the notebook touched last.
    val rail: @Composable () -> Unit = { EditorRail(handle, dock, area, settings.aiEnabled) { barAt = it } }
    val leave = { ws.panes.values.forEach { it.vm.onLeave() }; onLibrary() }

    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
            val tabbed = ws.tabs.size > 1
            val titles = remember(notebooks) { notebooks.associate { it.id to it.title } }
            val open = ws.tabs.toList()
            val others = remember(notebooks, open) { notebooks.asSequence().filter { it.trashedAt == null && it.id !in open }.take(40).map { it.id to it.title }.toList() }
            if (tabbed || !barHidden) EditorTopBar(handle, settings, !barHidden, onBack = leave, onHide = { barHidden = true }, onSettings = onSettings) {
                if (tabbed) TabStrip(ws, titles, area, if (dock == Dock.TOP) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
                    others = others,
                    onClose = { id -> ws.panes[id]?.vm?.onLeave(); if (!ws.close(id)) onLibrary() })
                else NotebookTitle(handle)
            }
            if (dock == Dock.TOP) rail()
            Row(Modifier.weight(1f).fillMaxWidth()) {
            if (dock == Dock.LEFT) rail()
            Box(Modifier.weight(1f).fillMaxHeight().clipToBounds().background(MaterialTheme.colorScheme.surface).onGloballyPositioned { area = it.boundsInWindow() }) {
                val shown = listOfNotNull(first, second)
                val stacked = ws.stacked
                Layout(content = {
                    shown.forEachIndexed { i, id ->
                        key(id) {
                            val isFocused = split && ws.focused == id
                            Box(
                                Modifier.layoutId(i).clipToBounds()
                                    .pointerInput(id) {
                                        awaitPointerEventScope {
                                            while (true) if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.changedToDown() }) { ws.knobOpen = false; ws.focusOn(id) }
                                        }
                                    },
                            ) {
                                EditorScreen(id, shownHandles.getValue(id), onBack = leave, onSettings = onSettings,
                                    onOpenNotebook = { to -> ws.open(to); ws.panes[to]?.vm?.open(to) }, ws = ws, split = split)
                                if (isFocused) Box(Modifier.fillMaxSize().border(2.5.dp, MaterialTheme.colorScheme.primary))
                            }
                        }
                    }
                    if (split) {
                        SplitHandle(Modifier.layoutId("handle"), stacked, area, knob = false)
                        SplitHandle(Modifier.layoutId("knob"), stacked, area, knob = true)
                    }
                }) { measurables, c ->
                    val w = c.maxWidth; val h = c.maxHeight
                    val gap = if (split) 8.dp.roundToPx() else 0
                    val a = if (!split) (if (stacked) h else w) else (((if (stacked) h else w) - gap) * ws.fraction).roundToInt()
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

                if (settings.showMyTools) {
                    // A notebook just brought to the front hasn't been measured yet: it goes where the last one was.
                    if (handle.frame.width > 1f) lastFrame[0] = handle.frame
                    val frame = if (split) area else if (handle.frame.width > 1f) handle.frame else lastFrame[0]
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
        content()
        if (full) {
            if (arrows) BarButton(L.KeyboardArrowLeft, tr("Previous page"), enabled = ui.pageIndex > 0) { vm.goTo(ui.pageIndex - 1) }
Text(if (nb == null) "  /  " else "${ui.pageIndex + 1}/${nb.pages.size}",
                Modifier.padding(horizontal = 4.dp).clip(RoundedCornerShape(11.dp)).background(if (h.showPages) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))
                    .clickable { h.showPages = !h.showPages }.semantics { contentDescription = tr("Page list") }.padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge, color = if (h.showPages) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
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

/** How far the feet of a tab run out to each side. */
private val FLARE = 9.dp

/** A divider's tab: round shoulders, and feet that curve out into what it stands on. */
private val TabShape = object : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density): androidx.compose.ui.graphics.Outline {
        val f = with(density) { FLARE.toPx() }; val r = with(density) { 12.dp.toPx() }; val w = size.width; val h = size.height
        return androidx.compose.ui.graphics.Outline.Generic(androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, h); quadraticTo(f, h, f, h - f)
            lineTo(f, r); quadraticTo(f, 0f, f + r, 0f)
            lineTo(w - f - r, 0f); quadraticTo(w - f, 0f, w - f, r)
            lineTo(w - f, h - f); quadraticTo(w - f, h, w, h)
            close()
        })
    }
}

/**
 * The open notebooks as the dividers of a ring binder, all equally wide and together filling the bar: the one in
 * front has the colour of [below], what is under the bar, and the others stand darker behind it. Drag a tab sideways to another place,
 * or down onto the page to open it beside the current one.
 */
@Composable
private fun androidx.compose.foundation.layout.RowScope.TabStrip(ws: Workspace, titles: Map<String, String>, area: Rect, below: Color, others: List<Pair<String, String>>, onClose: (String) -> Unit) {
    val density = LocalDensity.current
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).padding(start = 12.dp, end = 10.dp).fillMaxHeight()) {
        val gap = with(density) { 2.dp.toPx() }; val flare = with(density) { FLARE.toPx() }
        val n = ws.tabs.size.coerceAtLeast(1)
        val step = (constraints.maxWidth + gap) / n
        val stepNow by androidx.compose.runtime.rememberUpdatedState(step)
        val width by androidx.compose.animation.core.animateFloatAsState(step - gap, androidx.compose.animation.core.spring(stiffness = 500f), label = "tab width")
        ws.tabs.toList().forEachIndexed { i, id ->
            key(id) {
                var held by remember { mutableStateOf<Float?>(null) }   // left edge while it is dragged along the bar
                val left by androidx.compose.animation.core.animateFloatAsState(held ?: (i * step),
                    if (held != null) androidx.compose.animation.core.snap() else androidx.compose.animation.core.spring(stiffness = 500f), label = "tab")
                val place by androidx.compose.runtime.rememberUpdatedState(i)
                val now by androidx.compose.runtime.rememberUpdatedState(area)
                var at by remember { mutableStateOf<LayoutCoordinates?>(null) }
                val title = titles[id].orEmpty()
                val on = id == ws.focused; val visible = on || id == ws.first || id == ws.second
                val c = MaterialTheme.colorScheme
                // Darker than the bar, so that the one in front and the page area are one piece.
                val dim = if (c.onSurface.luminance() > 0.5f) Color.Black else c.onSurface
                val paper = if (on) below else if (visible) androidx.compose.ui.graphics.lerp(below, c.surfaceContainer, 0.6f) else androidx.compose.ui.graphics.lerp(c.surfaceContainer, dim, 0.16f)
                val ink = if (on) c.primary else c.onSurface.copy(alpha = if (visible) 1f else 0.82f)
                val theme = com.advnotes.app.ui.LocalScenery.current
                val growth = if (c.onSurface.luminance() > 0.5f) androidx.compose.ui.graphics.lerp(paper, Color.Black, if (on) 0.2f else 0.26f) else androidx.compose.ui.graphics.lerp(paper, c.onSurface, 0.13f)
                val lift by androidx.compose.animation.core.animateDpAsState(if (on || held != null) 4.dp else 9.dp, label = "tab lift")
                Row(
                    Modifier.offset { IntOffset((left - flare).roundToInt(), 0) }.zIndex(if (held != null) 3f else if (on) 2f else if (visible) 1f else 0f)
                        .width(with(density) { (width + 2 * flare).toDp() }).fillMaxHeight().padding(top = lift).clip(TabShape).background(paper)
                        .drawBehind { if (theme != null) with(com.advnotes.app.ui.Scenery) { foot(theme, growth, id.hashCode().and(0xFF)) } }
                        .onGloballyPositioned { at = it }
                        .clickable { ws.show(id) }
                        .pointerInput(id) {
                            var x = 0f
                            fun end() { held = null; ws.draggedTab = null }
                            detectDragGestures(
                                onDragStart = { x = place * stepNow; held = x }, onDragCancel = { end() },
                                onDragEnd = { if (ws.draggedTab != null) dropSide(ws.tabPos, now)?.let { ws.split(id, it) }; end() },
                            ) { change, d ->
                                change.consume()
                                at?.let { ws.tabPos = it.localToWindow(change.position) }
                                x += d.x
                                if (now.contains(ws.tabPos)) { ws.draggedTab = id; held = null }   // over the page: it would open there
                                else {
                                    ws.draggedTab = null
                                    held = x.coerceIn(0f, stepNow * (ws.tabs.size - 1))
                                    ws.moveTab(id, ((held!! + stepNow / 2) / stepNow).toInt().coerceIn(0, ws.tabs.size - 1))
                                }
                            }
                        }
                        .semantics { contentDescription = tr("Tab: {0}", title) }
                        .padding(start = 12.dp + FLARE, end = FLARE, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val roomy = step > with(density) { 92.dp.toPx() }
                    // In a split view the tab shows which half is its own.
                    if (visible && ws.second != null && roomy) HalfPicture(first = id == ws.first, stacked = ws.stacked, ink)
                    Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge, color = ink, fontWeight = if (on) androidx.compose.ui.text.font.FontWeight.Bold else null)
                    if (roomy || on) IconButton({ onClose(id) }, Modifier.size(34.dp)) { Icon(L.Close, tr("Close {0}", title), Modifier.size(15.dp), tint = ink) }
                }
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
    if (ws.second != null) BarButton(L.Fullscreen, tr("Close split view")) { ws.unsplit() }
}

/** Thickness of the knob, and the length of one of its buttons. */
private val KNOB = 24.dp
private val KNOB_BUTTON = 30.dp

/**
 * The line between the halves, and the [knob] in its middle. Drag either and both halves follow (almost to an edge
 * closes that half). A tap opens the knob up along the line: end the split before its middle, swap and turn after it.
 */
@Composable
private fun SplitHandle(modifier: Modifier, stacked: Boolean, area: Rect, knob: Boolean) {
    val ws = AdvNotesApp.instance.workspace
    val c = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val total = if (stacked) area.height else area.width
    val drag = Modifier.pointerInput(stacked, total) {
        var f = 0f
        fun end() {
            ws.resizing = false
            when {
                f < 0.14f -> ws.unsplit(ws.second)
                f > 0.86f -> ws.unsplit(ws.first)
                f < 0.25f || f > 0.75f -> scope.launch {
                    ws.resizing = true
                    try { androidx.compose.animation.core.animate(ws.fraction, f.coerceIn(0.25f, 0.75f)) { v, _ -> ws.fraction = v } } finally { ws.resizing = false }
                }
            }
        }
        detectDragGestures(
            onDragStart = { f = ws.fraction; ws.knobOpen = false; ws.resizing = true },
            onDragCancel = { end() }, onDragEnd = { end() },
        ) { change, o -> change.consume(); if (total > 0) { f += (if (stacked) o.y else o.x) / total; ws.fraction = f.coerceIn(0.08f, 0.92f) } }
    }
    val lit = ws.resizing || ws.knobOpen
    if (!knob) { Box(modifier.background(if (lit) c.primary else c.outlineVariant).then(drag)); return }

    val open by androidx.compose.animation.core.animateFloatAsState(if (ws.knobOpen) 1f else 0f, androidx.compose.animation.core.spring(stiffness = 700f), label = "knob")
    val ink = if (lit) c.onPrimary else c.onSurfaceVariant
    @Composable fun button(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, f: () -> Unit) = Box(
        (if (stacked) Modifier.size(KNOB_BUTTON, KNOB) else Modifier.size(KNOB, KNOB_BUTTON)).clickable { ws.knobOpen = false; f() }, contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(15.dp), tint = ink) }
    /** [buttons] of the knob, as much of them as it has opened up. */
    @Composable fun part(buttons: Int, content: @Composable () -> Unit) = Box(
        (if (stacked) Modifier.size(KNOB_BUTTON * buttons * open, KNOB) else Modifier.size(KNOB, KNOB_BUTTON * buttons * open)).clipToBounds(), contentAlignment = Alignment.Center,
    ) { if (open > 0.5f) content() }
    val before: @Composable () -> Unit = { part(1) { button(L.Close, tr("End split view")) { ws.unsplit() } } }
    val grip: @Composable () -> Unit = {
        Box((if (stacked) Modifier.size(56.dp, KNOB) else Modifier.size(KNOB, 56.dp)).then(drag).clickable { ws.knobOpen = !ws.knobOpen }
            .semantics { contentDescription = tr("Split view options") }, contentAlignment = Alignment.Center) {
            Box((if (stacked) Modifier.size(26.dp, 3.5.dp) else Modifier.size(3.5.dp, 26.dp)).background(ink, RoundedCornerShape(2.dp)))
        }
    }
    val swap: @Composable () -> Unit = { button(if (stacked) L.SwapVert else L.SwapHoriz, tr("Swap the two notebooks")) { ws.swap() } }
    val turn: @Composable () -> Unit = { button(if (stacked) SideBySideIcon else StackedIcon, if (stacked) tr("Put them side by side") else tr("Put them one above the other")) { ws.turn() } }
    // One button before the middle and two after it: shifted by half a button, so the grip itself never moves.
    val shift = KNOB_BUTTON / 2 * open
    Surface(modifier.offset(if (stacked) shift else 0.dp, if (stacked) 0.dp else shift), shape = RoundedCornerShape(KNOB / 2), shadowElevation = 3.dp,
        color = if (lit) c.primary else c.surfaceContainerHighest) {
        if (stacked) Row(verticalAlignment = Alignment.CenterVertically) { before(); grip(); part(2) { Row { swap(); turn() } } }
        else Column(horizontalAlignment = Alignment.CenterHorizontally) { before(); grip(); part(2) { Column { swap(); turn() } } }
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
