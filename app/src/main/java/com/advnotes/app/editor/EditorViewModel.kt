package com.advnotes.app.editor

import com.advnotes.app.model.rotated
import com.advnotes.app.model.duplicated
import com.advnotes.app.ui.apply
import android.app.Application
import android.graphics.Bitmap
import android.graphics.RectF
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.ai.AiClients
import com.advnotes.app.ai.MathSolver
import com.advnotes.app.ai.SolveMode
import com.advnotes.app.i18n.tr
import com.advnotes.app.ink.ToolState
import com.advnotes.app.model.MM
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.PAGE_WIDTH
import com.advnotes.app.model.Page
import com.advnotes.app.model.PaperStyle
import com.advnotes.app.model.TextBox
import com.advnotes.app.model.source
import com.advnotes.app.sync.SyncWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface AiState {
    data object Idle : AiState
    data class Running(val text: String) : AiState
    data class Done(val text: String) : AiState
    data class Error(val message: String) : AiState
}

data class EditorUi(
    val notebook: Notebook? = null,
    val pageIndex: Int = 0,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    /** Goes up whenever the view should move to [pageIndex] (not when scrolling there changed it). */
    val nav: Int = 0,
    /** The [nav] that should only bring the page into view, not scroll to its top (undo on another page). */
    val softNav: Int = -1,
)

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val a = app as AdvNotesApp
    private val _ui = MutableStateFlow(EditorUi())
    val ui: StateFlow<EditorUi> = _ui

    /** Where the page was scrolled to when this notebook's tab was last shown (see InkCanvasView.docY). */
    var savedDocY: Float? = null

    /** Pen, highlighter, eraser and shape settings are shared by all notebooks and kept across restarts. */
    private val toolPrefs = app.getSharedPreferences("tool_state", android.content.Context.MODE_PRIVATE)
    private val _tool = a.sharedTool ?: MutableStateFlow(
        runCatching { com.advnotes.app.data.AppJson.decodeFromString(ToolState.serializer(), toolPrefs.getString("state", null)!!) }
            .getOrDefault(ToolState())
    ).also { a.sharedTool = it }
    val tool: StateFlow<ToolState> = _tool

    private val _ai = MutableStateFlow<AiState>(AiState.Idle)
    val ai: StateFlow<AiState> = _ai
    private var aiJob: Job? = null

    /** How the pages touched by one action looked before it (moving something between pages touches two). */
    private class Step(
        val pages: List<Page> = emptyList(),
        /** For a change to the list of pages itself (moved, copied, deleted): all of them as they were… */
        val all: List<Page>? = null,
        /** …and those to take out again. Pages in neither list were added since and stay. */
        val drop: Set<String> = emptySet(),
        val marks: List<com.advnotes.app.model.PageBookmark> = emptyList(),
    )
    /** One history for the whole notebook, so undo always takes back the last thing done, wherever it was. */
    private val undo = ArrayDeque<Step>()
    private val redo = ArrayDeque<Step>()
    private var saveJob: Job? = null
    private var dirty = false

    private var opening: String? = null

    /** Waits until the notebook is read and the pictures on the page it opens on are there, not longer than a moment for those. */
    suspend fun awaitReady(width: Int) {
        val s = _ui.first { it.notebook != null }
        val nb = s.notebook ?: return
        kotlinx.coroutines.withTimeoutOrNull(350) {
            for (p in nb.pages.drop(s.pageIndex).take(2)) {
                p.background?.let { com.advnotes.app.ink.Backgrounds.await(nb.id, it, width) }
                for (im in p.images.take(6)) com.advnotes.app.ink.Backgrounds.await(nb.id, im.source, (im.w / PAGE_WIDTH * width).toInt())
            }
        }
    }

    fun open(id: String) {
        _ui.value.notebook?.takeIf { it.id == id }?.let { nb ->
            // Already open in a tab: a link may have asked for another page since.
            val i = nb.pages.indexOfFirst { it.id == lastPagePrefs.getString(id, null) }
            if (i >= 0 && i != _ui.value.pageIndex) goTo(i)
            return
        }
        if (opening == id) return
        opening = id
        viewModelScope.launch {
            val nb = a.repo.load(id)
            opening = null
            if (nb == null) return@launch
            val savedId = lastPagePrefs.getString(id, null)
            val start = nb.pages.indexOfFirst { it.id == savedId }.takeIf { it >= 0 } ?: 0
            _ui.value = EditorUi(nb, start)
        }
    }

    /** Remembers the page each notebook was left on (device-local, not synced). */
    private val lastPagePrefs = app.getSharedPreferences("last_page", android.content.Context.MODE_PRIVATE)

    init {
        viewModelScope.launch {
            _ui.collect { s ->
                val nb = s.notebook ?: return@collect
                val pid = nb.pages.getOrNull(s.pageIndex)?.id ?: return@collect
                if (lastPagePrefs.getString(nb.id, null) != pid) lastPagePrefs.edit().putString(nb.id, pid).apply()
            }
        }
    }

    val currentPage: Page? get() = _ui.value.notebook?.pages?.getOrNull(_ui.value.pageIndex)

    private val _party = MutableStateFlow<com.advnotes.app.ink.Party?>(null)
    /** The last time everything was right, for the page to celebrate once. */
    val party: StateFlow<com.advnotes.app.ink.Party?> = _party

    /** The AI lasso was used: back to the tool that was in hand before it. */
    fun afterAiLasso() { if (_tool.value.tool == com.advnotes.app.ink.Tool.AI_LASSO) setTool(_tool.value.copy(tool = a.toolBeforeAi)) }

    fun setTool(t: ToolState) {
        if (_tool.value == t) return
        if (t.tool == com.advnotes.app.ink.Tool.AI_LASSO && _tool.value.tool != t.tool) a.toolBeforeAi = _tool.value.tool
        _tool.value = t
        toolPrefs.edit().putString("state", com.advnotes.app.data.AppJson.encodeToString(ToolState.serializer(), t)).apply()
    }

    private fun refreshUndoFlags() {
        _ui.update { it.copy(canUndo = undo.isNotEmpty(), canRedo = redo.isNotEmpty()) }
    }

    private fun replacePages(ps: List<Page>) {
        _ui.update { s ->
            val nb = s.notebook ?: return@update s
            s.copy(notebook = nb.copy(pages = nb.pages.map { p -> ps.firstOrNull { it.id == p.id } ?: p }))
        }
        scheduleSave()
    }

    /** Called by the canvas after every finished edit. */
    fun commit(p: Page) = commitAll(listOf(p))

    /** Several pages changed by one action: undone together. */
    fun commitAll(ps: List<Page>) {
        val now = _ui.value.notebook?.pages ?: return
        val old = ps.mapNotNull { p -> now.firstOrNull { it.id == p.id }?.takeIf { it !== p } }
        if (old.isEmpty()) return
        undo.addLast(Step(old)); if (undo.size > 300) undo.removeFirst()
        redo.clear()
        replacePages(ps)
        refreshUndoFlags()
    }

    /**
     * Pastes [clip] onto page [pageId] of this notebook, shifted by (dx, dy), with new ids (pictures from another
     * notebook get their files copied). Returns the new items' ids so the page can select them.
     */
    suspend fun paste(clip: Clip, pageId: String, dx: Float, dy: Float): Set<String> {
        val nb = _ui.value.notebook ?: return emptySet()
        if (clip.notebookId != nb.id && (clip.images.isNotEmpty() || clip.audios.isNotEmpty())) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            for (asset in clip.images.map { it.asset } + clip.audios.map { it.asset }) {
                val from = a.repo.assetFile(clip.notebookId, asset); val to = a.repo.assetFile(nb.id, asset)
                if (from.exists() && !to.exists()) { to.parentFile?.mkdirs(); from.copyTo(to) }
            }
        }
        val page = _ui.value.notebook?.pages?.firstOrNull { it.id == pageId } ?: return emptySet()
        val ns = com.advnotes.app.ink.Stickers.fresh(clip.strokes.map { it.translated(dx, dy) })
        val nt = clip.texts.map { it.translated(dx, dy).copy(id = com.advnotes.app.model.newId()) }
        val ni = clip.images.map { it.translated(dx, dy).copy(id = com.advnotes.app.model.newId()) }
        val na = clip.audios.map { it.translated(dx, dy).copy(id = com.advnotes.app.model.newId()) }
        // A taller selection than the page (pasting into a short page) makes the page grow to fit.
        val bottom = (ns.flatMap { s -> (0 until s.count).map { s.y(it) } } + nt.map { it.y + 40f } + ni.map { it.y + it.h } + na.map { it.y + it.h }).maxOrNull() ?: 0f
        commit(page.copy(strokes = page.strokes + ns, texts = page.texts + nt, images = page.images + ni, audios = page.audios + na,
            height = if (bottom + 20f > page.height && page.background == null) bottom + 20f else page.height))
        return (ns.map { it.id } + nt.map { it.id } + ni.map { it.id } + na.map { it.id }).toSet()
    }

    /** Removes the items of [clip] from the page they came from (the "cut" half of moving them). */
    fun removeClip(clip: Clip) {
        val page = _ui.value.notebook?.pages?.firstOrNull { it.id == clip.pageId } ?: return
        val ids = (clip.strokes.map { it.id } + clip.texts.map { it.id } + clip.images.map { it.id } + clip.audios.map { it.id }).toSet()
        commit(page.copy(strokes = page.strokes.filter { it.id !in ids }, texts = page.texts.filter { it.id !in ids },
            images = page.images.filter { it.id !in ids }, audios = page.audios.filter { it.id !in ids }))
    }

    /** Replaces a picture on the current page (e.g. after cropping). */
    fun updateImage(im: com.advnotes.app.model.ImageBox) {
        val p = currentPage ?: return
        commit(p.copy(images = p.images.map { if (it.id == im.id) im else it }))
    }

    /** Adds a link chip to the current page. */
    fun addLink(l: com.advnotes.app.model.PageLink) { val p = currentPage ?: return; commit(p.copy(links = p.links + l)) }
    fun removeLink(id: String) { val p = currentPage ?: return; commit(p.copy(links = p.links.filter { it.id != id })) }

    fun undo() = step(undo, redo)
    fun redo() = step(redo, undo)

    private fun step(from: ArrayDeque<Step>, to: ArrayDeque<Step>) {
        while (true) {
            val st = from.removeLastOrNull() ?: break
            val now = _ui.value.notebook?.pages ?: break
            if (st.all != null) {
                val back = st.all.map { it.id }.toSet()
                to.addLast(Step(all = now, drop = back - now.map { it.id }.toSet(), marks = _ui.value.notebook!!.bookmarks))
                arrange(st.all + now.filter { it.id !in back && it.id !in st.drop }, st.marks)
                break
            }
            val cur = st.pages.mapNotNull { p -> now.firstOrNull { it.id == p.id } }
            if (cur.isEmpty()) continue   // its pages were deleted since
            to.addLast(Step(cur))
            replacePages(st.pages)
            // Show what changed if it isn't on the current page.
            val i = now.indexOfFirst { it.id == cur.first().id }
            if (cur.none { it.id == currentPage?.id }) _ui.update { it.copy(pageIndex = i, nav = it.nav + 1, softNav = it.nav + 1) }
            break
        }
        refreshUndoFlags()
    }

    fun goTo(index: Int) {
        val n = _ui.value.notebook?.pages?.size ?: return
        _ui.update { it.copy(pageIndex = index.coerceIn(0, n - 1), nav = it.nav + 1) }
        refreshUndoFlags()
    }

    /** Scrolling reached page [index]: it is the current one now, and the view already shows it. */
    fun scrolledTo(index: Int) {
        val s = _ui.value
        if (index == s.pageIndex || index !in (s.notebook?.pages?.indices ?: return)) return
        _ui.update { it.copy(pageIndex = index) }
        refreshUndoFlags()
    }

    /** Pulled up past the end: a new page, scrolled to. */
    fun appendAndShow() {
        val nb = _ui.value.notebook ?: return
        if (nb.lockPages) return
        appendPage()
        goTo(nb.pages.size)
    }

    /** A picture (part of an imported page) that can be pasted or dropped anywhere, also in other notebooks. */
    suspend fun pictureClip(picture: Pair<Bitmap, RectF>): Clip? {
        val nb = _ui.value.notebook ?: return null
        val page = currentPage ?: return null
        val (bmp, r) = picture
        val name = "img-" + com.advnotes.app.model.newId() + ".png"
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            a.repo.assetFile(nb.id, name).apply { parentFile?.mkdirs() }.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return Clip(emptyList(), emptyList(), listOf(com.advnotes.app.model.ImageBox(asset = name, x = r.left, y = r.top, w = r.width(), h = r.height())), nb.id, page.id)
    }

    /** A blank page that keeps the paper of [like] (pages inherit the style of the page next to them). */
    private fun blankLike(like: Page?) = Page(paper = like?.paper)

    fun addPage() = insertPage(before = false)

    /** Inserts a page after the current one with text boxes at the given heights (e.g. a practice test) and shows it. */
    fun insertPageWithTexts(texts: List<Pair<Float, String>>) {
        _ui.update { s ->
            val nb = s.notebook ?: return@update s
            if (nb.lockPages) return@update s
            val at = s.pageIndex + 1
            val like = nb.pages.getOrNull(s.pageIndex)
            val maxY = texts.maxOfOrNull { it.first } ?: 0f
            val page = blankLike(like).let { p ->
                p.copy(height = maxOf(p.height, maxY + 200f), texts = texts.map { (y, t) ->
                    TextBox(x = 12f * MM, y = y, width = PAGE_WIDTH - 24f * MM, text = t, size = 20f, color = _tool.value.penColor)
                })
            }
            val pages = nb.pages.toMutableList().apply { add(at, page) }
            s.copy(notebook = nb.copy(pages = pages), pageIndex = at, nav = s.nav + 1)
        }
        scheduleSave(); refreshUndoFlags()
    }

    /** Inserts a blank page before or after the current one and shows it. */
    fun insertPage(before: Boolean) {
        _ui.update { s ->
            val nb = s.notebook ?: return@update s
            if (nb.lockPages) return@update s
            val at = if (before) s.pageIndex else s.pageIndex + 1
            val pages = nb.pages.toMutableList().apply { add(at, blankLike(nb.pages.getOrNull(s.pageIndex))) }
            s.copy(notebook = nb.copy(pages = pages), pageIndex = at, nav = s.nav + 1)
        }
        scheduleSave(); refreshUndoFlags()
    }

    /**
     * Swipe navigation: moves by [step] pages (2 for spreads), appending blank pages when
     * swiping forward past the end.
     */
    fun swipe(dir: Int, step: Int) {
        val s = _ui.value
        val nb = s.notebook ?: return
        val base = s.pageIndex - s.pageIndex % step
        val target = base + dir * step
        if (target < 0) {
            // Pulling back past the first page adds pages in front.
            if (nb.lockPages) return
            val extra = List(step) { blankLike(nb.pages.firstOrNull()) }
            _ui.update { it.copy(notebook = nb.copy(pages = extra + nb.pages), pageIndex = 0) }
            scheduleSave(); refreshUndoFlags()
            return
        }
        if (target >= nb.pages.size && nb.lockPages) return
        if (target >= nb.pages.size) {
            val extra = List(target - nb.pages.size + 1) { blankLike(nb.pages.lastOrNull()) }
            _ui.update { it.copy(notebook = nb.copy(pages = nb.pages + extra)) }
            scheduleSave()
        }
        goTo(target)
    }

    /** Appends a blank page at the end without moving. */
    fun appendPage() {
        _ui.update { s ->
            val nb = s.notebook ?: return@update s
            if (nb.lockPages) s else s.copy(notebook = nb.copy(pages = nb.pages + blankLike(nb.pages.lastOrNull())))
        }
        scheduleSave()
    }

    /** Imports PDF/image pages (or another note's pages) after the current page. */
    fun insertPagesFrom(uris: List<android.net.Uri>, onResult: (String?) -> Unit) {
        val nb = _ui.value.notebook ?: return
        viewModelScope.launch {
            try {
                saveNow()
                val r = a.importer.build(uris, nb.id)
                _ui.update { s ->
                    val cur = s.notebook ?: return@update s
                    val pages = cur.pages.toMutableList().apply { addAll(s.pageIndex + 1, r.notebook.pages) }
                    s.copy(notebook = cur.copy(pages = pages), pageIndex = s.pageIndex + 1, nav = s.nav + 1)
                }
                scheduleSave(); refreshUndoFlags()
                onResult(r.warnings.firstOrNull() ?: "Inserted ${r.notebook.pages.size} page(s)")
            } catch (e: Exception) {
                onResult(e.message ?: "Import failed")
            }
        }
    }

    fun deletePage() { currentPage?.let { deletePages(setOf(it.id)) } }

    /** Puts [pages] in the notebook, keeping the view on the page it shows (or the nearest one left). */
    private fun arrange(pages: List<Page>, marks: List<com.advnotes.app.model.PageBookmark> = emptyList()) {
        val list = pages.ifEmpty { listOf(Page()) }
        _ui.update { s ->
            val nb = s.notebook ?: return@update s
            val cur = nb.pages.getOrNull(s.pageIndex)?.id
            val left = list.map { it.id }.toSet()
            val i = list.indexOfFirst { it.id == cur }.takeIf { it >= 0 } ?: nb.pages.take(s.pageIndex).count { it.id in left }
            s.copy(notebook = nb.copy(pages = list, bookmarks = (nb.bookmarks + marks).distinct().filter { it.pageId in left }), pageIndex = i.coerceIn(0, list.size - 1), nav = s.nav + 1, softNav = s.nav + 1)
        }
        scheduleSave()
    }

    /** Changes the list of pages as one step that undo takes back. */
    private fun changePages(block: (List<Page>) -> List<Page>) {
        val now = _ui.value.notebook?.pages ?: return
        val next = block(now)
        if (next.map { it.id } == now.map { it.id }) return
        undo.addLast(Step(all = now, drop = next.map { it.id }.toSet() - now.map { it.id }.toSet(), marks = _ui.value.notebook!!.bookmarks)); if (undo.size > 300) undo.removeFirst()
        redo.clear()
        arrange(next); refreshUndoFlags()
    }

    /** The pages in a new order, given by their ids. */
    fun orderPages(ids: List<String>) = changePages { l -> l.sortedBy { p -> ids.indexOf(p.id).let { if (it < 0) Int.MAX_VALUE else it } } }

    /** A copy of each page right after it. */
    fun duplicatePages(ids: Set<String>) = changePages { l -> l.flatMap { p -> if (p.id in ids) listOf(p, p.duplicated()) else listOf(p) } }

    fun addPageAfter(id: String) = changePages { l -> l.flatMap { p -> if (p.id == id) listOf(p, blankLike(p)) else listOf(p) } }

    /** A quarter turn clockwise. */
    fun rotatePages(ids: Set<String>) {
        val measure = com.advnotes.app.ink.StrokeRenderer(1f)
        commitAll(_ui.value.notebook?.pages.orEmpty().filter { it.id in ids }.map { it.rotated(measure::textHeight) })
    }

    /** The paper of just these pages. */
    fun setPaper(style: PaperStyle, ids: Set<String>) = commitAll(_ui.value.notebook?.pages.orEmpty().filter { it.id in ids && it.paper != style }.map { it.copy(paper = style) })

    /** Deletes the pages with these ids, keeping the view on the nearest remaining page. */
    fun deletePages(ids: Set<String>) = changePages { l -> l.filter { it.id !in ids } }

    /**
     * Places a picture on the current page, centred in [view] (the visible part of the page, in page
     * units) and at most 60% of its width. [onPlaced] gets the new element's id so the canvas can select it.
     */
    fun insertImage(uri: android.net.Uri, view: android.graphics.RectF, onPlaced: (String?) -> Unit) =
        insertImage(view, onPlaced) { decodeUpright(uri, 2000) }

    /** Places a picture produced by [source] (run off the main thread), e.g. a chart drawn by a tool. */
    fun insertImage(view: android.graphics.RectF, onPlaced: (String?) -> Unit, source: () -> Bitmap?) {
        val nb = _ui.value.notebook ?: return
        val pageId = currentPage?.id ?: return
        viewModelScope.launch {
            val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val bmp = source() ?: return@runCatching null
                    val png = bmp.hasAlpha()
                    val name = "img-" + com.advnotes.app.model.newId() + if (png) ".png" else ".jpg"
                    val f = a.repo.assetFile(nb.id, name).apply { parentFile?.mkdirs() }
                    f.outputStream().use { bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it) }
                    Triple(name, bmp.width, bmp.height)
                }.getOrNull()
            }
            if (saved == null) { onPlaced(null); return@launch }
            val (name, bw, bh) = saved
            val cur = _ui.value.notebook?.pages?.firstOrNull { it.id == pageId } ?: return@launch
            val maxW = (view.width() * 0.6f).coerceAtLeast(120f)
            val maxH = (view.height() * 0.6f).coerceAtLeast(120f)
            val k = minOf(maxW / bw, maxH / bh)
            val w = bw * k; val h = bh * k
            val im = com.advnotes.app.model.ImageBox(asset = name, x = view.centerX() - w / 2, y = view.centerY() - h / 2, w = w, h = h)
            if (currentPage?.id == pageId) commit(cur.copy(images = cur.images + im))
            onPlaced(im.id)
        }
    }

    /**
     * Places a recorded (or imported) audio clip on the current page as a player card, centred in
     * [view] (the visible part of the page, in page units). The file [asset] already lives in the
     * notebook's asset folder. [onPlaced] gets the card's id so the canvas can select it.
     */
    /** Places an audio card on page [onPage] (the current page when null or no longer there). */
    fun insertAudio(asset: String, title: String, durationMs: Long, view: android.graphics.RectF, onPage: String? = null, onPlaced: (String?) -> Unit) {
        val pageId = onPage?.takeIf { id -> _ui.value.notebook?.pages?.any { it.id == id } == true }
            ?: currentPage?.id ?: return onPlaced(null)
        val w = (view.width() * 0.55f).coerceIn(280f, 560f)
        val h = w * 0.2f
        val ab = com.advnotes.app.model.AudioBox(
            asset = asset, title = title, durationMs = durationMs, recordedAt = System.currentTimeMillis(),
            x = view.centerX() - w / 2, y = view.centerY() - h / 2, w = w, h = h,
        )
        val cur = _ui.value.notebook?.pages?.firstOrNull { it.id == pageId } ?: return onPlaced(null)
        commit(cur.copy(audios = cur.audios + ab))
        onPlaced(if (currentPage?.id == pageId) ab.id else null)
    }

    /** Decodes an image the right way up, with its longer side at most [maxSide] pixels. */
    private fun decodeUpright(uri: android.net.Uri, maxSide: Int): Bitmap? {
        val cr = a.contentResolver
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            return android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(cr, uri)) { dec, info, _ ->
                val w = info.size.width; val h = info.size.height
                val f = maxSide.toFloat() / maxOf(w, h)
                if (f < 1f) dec.setTargetSize((w * f).toInt().coerceAtLeast(1), (h * f).toInt().coerceAtLeast(1))
                dec.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
        return cr.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) }
    }

    enum class PaperScope { ALL, THIS_PAGE, FROM_HERE }

    /**
     * Applies a paper style. FROM_HERE restyles this page and every page after it; new pages take
     * the style of the page they are added next to, so pages added later keep it too.
     */
    fun setPaper(style: PaperStyle, scope: PaperScope) {
        _ui.update { s ->
            val nb = s.notebook ?: return@update s
            when (scope) {
                PaperScope.ALL -> s.copy(notebook = nb.copy(paper = style, pages = nb.pages.map { it.copy(paper = null) }))
                PaperScope.THIS_PAGE -> s.copy(notebook = nb.copy(pages = nb.pages.mapIndexed { i, p -> if (i == s.pageIndex) p.copy(paper = style) else p }))
                PaperScope.FROM_HERE -> s.copy(notebook = nb.copy(pages = nb.pages.mapIndexed { i, p -> if (i >= s.pageIndex) p.copy(paper = style) else p }))
            }
        }
        scheduleSave()
    }

    // ---- bookmark groups (page sidebar) -------------------------------------------------------

    private fun editNotebook(block: (Notebook) -> Notebook) {
        _ui.update { s -> s.copy(notebook = s.notebook?.let(block)) }
        scheduleSave()
    }

    /** Creates a group and returns its id (a blank name is ignored). */
    fun addGroup(name: String): String? {
        val n = name.trim()
        if (n.isEmpty()) return null
        val nb = _ui.value.notebook ?: return null
        val g = com.advnotes.app.model.PageGroup(name = n, color = com.advnotes.app.model.GROUP_COLORS[nb.groups.size % com.advnotes.app.model.GROUP_COLORS.size])
        editNotebook { it.copy(groups = it.groups + g) }
        return g.id
    }

    fun renameGroup(id: String, name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        editNotebook { nb -> nb.copy(groups = nb.groups.map { if (it.id == id) it.copy(name = n) else it }) }
    }

    fun deleteGroup(id: String) =
        editNotebook { nb -> nb.copy(groups = nb.groups.filter { it.id != id }, bookmarks = nb.bookmarks.filter { it.groupId != id }) }

    /** Adds the page to the group, or removes it if it is already there. */
    fun toggleBookmark(pageId: String, groupId: String) = editNotebook { nb ->
        val has = nb.bookmarks.any { it.pageId == pageId && it.groupId == groupId }
        nb.copy(
            bookmarks = if (has) nb.bookmarks.filterNot { it.pageId == pageId && it.groupId == groupId }
            else nb.bookmarks + com.advnotes.app.model.PageBookmark(pageId, groupId),
        )
    }

    fun setLockPages(locked: Boolean) {
        _ui.update { s -> s.copy(notebook = s.notebook?.copy(lockPages = locked)) }
        scheduleSave()
    }

    fun rename(title: String) {
        _ui.update { s -> s.copy(notebook = s.notebook?.copy(title = title)) }
        scheduleSave()
    }

    /** Adds, changes or (when [text] is blank) removes a text box. [width] is where lines wrap, in page units. */
    fun upsertText(x: Float, y: Float, existing: TextBox?, text: String, size: Float, color: Int, width: Float? = null, font: String? = null) {
        val p = currentPage ?: return
        val w = width ?: existing?.width ?: (PAGE_WIDTH - x - 10f * MM).coerceAtLeast(120f)
        val texts = when {
            existing != null && text.isBlank() -> p.texts.filter { it.id != existing.id }
            existing != null -> p.texts.map { if (it.id == existing.id) it.copy(text = text, size = size, color = color, width = w, font = font ?: it.font) else it }
            text.isBlank() -> return
            else -> p.texts + TextBox(x = x, y = y, width = w, text = text, size = size, color = color, font = font ?: "SYSTEM")
        }
        commit(p.copy(texts = texts))
    }

    // ---- AI ----------------------------------------------------------------------------

    /** Remembered across solves in this notebook session. */
    var lastSubject = com.advnotes.app.ai.Subject.AUTO

    /** Tools the solver used for the current answer (Python runs, MCP calls). */
    private val _aiSteps = MutableStateFlow<List<com.advnotes.app.ui.ToolStep>>(emptyList())
    val aiSteps: StateFlow<List<com.advnotes.app.ui.ToolStep>> = _aiSteps

    fun solve(bitmap: Bitmap, mode: SolveMode, extra: String, subject: com.advnotes.app.ai.Subject = lastSubject) {
        lastSubject = subject
        aiJob?.cancel()
        _aiSteps.value = emptyList()
        _ai.value = AiState.Running("")
        aiJob = viewModelScope.launch {
            try {
                val provider = a.settings.state.value.provider
                val client = AiClients.forProvider(provider, a.settings, a.chatGpt, a.claudeCode, a.local)
                val tools = com.advnotes.app.mcp.McpHub.aiTools()
                val base = MathSolver.request(bitmap, mode, extra, subject)
                val req = if (tools.isEmpty()) base else base.copy(
                    system = base.system + com.advnotes.app.ui.TOOL_GUIDANCE, tools = tools,
                    onTool = { e -> _aiSteps.update { it.apply(e) } },
                )
                val text = client.complete(req) { partial -> _ai.value = AiState.Running(partial) }
                _ai.value = if (text.isBlank()) AiState.Error("The model returned an empty answer.") else AiState.Done(text.trim())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _ai.value = AiState.Error(e.message ?: e.toString())
            }
        }
    }

    /** AI lasso loops on their way ([note] null) or with a short message, by page. */
    data class AiLassoState(val id: String, val pageId: String, val poly: FloatArray, val note: String? = null)

    private val _aiLassos = MutableStateFlow<List<AiLassoState>>(emptyList())
    val aiLassos: StateFlow<List<AiLassoState>> = _aiLassos

    /**
     * Circled with the AI lasso: asks the AI what to do and puts its answer straight on the page.
     * Writing goes on meanwhile, so the answer is applied to the page as it is then; [penIdle]
     * waits until no stroke is under way on it.
     */
    fun aiLasso(page: Page, poly: FloatArray, penIdle: suspend () -> Unit) {
        val nb = _ui.value.notebook ?: return
        val job = AiLassoState(com.advnotes.app.model.newId(), page.id, poly)
        _aiLassos.update { it + job }
        viewModelScope.launch {
            var note: String? = null
            try {
                note = runAiLasso(nb, page, poly, penIdle)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                note = e.message?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() } ?: tr("The AI lasso didn't work. Circle it again.")
                com.advnotes.app.ai.DevLog.add("ailasso", "failed: ${e.message}")
            } finally {
                _aiLassos.update { l -> l.filter { it.id != job.id } }
            }
            if (note != null) {
                _aiLassos.update { it + job.copy(note = note) }
                delay(4500)
                _aiLassos.update { l -> l.filter { it.id != job.id } }
            }
        }
    }

    /** Returns a short message for the page when there is something to say, else null. */
    private suspend fun runAiLasso(nb: Notebook, page: Page, poly: FloatArray, penIdle: suspend () -> Unit): String? {
        val renderer = com.advnotes.app.ink.StrokeRenderer(1f)
        val c = AiLasso.content(page, poly, renderer::textHeight) ?: return tr("Nothing was circled.")
        val f = AiLasso.frame(c)
        val verdict = AiLasso.ask(nb, page, c, f) ?: run {
            // Copied straight away, so it can be pasted somewhere to see what the AI sent.
            val raw = AiLasso.lastReply
            if (raw != null) withContext(kotlinx.coroutines.Dispatchers.Main) {
                val cm = a.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("AI reply", raw.ifBlank { "(the AI sent back nothing)" }))
            }
            return tr("The AI's answer couldn't be read. Its reply is copied: paste it anywhere to see it.")
        }
        if (verdict is AiLasso.Verdict.None) return tr("No question or working found here.")
        val ids = c.strokes.map { it.id }.toSet()
        fun latest() = _ui.value.notebook?.pages?.firstOrNull { it.id == page.id }
        if (verdict is AiLasso.Verdict.Solve) {
            val (_, w) = AiLasso.span(c)
            val io = kotlinx.coroutines.Dispatchers.IO
            // Drawn as handwriting; if that fails, the answer still arrives as plain text.
            val sheet = try { SolutionRenderer.draw(verdict.text, w.toInt(), nb.paperColor.dark && page.background == null) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { com.advnotes.app.ai.DevLog.add("ailasso", "couldn't draw the solution: ${e.message}"); null }
            val asset = "img-" + com.advnotes.app.model.newId() + ".png"
            if (sheet != null) withContext(io) { a.repo.assetFile(nb.id, asset).apply { parentFile?.mkdirs() }.writeBytes(sheet.png) }
            val plain = if (sheet != null) null else TextBox(x = 0f, y = 0f, width = w, size = 22f, color = _tool.value.penColor,
                text = android.text.Html.fromHtml(verdict.text, android.text.Html.FROM_HTML_MODE_COMPACT).toString().trim())
            val height = sheet?.height ?: renderer.textHeight(plain!!)
            val solutionId = AiLasso.SOLUTION_PREFIX + com.advnotes.app.model.newId()
            AiLasso.remember(solutionId, verdict.raw)
            fun Page.withSolution(at: AiLasso.Placement) = if (plain != null) copy(texts = texts + plain.copy(x = at.x, y = at.y), height = at.pageHeight)
                else copy(height = at.pageHeight, images = images + com.advnotes.app.model.ImageBox(
                    id = solutionId, asset = asset, x = at.x, y = at.y, w = w, h = height))
            while (true) {
                val book = _ui.value.notebook ?: return null
                val now = latest() ?: return null
                val spot = withContext(io) { AiLasso.place(book, now, c, height, !book.lockPages) }
                penIdle()
                // Something was written while the space was being chosen: choose again.
                if (latest() !== now) continue
                if (spot.nextPage) {
                    _ui.update { s ->
                        val b = s.notebook ?: return@update s
                        val at = b.pages.indexOfFirst { it.id == page.id } + 1
                        s.copy(notebook = b.copy(pages = b.pages.toMutableList().apply { add(at, blankLike(now).withSolution(spot)) }),
                            pageIndex = if (s.pageIndex >= at) s.pageIndex + 1 else s.pageIndex)
                    }
                    scheduleSave(); refreshUndoFlags()
                    return tr("No room here: the solution is on the next page.")
                }
                commit(now.withSolution(spot))
                return null
            }
        }
        penIdle()
        val now = latest() ?: return null
        // The working was changed while the AI looked at it: a mark would be about the old version.
        val left = now.strokes.count { it.id in ids }
        if (left < ids.size) return tr("Your working changed. Circle it again to check it.")
        val mark = if (verdict is AiLasso.Verdict.Mistake) AiLasso.redCircle(AiLasso.mistakeArea(verdict, c, f)) else AiLasso.star(c)
        if (verdict is AiLasso.Verdict.Tick) _party.value = com.advnotes.app.ink.Party(page.id, mark, ids)
        commit(now.copy(strokes = now.strokes.filter { it.id !in c.oldMarks } + mark))
        return null
    }

    fun cancelAi() { aiJob?.cancel(); _ai.value = AiState.Idle }

    /** Writes the answer onto the page next to (or below) the selection. */
    fun insertAnswer(text: String, near: RectF?, below: Boolean = false) {
        val p = currentPage ?: return
        val margin = 8f * MM
        val (x, y, w) = if (!below && near != null && PAGE_WIDTH - near.right > 70f * MM) {
            Triple(near.right + 4f * MM, near.top, PAGE_WIDTH - near.right - 4f * MM - margin)
        } else {
            val top = (near?.bottom ?: 40f * MM) + 4f * MM
            val left = (near?.left ?: margin).coerceAtMost(PAGE_WIDTH - 90f * MM)
            Triple(left, top, PAGE_WIDTH - left - margin)
        }
        commit(p.copy(texts = p.texts + TextBox(x = x, y = y, width = w, text = text, size = 20f, color = _tool.value.penColor)))
        _ai.value = AiState.Idle
    }

    /** Adds a text box at page position (x, y), e.g. from a tool. */
    fun insertTextAt(text: String, x: Float, y: Float) {
        val p = currentPage ?: return
        if (text.isBlank()) return
        val left = x.coerceIn(8f * MM, PAGE_WIDTH - 60f * MM)
        commit(p.copy(texts = p.texts + TextBox(x = left, y = y.coerceIn(0f, p.height - 20f), width = PAGE_WIDTH - left - 8f * MM, text = text, size = 20f, color = _tool.value.penColor)))
    }

    // ---- tools side panel ----------------------------------------------------------------

    data class PanelState(val visible: Boolean = false, val open: List<String> = emptyList(), val active: String? = null)

    private val _panel = MutableStateFlow(PanelState())
    val panel: StateFlow<PanelState> = _panel

    fun togglePanel() = _panel.update { it.copy(visible = !it.visible) }
    fun closePanel() = _panel.update { it.copy(visible = false) }
    fun openTool(id: String) = _panel.update { it.copy(visible = true, open = if (id in it.open) it.open else it.open + id, active = id) }
    fun showPicker() = _panel.update { it.copy(visible = true, active = null) }
    fun closeTool(id: String) = _panel.update { st ->
        val open = st.open - id
        st.copy(open = open, active = if (st.active == id) open.lastOrNull() else st.active)
    }

    // ---- persistence -------------------------------------------------------------------

    private fun scheduleSave() {
        dirty = true
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(800)
            saveNow()
        }
    }

    suspend fun saveNow() {
        if (!dirty) return
        val nb = _ui.value.notebook ?: return
        dirty = false
        withContext(NonCancellable) {
            val saved = a.repo.save(nb)
            _ui.update { s -> if (s.notebook?.id == saved.id) s.copy(notebook = s.notebook.copy(updatedAt = saved.updatedAt)) else s }
        }
    }

    fun onLeave() {
        viewModelScope.launch {
            saveNow()
            if (a.settings.state.value.autoSync) SyncWorker.syncSoon(a)
            com.advnotes.app.search.SearchIndex.indexSoon(a)
        }
    }

    override fun onCleared() {
        if (dirty) {
            val nb = _ui.value.notebook
            if (nb != null) kotlinx.coroutines.runBlocking { a.repo.save(nb) }
        }
        super.onCleared()
    }
}
