package com.advnotes.app.editor

import com.advnotes.app.ui.L
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import com.advnotes.app.i18n.tr
import com.advnotes.app.i18n.trn

import android.graphics.Bitmap
import android.graphics.RectF
import android.widget.Toast
import androidx.activity.compose.BackHandler
import com.advnotes.app.ui.BarAction
import com.advnotes.app.ui.BarButton
import com.advnotes.app.ui.ContextBar
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.clickable
import androidx.compose.runtime.key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import com.advnotes.app.ui.PanelMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.R
import com.advnotes.app.ai.SolveMode
import com.advnotes.app.data.ProviderType
import com.advnotes.app.export.PdfExporter
import com.advnotes.app.ink.EraserMode
import com.advnotes.app.ink.InkCanvasView
import com.advnotes.app.ink.InputPrefs
import com.advnotes.app.ink.SelectionInfo
import com.advnotes.app.ink.ShapeKind
import com.advnotes.app.ink.Tool
import com.advnotes.app.ink.ToolState
import com.advnotes.app.model.Page
import com.advnotes.app.model.TextBox
import com.advnotes.app.ui.ColorDot
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.relocation.bringIntoViewRequester
import com.advnotes.app.ui.PaperPicker
import com.advnotes.app.tools.NotebookTool
import com.advnotes.app.tools.ToolHost
import com.advnotes.app.tools.ToolPanel
import com.advnotes.app.tools.ToolStorage
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** A text box being typed into on the page. Position and width are in page units. */
private data class TextEdit(
    val slot: Int, val x: Float, val y: Float, val width: Float, val existing: TextBox?,
    val text: String, val size: Float, val color: Int, val font: String = "SYSTEM",
)

/** A finger tap on an empty spot: where in the view and [at] on the page. */
private data class QuickMenu(val slot: Int, val x: Float, val y: Float, val at: android.graphics.PointF)

private data class HwRequest(val strokes: List<com.advnotes.app.model.Stroke>, val image: Bitmap?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    notebookId: String, handle: PaneHandle, onBack: () -> Unit, onSettings: () -> Unit, onOpenNotebook: (String) -> Unit, ws: Workspace,
    /** One of two notebooks on screen. The bars around the page belong to the workspace either way. */
    split: Boolean,
) {
    val vm = handle.vm
    val app = AdvNotesApp.instance
    LaunchedEffect(notebookId) { vm.open(notebookId) }
    val ui by vm.ui.collectAsState()
    val tool by vm.tool.collectAsState()
    val settings by app.settings.state.collectAsState()
    val aiLassos by vm.aiLassos.collectAsState()
    val party by vm.party.collectAsState()
    // The AI lasso leaves the toolbar with the other AI features, so it can't stay selected.
    LaunchedEffect(settings.aiEnabled, tool.tool) { if (!settings.aiEnabled && tool.tool == Tool.AI_LASSO) vm.setTool(tool.copy(tool = Tool.PEN)) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var canvas by remember { mutableStateOf<InkCanvasView?>(null) }
    var selInfo by remember { mutableStateOf<SelectionInfo?>(null) }
    var textEdit by remember { mutableStateOf<TextEdit?>(null) }
    var quickMenu by remember { mutableStateOf<QuickMenu?>(null) }
    var textDoneAt by remember { mutableStateOf(0L) }
    /** Where the next picture goes when it was asked for from the quick menu. */
    var imageAt by remember { mutableStateOf<android.graphics.PointF?>(null) }
    var viewportTick by remember { mutableStateOf(0) }       // bumped on pan/zoom so the text editor follows the page
    var lastTextSize by remember { mutableStateOf(22f) }
    var lastTextFont by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("SYSTEM") }
    var aiImage by remember { mutableStateOf<Bitmap?>(null) }
    var aiBounds by remember { mutableStateOf<RectF?>(null) }
    var hwRequest by remember { mutableStateOf<HwRequest?>(null) }
    var homeworkImg by remember { mutableStateOf<Bitmap?>(null) }
    // Math checking: verdicts per line of handwriting (see MathCheck), and blocks already sent.
    val mathVerdicts = remember { androidx.compose.runtime.mutableStateMapOf<String, MathCheck.Verdict>() }
    val mathChecked = remember { HashSet<String>() }
    val checkPage = ui.notebook?.pages?.getOrNull(ui.pageIndex)
    LaunchedEffect(checkPage?.strokes, settings.mathCheck, settings.aiEnabled) {
        val book = ui.notebook ?: return@LaunchedEffect
        val p = checkPage ?: return@LaunchedEffect
        if (!settings.mathCheck || !settings.aiEnabled) return@LaunchedEffect
        val latest = p.strokes.lastOrNull { it.kind == com.advnotes.app.model.InkKind.PEN } ?: return@LaunchedEffect
        kotlinx.coroutines.delay(2200)   // a pause in writing
        val block = MathCheck.block(MathCheck.lines(p), latest)
        if (block.isEmpty() || (block.size == 1 && block[0].strokes.size < 3)) return@LaunchedEffect
        val key = block.joinToString("|") { it.key }
        if (!mathChecked.add(key)) return@LaunchedEffect
        try {
            val v = MathCheck.check(book, p, block)
            block.zip(v).forEach { (l, x) -> mathVerdicts[l.key] = x }
        } catch (e: kotlinx.coroutines.CancellationException) { mathChecked.remove(key); throw e } catch (e: Exception) {
            mathChecked.remove(key)
            com.advnotes.app.ai.DevLog.add("mathcheck", "failed: ${e.message}")
        }
    }
    var graphReq by remember { mutableStateOf<Pair<Bitmap, RectF>?>(null) }
    var linkAt by remember { mutableStateOf<RectF?>(null) }
    val canvases = handle.canvases
    DisposableEffect(handle) {
        ws.panes[notebookId] = handle
        onDispose { if (ws.panes[notebookId] === handle) ws.panes.remove(notebookId) }
    }
    var moving by remember { mutableStateOf<Clip?>(null) }
    // While a recording runs the sheet can be hidden; a floating chip reopens it.
    var audioSheet by remember { mutableStateOf(false) }
    /** Pastes [clip] onto page [index]; same place when it comes from another page, nudged when pasted on its own page. */
    fun pasteOnto(clip: Clip, index: Int, at: android.graphics.PointF? = null) {
        val book = vm.ui.value.notebook ?: return
        val target = book.pages.getOrNull(index) ?: return
        val off = if (clip.pageId == target.id && clip.notebookId == book.id) 24f else 0f
        // Pasted on another page, it should land where the user is looking.
        val see = canvas?.takeIf { off == 0f && it.page.id == target.id }?.visiblePageRect()
        val b = clip.bounds()
        if (at != null) {
            // Pasted at a tapped spot: centred on it, kept on the page.
            val x = (at.x - b.width() / 2).coerceIn(0f, (com.advnotes.app.model.PAGE_WIDTH - b.width()).coerceAtLeast(0f))
            scope.launch {
                val ids = vm.paste(clip, target.id, x - b.left, (at.y - 20f).coerceAtLeast(0f) - b.top)
                canvases.forEach { it?.pendingSelect = ids }
            }
            return
        }
        val dy = if (see != null && (b.top < see.top || b.top > see.bottom - 60f)) see.top + 40f - b.top else off
        scope.launch {
            val ids = vm.paste(clip, target.id, off, dy)
            canvases.forEach { it?.pendingSelect = ids }
        }
    }
    var cropping by remember { mutableStateOf<Pair<Int, com.advnotes.app.model.ImageBox>?>(null) }   // slot, picture
    /** Opens a page: in this notebook by switching page, in another by opening that notebook on it. */
    fun goToPage(nbId: String, pageId: String) {
        val book = vm.ui.value.notebook ?: return
        if (nbId == book.id) {
            val i = book.pages.indexOfFirst { it.id == pageId }
            if (i >= 0) vm.goTo(i) else Toast.makeText(ctx, tr("That page was deleted."), Toast.LENGTH_SHORT).show()
        } else {
            ctx.getSharedPreferences("last_page", android.content.Context.MODE_PRIVATE).edit().putString(nbId, pageId).apply()
            vm.onLeave()
            onOpenNotebook(nbId)
        }
    }
    val panel by vm.panel.collectAsState()
    val tools by app.tools.tools.collectAsState()
    var panelFraction by remember { mutableStateOf(0.38f) }
    var phonePanelFraction by remember { mutableStateOf(0.62f) }
    var pendingPick by remember { mutableStateOf<((android.net.Uri?) -> Unit)?>(null) }
    val toolPickLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> pendingPick?.invoke(uri); pendingPick = null }
    val hosts = remember { HashMap<String, ToolHost>() }
    val hostFor: (NotebookTool) -> ToolHost = { t ->
        hosts.getOrPut(t.id) {
            object : ToolHost {
                override val context get() = ctx
                override val toolId = t.id
                override val notebookTitle get() = vm.ui.value.notebook?.title.orEmpty()
                override val notebook get() = vm.ui.value.notebook
                override val pageIndex get() = vm.ui.value.pageIndex
                override fun addPageWithTexts(texts: List<Pair<Float, String>>) = vm.insertPageWithTexts(texts)
                override val storage = ToolStorage.of(ctx, t.id)
                override fun insertText(text: String) {
                    val v = canvas ?: return
                    val sel = v.selectionBoundsPage()
                    if (sel != null) vm.insertAnswer(text, sel, below = true)
                    else { val r = v.visiblePageRect(); vm.insertTextAt(text, r.left + 30f, r.top + 40f) }
                    Toast.makeText(ctx, tr("Added to page"), Toast.LENGTH_SHORT).show()
                }
                override fun insertImage(image: android.graphics.Bitmap) {
                    val v = canvas ?: return
                    vm.insertImage(v.visiblePageRect(), { id -> if (id != null) canvas?.pendingSelectImage = id }) { image }
                }
                override fun selectionImage() = canvas?.selectionBitmap()
                override fun pageImage() = canvas?.let { it.regionBitmap(it.visiblePageRect()) }
                override fun ai() = com.advnotes.app.ai.AiClients.forProvider(app.settings.state.value.provider, app.settings, app.chatGpt, app.claudeCode, app.local)
                override fun aiLabel(): String {
                    val p = app.settings.state.value.provider
                    val m = if (p == com.advnotes.app.data.ProviderType.LOCAL) app.settings.state.value.localModel else app.settings.model(p)
                    return "${p.label} · ${m ?: "no model"}"
                }
                override fun toast(message: String) = Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
                override fun pickFile(mimeTypes: List<String>, onResult: (android.net.Uri?) -> Unit) {
                    pendingPick = onResult
                    toolPickLauncher.launch(mimeTypes.toTypedArray())
                }
            }
        }
    }
    var showPaper by handle::showPaper
    var showRename by handle::showRename
    var showNav by handle::showNav
    var showPages by handle::showPages
    var activeSlot by remember { mutableStateOf(0) }

    val insertLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> if (uris.isNotEmpty()) vm.insertPagesFrom(uris) { msg -> msg?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show() } } }

    val imageLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val v = canvas ?: return@rememberLauncherForActivityResult
        val spot = imageAt; imageAt = null
        if (uri == null) return@rememberLauncherForActivityResult
        val seen = v.visiblePageRect()
        if (spot != null) seen.offset(spot.x - seen.centerX(), spot.y - seen.centerY())
        vm.insertImage(uri, seen) { id ->
            if (id == null) Toast.makeText(ctx, tr("Couldn't open that image"), Toast.LENGTH_SHORT).show()
            else { canvas?.pendingSelectImage = id; vm.setTool(tool.copy(tool = Tool.LASSO)) }
        }
    }

    handle.pickImage = { imageLauncher.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    handle.record = { audioSheet = true }
    handle.insertPages = { insertLauncher.launch(arrayOf("*/*")) }
    handle.fit = { canvas?.fitPage() }
    handle.paste = { InkClipboard.clip?.let { pasteOnto(it, vm.ui.value.pageIndex) } }
    handle.goTo = { n, p -> goToPage(n, p) }
    handle.export = {
        scope.launch {
            vm.saveNow()
            vm.ui.value.notebook?.let { PdfExporter.share(ctx, PdfExporter.export(ctx, it, settings.pressureCurve)) }
        }
    }

    val leave = { vm.onLeave(); onBack() }
    // The pen never goes back: a stroke from the edge of the screen is writing.
    BackHandler { if (!com.advnotes.app.PenGuard.backIsFromPen()) leave() }

    /** Saves the text box being edited (an empty one is removed) and returns to the page. */
    fun finishText() {
        val e = textEdit ?: return
        textEdit = null
        textDoneAt = System.currentTimeMillis()
        canvases[e.slot]?.editingTextId = null
        val old = e.existing
        if (old != null && old.text == e.text && old.size == e.size && old.color == e.color && old.width == e.width && old.font == e.font) return
        vm.upsertText(e.x, e.y, old, e.text, e.size, e.color, e.width, e.font)
    }
    fun startText(slot: Int, x: Float, y: Float, existing: TextBox?, width: Float) {
        finishText()
        textEdit = TextEdit(slot, x, y, width, existing, existing?.text ?: "", existing?.size ?: lastTextSize, existing?.color ?: tool.penColor,
            existing?.font ?: lastTextFont)
        canvases[slot]?.let { v ->
            v.editingTextId = existing?.id
            if (v.pageToViewY(y) > v.height * 0.4f) v.revealPageY(y)   // keep it clear of the keyboard
        }
    }
    BackHandler(enabled = textEdit != null) { if (!com.advnotes.app.PenGuard.backIsFromPen()) finishText() }
    BackHandler(enabled = quickMenu != null) { quickMenu = null }
    LaunchedEffect(tool.tool) { finishText() }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) vm.onLeave() }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    val nb = ui.notebook
    val page = nb?.pages?.getOrNull(ui.pageIndex)
    val nav = if (split && settings.pageNav == "TWO_PAGE") "VERTICAL" else settings.pageNav
    val navNow by androidx.compose.runtime.rememberUpdatedState(nav)
    val twoPage = nav == "TWO_PAGE"
    val step = if (twoPage) 2 else 1
    val spreadStart = if (twoPage) ui.pageIndex - ui.pageIndex % 2 else ui.pageIndex
    LaunchedEffect(twoPage) {
        if (!twoPage && activeSlot != 0) { activeSlot = 0; selInfo = null; canvas = canvases[0] }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        floatingActionButton = {
            if (ClassRecorder.recording && !audioSheet) RecordingChip(onClick = { audioSheet = true })
        },
    ) { pad ->
        val deskColor = MaterialTheme.colorScheme.surface.toArgb()
        val scenery = com.advnotes.app.ui.LocalScenery.current
        val panelLeft = settings.panelSide == "LEFT"
        var area by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
        var panelDragAt by remember { mutableStateOf<Offset?>(null) } // panel being dragged
        val panelGrip: @Composable () -> Unit = {
            DragGrip(
                tr("Move panel (drag left or right, or tap to swap sides)"),
                onTap = { app.settings.update { it.copy(panelSide = if (panelLeft) "RIGHT" else "LEFT") } },
                onDragStart = { panelDragAt = it }, onDrag = { panelDragAt = it },
                onDragEnd = {
                    panelDragAt?.let { p -> app.settings.update { it.copy(panelSide = if (p.x < area.center.x) "LEFT" else "RIGHT") } }
                    panelDragAt = null
                },
            )
        }
        Box(Modifier.padding(pad).fillMaxSize().onGloballyPositioned { area = it.boundsInRoot() }) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val outerW = maxWidth
            val wide = outerW >= 720.dp
            // only used when wide (>= 720dp), but keep the range valid on any width
            val panelW = (outerW * panelFraction).coerceIn(minOf(300.dp, outerW * 0.5f), maxOf(outerW - 240.dp, minOf(300.dp, outerW * 0.5f)))
            Row(Modifier.fillMaxSize()) {
            if (panel.visible && wide && panelLeft) {
                ToolPanel(panel, tools, hostFor, vm::openTool, vm::closeTool, vm::showPicker, vm::closePanel,
                    Modifier.width(panelW).fillMaxHeight(), grip = panelGrip)
                ResizeHandle(outerW, panelLeft) { panelFraction = it(panelFraction) }
            }
            // My tools may float anywhere here.
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().onGloballyPositioned { handle.frame = it.boundsInWindow() }) {
                Row(Modifier.fillMaxSize()) {
                for (slot in 0 until step) {
                    val idx = spreadStart + slot
                    val slotPage = nb?.pages?.getOrNull(idx)
                    BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                    val boxW = constraints.maxWidth; val boxH = constraints.maxHeight
                    if (slot > 0 && slotPage == null) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
                            if (nb?.lockPages != true) OutlinedButton(onClick = vm::appendPage) {
                                Icon(L.NoteAdd, null); Spacer(Modifier.width(8.dp)); Text(tr("Add page"))
                            }
                        }
                    } else key(slot) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { c ->
                            InkCanvasView(c).also { v ->
                                v.listener = object : InkCanvasView.Listener {
                                    override fun onCommit(page: Page) = vm.commit(page)
                                    override fun onSelectionChanged(info: SelectionInfo?) { if (activeSlot == slot) selInfo = info }
                                    override fun onTextRequest(x: Float, y: Float, existing: TextBox?, width: Float) = startText(slot, x, y, existing, width)
                                    override fun onViewport() { viewportTick++ }
                                    override fun onStylusSeen() {
                                        canvases.forEach { it?.stylusSeen = true }
                                        if (app.settings.state.value.fingerMode == com.advnotes.app.data.FingerMode.AUTO) {
                                            Toast.makeText(c, tr("Pen detected – fingers now scroll and zoom"), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    override fun onAiLasso(page: Page, poly: FloatArray) {
                                        vm.afterAiLasso()
                                        vm.aiLasso(page, poly) { while (canvases.any { it?.inputActive == true }) kotlinx.coroutines.delay(40) }
                                    }
                                    override fun onLinkTap(link: com.advnotes.app.model.PageLink) = goToPage(link.notebookId, link.pageId)
                                    override fun onSwipePage(dir: Int) {
                                        if (navNow == "VERTICAL") vm.appendAndShow() else vm.swipe(dir, if (navNow == "TWO_PAGE") 2 else 1)
                                    }
                                    override fun onActivePage(index: Int) = vm.scrolledTo(index)
                                    override fun onSelectionDrag(x: Float, y: Float) = ws.dragSelection(notebookId, v, x, y)
                                    override fun onSelectionDrop(x: Float, y: Float) = ws.dropSelection(v, x, y, scope)
                                    override fun onSelectionDragCancel() = ws.cancelDrag()
                                    override fun onCommitPages(pages: List<Page>) = vm.commitAll(pages)
                                    override fun onNeedPage() { if (vm.ui.value.notebook?.lockPages == false) vm.appendPage() }
                                    override fun onEmptyTap(x: Float, y: Float) {
                                        // The tap that ends typing in a text box is just that.
                                        if (System.currentTimeMillis() - textDoneAt > 700) quickMenu = QuickMenu(slot, x, y, v.viewToPage(x, y))
                                    }
                                    override fun onTouchStart() {
                                        finishText()
                                        // Touching the page puts the menu away; that tap does nothing else.
                                        if (quickMenu != null) { quickMenu = null; textDoneAt = System.currentTimeMillis() }
                                        if (activeSlot != slot) {
                                            canvases.getOrNull(activeSlot)?.clearSelection()
                                            selInfo = null
                                            activeSlot = slot
                                        }
                                        canvas = v
                                        if (navNow == "VERTICAL") return
                                        val target = (vm.ui.value.pageIndex.let { if (navNow == "TWO_PAGE") it - it % 2 else it }) + slot
                                        if (vm.ui.value.pageIndex != target) vm.goTo(target)
                                    }
                                }
                                v.restoreDocY = vm.savedDocY
                                canvases[slot] = v
                                if (slot == 0) canvas = v
                            }
                        },
                        onRelease = { v -> if (v.continuous) vm.savedDocY = v.docY; if (canvases[slot] === v) canvases[slot] = null; if (canvas === v) canvas = canvases[0] },
                        update = { v ->
                            v.themeDeskColor = deskColor; v.scenery = scenery; v.empty = nb == null
                            if (nb != null && slotPage != null) {
                                val pageChanged = v.tag != slotPage.id
                                v.notebookId = nb.id
                                v.paperStyle = nb.paper
                                v.paperColor = nb.paperColor
                                v.continuous = nav == "VERTICAL"
                                if (v.continuous) {
                                    // The view moves only when asked to (page list, new page…), not because scrolling changed the page.
                                    // Straight from the source: [ui] can be a moment older than an edit the canvas has just made,
                                    // and handing that back would undo it on screen and drop the selection.
                                    val now = vm.ui.value.takeIf { it.notebook?.id == nb.id } ?: ui
                                    val jump = v.getTag(R.id.canvas_nav) != now.nav
                                    v.setTag(R.id.canvas_nav, now.nav)
                                    v.setPages(now.notebook?.pages ?: nb.pages, now.pageIndex, jump, soft = now.softNav == now.nav)
                                } else v.page = slotPage
                                v.mathMarks = if (settings.mathCheck && settings.aiEnabled && mathVerdicts.isNotEmpty()) MathCheck.marks(slotPage, mathVerdicts) else emptyList()
                                v.party = party
                                v.aiLoops = aiLassos.filter { v.continuous || it.pageId == slotPage.id }.map { InkCanvasView.AiLoop(it.poly, it.note, it.pageId) }
                                if (pageChanged && !v.continuous) {
                                    v.tag = slotPage.id; v.clearSelection()
                                    v.scrollToTop()
                                }
                            }
                            v.swipeLabel = { dir ->
                                val st = vm.ui.value; val book = st.notebook
                                val step = if (navNow == "TWO_PAGE") 2 else 1
                                val target = st.pageIndex - st.pageIndex % step + dir * step
                                when {
                                    book == null -> null
                                    // One long document: only the end has something to pull for.
                                    navNow == "VERTICAL" -> if (dir > 0 && !book.lockPages) "" else null
                                    target < 0 -> if (book.lockPages) null else "New page before"
                                    target < book.pages.size -> if (dir > 0) "Next page" else "Previous page"
                                    book.lockPages -> null
                                    else -> "New page"
                                }
                            }
                            v.swipeAxis = when (nav) { "HORIZONTAL", "TWO_PAGE" -> 1; "VERTICAL" -> 2; else -> 0 }
                            v.tool = tool
                            v.resizing = ws.resizing
                            v.prefs = InputPrefs(settings.fingerMode, settings.penButton, settings.pressureCurve, settings.holdToShape)
                        },
                    )
                    }
                    textEdit?.takeIf { it.slot == slot }?.let { e ->
                        val v = canvases[slot]
                        if (v != null) {
                            viewportTick   // re-place on pan/zoom
                            TextBoxEditor(e, v, boxW, onChange = { textEdit = it; lastTextSize = it.size; lastTextFont = it.font }, onDone = { finishText() })
                        }
                    }
                    cropping?.takeIf { it.first == slot }?.let { (_, im) ->
                        val v = canvases[slot]
                        if (v != null && nb != null) {
                            viewportTick
                            CropOverlay(im, nb.id, v, onDone = { cropped ->
                                v.clearSelection()
                                vm.commit(v.page.copy(images = v.page.images.map { if (it.id == cropped.id) cropped else it }))
                                cropping = null
                            }, onCancel = { cropping = null })
                        }
                    }
                    quickMenu?.takeIf { it.slot == slot }?.let { m ->
                        val empty = slotPage?.let { it.strokes.isEmpty() && it.texts.isEmpty() && it.images.isEmpty() } != false
                        fun act(label: String, strong: Boolean = false, f: () -> Unit) = BarAction(label, strong) { quickMenu = null; f() }
                        ContextBar(
                            androidx.compose.ui.geometry.Rect(m.x, m.y, m.x, m.y), androidx.compose.ui.unit.IntSize(boxW, boxH),
                            listOfNotNull(
                                InkClipboard.clip?.let { c -> act(tr("Paste here"), true) { pasteOnto(c, ui.pageIndex, m.at) } },
                                act(tr("Insert picture")) { imageAt = m.at; handle.pickImage() },
                                if (empty) null else act(tr("Select all")) { canvases[slot]?.selectAll() },
                                if (ui.canUndo) act(tr("Undo")) { vm.undo() } else null,
                            ),
                            more = listOfNotNull(
                                if (nb?.lockPages == true) null else act(tr("New page after this one")) { vm.insertPage(before = false) },
                                act(tr("Rotate page 90°")) { canvases[slot]?.page?.id?.let { vm.rotatePages(setOf(it)) } },
                                act(tr("Paper style…")) { showPaper = true },
                            ),
                        )
                    }
                    if (slot == activeSlot && cropping == null) selInfo?.let { s ->
                        SelectionBar(
                            at = androidx.compose.ui.geometry.Rect(s.left, s.top, s.right, s.bottom), area = androidx.compose.ui.unit.IntSize(boxW, boxH),
                            hasItems = s.count > 0,
                            canEditText = canvas?.selectedTexts()?.size == 1 && canvas?.selectedStrokes()?.isEmpty() == true,
                            onEditText = {
                                val v = canvas ?: return@SelectionBar
                                val t = v.selectedTexts().singleOrNull() ?: return@SelectionBar
                                v.clearSelection()
                                startText(activeSlot, t.x, t.y, t, t.width)
                            },
                            onToText = {
                                val v = canvas ?: return@SelectionBar
                                hwRequest = HwRequest(v.selectedStrokes(), v.selectionBitmap())
                            },
                            onSolve = if (!settings.aiEnabled) null else fun() {
                                val v = canvas ?: return
                                aiImage = v.selectionBitmap()
                                aiBounds = v.selectionBoundsPage()
                            },
                            onHomework = if (!settings.aiEnabled) null else fun() {
                                homeworkImg = canvas?.selectionBitmap() ?: return
                            },
                            onGraph = if (!settings.aiEnabled) null else fun() {
                                val v = canvas ?: return
                                val img = v.selectionBitmap() ?: return
                                val sel = v.selectionBoundsPage() ?: return
                                val page = vm.currentPage ?: return
                                graphReq = img to graphPlacement(sel, RectF(0f, 0f, com.advnotes.app.model.PAGE_WIDTH, page.height))
                            },
                            onLink = { linkAt = canvas?.selectionBoundsPage() },
                            onPicture = if (canvas?.canTakePicture != true) null else fun() {
                                val pic = canvas?.areaPicture() ?: return
                                canvas?.clearSelection()
                                scope.launch {
                                    InkClipboard.clip = vm.pictureClip(pic)
                                    Toast.makeText(ctx, tr("Copied – tap an empty spot with your finger to paste"), Toast.LENGTH_SHORT).show()
                                }
                            },
                            onCopy = {
                                InkClipboard.clip = canvas?.selectionClip()
                                Toast.makeText(ctx, tr("Copied – tap an empty spot with your finger to paste"), Toast.LENGTH_SHORT).show()
                            },
                            onCut = {
                                val v = canvas
                                InkClipboard.clip = v?.selectionClip()
                                v?.deleteSelection()
                                Toast.makeText(ctx, tr("Cut – tap an empty spot with your finger to paste"), Toast.LENGTH_SHORT).show()
                            },
                            onMove = { moving = canvas?.selectionClip() },
                            onCrop = canvas?.let { v ->
                                val one = v.selectedImages().singleOrNull()
                                if (one != null && v.selectedStrokes().isEmpty() && v.selectedTexts().isEmpty()) ({ cropping = activeSlot to one }) else null
                            },
                            onLock = { canvas?.lockSelection() },
                            onDuplicate = { canvas?.duplicateSelection() },
                            onTurn = if (canvas?.onlyInk == true) ({ canvas?.turnSelection() }) else null,
                            onSticker = if (canvas?.onlyInk == true) fun() {
                                val v = canvas ?: return
                                val key = com.advnotes.app.ink.StickerBook.add(v.selectedStrokes())
                                v.clearSelection()
                                vm.setTool(vm.tool.value.copy(tool = Tool.STICKER, sticker = key, stickerTurn = 0, stickerFlip = false))
                                Toast.makeText(ctx, tr("Saved to your stickers – tap the page to add it"), Toast.LENGTH_SHORT).show()
                            } else null,
                            onCopyReply = canvas?.selectedImages()?.firstNotNullOfOrNull { AiLasso.replyFor(it.id) }?.let { text -> {
                                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("AI reply", text))
                                canvas?.clearSelection()
                                Toast.makeText(ctx, tr("AI reply copied"), Toast.LENGTH_SHORT).show()
                            } },
                            onColor = { canvas?.recolorSelection(it) },
                            onDelete = { canvas?.deleteSelection() },
                        )
                    }
                    }
                }
                }
            }
            if (showPages && nb != null) {
                PagesSidebar(
                    nb = nb, pageIndex = ui.pageIndex, pressureCurve = settings.pressureCurve,
                    onGo = vm::goTo, onClose = { showPages = false }, vm = vm,
                    modifier = Modifier.width(if (outerW >= 900.dp) 300.dp else if (outerW >= 600.dp) 250.dp else 156.dp).fillMaxHeight(),
                )
            }
            if (panel.visible && wide && !panelLeft) {
                ResizeHandle(outerW, panelLeft) { panelFraction = it(panelFraction) }
                ToolPanel(panel, tools, hostFor, vm::openTool, vm::closeTool, vm::showPicker, vm::closePanel,
                    Modifier.width(panelW).fillMaxHeight(), grip = panelGrip)
            }
            }
            if (panel.visible && !wide) {
                // Phones: the panel covers the lower part of the page; drag its top edge to resize.
                val totalH = with(LocalDensity.current) { maxHeight.toPx() }
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(phonePanelFraction)) {
                    Box(
                        Modifier.fillMaxWidth().height(14.dp).background(MaterialTheme.colorScheme.surfaceVariant)
                            .pointerInput(totalH) {
                                detectVerticalDragGestures { _, dy -> phonePanelFraction = (phonePanelFraction - dy / totalH).coerceIn(0.3f, 0.92f) }
                            },
                        contentAlignment = Alignment.Center,
                    ) { Box(Modifier.size(36.dp, 3.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp))) }
                    ToolPanel(
                        panel, tools, hostFor, vm::openTool, vm::closeTool, vm::showPicker, vm::closePanel,
                        Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }
            }
            }
        }
        panelDragAt?.let { p -> DropHint(if (p.x < area.center.x) Dock.LEFT else Dock.RIGHT, area, thickness = 0.35f) }
        }
    }


    if (showPaper && nb != null) {
        var scopeSel by remember { mutableStateOf(EditorViewModel.PaperScope.ALL) }
        var style by remember { mutableStateOf(page?.paper ?: nb.paper) }
        AlertDialog(
            onDismissRequest = { showPaper = false },
            title = { Text(tr("Paper style")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaperPicker(style) { style = it }
                    listOf(
                        EditorViewModel.PaperScope.ALL to tr("All pages"),
                        EditorViewModel.PaperScope.THIS_PAGE to tr("This page only"),
                        EditorViewModel.PaperScope.FROM_HERE to tr("This page and all after it (new pages too)"),
                    ).forEach { (k, label) ->
                        Row(Modifier.fillMaxWidth().selectable(scopeSel == k, role = Role.RadioButton) { scopeSel = k }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(scopeSel == k, null, Modifier.padding(end = 10.dp, top = 4.dp, bottom = 4.dp)); Text(label)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.setPaper(style, scopeSel); showPaper = false }) { Text(tr("Apply")) } },
            dismissButton = { TextButton(onClick = { showPaper = false }) { Text(tr("Cancel")) } },
        )
    }

    if (showRename && nb != null) {
        var t by remember { mutableStateOf(nb.title) }
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text(tr("Rename notebook")) },
            text = { OutlinedTextField(t, { t = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.rename(t.trim().ifEmpty { "Untitled" }); showRename = false }) { Text(tr("Save")) } },
            dismissButton = { TextButton(onClick = { showRename = false }) { Text(tr("Cancel")) } },
        )
    }

    if (showNav) {
        val opts = listOf(
            "ARROWS" to tr("Arrows and new-page button"),
            "HORIZONTAL" to tr("Horizontal – swipe sideways, pull well past the last page for a new one"),
            "TWO_PAGE" to tr("Two pages side by side – swipe sideways"),
            "VERTICAL" to tr("Scroll through all pages – pull up past the last one for a new page"),
        )
        AlertDialog(
            onDismissRequest = { showNav = false },
            title = { Text(tr("Page navigation")) },
            text = {
                Column {
                    opts.forEach { (k, label) ->
                        Row(
                            Modifier.fillMaxWidth().selectable(nav == k, role = Role.RadioButton) { app.settings.update { it.copy(pageNav = k) }; showNav = false },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(nav == k, null, Modifier.padding(end = 10.dp, top = 4.dp, bottom = 4.dp))
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(
                        tr("Swipe with one finger when fingers scroll, or two fingers when they draw."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showNav = false }) { Text(tr("Done")) } },
        )
    }


    moving?.let { clip ->
        val book = ui.notebook
        if (book != null) MovePageDialog(book, ui.pageIndex,
            onPick = { i ->
                canvas?.clearSelection(); vm.removeClip(clip); moving = null
                vm.goTo(i); pasteOnto(clip, i)
            },
            onNewPage = if (book.lockPages) null else ({
                canvas?.clearSelection(); vm.removeClip(clip); moving = null
                val at = book.pages.size
                vm.goTo(book.pages.size - 1); vm.addPage(); pasteOnto(clip, at)
            }),
            onDismiss = { moving = null })
    }
    linkAt?.let { at ->
        val book = ui.notebook
        if (book != null) LinkPickerDialog(book, onPick = { t ->
            vm.addLink(com.advnotes.app.model.PageLink(x = (at.right + 6f).coerceAtMost(com.advnotes.app.model.PAGE_WIDTH - 120f), y = at.top,
                notebookId = t.notebookId, pageId = t.pageId, label = if (t.notebookId == book.id) t.title else t.notebookTitle + " · " + t.title))
            canvas?.clearSelection(); linkAt = null
        }, onDismiss = { linkAt = null })
    }
    homeworkImg?.let { img ->
        HomeworkDialog(img, ui.notebook?.title.orEmpty()) { homeworkImg = null; canvas?.clearSelection() }
    }
    graphReq?.let { (img, rect) ->
        GraphDialog(img, onResult = { bmp -> vm.insertImage(rect, { id -> if (id != null) canvas?.pendingSelectImage = id }) { bmp } }) { graphReq = null }
    }
    if (audioSheet && nb != null) {
        RecordingSheet(
            notebookId = nb.id,
            pageId = page?.id,
            defaultTitle = remember { java.text.SimpleDateFormat("d MMM yyyy, HH:mm", java.util.Locale.getDefault()).format(java.util.Date()) },
            onDismiss = { audioSheet = false },
            onReady = { res ->
                audioSheet = false
                val v = canvas
                if (v != null) vm.insertAudio(res.asset, res.title, res.durationMs, v.visiblePageRect(), res.pageId) { id ->
                    if (id != null) canvas?.pendingSelectAudio = id
                }
            },
        )
    }
    hwRequest?.let { req ->
        HandwritingSheet(
            req = req,
            onReplace = { text, size -> canvas?.replaceSelectionWithText(text, size); hwRequest = null },
            onAddBelow = { text -> vm.insertAnswer(text, canvas?.selectionBoundsPage(), below = true); canvas?.clearSelection(); hwRequest = null },
            onDismiss = { hwRequest = null },
        )
    }

    aiImage?.let { bmp ->
        AiSheet(
            vm = vm,
            image = bmp,
            onInsert = { text -> vm.insertAnswer(text, aiBounds); canvas?.clearSelection(); aiImage = null },
            onDismiss = { vm.cancelAi(); aiImage = null },
            onSettings = { vm.cancelAi(); aiImage = null; onSettings() },
        )
    }
}

// ----------------------------------------------------------------------------------------
// Toolbar
// ----------------------------------------------------------------------------------------

enum class Dock { TOP, BOTTOM, LEFT, RIGHT }

/** Drag handle: drag to move the bar/panel, tap for [onTap]. Reports pointer positions in root coordinates. */
@Composable
fun DragGrip(
    description: String,
    onTap: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    rotate: Boolean = false,
) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var pos by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .size(40.dp)
            .onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(Unit) { detectTapGestures { onTap() } }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { o -> pos = origin + o; onDragStart(pos) },
                    onDrag = { change, d -> change.consume(); pos += d; onDrag(pos) },
                    onDragEnd = onDragEnd,
                    onDragCancel = onDragEnd,
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(L.DragIndicator, description, Modifier.rotate(if (rotate) 90f else 0f),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Scrolls this to where it can be seen well, with a neighbour on either side, when it is [on] and whenever one of [keys] changes. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.keepInView(on: Boolean, vararg keys: Any?): Modifier {
    val me = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val d = LocalDensity.current
    LaunchedEffect(on, *keys) { if (on) with(d) { me.bringIntoView(androidx.compose.ui.geometry.Rect(-46.dp.toPx(), -46.dp.toPx(), 88.dp.toPx(), 88.dp.toPx())) } }
    return this.then(Modifier.bringIntoViewRequester(me))
}

/**
 * Hold anywhere on this and pull to move it. Positions are in root coordinates. Until the hold has lasted long enough
 * everything on it works as usual; from then on it gets nothing more of this touch.
 */
@Composable
internal fun Modifier.holdToMove(onStart: (Offset) -> Unit, onDrag: (Offset) -> Unit, onEnd: () -> Unit): Modifier {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val start by androidx.compose.runtime.rememberUpdatedState(onStart); val drag by androidx.compose.runtime.rememberUpdatedState(onDrag); val end by androidx.compose.runtime.rememberUpdatedState(onEnd)
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    return this.onGloballyPositioned { origin = it.positionInRoot() }.pointerInput(Unit) {
        val first = androidx.compose.ui.input.pointer.PointerEventPass.Initial
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = first)
            // Null when the hold lasted: neither let go nor moved on.
            val broken = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val e = awaitPointerEvent(first); val c = e.changes.firstOrNull { it.id == down.id }
                    if (c == null || !c.pressed || e.changes.size > 1 || (c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                }
                true
            }
            if (broken != null) return@awaitEachGesture
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            var moving = false
            try {
                while (true) {
                    val e = awaitPointerEvent(first); val c = e.changes.firstOrNull { it.id == down.id } ?: break
                    e.changes.forEach { it.consume() }
                    if (!c.pressed) break
                    if (!moving && (c.position - down.position).getDistance() > viewConfiguration.touchSlop) { moving = true; start(origin + c.position) }
                    else if (moving) drag(origin + c.position)
                }
            } finally { if (moving) end() }
        }
    }
}

/** The pen toolbar. Horizontal when docked top/bottom, vertical on the sides; icons are centred. */
@Composable
internal fun ToolBar(
    tool: ToolState,
    onChange: (ToolState) -> Unit,
    dock: Dock,
    /** Lets the bar be carried to another edge. */
    mover: Modifier,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onImage: () -> Unit,
    onRecord: () -> Unit,
    /** Shows the AI lasso (hidden while AI features are off). */
    aiLasso: Boolean,
) {
    val vertical = dock == Dock.LEFT || dock == Dock.RIGHT
    // "tool" = options popped out from the selected tool's icon, "tune" = from the options button
    var optionsAt by remember { mutableStateOf<String?>(null) }
    var customise by remember { mutableStateOf(false) }
    val barItems = AdvNotesApp.instance.settings.state.collectAsState().value.toolbarItems
    if (customise) CustomiseDialog(tool) { customise = false }
    // Undo and redo stay where they are while the tools beside them scroll.
    val pinned: @Composable () -> Unit = {
        BarButton(BarItem.UNDO.icon, BarItem.UNDO.label, enabled = canUndo, onClick = onUndo)
        BarButton(BarItem.REDO.icon, BarItem.REDO.label, enabled = canRedo, onClick = onRedo)
    }
    val scroll = rememberScrollState()
    val items: @Composable () -> Unit = {
        // Stickers start with choosing one.
        fun pick(t: Tool) { if (tool.tool == t) { optionsAt = "tool" } else { optionsAt = if (t == Tool.STICKER) "tool" else null; onChange(tool.copy(tool = t)) } }
        ToolbarLayout.parse(barItems).forEach { (item, shown) ->
            if (!shown || item.pinned || (item == BarItem.AI_LASSO && !aiLasso)) return@forEach
            key(item) {
                when (item) {
                    BarItem.IMAGE -> BarButton(item.icon, item.label, onClick = onImage)
                    BarItem.RECORD -> BarButton(item.icon, item.label, onClick = onRecord)
                    // The options of the tool just picked take room from the bar; it must not end up behind them.
                    else -> Box(Modifier.keepInView(tool.tool == item.tool, scroll.viewportSize, scroll.maxValue)) {
                        val t = item.tool!!
                        BarButton(item.icon, item.label, selected = tool.tool == t) { pick(t) }
                        if (tool.tool == t) ToolOptionsPopup(optionsAt == "tool", tool, onChange) { optionsAt = null }
                    }
                }
            }
        }
    }
    // Colours and other choices of the tool in hand: a section of their own, so they never scroll away with the tools.
    val options: @Composable () -> Unit = {
        when (tool.tool) {
            Tool.PEN, Tool.LINE, Tool.SHAPE, Tool.TEXT -> {
                com.advnotes.app.ui.PaletteDots(tool.penColor, marker = false) { c -> onChange(tool.copy(penColor = c)) }
            }
            Tool.HIGHLIGHTER -> {
                com.advnotes.app.ui.PaletteDots(tool.hlColor, marker = true) { c -> onChange(tool.copy(hlColor = c)) }
            }
            Tool.ERASER -> if (!vertical) EraserMode.entries.forEach { m ->
                FilterChip(m == tool.eraserMode, { onChange(tool.copy(eraserMode = m)) },
                    label = { Text(if (m == EraserMode.STROKE) tr("Whole stroke") else tr("Partial")) })
            }
            Tool.LASSO -> LassoShapeChoice(tool, onChange)
            Tool.AI_LASSO -> { LassoShapeChoice(tool, onChange); AiChoice(vertical) }
            Tool.STICKER -> {
                BarButton(L.Rotate, tr("Turn")) { onChange(tool.copy(stickerTurn = (tool.stickerTurn + 1) % 4)) }
                BarButton(L.Flip, tr("Flip"), selected = tool.stickerFlip) { onChange(tool.copy(stickerFlip = !tool.stickerFlip)) }
                StickerStrip(tool, onChange)
            }
        }
        // The lasso has a single choice, already in the bar.
        if (tool.tool != Tool.LASSO && tool.tool != Tool.AI_LASSO) Box {
            BarButton(L.Tune, tr("Tool options")) { optionsAt = "tune" }
            ToolOptionsPopup(optionsAt == "tune", tool, onChange) { optionsAt = null }
        }
    }
    // Stays put at the end of the bar while the tools scroll.
    val gear: @Composable () -> Unit = { BarButton(L.Settings, tr("Customise tools")) { customise = true } }
    val line = MaterialTheme.colorScheme.outlineVariant
    val optionScroll = rememberScrollState()
    // A rail along the whole edge, part of the frame around the page. The options get the space they need, up to
    // about half of it; the tools scroll in what is left.
    BoxWithConstraints(mover.background(MaterialTheme.colorScheme.surfaceContainer).semantics { contentDescription = tr("Toolbar (hold and drag to move it)") }) {
        val room = if (vertical) maxHeight else maxWidth
        if (vertical) Column(Modifier.width(52.dp).fillMaxHeight().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            pinned()
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f, fill = false)) {
                    Column(Modifier.verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) { items() }
                    MoreHints(scroll, vertical = true)
                }
                Box(Modifier.padding(vertical = 7.dp).size(26.dp, 1.dp).background(line))
                Box {
                    Column(Modifier.heightIn(max = room * 0.46f).verticalScroll(optionScroll),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) { options() }
                    MoreHints(optionScroll, vertical = true)
                }
            }
            gear()
        } else Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            pinned()
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Box(Modifier.weight(1f, fill = false), contentAlignment = Alignment.CenterStart) {
                    Row(Modifier.horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) { items() }
                    MoreHints(scroll, vertical = false)
                }
                Box(Modifier.padding(horizontal = 9.dp).size(1.dp, 24.dp).background(line))
                Box(contentAlignment = Alignment.CenterStart) {
                    Row(Modifier.widthIn(max = room * 0.5f).horizontalScroll(optionScroll),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { options() }
                    MoreHints(optionScroll, vertical = false)
                }
            }
            gear()
        }
    }
}

/** Rectangle or freehand, as two small pictures; shared by the lasso and the AI lasso. */
@Composable
private fun LassoShapeChoice(tool: ToolState, onChange: (ToolState) -> Unit) {
    @Composable fun choice(icon: ImageVector, label: String, rect: Boolean) {
        val on = tool.lassoRect == rect
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                .selectable(on, role = Role.RadioButton) { onChange(tool.copy(lassoRect = rect)) }.semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, Modifier.size(22.dp), tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
    }
    choice(RectLassoIcon, tr("Rectangle"), true)
    choice(FreeLassoIcon, tr("Freehand"), false)
}

/** Small preview of a shape, drawn with the same geometry the Shapes tool uses. */
@Composable
private fun ShapeIcon(kind: ShapeKind) {
    val color = androidx.compose.material3.LocalContentColor.current
    androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
        val m = 2.dp.toPx(); val e = size.width - m
        val lines = kind == ShapeKind.LINE || kind == ShapeKind.ARROW
        val strokes = com.advnotes.app.ink.ShapeFactory.make(kind, m, if (lines) e else m, e, if (lines) m else e)
        for (xy in strokes) {
            val p = androidx.compose.ui.graphics.Path()
            p.moveTo(xy[0], xy[1])
            var i = 2
            while (i + 1 < xy.size) { p.lineTo(xy[i], xy[i + 1]); i += 2 }
            drawPath(p, color, style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
    }
}

/** What a slider below sets, with its value at the other end. */
@Composable
private fun ValueRow(label: String, value: String) = Row(Modifier.fillMaxWidth()) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ToolOptionsPopup(expanded: Boolean, tool: ToolState, onChange: (ToolState) -> Unit, onDismiss: () -> Unit) {
    // Opens next to the tool's icon in the toolbar instead of as a dialog in the middle of the screen.
    PanelMenu(expanded, onDismiss, Modifier.width(if (tool.tool == Tool.STICKER) 384.dp else 300.dp), title = BarItem.entries.first { it.tool == tool.tool }.label) {
        Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 8.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (tool.tool) {
                    Tool.PEN, Tool.LINE, Tool.SHAPE, Tool.TEXT -> {
                        ValueRow(tr("Thickness"), "%.1f".format(tool.penWidth))
                        Slider(tool.penWidth, { onChange(tool.copy(penWidth = it)) }, Modifier.semantics { contentDescription = tr("Thickness") }, valueRange = 1f..20f)
                        if (tool.tool == Tool.PEN) Text(
                            tr("Tip: draw a line or shape and hold the pen still for a moment to snap it to a perfect shape."),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Tool.HIGHLIGHTER -> {
                        ValueRow(tr("Thickness"), "${tool.hlWidth.roundToInt()}")
                        Slider(tool.hlWidth, { onChange(tool.copy(hlWidth = it)) }, Modifier.semantics { contentDescription = tr("Thickness") }, valueRange = 8f..60f)
                        Row(Modifier.toggleable(tool.hlStraight, role = Role.Switch) { onChange(tool.copy(hlStraight = it)) }, verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("Always straight lines"), Modifier.weight(1f))
                            Switch(tool.hlStraight, null)
                        }
                    }
                    Tool.ERASER -> {
                        ValueRow(tr("Size"), "${tool.eraserSize.roundToInt()}")
                        Slider(tool.eraserSize, { onChange(tool.copy(eraserSize = it)) }, Modifier.semantics { contentDescription = tr("Eraser size") }, valueRange = 8f..120f)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            EraserMode.entries.forEach { m ->
                                FilterChip(m == tool.eraserMode, { onChange(tool.copy(eraserMode = m)) },
                                    label = { Text(if (m == EraserMode.STROKE) tr("Whole stroke") else tr("Partial")) })
                            }
                        }
                    }
                    Tool.LASSO -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { LassoShapeChoice(tool, onChange) }
                    Tool.AI_LASSO -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { LassoShapeChoice(tool, onChange); AiChoice(false) }
                    Tool.STICKER -> {
                        StickerGrid(tool) { onChange(tool.copy(sticker = it)); onDismiss() }
                        ValueRow(tr("Size"), "${tool.stickerSize.roundToInt()}")
                        Slider(tool.stickerSize, { onChange(tool.copy(stickerSize = (it / 10).roundToInt() * 10f)) }, Modifier.semantics { contentDescription = tr("Sticker size") }, valueRange = 40f..160f)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { com.advnotes.app.ui.PaletteDots(tool.penColor, marker = false) { c -> onChange(tool.copy(penColor = c)) } }
                    }
                }
                if (tool.tool == Tool.SHAPE) {
                    Text(tr("Shape"), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ShapeKind.entries.filter { it != ShapeKind.POLYGON }.forEach { k ->
                            FilterChip(k == tool.shape, { onChange(tool.copy(shape = k)) }, label = { Text(k.label) }, leadingIcon = { ShapeIcon(k) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionBar(
    /** The selection, and the space around it, in px. */
    at: androidx.compose.ui.geometry.Rect,
    area: androidx.compose.ui.unit.IntSize,
    hasItems: Boolean,
    canEditText: Boolean,
    onEditText: () -> Unit,
    /** null hides Solve (AI features off). */
    onSolve: (() -> Unit)?,
    onToText: () -> Unit,
    /** AI actions (null while AI is off): homework → Timetable, sketch → graph. */
    onHomework: (() -> Unit)?,
    onGraph: (() -> Unit)?,
    onLink: () -> Unit,
    /** Copies the circled part of an imported page as a picture. */
    onPicture: (() -> Unit)?,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onMove: () -> Unit,
    /** Shown when exactly one picture is selected. */
    onCrop: (() -> Unit)?,
    onLock: () -> Unit,
    onDuplicate: () -> Unit,
    /** Only for ink. */
    onTurn: (() -> Unit)?,
    onSticker: (() -> Unit)?,
    /** Only when an AI solution drawn this session is selected. */
    onCopyReply: (() -> Unit)? = null,
    onColor: (Int) -> Unit,
    onDelete: () -> Unit,
) = ContextBar(
    at, area,
    listOfNotNull(
        onSolve?.let { BarAction(tr("Solve"), strong = true, onClick = it) },
        if (hasItems) BarAction(tr("Duplicate"), onClick = onDuplicate) else null,
        if (hasItems) BarAction(tr("Copy"), onClick = onCopy) else onPicture?.let { BarAction(tr("Copy"), onClick = it) },
        if (hasItems) BarAction(tr("Cut"), onClick = onCut) else null,
        onCrop?.let { BarAction(tr("Crop"), onClick = it) },
        if (canEditText) BarAction(tr("Edit text"), onClick = onEditText) else null,
        if (hasItems) BarAction(tr("Colour"), panel = { close ->
            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.advnotes.app.ui.Palettes.now(AdvNotesApp.instance.settings.state.value, false).forEach { c -> ColorDot(c, false) { onColor(c); close() } }
                com.advnotes.app.ui.CustomColorDots(null) { c -> onColor(c); close() }
            }
        }) else null,
        if (hasItems) BarAction(tr("Lock"), onClick = onLock) else null,
        if (hasItems) BarAction(tr("Delete"), danger = true, onClick = onDelete) else null,
    ),
    more = listOfNotNull(
        onTurn?.let { BarAction(tr("Rotate 90°"), onClick = it) },
        onSticker?.let { BarAction(tr("Save as a sticker"), onClick = it) },
        BarAction(tr("To text"), onClick = onToText),
        onCopyReply?.let { BarAction(tr("Copy AI reply"), onClick = it) },
        if (hasItems) BarAction(tr("Move to page…"), onClick = onMove) else null,
        if (hasItems) onPicture?.let { BarAction(tr("Copy the area as a picture"), onClick = it) } else null,
        BarAction(tr("Link to page…"), onClick = onLink),
        onHomework?.let { BarAction(tr("Add to timetable"), onClick = it) },
        onGraph?.let { BarAction(tr("Make a graph"), onClick = it) },
    ),
)

/**
 * Types straight onto the page: an editable box drawn at the text's place and zoom, with a dashed outline,
 * a handle on the right edge to change where lines wrap, and a small bar for size, colour and delete.
 */
@Composable
private fun TextBoxEditor(e: TextEdit, v: InkCanvasView, areaW: Int, onChange: (TextEdit) -> Unit, onDone: () -> Unit) {
    val d = LocalDensity.current
    val cur by androidx.compose.runtime.rememberUpdatedState(e)
    val s = v.viewScale
    val vx = v.pageToViewX(e.x); val vy = v.pageToViewY(e.y)
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    var boxH by remember { mutableStateOf(0) }
    val primary = MaterialTheme.colorScheme.primary
    val field = androidx.compose.ui.text.input.TextFieldValue(e.text, androidx.compose.ui.text.TextRange(e.text.length))
    var tfv by remember(e.existing?.id, e.x, e.y) { mutableStateOf(field) }
    if (tfv.text != e.text) tfv = tfv.copy(text = e.text)

    Box(
        Modifier
            .offset { IntOffset(vx.roundToInt(), vy.roundToInt()) }
            .width(with(d) { (e.width * s).toDp() })
            .onSizeChanged { boxH = it.height },
    ) {
        androidx.compose.foundation.text.BasicTextField(
            value = tfv,
            onValueChange = { tfv = it; if (it.text != cur.text) onChange(cur.copy(text = it.text)) },
            textStyle = androidx.compose.ui.text.TextStyle(
                color = androidx.compose.ui.graphics.Color(e.color), fontSize = with(d) { (e.size * s).toSp() },
                fontFamily = com.advnotes.app.ui.APP_FONTS.firstOrNull { it.first == e.font }?.third,
                lineHeight = androidx.compose.ui.unit.TextUnit(1.15f, androidx.compose.ui.unit.TextUnitType.Em),
            ),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(primary),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .drawBehind {
                    drawRect(
                        primary, topLeft = Offset(-4f, -4f), size = androidx.compose.ui.geometry.Size(size.width + 8f, size.height + 8f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(14f, 10f)),
                        ),
                    )
                },
        )
        // drag the right edge to change where lines wrap
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .offset(x = 14.dp)
                .size(22.dp)
                .background(primary, CircleShape)
                .pointerInput(Unit) {
                    detectDragGestures { ch, drag ->
                        ch.consume()
                        val c = cur
                        onChange(c.copy(width = (c.width + drag.x / v.viewScale).coerceIn(40f, com.advnotes.app.model.PAGE_WIDTH - c.x)))
                    }
                },
        )
    }

    // style bar above the box (below it when there's no room)
    val barH = with(d) { 48.dp.toPx() }
    val gap = with(d) { 10.dp.toPx() }
    val by = if (vy - barH - gap > 0) vy - barH - gap else vy + boxH + gap
    val barW = with(d) { 420.dp.toPx() }
    val bx = vx.coerceIn(8f, (areaW - barW - 8f).coerceAtLeast(8f))
    Surface(
        Modifier.offset { IntOffset(bx.roundToInt(), by.roundToInt()) },
        shape = RoundedCornerShape(24.dp), tonalElevation = 6.dp, shadowElevation = 6.dp,
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onChange(cur.copy(size = (cur.size - 2f).coerceAtLeast(10f))) }) { Text("A−") }
            Text("${e.size.roundToInt()}", style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = { onChange(cur.copy(size = (cur.size + 2f).coerceAtMost(120f))) }) { Text("A+") }
            Box {
                var fontMenu by remember { mutableStateOf(false) }
                val fam = com.advnotes.app.ui.APP_FONTS.firstOrNull { it.first == e.font }?.third
                TextButton(onClick = { fontMenu = true }) { Text("Aa", fontFamily = fam, style = MaterialTheme.typography.titleMedium) }
                PanelMenu(fontMenu, { fontMenu = false }) {
                    com.advnotes.app.ui.APP_FONTS.forEach { (key, name, family) ->
                        DropdownMenuItem(
                            text = { Text(tr(name), fontFamily = family) },
                            leadingIcon = { if (key == e.font) Icon(L.Check, null) },
                            onClick = { fontMenu = false; onChange(cur.copy(font = key)) },
                        )
                    }
                }
            }
            com.advnotes.app.ui.Palettes.now(AdvNotesApp.instance.settings.state.value, false).forEach { c -> Box(Modifier.padding(horizontal = 2.dp)) { ColorDot(c, c == e.color, 26.dp) { onChange(cur.copy(color = c)) } } }
            com.advnotes.app.ui.CustomColorDots(e.color, 26.dp) { c -> onChange(cur.copy(color = c)) }
            IconButton(onClick = { onChange(cur.copy(text = "")); onDone() }) { Icon(L.Delete, tr("Delete")) }
            IconButton(onClick = onDone) { Icon(L.Check, tr("Done")) }
        }
    }
}

// ----------------------------------------------------------------------------------------
// AI solver sheet
// ----------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AiSheet(
    vm: EditorViewModel,
    image: Bitmap,
    onInsert: (String) -> Unit,
    onDismiss: () -> Unit,
    onSettings: () -> Unit,
) {
    val app = AdvNotesApp.instance
    val settings by app.settings.state.collectAsState()
    val ai by vm.ai.collectAsState()
    var mode by remember { mutableStateOf(SolveMode.SOLVE) }
    var subject by remember { mutableStateOf(vm.lastSubject) }
    var extra by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val provider = settings.provider
    val modelLabel = when (provider) {
        ProviderType.LOCAL -> settings.localModel ?: "no model selected"
        else -> app.settings.model(provider).ifBlank { "no model set" }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(L.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(tr("Solver"), style = MaterialTheme.typography.titleMedium)
                    Text("${provider.label} · $modelLabel", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = onSettings) { Text(tr("Change")) }
            }
            Surface(shape = RoundedCornerShape(12.dp), tonalElevation = 1.dp) {
                Image(
                    image.asImageBitmap(), "Selection",
                    Modifier.fillMaxWidth().heightIn(max = 160.dp).padding(8.dp),
                )
            }
            Text(tr("Subject"), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.advnotes.app.ai.Subject.entries.forEach { sub -> FilterChip(sub == subject, { subject = sub }, label = { Text(sub.label) }) }
            }
            Text(tr("What to do"), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SolveMode.entries.forEach { m -> FilterChip(m == mode, { mode = m }, label = { Text(m.label) }) }
            }
            OutlinedTextField(
                extra, { extra = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text(tr("Extra instructions (optional)")) },
                placeholder = { Text(tr("e.g. solve for x, use radians, answer in kJ/mol")) },
            )
            val running = ai is AiState.Running
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.solve(image, mode, extra, subject) }, enabled = !running) {
                    Text(if (ai is AiState.Done || ai is AiState.Error) tr("Ask again") else tr("Solve"))
                }
                if (running) OutlinedButton(onClick = vm::cancelAi) { Text(tr("Stop")) }
            }
            val steps by vm.aiSteps.collectAsState()
            if (ai !is AiState.Idle) com.advnotes.app.ui.ToolStepsView(steps, settings.developerMode)
            when (val s = ai) {
                AiState.Idle -> Unit
                is AiState.Running -> {
                    if (s.text.isEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(tr("Thinking…"))
                        }
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        AnswerText(s.text)
                    }
                }
                is AiState.Done -> {
                    var edited by remember(s.text) { mutableStateOf(s.text) }
                    OutlinedTextField(
                        edited, { edited = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("Answer (edit before writing)")) },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onInsert(edited) }, enabled = edited.isNotBlank()) { Text(tr("Write on page")) }
                        OutlinedButton(onClick = { clipboard.setText(AnnotatedString(edited)) }) { Text(tr("Copy")) }
                    }
                }
                is AiState.Error -> Text(s.message, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun AnswerText(text: String) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        SelectionContainer {
            Text(text, Modifier.fillMaxWidth().padding(14.dp), style = MaterialTheme.typography.bodyLarge)
        }
    }
}


// ----------------------------------------------------------------------------------------
// Handwriting → text sheet
// ----------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HandwritingSheet(
    req: HwRequest,
    onReplace: (String, Float) -> Unit,
    onAddBelow: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val app = AdvNotesApp.instance
    val settings by app.settings.state.collectAsState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val hasInk = req.strokes.isNotEmpty()
    var lang by remember { mutableStateOf(com.advnotes.app.ai.Handwriting.byName(settings.hwLanguage) ?: com.advnotes.app.ai.Handwriting.LANGUAGES[1]) }
    var engine by remember {
        mutableStateOf(
            if (!hasInk) com.advnotes.app.ai.HwEngine.AI
            else if (!settings.aiEnabled) com.advnotes.app.ai.HwEngine.ON_DEVICE
            else runCatching { com.advnotes.app.ai.HwEngine.valueOf(settings.hwEngine) }.getOrDefault(com.advnotes.app.ai.HwEngine.ON_DEVICE)
        )
    }
    var text by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var langMenu by remember { mutableStateOf(false) }

    fun run() {
        job?.cancel(); error = null; text = ""
        app.settings.update { it.copy(hwLanguage = lang.name, hwEngine = engine.name) }
        job = scope.launch {
            try {
                text = if (engine == com.advnotes.app.ai.HwEngine.ON_DEVICE) {
                    com.advnotes.app.ai.Handwriting.recognizeOnDevice(req.strokes, lang) { status = it }
                } else {
                    status = tr("Asking {0}…", settings.provider.label)
                    val client = com.advnotes.app.ai.AiClients.forProvider(settings.provider, app.settings, app.chatGpt, app.claudeCode, app.local)
                    com.advnotes.app.ai.Handwriting.recognizeAi(client, req.image ?: error("No image"), lang) { text = it }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            }
            status = null
        }
    }
    LaunchedEffect(Unit) { run() }

    ModalBottomSheet(onDismissRequest = { job?.cancel(); onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(tr("Handwriting to text"), style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box {
                    OutlinedButton(onClick = { langMenu = true }) { Text(lang.name) }
                    PanelMenu(langMenu, { langMenu = false }, Modifier.heightIn(max = 400.dp)) {
                        com.advnotes.app.ai.Handwriting.LANGUAGES.forEach { l ->
                            DropdownMenuItem(text = { Text(l.name) }, onClick = {
                                langMenu = false; lang = l
                                if (l.tag == null) engine = com.advnotes.app.ai.HwEngine.AI
                                run()
                            })
                        }
                    }
                }
                com.advnotes.app.ai.HwEngine.entries.forEach { e ->
                    val enabled = if (e == com.advnotes.app.ai.HwEngine.AI) settings.aiEnabled else (hasInk && lang.tag != null)
                    FilterChip(engine == e, { engine = e; run() }, label = { Text(e.label) }, enabled = enabled)
                }
            }
            Text(
                if (engine == com.advnotes.app.ai.HwEngine.ON_DEVICE) tr("Recognised on this device from your pen strokes (Google ML Kit). Works offline after the language model downloads.")
                else tr("Sent as an image to {0}. Also reads printed text and mixed languages.", settings.provider.label),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            status?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text(it)
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            OutlinedTextField(
                text, { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                label = { Text(tr("Text (you can edit it)")) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasInk) Button(enabled = text.isNotBlank(), onClick = { onReplace(text, 24f) }) { Text(tr("Replace ink")) }
                OutlinedButton(enabled = text.isNotBlank(), onClick = { onAddBelow(text) }) { Text(if (hasInk) tr("Keep ink, add text") else tr("Add to page")) }
                TextButton(enabled = text.isNotBlank(), onClick = { clipboard.setText(AnnotatedString(text)) }) { Text(tr("Copy")) }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** Divider between page and panel; drag to resize. [update] receives a function old fraction -> new. */
@Composable
private fun ResizeHandle(total: androidx.compose.ui.unit.Dp, panelLeft: Boolean, update: ((Float) -> Float) -> Unit) {
    val totalPx = with(LocalDensity.current) { total.toPx() }
    Box(
        Modifier.fillMaxHeight().width(10.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(totalPx, panelLeft) {
                detectHorizontalDragGestures { _, dx ->
                    val d = (if (panelLeft) dx else -dx) / totalPx
                    update { (it + d).coerceIn(0.25f, 0.7f) }
                }
            },
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.size(3.dp, 36.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp))) }
}

/** Highlights the edge something will dock to when released. */
@Composable
internal fun DropHint(edge: Dock, area: androidx.compose.ui.geometry.Rect, thickness: Float = 0f) {
    val density = LocalDensity.current
    val w = with(density) { area.width.toDp() }
    val h = with(density) { area.height.toDp() }
    val strip = 64.dp
    val (mod, align) = when (edge) {
        Dock.TOP -> Modifier.fillMaxWidth().height(strip) to Alignment.TopCenter
        Dock.BOTTOM -> Modifier.fillMaxWidth().height(strip) to Alignment.BottomCenter
        Dock.LEFT -> Modifier.fillMaxHeight().width(if (thickness > 0) w * thickness else strip) to Alignment.CenterStart
        Dock.RIGHT -> Modifier.fillMaxHeight().width(if (thickness > 0) w * thickness else strip) to Alignment.CenterEnd
    }
    Box(Modifier.size(w, h)) {
        Box(mod.align(align).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f), RoundedCornerShape(12.dp)))
    }
}
