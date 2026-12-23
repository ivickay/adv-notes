package com.advnotes.app.ink

import com.advnotes.app.model.lockedIds
import com.advnotes.app.ai.DevLog
import com.advnotes.app.model.source
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import com.advnotes.app.data.FingerMode
import com.advnotes.app.data.PenButtonAction
import com.advnotes.app.model.InkKind
import com.advnotes.app.model.PAGE_WIDTH
import com.advnotes.app.model.Page
import com.advnotes.app.model.PaperColor
import com.advnotes.app.model.PaperStyle
import com.advnotes.app.model.Stroke
import com.advnotes.app.model.TextBox
import com.advnotes.app.model.newId
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class Tool { PEN, HIGHLIGHTER, ERASER, LASSO, LINE, SHAPE, TEXT, AI_LASSO, STICKER }
enum class EraserMode { STROKE, PARTIAL }

/** Outline of the AI lasso, so it reads as a different tool from the selecting lasso. */
const val AI_COLOR = 0xFF7048E8.toInt()

@kotlinx.serialization.Serializable
data class ToolState(
    val tool: Tool = Tool.PEN,
    val penColor: Int = 0xFF1A1A1A.toInt(),
    val penWidth: Float = 3.5f,
    val hlColor: Int = 0x66FFE14D,
    val hlWidth: Float = 22f,
    val hlStraight: Boolean = false,
    val eraserMode: EraserMode = EraserMode.STROKE,
    val eraserSize: Float = 28f,
    val shape: ShapeKind = ShapeKind.RECT,
    /** Both lassos drag out a rectangle; false draws a freehand loop. */
    val lassoRect: Boolean = true,
    /** The sticker in hand: a [Part], or "my:" and the id of one of the student's own; quarter turns, mirrored, and how long parts are. */
    val sticker: String = "RESISTOR",
    val stickerTurn: Int = 0,
    val stickerFlip: Boolean = false,
    val stickerSize: Float = 80f,
)

data class InputPrefs(
    val fingerMode: FingerMode = FingerMode.AUTO,
    val penButton: PenButtonAction = PenButtonAction.ERASER,
    val pressureCurve: Float = 1f,
    val holdToShape: Boolean = true,
)

/** Info for the floating selection toolbar, in view pixels. */
data class SelectionInfo(val left: Float, val top: Float, val right: Float, val bottom: Float, val count: Int)

/**
 * The page surface. Handles stylus/finger input, pressure, palm rejection, zoom/pan and all
 * tools. Every finished edit is reported through [Listener.onCommit] as a new immutable [Page],
 * which lets the owner keep a simple undo stack of page snapshots.
 */
@SuppressLint("ViewConstructor")
class InkCanvasView(context: Context) : View(context) {

    interface Listener {
        fun onCommit(page: Page)
        fun onSelectionChanged(info: SelectionInfo?)
        /** Text tool: edit [existing], or start a new box at (x, y) of [width] page units. */
        fun onTextRequest(x: Float, y: Float, existing: TextBox?, width: Float)
        /** The viewport moved or zoomed (overlays positioned over the page follow it). */
        fun onViewport() {}
        fun onStylusSeen()
        /** A pan past the page edge along [swipeAxis]: +1 = next page, -1 = previous. */
        fun onSwipePage(dir: Int) {}
        /** Any touch began on this canvas. */
        fun onTouchStart() {}
        /** A link chip was tapped. */
        fun onLinkTap(link: com.advnotes.app.model.PageLink) {}
        /** The AI lasso closed a loop on [page]: [poly] is x, y pairs in page units. */
        fun onAiLasso(page: Page, poly: FloatArray) {}
        /** Scrolling (or a touch) made page [index] the one being worked on; nothing needs to move. */
        fun onActivePage(index: Int) {}
        /** The selection is being dragged; (x, y) in view px, possibly outside this view. */
        fun onSelectionDrag(x: Float, y: Float) {}
        /** The dragged selection was let go. True when it was dropped somewhere else, so it stays put here. */
        fun onSelectionDrop(x: Float, y: Float): Boolean = false
        fun onSelectionDragCancel() {}
        /** Something was moved from one page to another: both changed in one action. */
        fun onCommitPages(pages: List<Page>) {}
        /** A dragged item is being held at the very end of the last page. */
        fun onNeedPage() {}
        /** A finger tapped where there is nothing, at (x, y) in view px. */
        fun onEmptyTap(x: Float, y: Float) {}
    }

    // ---- pages one below the other ----
    /**
     * All pages of the notebook in one long column. [page] is the one being worked on and keeps its own
     * coordinates; its neighbours are drawn above and below it, and scrolling or touching one makes it [page].
     */
    var continuous = false
        set(value) { if (field != value) { field = value; layerDirty = true; invalidate() } }
    private var strip: List<Page> = emptyList()
    private var at = 0
    private var switching = false
    /** Where to scroll to once the pages are there: page units from the top of the active page. */
    var restoreDocY: Float? = null
    /** What is at the top of the view now, in page units of the active page (for [restoreDocY]). */
    val docY: Float get() = (insetTop - ty) / scale
    val activeIndex: Int get() = at
    private fun sheet(i: Int) = if (i == at) page else strip[i]
    private fun rel(i: Int) = PageStrip.offset(at, i) { sheet(it).height }

    /** Gives the canvas the notebook's pages. [jump] scrolls to page [show]; otherwise the view stays where it is. */
    fun setPages(pages: List<Page>, show: Int, jump: Boolean, soft: Boolean = false) {
        if (pages.isEmpty()) return
        var i = pages.indexOfFirst { it.id == page.id }
        val fresh = i < 0
        if (fresh) i = show.coerceIn(0, pages.size - 1)
        val old = strip
        if (fresh || i != at || old.size != pages.size || pages.indices.any { it != i && old[it] !== pages[it] }) { layerDirty = true; invalidate() }
        // The page under the pen must not be swapped for an older copy of itself halfway through a stroke.
        strip = pages; at = i
        page = pages[i]
        if (fresh) {
            if (width > 0) { fitPage(); restoreDocY?.let { ty = insetTop - it * scale }; restoreDocY = null; clampViewport(); afterViewportChange() }
        } else if (jump) {
            val k = show.coerceIn(0, pages.size - 1)
            val top = toViewY(rel(k)); val bottom = toViewY(rel(k) + sheet(k).height)
            if (soft && top < height * 0.7f && bottom > height * 0.3f) activate(k) else showPage(k, animate = true)
        }
    }

    // ---- scrolling while something is dragged to the edge ----
    private var edgeY: Float? = null
    private var edgeTime = 0L
    private var edgeStuck = 0L
    private var askedForPage = false
    private val edgeStep = Runnable { edgeScroll() }

    /**
     * Something is being dragged at view y [y]: near the top or bottom the pages keep scrolling, faster the
     * closer to the edge, until it moves away or is let go ([y] null).
     */
    fun edgeScrollAt(y: Float?) {
        val was = edgeY
        edgeY = y?.takeIf { continuous && edgeSpeed(it) != 0f }
        if (edgeY != null && was == null) { edgeTime = android.os.SystemClock.uptimeMillis(); edgeStuck = 0L; stopFling(); postOnAnimation(edgeStep) }
        if (edgeY == null && was != null) { removeCallbacks(edgeStep); directDraw = false; afterViewportChange() }
        if (y == null) askedForPage = false
    }

    /** Pixels per second to scroll by for a pointer at [y]; positive shows what is further down. */
    private fun edgeSpeed(y: Float): Float {
        val zone = min(90f * density, height / 4f)
        val up = (insetTop + zone - y) / zone; val down = (y - (height - insetBottom - zone)) / zone
        val d = if (down > 0) min(down, 1f) else if (up > 0) -min(up, 1f) else return 0f
        return Math.signum(d) * (90f + 900f * abs(d) * abs(d)) * density
    }

    private fun edgeScroll() {
        val y = edgeY ?: return
        val now = android.os.SystemClock.uptimeMillis()
        val dt = (now - edgeTime).coerceIn(1L, 50L); edgeTime = now
        val before = ty
        ty -= edgeSpeed(y) * dt / 1000f
        clampViewport()
        if (abs(ty - before) < 0.5f) {
            // At the end of the notebook: holding on there for a moment adds a page to drop it on.
            if (edgeSpeed(y) > 0) { edgeStuck += dt; if (edgeStuck > 500 && !askedForPage) { askedForPage = true; listener?.onNeedPage() } }
        } else edgeStuck = 0L
        directDraw = true
        if (mode == Mode.MOVE_SEL) { selDx = toPageX(dragVx) - startX; selDy = toPageY(dragVy) - startY; notifySelection() } else activateMiddle()
        listener?.onViewport(); invalidate()
        postOnAnimation(edgeStep)
    }
    /** Where the pointer moving the selection is, in view px. */
    private var dragVx = 0f; private var dragVy = 0f

    /** Lets go of the moved selection: it belongs to the page its middle is on, and never hangs over a page's edge. */
    private fun dropSelectionOnPage() {
        val sel = selection
        if (!continuous || sel == null || sel.ids.isEmpty()) { applySelectionTransform(); return }
        val w = sel.bounds.width(); val h = sel.bounds.height()
        val k = PageStrip.pageAt(sel.bounds.centerY() + selDy, at, strip.size) { sheet(it).height }
        val ph = sheet(k).height
        var top = sel.bounds.top + selDy - rel(k)
        top = if (h <= ph) top.coerceIn(0f, ph - h) else 0f
        if (w <= PAGE_WIDTH) selDx = (sel.bounds.left + selDx).coerceIn(min(0f, sel.bounds.left), max(PAGE_WIDTH - w, sel.bounds.left)) - sel.bounds.left
        val dy = top - sel.bounds.top; val dx = selDx
        if (k == at) { if (selDx != 0f || selDy != 0f) selDy = dy; applySelectionTransform(); return }
        val src = page; val dst = strip[k]
        val left = src.copy(strokes = src.strokes.filter { it.id !in sel.strokeIds }, texts = src.texts.filter { it.id !in sel.textIds },
            images = src.images.filter { it.id !in sel.imageIds }, audios = src.audios.filter { it.id !in sel.audioIds })
        val got = dst.copy(strokes = dst.strokes + src.strokes.filter { it.id in sel.strokeIds }.map { it.translated(dx, dy) },
            texts = dst.texts + src.texts.filter { it.id in sel.textIds }.map { it.translated(dx, dy) },
            images = dst.images + src.images.filter { it.id in sel.imageIds }.map { it.translated(dx, dy) },
            audios = dst.audios + src.audios.filter { it.id in sel.audioIds }.map { it.translated(dx, dy) })
        selDx = 0f; selDy = 0f; selection = null
        committing = true; page = left; committing = false
        strip = strip.toMutableList().also { it[k] = got }
        layerDirty = true
        listener?.onCommitPages(listOf(left, got))
        activate(k)
        setSelection(sel.strokeIds, sel.textIds, sel.imageIds, sel.audioIds)
    }

    /** Selects the picture or text box at page point (x, y), topmost first. False when there is none. */
    private fun selectObjectAt(x: Float, y: Float): Boolean {
        val locked = page.lockedIds
        val text = page.texts.lastOrNull { t -> t.id !in locked && x >= t.x && x <= t.x + t.width && y >= t.y && y <= t.y + renderer.textHeight(t) }
        val image = if (text == null) page.images.lastOrNull { im -> im.id !in locked && x >= im.x && x <= im.x + im.w && y >= im.y && y <= im.y + im.h } else null
        // A line or the outline of a shape is a small target, so it goes before a picture it is drawn on.
        if (text == null) {
            val reach = 12f * density / scale; val b = RectF()
            page.strokes.lastOrNull { s -> Stickers.isPart(s) && s.id !in locked && run { Geometry.bounds(s, b); b.inset(-reach, -reach); b.contains(x, y) } && (s.count == 1 || ShapeEdit.distance(s, x, y) < reach) }
                ?.let { loopArea = null; setSelection(setOf(it.id), emptySet()); return true }
        }
        if (text == null) shapeAt(x, y)?.let { loopArea = null; setSelection(it.ids, emptySet()); return true }
        if (text == null && image == null) return false
        loopArea = null
        setSelection(emptySet(), setOfNotNull(text?.id), setOfNotNull(image?.id))
        return true
    }

    /** Everything on the active page. */
    fun selectAll() {
        loopArea = null
        val locked = page.lockedIds
        setSelection(page.strokes.map { it.id }.toSet() - locked, page.texts.map { it.id }.toSet() - locked, page.images.map { it.id }.toSet() - locked, page.audios.map { it.id }.toSet() - locked)
    }

    private var tapStopped = false
    private var tapHadSelection = false
    private val emptyTap = Runnable { offerMenu() }
    private fun offerMenu() { if (mode == Mode.IDLE && selection == null) listener?.onEmptyTap(navDownX, navDownY) }

    /** Scrolls so that page [index] starts at the top of the view. */
    fun showPage(index: Int, animate: Boolean) {
        val i = index.coerceIn(0, (strip.size - 1).coerceAtLeast(0))
        stopFling()
        activate(i)
        if (width == 0) return
        val from = ty
        ty = insetTop + 16f * density; clampViewport()
        val to = ty
        if (!animate || abs(to - from) > 2.5f * height || abs(to - from) < 1f) { afterViewportChange(); return }
        ty = from
        scrollAnim = android.animation.ValueAnimator.ofFloat(from, to).apply {
            duration = 320
            interpolator = android.view.animation.DecelerateInterpolator(1.5f)
            addUpdateListener { ty = it.animatedValue as Float; directDraw = true; listener?.onViewport(); invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { directDraw = false; scrollAnim = null; afterViewportChange() }
            })
            start()
        }
    }
    private var scrollAnim: android.animation.ValueAnimator? = null

    /** Makes page [i] the active one without moving anything on screen. */
    private fun activate(i: Int) {
        if (i == at || i !in strip.indices) return
        clearSelection(); stopAudio()
        if (pendingStrokes.isNotEmpty()) layerDirty = true
        val d = rel(i) * scale
        val next = strip[i]
        ty += d; navStartTy += d
        at = i
        switching = true; page = next; switching = false
        refreshHits()
        listener?.onActivePage(i)
    }

    /** The page the pen or finger at view y [vy] is on becomes the active one. */
    fun activateAt(vy: Float) {
        if (!continuous || strip.isEmpty()) return
        activate(PageStrip.pageAt((vy - ty) / scale, at, strip.size) { sheet(it).height })
    }

    /** While scrolling, the page in the middle of the view is the active one (a selection keeps its page). */
    private fun activateMiddle() {
        if (continuous && selection == null && editingTextId == null) activateAt(insetTop + (height - insetTop - insetBottom) / 2f)
    }

    /** Links and audio cards of the page just activated, so this very touch can hit them. */
    private fun refreshHits() {
        linkRects = page.links.map { linkRect(it) to it }
        audioHits = page.audios.map { AudioHit(it, AudioCards.playRect(it), AudioCards.trackHitRect(it)) }
    }

    // ---- flinging ----
    private val scroller by lazy { android.widget.OverScroller(context) }
    private var flinging = false
    private var flingX = 0; private var flingY = 0
    private var velocity: android.view.VelocityTracker? = null

    private fun startFling(vx: Float, vy: Float) {
        val least = android.view.ViewConfiguration.get(context).scaledMinimumFlingVelocity * 2
        if (abs(vx) < least && abs(vy) < least) return
        flingX = 0; flingY = 0
        val far = 1_000_000
        scroller.fling(0, 0, vx.toInt(), vy.toInt(), -far, far, -far, far)
        flinging = true; directDraw = true
        postInvalidateOnAnimation()
    }

    private fun stopFling() {
        scrollAnim?.cancel()
        if (!flinging) return
        flinging = false; scroller.forceFinished(true); directDraw = false
        layerDirty = true; notifySelection(); invalidate()
    }

    override fun computeScroll() {
        if (!flinging) return
        if (!scroller.computeScrollOffset()) { stopFling(); return }
        val dx = scroller.currX - flingX; val dy = scroller.currY - flingY
        flingX = scroller.currX; flingY = scroller.currY
        val wasX = tx; val wasY = ty
        tx += dx; ty += dy
        clampViewport()
        val stuck = (dx != 0 || dy != 0) && tx == wasX && ty == wasY
        activateMiddle()
        notifySelection(); listener?.onViewport()
        if (stuck) stopFling() else postInvalidateOnAnimation()
    }

    /** A loop the AI is working on ([note] null) or a short message about it, in page units. Not part of the page. */
    class AiLoop(val poly: FloatArray, val note: String? = null, val pageId: String? = null)
    var aiLoops: List<AiLoop> = emptyList()
        set(value) { if (field != value) { field = value; invalidate() } }
    private val aiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val aiNotePaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14f * density } }

    /** Whether the pen or a finger is in the middle of something that a page change would disturb. */
    val inputActive: Boolean get() = mode != Mode.IDLE && mode != Mode.NAVIGATE

    private fun loopPath(poly: FloatArray, dy: Float) = Path().apply {
        moveTo(toViewX(poly[0]), toViewY(poly[1] + dy))
        for (i in 2 until poly.size step 2) lineTo(toViewX(poly[i]), toViewY(poly[i + 1] + dy))
        close()
    }

    private fun drawAiLoops(canvas: Canvas) {
        if (aiLoops.isEmpty()) return
        val phase = (android.os.SystemClock.uptimeMillis() % 1200) / 1200f
        for (l in aiLoops) {
            val on = if (!continuous || l.pageId == null || l.pageId == page.id) at else strip.indexOfFirst { it.id == l.pageId }
            if (on < 0) continue
            val dy = if (continuous) rel(on) else 0f
            val working = l.note == null
            aiPaint.color = if (working) AI_COLOR else 0xFF868E96.toInt()
            aiPaint.strokeWidth = 2.5f * density
            aiPaint.alpha = if (working) 255 else 140
            // Dashes run round the loop while the AI works.
            aiPaint.pathEffect = DashPathEffect(floatArrayOf(12f * density, 8f * density), if (working) -phase * 20f * density else 0f)
            canvas.drawPath(loopPath(l.poly, dy), aiPaint)
            l.note?.let { n ->
                var left = Float.MAX_VALUE; var bottom = -Float.MAX_VALUE
                for (i in l.poly.indices step 2) { left = min(left, toViewX(l.poly[i])); bottom = max(bottom, toViewY(l.poly[i + 1] + dy)) }
                aiNotePaint.color = if (paperColor.dark) 0xFFCED4DA.toInt() else 0xFF495057.toInt()
                val room = width - 16f * density
                var t = n
                while (t.length > 4 && aiNotePaint.measureText(t) > room) t = t.dropLast(2)
                if (t != n) t = t.trimEnd() + "…"
                canvas.drawText(t, left.coerceIn(8f * density, max(8f * density, width - 8f * density - aiNotePaint.measureText(t))),
                    (bottom + 20f * density).coerceIn(20f * density, max(20f * density, height - 8f * density)), aiNotePaint)
            }
        }
        if (aiLoops.any { it.note == null }) postInvalidateDelayed(50)
    }

    /** 0 = no page swiping, 1 = horizontal, 2 = vertical. */
    var swipeAxis = 0
    private var overX = 0f
    private var overY = 0f
    /** Whether this gesture ever pinched; pinching never turns pages. */
    private var navPinched = false
    private var navStartScale = 1f
    private var swipeAnim: android.animation.ValueAnimator? = null
    /** Label for the page a swipe would go to (+1 forward, -1 back), or null when there is none. */
    var swipeLabel: (Int) -> String? = { null }
    private val swipeThreshold get() = 170f * density
    private val labelPaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15f * density; textAlign = Paint.Align.CENTER; isFakeBoldText = true } }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0xFF3B82F6.toInt(); pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }

    var listener: Listener? = null
    val renderer = StrokeRenderer()

    /** A faint ✓ / ✗ next to a line of handwritten math (math checking), in page units. Not part of the page. */
    data class MathMark(val x: Float, val y: Float, val ok: Boolean, val note: String = "")
    var mathMarks: List<MathMark> = emptyList()
        set(value) { if (field != value) { field = value; invalidate() } }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 34f; isFakeBoldText = true }
    private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15f }

    // Link chips (page units), laid out while drawing and hit-tested on touch.
    private val linkText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 17f; color = 0xFF1C4FD6.toInt() }
    private val linkBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x221C7ED6 }
    private var linkRects: List<Pair<RectF, com.advnotes.app.model.PageLink>> = emptyList()
    private var linkGesture = false
    private fun linkRect(l: com.advnotes.app.model.PageLink): RectF {
        val label = "🔗 " + l.label.take(32)
        return RectF(l.x, l.y, l.x + linkText.measureText(label) + 16f, l.y + 28f)
    }

    var page: Page = Page()
        set(value) {
            if (value === field) return
            if (switching) { field = value; return }
            if (continuous && strip.getOrNull(at)?.id == value.id && strip[at] !== value) strip = strip.toMutableList().also { it[at] = value }
            val switched = field.id != value.id
            val old = field
            field = value
            // A page coming from outside (undo/redo, page switch) invalidates the selection box.
            if (!committing) clearSelection()
            // Stop a playing card when its page is left or the card is deleted.
            if (switched || (playingAudioId != null && value.audios.none { it.id == playingAudioId })) stopAudio()
            pendingSelectImage?.let { id ->
                if (value.images.any { it.id == id }) { pendingSelectImage = null; post { setSelection(emptySet(), emptySet(), setOf(id)) } }
            }
            pendingSelect?.let { ids ->
                val st = value.strokes.filter { it.id in ids }.map { it.id }.toSet()
                val tx = value.texts.filter { it.id in ids }.map { it.id }.toSet()
                val im = value.images.filter { it.id in ids }.map { it.id }.toSet()
                val au = value.audios.filter { it.id in ids }.map { it.id }.toSet()
                if (st.isNotEmpty() || tx.isNotEmpty() || im.isNotEmpty() || au.isNotEmpty()) { pendingSelect = null; post { setSelection(st, tx, im, au) } }
            }
            pendingSelectAudio?.let { id ->
                if (value.audios.any { it.id == id }) { pendingSelectAudio = null; post { setSelection(emptySet(), emptySet(), emptySet(), setOf(id)) } }
            }
            // Writing only appends pen strokes: draw just those onto the cached layer instead of
            // re-rendering the whole page (pictures, PDF background and all) after every stroke.
            val added = if (!switched && !layerDirty && layer != null) appendedPenStrokes(old, value) else null
            if (added != null) pendingStrokes += added else { pendingStrokes.clear(); layerDirty = true }
            invalidate()
        }
    /** Strokes drawn onto the layer at the next frame without a full re-render. */
    private val pendingStrokes = ArrayList<com.advnotes.app.model.Stroke>()

    /**
     * The pen strokes [now] adds at the end of [before] when nothing else changed, or null when the
     * layer must be fully re-rendered (other edits, highlighter that goes under the ink, or a stroke
     * crossing a text box, which is drawn above the ink).
     */
    private fun appendedPenStrokes(before: Page, now: Page): List<com.advnotes.app.model.Stroke>? {
        if (now.strokes.size <= before.strokes.size) return null
        if (now.texts !== before.texts || now.images !== before.images || now.audios !== before.audios ||
            now.links !== before.links || now.background != before.background || now.paper != before.paper ||
            now.height != before.height) return null
        for (i in before.strokes.indices) if (now.strokes[i] !== before.strokes[i]) return null
        val added = now.strokes.subList(before.strokes.size, now.strokes.size)
        if (added.any { it.kind != InkKind.PEN }) return null
        val r = RectF()
        for (st in added) {
            Geometry.bounds(st, r)
            for (t in now.texts) {
                val lines = t.text.count { it == '\n' } + 1
                if (r.right >= t.x && r.left <= t.x + t.width && r.bottom >= t.y - t.size && r.top <= t.y + t.size * 1.6f * (lines + 1)) return null
            }
        }
        return added.toList()
    }
    var paperStyle: PaperStyle = PaperStyle.PLAIN
        set(value) { if (field != value) { field = value; layerDirty = true; invalidate() } }
    var paperColor: PaperColor = PaperColor.WHITE
        set(value) { if (field != value) { field = value; layerDirty = true; invalidate() } }
    var tool: ToolState = ToolState()
        set(value) {
            if (field.tool != value.tool && value.tool != Tool.LASSO && selection != null) clearSelection()
            field = value; invalidate()
        }
    var prefs: InputPrefs = InputPrefs()
        set(value) {
            if (field.pressureCurve != value.pressureCurve) {
                renderer.pressureCurve = value.pressureCurve; renderer.clearCache(); layerDirty = true; invalidate()
            }
            field = value
        }
    var stylusSeen = false

    /** Owning notebook, used to resolve imported page backgrounds. */
    var notebookId: String = ""

    /** Placed pictures, loaded in the background; the page redraws when one is ready. */
    private val liveImages: (com.advnotes.app.model.ImageBox) -> Bitmap? = { im ->
        val shown = im.crop?.takeIf { it.size == 4 && it[2] > it[0] }?.let { it[2] - it[0] } ?: 1f
        Backgrounds.get(notebookId, im.source, (im.w * scale / shown).toInt()) { layerDirty = true; invalidate() }
    }
    /**
     * Pictures for the cached layer, which is drawn in software after every stroke: a 2000 px photo
     * scaled down with filtering there costs tens of ms per stroke and made writing on a picture
     * choppy. So the layer gets a copy pre-scaled to the current zoom, made once per zoom level.
     */
    private val scaledImages = HashMap<String, Bitmap>()
    private val layerImages: (com.advnotes.app.model.ImageBox) -> Bitmap? = { im ->
        val full = liveImages(im)
        if (full == null) null else {
            val c = im.crop
            val fw = if (c != null && c.size == 4 && c[2] > c[0]) c[2] - c[0] else 1f
            val fh = if (c != null && c.size == 4 && c[3] > c[1]) c[3] - c[1] else 1f
            val tw = kotlin.math.ceil(im.w * scale / fw).toInt().coerceAtLeast(1)
            val th = kotlin.math.ceil(im.h * scale / fh).toInt().coerceAtLeast(1)
            if (tw >= full.width || th >= full.height) full else {
                val key = im.id + "/" + im.asset + im.rot
                val have = scaledImages[key]
                if (have != null && have.width == tw && have.height == th) have
                else runCatching { Bitmap.createScaledBitmap(full, tw, th, true) }.getOrNull()
                    ?.also { scaledImages[key] = it } ?: full
            }
        }
    }
    private var sheetsShown = 1
    private class ScaledBg(val src: Bitmap, val bmp: Bitmap)
    /** Backgrounds of the pages on screen at the current zoom, newest last. */
    private val scaledBgs = LinkedHashMap<String, ScaledBg>(8, 0.75f, true)
    /** The page background (an imported PDF page or picture) pre-scaled for the layer, like [layerImages]. */
    private fun layerBackground(p: Page): Bitmap? {
        val full = backgroundBitmap(p) ?: return null
        val tw = kotlin.math.ceil(PAGE_WIDTH * scale).toInt().coerceAtLeast(1)
        val th = kotlin.math.ceil(p.height * scale).toInt().coerceAtLeast(1)
        if (tw >= full.width || th >= full.height) return full
        scaledBgs[p.id]?.let { if (it.src === full && it.bmp.width == tw && it.bmp.height == th) return it.bmp }
        val bmp = runCatching { Bitmap.createScaledBitmap(full, tw, th, true) }.getOrNull() ?: return full
        scaledBgs[p.id] = ScaledBg(full, bmp)
        while (scaledBgs.size > max(3, sheetsShown + 1)) scaledBgs.remove(scaledBgs.keys.first())
        return bmp
    }
    private val nowImages: (com.advnotes.app.model.ImageBox) -> Bitmap? = { im ->
        Backgrounds.renderNow(notebookId, im.source)
    }

    private fun backgroundBitmap(p: Page): Bitmap? {
        val bg = p.background ?: return null
        return Backgrounds.get(notebookId, bg, (PAGE_WIDTH * scale).toInt()) { layerDirty = true; invalidate() }
    }

    // ---- viewport: view = page * scale + (tx, ty) ----
    private var scale = 1f
    private var tx = 0f
    private var ty = 0f
    private var viewportInit = false

    // ---- cached layer of committed content ----
    private var layer: Bitmap? = null
    private var layerDirty = true
    private var directDraw = false

    // ---- paints ----
    /** Background around the page; set from the app theme. */
    var themeDeskColor: Int? = null
        set(value) { if (field != value) { field = value; layerDirty = true; invalidate() } }
    /** Theme whose landscape lies behind the pages instead of a plain colour. */
    var scenery: com.advnotes.app.ui.AppTheme? = null
        set(value) { if (field !== value) { field = value; backdrop = null; layerDirty = true; invalidate() } }
    private var backdrop: Bitmap? = null
    /** The notebook is still being read: only what lies behind the pages is drawn. */
    var empty = false
        set(value) { if (field != value) { field = value; layerDirty = true; invalidate() } }
    private fun backdrop(t: com.advnotes.app.ui.AppTheme): Bitmap? {
        // While a split is being dragged the picture only stretches along.
        backdrop?.let { if ((it.width == width && it.height == height) || resizing) return it }
        if (width <= 0 || height <= 0) return null
        return runCatching { com.advnotes.app.ui.Scenery.desk(t, width, height, density) }.getOrNull().also { backdrop = it }
    }
    private val deskColor get() = themeDeskColor ?: if (paperColor.dark) 0xFF0E0F12.toInt() else 0xFFE4E6EB.toInt()

    /** Space taken by floating UI (the toolbar pill) on each side, in px; the page starts clear of it. */
    var insetLeft = 0f
    var insetTop = 0f
    var insetRight = 0f
    var insetBottom = 0f
    fun setInsets(l: Float, t: Float, r: Float, b: Float) {
        if (l == insetLeft && t == insetTop && r == insetRight && b == insetBottom) return
        val keep = docY
        insetLeft = l; insetTop = t; insetRight = r; insetBottom = b
        if (width > 0) { if (continuous) fitKeeping(keep) else fitPage() }
    }
    private val shadowPaint = Paint().apply { color = 0x22000000 }
    private val lassoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.5f; color = 0xFF3B6CFF.toInt()
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }
    private val lassoFill = Paint().apply { color = 0x143B6CFF }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f; color = 0xFF3B6CFF.toInt()
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3B6CFF.toInt() }
    private val handleInner = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f; color = 0x99000000.toInt()
    }
    private val density = resources.displayMetrics.density

    // ---- gesture state ----
    /** IGNORE: a hand or finger touching while the pen is near; it does nothing until it lifts. */
    private enum class Mode { IDLE, DRAW, SNAPPED, ERASE, LASSO, SHAPE, TEXT, STICKER, MOVE_SEL, SCALE_SEL, RESHAPE, NAVIGATE, IGNORE }

    // ---- keeping the page still under a writing hand ----
    /** The pen is in hover range (its last hover event is recent). */
    private var penHovering = false
    /** Uptime of the last thing the pen did: hovered, touched or lifted. */
    private var lastPenAt = -1_000_000L
    /** The last finger pan, to put back if the pen lands just after it (it was the hand, not a scroll). */
    private var lastPanEnd = -1_000_000L
    private var lastPanFromTx = 0f
    private var lastPanFromTy = 0f
    private var lastPanPage = -1
    private var lastPanSmall = false

    /** The pen is touching, hovering, or only just left: a finger or palm now is the writing hand. */
    private fun penNear(t: Long) = (penHovering && t - lastPenAt < PEN_HOVER_MS) || t - lastPenAt < PEN_GUARD_MS
    /** Far bigger than a fingertip: the side of the hand. */
    private fun isPalm(e: MotionEvent, i: Int) = e.getTouchMajor(i) > PALM_DP * density


    private var mode = Mode.IDLE
    private var activePointer = -1
    private var activeIsFinger = false
    private var effTool = Tool.PEN

    // drawing
    private val pts = FloatArrayBuilder()
    private var drawKind = InkKind.PEN
    private var drawColor = 0
    private var drawWidth = 0f
    private var drawPressure = true
    private var smX = 0f; private var smY = 0f; private var smP = 0f
    private var snapped: List<FloatArray> = emptyList()
    private var snappedKind: ShapeKind? = null
    private val handler = Handler(Looper.getMainLooper())
    private var holdX = 0f; private var holdY = 0f
    private val holdRunnable = Runnable { onHold() }

    // shape tool / lasso / text
    private var startX = 0f; private var startY = 0f
    private var curX = 0f; private var curY = 0f
    private val lassoPts = ArrayList<Float>()

    // eraser
    private var eraseStrokes: MutableList<Stroke>? = null
    private var eraseTexts: MutableList<TextBox>? = null
    private var eraseChanged = false
    private var lastEX = 0f; private var lastEY = 0f

    // selection
    private class Selection(val strokeIds: Set<String>, val textIds: Set<String>, val bounds: RectF, val imageIds: Set<String> = emptySet(), val audioIds: Set<String> = emptySet(),
        /** Set when the selection is one shape: it then has handles of its own. */
        val shape: ShapeEdit? = null,
        /** Only the handles of a shape just drawn: no menu, and writing on beside it goes on as usual. */
        val quiet: Boolean = false) {
        val ids get() = strokeIds + textIds + imageIds + audioIds
    }
    /** Image to select as soon as a page containing it arrives (right after inserting one). */
    var pendingSelectImage: String? = null
    /** Audio card to select as soon as a page containing it arrives (right after placing one). */
    var pendingSelectAudio: String? = null
    private var selection: Selection? = null
    /** The area last circled, for taking it as a picture. */
    private var loopArea: RectF? = null
    private var selDx = 0f; private var selDy = 0f; private var selScale = 1f

    // ---- audio player cards ----
    /** Hit areas of the cards drawn last frame: the whole card plus its play button and track. */
    private class AudioHit(val box: com.advnotes.app.model.AudioBox, val play: RectF, val track: RectF?)
    private var audioHits: List<AudioHit> = emptyList()
    private var audioGesture = false
    private var audioDownOnTrack = false
    private var audioDownHit: AudioHit? = null
    private var audioDownX = 0f; private var audioDownY = 0f; private var audioDownTime = 0L
    private var player: android.media.MediaPlayer? = null
    private var playingAudioId: String? = null
    /** The audio card loaded in the player right now, or null (tests and overlays read it). */
    val playingAudio: String? get() = playingAudioId
    private var audioPaused = false
    private var audioPosMs = 0L
    private var audioDurMs = 0L
    private val audioTick: Runnable = Runnable {
        val p = player
        if (p != null && playingAudioId != null && !audioPaused) {
            audioPosMs = p.currentPosition.toLong().coerceAtMost(if (audioDurMs > 0) audioDurMs else Long.MAX_VALUE)
            if (audioDurMs <= 0) audioDurMs = p.duration.toLong().coerceAtLeast(0)
            invalidate()
            handler.postDelayed(audioTick, 250)
        }
    }

    // navigation
    private var navCx = 0f; private var navCy = 0f; private var navSpan = 0f
    private var navDownTime = 0L; private var navDownX = 0f; private var navDownY = 0f
    private var navMoved = false
    private var navStartTx = 0f; private var navStartTy = 0f
    private var lastTapTime = 0L

    // hover
    private var hoverX = -1f; private var hoverY = -1f

    // ------------------------------------------------------------------------------------
    // Viewport
    // ------------------------------------------------------------------------------------

    /** True while the view is being resized by hand: it is then drawn straight to the screen, without its cached layer. */
    var resizing = false
        set(v) {
            if (field == v) return
            field = v
            if (!v && layer == null && width > 0 && height > 0) layer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            layerDirty = true; invalidate()
        }

    private fun fitScale(vw: Int, vh: Int): Float {
        val margin = 16f * density
        // On wide screens don't let the page get absurdly large: fit height if width-fit is >1.6x
        return min((vw - insetLeft - insetRight - 2 * margin) / PAGE_WIDTH, (vh - insetTop - insetBottom - 2 * margin) / page.height * 1.6f).coerceAtLeast(0.02f)
    }

    fun fitPage() {
        if (width == 0) return
        val margin = 16f * density
        val w = width - insetLeft - insetRight
        scale = fitScale(width, height)
        tx = insetLeft + (w - PAGE_WIDTH * scale) / 2f
        ty = insetTop + margin
        afterViewportChange()
    }

    /** Fits the page width but keeps the same spot of the document ([y] page units into the active page) at the top. */
    private fun fitKeeping(y: Float) {
        fitPage()
        ty = insetTop - y * scale
        clampViewport(); afterViewportChange()
    }

    fun scrollToTop() {
        ty = insetTop + 16f * density
        clampViewport(); afterViewportChange()
    }

    private fun clampViewport() {
        val pw = PAGE_WIDTH * scale; val ph = page.height * scale
        val m = 48f * density
        val l = insetLeft; val t = insetTop
        val w = width - insetLeft - insetRight; val h = height - insetTop - insetBottom
        tx = if (pw + 2 * m <= w) l + (w - pw) / 2f else tx.coerceIn(l + w - pw - m, l + m)
        if (continuous && strip.isNotEmpty()) {
            // The whole column of pages scrolls as one.
            val above = rel(0) * scale
            val all = (rel(strip.size - 1) + sheet(strip.size - 1).height) * scale - above
            val top = ty + above
            ty = (if (all + 2 * m <= h) t + m else top.coerceIn(t + h - all - m, t + m)) - above
            return
        }
        ty = if (ph + 2 * m <= h) ty.coerceIn(t + m, t + max(m, h - ph - m)) else ty.coerceIn(t + h - ph - m, t + m)
    }

    private fun afterViewportChange() {
        layerDirty = true
        notifySelection()
        listener?.onViewport()
        invalidate()
    }

    private fun toPageX(vx: Float) = (vx - tx) / scale
    private fun toPageY(vy: Float) = (vy - ty) / scale
    private fun toViewX(px: Float) = px * scale + tx
    private fun toViewY(py: Float) = py * scale + ty

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layer?.recycle(); layer = null
        if (w > 0 && h > 0) {
            if (!resizing) layer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            if (!viewportInit) {
                viewportInit = true; fitPage()
                if (strip.isNotEmpty()) restoreDocY?.let { ty = insetTop - it * scale; restoreDocY = null; clampViewport(); afterViewportChange() }
            }
            else if (w != oldw || resizing) {
                // Size changed (split moved, panel opened, rotation): a page that fitted still does, a zoomed one grows and
                // shrinks along, and the same spot of the document stays on screen.
                val docY = (insetTop - ty) / scale
                if (oldw <= 0 || abs(scale / fitScale(oldw, oldh) - 1f) < 0.03f) fitPage()
                else if (w != oldw) { val k = w / oldw.toFloat(); val s = (scale * k).coerceIn(0.25f, 8f); tx *= s / scale; scale = s }
                ty = insetTop - docY * scale
                clampViewport(); afterViewportChange()
            } else { clampViewport(); afterViewportChange() }
        }
    }

    // ------------------------------------------------------------------------------------
    // Drawing
    // ------------------------------------------------------------------------------------

    private fun excluded(): Set<String> = (selection?.ids ?: emptySet()) + listOfNotNull(editingTextId, celebration?.party?.star?.id)

    /** Text box being edited in place by the editor; hidden here while its editor is shown over the page. */
    var editingTextId: String? = null
        set(v) { if (field != v) { field = v; layerDirty = true; invalidate() } }

    /** Page units → view pixels, and the current zoom (view pixels per page unit), for overlays. */
    fun pageToViewX(px: Float) = toViewX(px)
    fun pageToViewY(py: Float) = toViewY(py)
    val viewScale: Float get() = scale

    /** Scrolls so page y [py] sits [frac] of the way down the view (e.g. to keep a text box above the keyboard). */
    fun revealPageY(py: Float, frac: Float = 0.22f) {
        ty = height * frac - py * scale
        clampViewport(); afterViewportChange()
    }

    private fun drawScene(c: Canvas, pageToDraw: Page, forLayer: Boolean = false) {
        val back = scenery?.let { backdrop(it) }
        if (back == null) c.drawColor(deskColor) else if (back.width == width && back.height == height) c.drawBitmap(back, 0f, 0f, null)
        else c.drawBitmap(back, null, android.graphics.Rect(0, 0, width, height), null)
        if (empty) return
        if (continuous) {
            var i = at - 1
            sheetsShown = 1
            while (i >= 0 && toViewY(rel(i) + sheet(i).height) > 0) { sheetsShown++; i-- }
            i = at + 1
            while (i < strip.size && toViewY(rel(i)) < height) { sheetsShown++; i++ }
            i = at - 1
            while (i >= 0 && toViewY(rel(i) + sheet(i).height) > 0) { drawSheet(c, strip[i], rel(i), forLayer, neighbour = true); i-- }
            i = at + 1
            while (i < strip.size && toViewY(rel(i)) < height) { drawSheet(c, strip[i], rel(i), forLayer, neighbour = true); i++ }
            // Have the next imported page ready before it scrolls into view.
            if (i < strip.size) backgroundBitmap(strip[i])
        }
        drawSheet(c, pageToDraw, 0f, forLayer, neighbour = false)
    }

    /** One page, [dy] page units below the active one. */
    private fun drawSheet(c: Canvas, p: Page, dy: Float, forLayer: Boolean, neighbour: Boolean) {
        c.save()
        c.translate(tx, ty + dy * scale)
        c.scale(scale, scale)
        val sh = 3f / scale
        c.drawRect(sh, sh * 2, PAGE_WIDTH + sh, p.height + sh * 2, shadowPaint)
        c.clipRect(0f, 0f, PAGE_WIDTH, p.height)
        // The active page's audio cards are not baked into the layer: they are drawn live every frame (progress).
        renderer.drawPage(c, p, paperStyle, paperColor, if (neighbour) setOfNotNull(celebration?.party?.star?.id) else excluded(),
            background = if (forLayer) layerBackground(p) else backgroundBitmap(p), images = if (forLayer) layerImages else liveImages, audioCards = neighbour)
        if (neighbour) p.links.forEach { drawLink(c, it) }
        c.restore()
    }

    private fun drawLink(c: Canvas, l: com.advnotes.app.model.PageLink): RectF {
        val r = linkRect(l)
        c.drawRoundRect(r, 14f, 14f, linkBg)
        c.drawText("🔗 " + l.label.take(32), r.left + 8f, r.bottom - 8f, linkText)
        return r
    }

    private var drawnTx = Float.NaN
    private var drawnTy = Float.NaN
    private var drawnPage = -1

    /**
     * The page should never shift under the pen. If it does (between two frames, while writing or just after,
     * on the same page), the app's log says how far and what was going on, to find any cause left.
     */
    private fun noteShift() {
        val writing = mode in setOf(Mode.DRAW, Mode.SNAPPED, Mode.SHAPE, Mode.ERASE, Mode.LASSO) && !activeIsFinger
        if (drawnPage == at && !drawnTy.isNaN() && (tx != drawnTx || ty != drawnTy) &&
            (writing || penNear(android.os.SystemClock.uptimeMillis())) && moveLogs < 40) {
            moveLogs++
            DevLog.add("ink", "page shifted by %.1f, %.1f px while writing (mode %s, flinging %s, edge %s, size %dx%d)"
                .format(tx - drawnTx, ty - drawnTy, mode, flinging, edgeY != null, width, height))
        }
        drawnTx = tx; drawnTy = ty; drawnPage = at
    }
    private var moveLogs = 0

    override fun onDraw(canvas: Canvas) {
        noteShift()
        val rubber = overX != 0f || overY != 0f
        if (rubber) { canvas.save(); canvas.translate(rubberOf(overX), rubberOf(overY)) }
        drawContent(canvas)
        if (rubber) { canvas.restore(); if (mode == Mode.NAVIGATE) drawSwipeHint(canvas) }
    }

    /** Resisting displacement: follows the finger at first, then stiffens. */
    private fun rubberOf(o: Float): Float {
        if (o == 0f) return 0f
        val lim = swipeThreshold * 0.9f
        val a = abs(o)
        return Math.signum(o) * lim * (1f - 1f / (a * 0.55f / lim + 1f))
    }

    private fun drawSwipeHint(c: Canvas) {
        val over = if (swipeAxis == 1) overX else overY
        if (abs(over) < 24f * density) return
        val dir = if (over < 0) 1 else -1
        val label = swipeLabel(dir) ?: return
        val armed = abs(over) >= swipeThreshold
        val progress = (abs(over) / swipeThreshold).coerceIn(0f, 1f)
        val text = if (continuous) (if (armed) com.advnotes.app.i18n.tr("Release to add new page") else com.advnotes.app.i18n.tr("Pull up to add a page"))
            else if (armed) "Release: $label" else label
        val shift = rubberOf(over)
        val gap = abs(shift)
        val cx: Float; val cy: Float
        if (swipeAxis == 1) { cy = height / 2f; cx = if (dir > 0) width - gap / 2f else gap / 2f }
        else { cx = width / 2f; cy = if (dir > 0) height - gap / 2f else gap / 2f }
        val tw = labelPaint.measureText(text)
        val ph = 34f * density
        val pw = tw + 28f * density
        val dark = paperColor.dark
        val alpha = (progress * 255).toInt()
        pillPaint.color = if (armed) 0xFF3B82F6.toInt() else if (dark) 0xFF2A2D33.toInt() else 0xFFFFFFFF.toInt()
        pillPaint.alpha = alpha
        labelPaint.color = if (armed) 0xFFFFFFFF.toInt() else if (dark) 0xFFE6E6E6.toInt() else 0xFF33363C.toInt()
        labelPaint.alpha = alpha
        if (continuous && dir > 0) {
            // The new page peeks in from below.
            val end = toViewY(rel(strip.size - 1) + sheet(strip.size - 1).height) + shift
            val w = PAGE_WIDTH * scale * (0.7f + 0.2f * progress)
            val mid = tx + PAGE_WIDTH * scale / 2f
            pillPaint.color = paperColor.argb; pillPaint.alpha = (90 + 165 * progress).toInt()
            c.drawRect(mid - w / 2, end + 72f * density, mid + w / 2, height + 1f, pillPaint)
            pillPaint.color = if (armed) 0xFF3B82F6.toInt() else if (dark) 0xFF2A2D33.toInt() else 0xFFFFFFFF.toInt(); pillPaint.alpha = alpha
            val y = end + 36f * density
            c.drawRoundRect(RectF(mid - pw / 2, y - ph / 2, mid + pw / 2, y + ph / 2), ph / 2, ph / 2, pillPaint)
            c.drawText(text, mid, y - (labelPaint.ascent() + labelPaint.descent()) / 2, labelPaint)
            return
        }
        c.save()
        if (swipeAxis == 1) c.rotate(if (dir > 0) -90f else 90f, cx, cy)
        val rr = RectF(cx - pw / 2, cy - ph / 2, cx + pw / 2, cy + ph / 2)
        c.drawRoundRect(rr, ph / 2, ph / 2, pillPaint)
        c.drawText(text, cx, cy - (labelPaint.ascent() + labelPaint.descent()) / 2, labelPaint)
        c.restore()
    }

    /** Animates the rubber-band offset from its current value to zero. */
    private fun settleOver(fromX: Float, fromY: Float, duration: Long = 260) {
        swipeAnim?.cancel()
        if (fromX == 0f && fromY == 0f) { overX = 0f; overY = 0f; invalidate(); return }
        swipeAnim = android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
            this.duration = duration
            interpolator = android.view.animation.DecelerateInterpolator(1.6f)
            addUpdateListener { overX = fromX * (it.animatedValue as Float); overY = fromY * (it.animatedValue as Float); invalidate() }
            start()
        }
    }

    private fun drawContent(canvas: Canvas) {
        val erasing = mode == Mode.ERASE && eraseStrokes != null
        val shown = if (erasing) page.copy(strokes = eraseStrokes!!, texts = eraseTexts!!) else page
        val l = layer
        if (directDraw || resizing || erasing || l == null) {
            drawScene(canvas, shown)
        } else {
            if (layerDirty) {
                // Keys are "image id/asset": drop the copies of pictures that are nowhere near.
                val near = if (continuous) strip.subList((at - 2).coerceAtLeast(0), (at + 3).coerceAtMost(strip.size)) else listOf(page)
                if (scaledImages.size > near.sumOf { it.images.size }) scaledImages.keys.retainAll(near.flatMap { p -> p.images.map { it.id + "/" + it.asset + it.rot } }.toSet())
                drawScene(Canvas(l), page, forLayer = true)
                layerDirty = false
                pendingStrokes.clear()
            } else if (pendingStrokes.isNotEmpty()) {
                val lc = Canvas(l)
                lc.translate(tx, ty); lc.scale(scale, scale)
                lc.clipRect(0f, 0f, PAGE_WIDTH, page.height)
                for (st in pendingStrokes) renderer.draw(lc, st)
                pendingStrokes.clear()
            }
            canvas.drawBitmap(l, 0f, 0f, null)
        }

        canvas.save()
        canvas.translate(tx, ty)
        canvas.scale(scale, scale)

        // selected items, with the in-progress move/scale applied; while moving they pass over page edges
        selection?.let { sel ->
            canvas.save()
            if (mode != Mode.MOVE_SEL) canvas.clipRect(0f, 0f, PAGE_WIDTH, page.height)
            canvas.translate(selDx, selDy)
            canvas.scale(selScale, selScale, sel.bounds.left, sel.bounds.top)
            for (im in page.images) if (im.id in sel.imageIds) renderer.drawImage(canvas, im, liveImages(im))
            val pulled = reshaped
            if (pulled != null) pulled.strokes.forEach { renderer.draw(canvas, it, live = true) }
            else {
                for (s in page.strokes) if (s.kind == InkKind.HIGHLIGHTER && s.id in sel.strokeIds) renderer.draw(canvas, s)
                for (s in page.strokes) if (s.kind == InkKind.PEN && s.id in sel.strokeIds) renderer.draw(canvas, s)
            }
            for (t in page.texts) if (t.id in sel.textIds) renderer.drawText(canvas, t)
            canvas.restore()
        }

        canvas.clipRect(0f, 0f, PAGE_WIDTH, page.height)
        // Audio player cards, above the ink like the link chips, with the live playback progress.
        audioHits = page.audios.map { ab ->
            val sel = selection
            val inSel = sel != null && ab.id in sel.audioIds
            canvas.save()
            if (inSel) {
                canvas.translate(selDx, selDy)
                canvas.scale(selScale, selScale, sel!!.bounds.left, sel!!.bounds.top)
            }
            val live = ab.id == playingAudioId
            AudioCards.draw(
                canvas, ab,
                progress = if (live && audioDurMs > 0) audioPosMs.toFloat() / audioDurMs else 0f,
                playing = live && !audioPaused,
                positionMs = if (live) audioPosMs else -1,
                dark = paperColor.dark,
            )
            canvas.restore()
            AudioHit(ab, AudioCards.playRect(ab), AudioCards.trackHitRect(ab))
        }

        linkRects = page.links.map { drawLink(canvas, it) to it }
        for (m in mathMarks) {
            val c = if (m.ok) 0xFF2F9E44.toInt() else 0xFFE03131.toInt()
            markPaint.color = c; markPaint.alpha = 150
            canvas.drawText(if (m.ok) "✓" else "✗", m.x, m.y + 12f, markPaint)
            if (!m.ok && m.note.isNotBlank()) {
                notePaint.color = c; notePaint.alpha = 170
                val room = PAGE_WIDTH - m.x - 34f
                var t = m.note
                if (room > 60f) {
                    while (t.length > 3 && notePaint.measureText(t) > room) t = t.dropLast(2)
                    if (t != m.note) t = t.trimEnd() + "…"
                    canvas.drawText(t, m.x + 32f, m.y + 6f, notePaint)
                }
            }
        }

        // live stroke
        when (mode) {
            Mode.DRAW -> if (pts.points > 0) renderer.draw(canvas, liveStroke(), live = true)
            Mode.SNAPPED -> snapped.forEach { renderer.draw(canvas, shapeStroke(it, drawKind, drawColor, drawWidth), live = true) }
            Mode.SHAPE -> shapeNow().forEach {
                renderer.draw(canvas, shapeStroke(it, InkKind.PEN, tool.penColor, tool.penWidth), live = true)
            }
            Mode.TEXT -> if (hypot(curX - startX, curY - startY) * scale >= 12 * density) {
                val l = min(startX, curX); val t = min(startY, curY)
                canvas.drawRect(l, t, max(startX, curX), max(t + 40f, max(startY, curY)), textBoxPaint.apply { strokeWidth = 1.5f / scale })
            }
            Mode.STICKER -> stickerNow().let { p ->
                p.strokes.forEach { renderer.draw(canvas, it, live = true) }
                endPaint.strokeWidth = 2.2f * density / scale
                p.joins.forEach { (x, y) -> canvas.drawCircle(x, y, 7f * density / scale, endPaint) }
            }
            else -> Unit
        }
        // Where the next part can be joined on.
        if (tool.tool == Tool.STICKER && !directDraw) {
            endPaint.strokeWidth = 1.2f * density / scale
            Stickers.free(ends()).forEach { canvas.drawCircle(it.x, it.y, 3.5f * density / scale, endPaint) }
        }
        canvas.restore()

        // overlays in view space
        if (mode == Mode.LASSO && lassoPts.size >= 4) {
            val p = Path()
            p.moveTo(toViewX(lassoPts[0]), toViewY(lassoPts[1]))
            var i = 2
            while (i < lassoPts.size) { p.lineTo(toViewX(lassoPts[i]), toViewY(lassoPts[i + 1])); i += 2 }
            val ai = effTool == Tool.AI_LASSO
            lassoPaint.color = if (ai) AI_COLOR else 0xFF3B6CFF.toInt()
            lassoFill.color = if (ai) 0x147048E8 else 0x143B6CFF
            canvas.drawPath(p, lassoPaint)
            p.close()
            canvas.drawPath(p, lassoFill)
        }
        drawAiLoops(canvas)
        selection?.let { sel ->
            if (sel.shape != null) { drawHandles(canvas, reshaped ?: sel.shape); return@let }
            val r = selViewRect(sel)
            canvas.drawRect(r, selPaint)
            val hr = 9f * density
            canvas.drawCircle(r.right, r.bottom, hr, handlePaint)
            canvas.drawCircle(r.right, r.bottom, hr * 0.5f, handleInner)
        }
        drawPadlocks(canvas)
        celebrate(canvas)
        if (mode == Mode.ERASE) {
            canvas.drawCircle(toViewX(lastEX), toViewY(lastEY), tool.eraserSize / 2f, cursorPaint)
        } else if (hoverX >= 0 && mode == Mode.IDLE) {
            val r = when (tool.tool) {
                Tool.ERASER -> tool.eraserSize / 2f
                Tool.HIGHLIGHTER -> tool.hlWidth * scale / 2f
                else -> max(2f, tool.penWidth * scale / 2f)
            }
            canvas.drawCircle(hoverX, hoverY, r, cursorPaint)
        }
    }

    // ---- shapes and their handles ----

    /** The shape while one of its handles is being pulled. */
    private var reshaped: ShapeEdit? = null
    private var pulledHandle = -1
    /** Handles of the selected shape as x, y pairs in page units, for tests. */
    val shapeHandles: FloatArray? get() = selection?.shape?.handles

    private fun drawHandles(c: Canvas, sh: ShapeEdit) {
        val h = sh.handles; val r = 5.5f * density
        for (i in 0 until h.size / 2) {
            val x = toViewX(h[i * 2] + selDx); val y = toViewY(h[i * 2 + 1] + selDy)
            c.drawCircle(x, y, if (i == pulledHandle) r * 1.35f else r, handlePaint)
            if (i != pulledHandle) c.drawCircle(x, y, r * 0.62f, handleInner)
        }
    }

    /** The handle at view point (x, y), or -1. */
    private fun handleAt(sel: Selection, x: Float, y: Float, finger: Boolean): Int {
        val h = sel.shape?.handles ?: return -1
        val reach = (if (finger) 24f else if (sel.quiet) 10f else 16f) * density
        var best = -1; var near = reach
        for (i in 0 until h.size / 2) { val d = hypot(x - toViewX(h[i * 2]), y - toViewY(h[i * 2 + 1])); if (d < near) { near = d; best = i } }
        return best
    }

    /** Whether the pen or finger at (x, y) takes hold of the shape to move it: on its line, or with a finger or the lasso anywhere in it. */
    private fun onShape(sel: Selection, x: Float, y: Float, finger: Boolean): Boolean {
        if (sel.quiet && !finger) return false
        if (sel.strokeIds.any { id -> page.strokes.firstOrNull { it.id == id }?.let { ShapeEdit.distance(it, toPageX(x), toPageY(y)) * scale < (if (finger) 20f else 10f) * density } == true }) return true
        return (finger || tool.tool == Tool.LASSO) && selViewRect(sel).contains(x, y)
    }

    /** The drawn shape under a finger: its line, or the inside of a small closed one. */
    private fun shapeAt(x: Float, y: Float): ShapeEdit? {
        val locked = page.lockedIds
        val reach = 14f * density / scale
        val b = RectF()
        val near = page.strokes.filter { s ->
            if (s.pressure || s.id in locked) return@filter false
            Geometry.bounds(s, b); b.inset(-reach, -reach); b.contains(x, y)
        }
        near.map { it to ShapeEdit.distance(it, x, y) }.filter { it.second < reach }.sortedBy { it.second }.forEach { (s, _) -> ShapeEdit.of(page, s)?.let { return it } }
        return near.asReversed().firstNotNullOfOrNull { s ->
            Geometry.bounds(s, b)
            if (!b.contains(x, y) || max(b.width(), b.height()) > 320f) null else ShapeEdit.of(page, s)?.takeIf { it.kind != ShapeKind.LINE && it.kind != ShapeKind.ARROW }
        }
    }

    // ---- everything is right ----

    private var celebration: Celebration? = null
    private var partyStart = 0L
    var party: Party? = null
        set(v) {
            if (v === field) return
            field = v
            if (v == null || !android.animation.ValueAnimator.areAnimatorsEnabled()) return
            val p = if (v.pageId == page.id) page else strip.firstOrNull { it.id == v.pageId } ?: return
            celebration = Celebration(v, p.strokes.filter { it.id in v.ink }); partyStart = 0L
            layerDirty = true; invalidate()
        }
    val celebrating: Boolean get() = celebration != null

    private fun celebrate(c: Canvas) {
        val party = celebration ?: return
        val i = if (party.party.pageId == page.id) at else strip.indexOfFirst { it.id == party.party.pageId }
        val now = android.os.SystemClock.uptimeMillis()
        if (partyStart == 0L) { partyStart = now; performHapticFeedback(if (android.os.Build.VERSION.SDK_INT >= 30) android.view.HapticFeedbackConstants.CONFIRM else android.view.HapticFeedbackConstants.LONG_PRESS) }
        c.save()
        c.translate(tx, ty + (if (continuous && i >= 0) rel(i) else 0f) * scale); c.scale(scale, scale)
        val more = i >= 0 && party.draw(c, now - partyStart, renderer)
        c.restore()
        if (more) postInvalidateOnAnimation() else { celebration = null; layerDirty = true; postInvalidateOnAnimation() }
    }

    private fun selViewRect(sel: Selection): RectF {
        val b = sel.bounds
        val l = b.left + selDx; val t = b.top + selDy
        val r = b.left + b.width() * selScale + selDx; val bt = b.top + b.height() * selScale + selDy
        return RectF(toViewX(l), toViewY(t), toViewX(r), toViewY(bt))
    }

    private fun liveStroke(): Stroke {
        if (drawKind == InkKind.HIGHLIGHTER && tool.hlStraight && pts.points >= 2) {
            val a = floatArrayOf(pts[0], pts[1], pts[pts.size - 3], pts[pts.size - 2])
            return shapeStroke(a, drawKind, drawColor, drawWidth)
        }
        return Stroke(id = "live", kind = drawKind, color = drawColor, width = drawWidth, pts = pts.toArray(), pressure = drawPressure)
    }

    /** The shape being dragged out; the Line tool snaps to 0°/45°/90° when within a few degrees. */
    private fun shapeNow(): List<FloatArray> {
        if (tool.tool != Tool.LINE) return ShapeFactory.make(tool.shape, startX, startY, curX, curY)
        var ex = curX; var ey = curY
        val dx = ex - startX; val dy = ey - startY
        val len = hypot(dx, dy)
        if (len > 0f) {
            val ang = Math.toDegrees(atan2(dy, dx).toDouble())
            val snap = Math.round(ang / 45.0) * 45.0
            if (abs(ang - snap) < 4.0) {
                val rad = Math.toRadians(snap)
                ex = startX + (len * cos(rad)).toFloat(); ey = startY + (len * sin(rad)).toFloat()
            }
        }
        return ShapeFactory.make(ShapeKind.LINE, startX, startY, ex, ey)
    }

    private fun shapeStroke(xy: FloatArray, kind: InkKind, color: Int, width: Float): Stroke {
        val dense = if (xy.size <= 4) ShapeFactory.poly(xy) else xy
        val out = FloatArray(dense.size / 2 * 3)
        for (i in 0 until dense.size / 2) { out[i * 3] = dense[i * 2]; out[i * 3 + 1] = dense[i * 2 + 1]; out[i * 3 + 2] = 1f }
        return Stroke(id = newId(), kind = kind, color = color, width = width, pts = out, pressure = false)
    }

    // ------------------------------------------------------------------------------------
    // Input
    // ------------------------------------------------------------------------------------

    private fun isStylus(tt: Int) = tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER

    private fun fingersNavigate(): Boolean = when (prefs.fingerMode) {
        FingerMode.NAVIGATE -> true
        FingerMode.DRAW -> false
        FingerMode.AUTO -> stylusSeen
    }

    /** Hide the system's pen/mouse pointer over the page; the app draws its own size-accurate cursor. */
    override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): android.view.PointerIcon =
        android.view.PointerIcon.getSystemIcon(context, android.view.PointerIcon.TYPE_NULL)

    override fun onHoverEvent(e: MotionEvent): Boolean {
        if (!isStylus(e.getToolType(0))) return super.onHoverEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> { hoverX = e.x; hoverY = e.y; markStylus(); penHovering = true }
            else -> { hoverX = -1f; hoverY = -1f; penHovering = false }
        }
        lastPenAt = e.eventTime
        invalidate()
        return true
    }

    private fun markStylus() {
        if (!stylusSeen) { stylusSeen = true; listener?.onStylusSeen() }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        // A tap that began on an audio card's play button or progress bar: act on the lift.
        if (audioGesture && e.actionMasked != MotionEvent.ACTION_DOWN) {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                audioGesture = false
                val hit = audioDownHit
                if (hit != null && hypot(e.x - audioDownX, e.y - audioDownY) < 14 * density && e.eventTime - audioDownTime < 900) {
                    if (audioDownOnTrack) hit.track?.let { seekAudio(hit.box, AudioCards.fractionAt(it, toPageX(e.x))) }
                    else toggleAudio(hit.box)
                }
                audioDownHit = null
                invalidate()
            } else if (e.actionMasked == MotionEvent.ACTION_CANCEL) {
                audioGesture = false
                audioDownHit = null
            }
            return true
        }
        padlockTap?.let { act ->
            if (e.actionMasked == MotionEvent.ACTION_UP) { padlockTap = null; if (hypot(e.x - audioDownX, e.y - audioDownY) < 16 * density) act() }
            else if (e.actionMasked == MotionEvent.ACTION_CANCEL) padlockTap = null
            if (e.actionMasked != MotionEvent.ACTION_DOWN) return true
        }
        for (i in 0 until e.pointerCount) if (isStylus(e.getToolType(i))) { lastPenAt = e.eventTime; break }
        if (linkGesture && e.actionMasked != MotionEvent.ACTION_DOWN) {
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) linkGesture = false
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(emptyTap)
                // The pen landing just after a small finger pan: that was the hand, so the page goes back.
                if (isStylus(e.getToolType(0)) && lastPanSmall && e.eventTime - lastPanEnd < UNDO_PAN_MS && lastPanPage == at) {
                    stopFling(); tx = lastPanFromTx; ty = lastPanFromTy; clampViewport(); layerDirty = true
                    DevLog.add("ink", "pen landed just after a hand pan: page put back")
                    lastPanSmall = false; listener?.onViewport()
                }
                tapStopped = flinging || scrollAnim != null
                tapHadSelection = selection != null
                stopFling()
                padlockTap = null
                val grip = !isStylus(e.getToolType(0))
                val onOpenLock = selection != null && padlockAction(e.x, e.y, grip) != null
                if (continuous) { listener?.onTouchStart(); if (!onOpenLock && selection?.let { selTouches(it, e.x, e.y, grip) } != true) activateAt(e.y) }
                padlockAction(e.x, e.y, grip)?.let { act ->
                    padlockTap = act; audioDownX = e.x; audioDownY = e.y
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                // An audio card's play button and progress bar take the tap; the rest of the
                // card belongs to the tool (or to moving the card while it is selected).
                val ax = toPageX(e.x); val ay = toPageY(e.y)
                val ahit = audioHits.firstOrNull { RectF(it.box.x, it.box.y, it.box.x + it.box.w, it.box.y + it.box.h).contains(ax, ay) }
                if (ahit != null && (ahit.play.contains(ax, ay) || ahit.track?.contains(ax, ay) == true)) {
                    audioGesture = true
                    audioDownHit = ahit
                    audioDownOnTrack = !ahit.play.contains(ax, ay)
                    audioDownX = e.x; audioDownY = e.y; audioDownTime = e.eventTime
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                val hit = linkRects.firstOrNull { it.first.contains(toPageX(e.x), toPageY(e.y)) }?.second
                if (hit != null) { linkGesture = true; listener?.onLinkTap(hit); return true }
                linkGesture = false
                parent?.requestDisallowInterceptTouchEvent(true)
                listener?.onTouchStart()
                hoverX = -1f
                val tt = e.getToolType(0)
                if (isStylus(tt)) {
                    markStylus()
                    beginInput(e, 0, finger = false)
                } else if (fingersNavigate()) {
                    // A finger on the selection moves or resizes it, like the pen does.
                    if (selection?.let { selTouches(it, e.x, e.y, true) } == true) beginInput(e, 0, finger = true)
                    // A hand resting while the pen is near, or a palm, never moves the page.
                    else if (penNear(e.eventTime) || isPalm(e, 0)) { mode = Mode.IGNORE; activePointer = -1; activeIsFinger = false }
                    else beginNavigate(e, -1)
                } else {
                    beginInput(e, 0, finger = true)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = e.actionIndex
                when {
                    // The pen always wins over a finger already on the screen. Besides a resting
                    // hand, this covers the phantom touches many screens report while the device
                    // is charging: without it the pen became the second finger of a pinch, so
                    // writing zoomed and panned the page and re-rendered it on every lift.
                    isStylus(e.getToolType(idx)) && (mode == Mode.IDLE || mode == Mode.NAVIGATE || mode == Mode.IGNORE || activeIsFinger) -> {
                        if (mode == Mode.NAVIGATE) {
                            // The hand landed first and moved the page a little: put it back before writing.
                            if (!navPinched && e.eventTime - navDownTime < UNDO_PAN_MS * 3 && (tx != navStartTx || ty != navStartTy)) {
                                DevLog.add("ink", "hand moved the page before the pen landed: put back")
                                tx = navStartTx; ty = navStartTy; clampViewport(); layerDirty = true; listener?.onViewport()
                            }
                            abandonNavigate()
                        } else if (mode == Mode.IGNORE) mode = Mode.IDLE
                        else if (mode != Mode.IDLE) cancelInput()
                        markStylus()
                        if (selection?.let { selTouches(it, e.getX(idx), e.getY(idx), false) } != true) activateAt(e.getY(idx))
                        beginInput(e, idx, finger = false)
                    }
                    mode == Mode.NAVIGATE -> resetNavAnchor(e, -1)
                    activeIsFinger && mode != Mode.IDLE -> {
                        // A second finger means zoom/pan: abandon the finger stroke.
                        cancelInput()
                        beginNavigate(e, -1)
                    }
                    // stylus is down: ignore extra touches (palm rejection)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == Mode.NAVIGATE) navigate(e) else if (mode != Mode.IGNORE) inputMove(e)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (mode == Mode.NAVIGATE) resetNavAnchor(e, e.actionIndex)
                else if (mode != Mode.IGNORE && e.getPointerId(e.actionIndex) == activePointer) endInput(e)
            }
            MotionEvent.ACTION_UP -> {
                if (mode == Mode.NAVIGATE) endNavigate(e) else if (mode != Mode.IDLE && mode != Mode.IGNORE) endInput(e)
                mode = Mode.IDLE
                directDraw = flinging || scrollAnim != null
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                swipeAnim?.cancel(); overX = 0f; overY = 0f
                cancelInput()
                mode = Mode.IDLE
                directDraw = false
                invalidate()
            }
        }
        return true
    }

    // ---- navigation ----

    private fun centroid(e: MotionEvent, skip: Int): Triple<Float, Float, Float> {
        var sx = 0f; var sy = 0f; var n = 0
        for (i in 0 until e.pointerCount) if (i != skip) { sx += e.getX(i); sy += e.getY(i); n++ }
        if (n == 0) return Triple(0f, 0f, 0f)
        val cx = sx / n; val cy = sy / n
        var span = 0f
        for (i in 0 until e.pointerCount) if (i != skip) span += hypot(e.getX(i) - cx, e.getY(i) - cy)
        return Triple(cx, cy, if (n > 1) span / n else 0f)
    }

    private fun beginNavigate(e: MotionEvent, skip: Int) {
        mode = Mode.NAVIGATE
        directDraw = true
        velocity?.recycle(); velocity = android.view.VelocityTracker.obtain().apply { addMovement(e) }
        navStartTx = tx; navStartTy = ty
        navDownTime = e.eventTime; navDownX = e.x; navDownY = e.y; navMoved = e.pointerCount > 1
        swipeAnim?.cancel(); overX = 0f; overY = 0f
        navPinched = e.pointerCount > 1; navStartScale = scale
        resetNavAnchor(e, skip)
    }

    private fun resetNavAnchor(e: MotionEvent, skip: Int) {
        val (cx, cy, span) = centroid(e, skip)
        navCx = cx; navCy = cy; navSpan = span
        if (e.pointerCount - (if (skip >= 0) 1 else 0) > 1) { navMoved = true; navPinched = true; overX = 0f; overY = 0f }
    }

    private fun navigate(e: MotionEvent) {
        velocity?.addMovement(e)
        val (cx, cy, span) = centroid(e, -1)
        // One finger moves the page only once it has clearly travelled: a resting hand's wobble does nothing,
        // and the page starts following from there, without a jump.
        if (!navMoved && e.pointerCount == 1) {
            if (hypot(e.x - navDownX, e.y - navDownY) <= PAN_SLOP_DP * density) return
            navMoved = true; navCx = cx; navCy = cy
        }
        var newScale = scale
        if (span > 10f && navSpan > 10f) newScale = (scale * span / navSpan).coerceIn(0.25f, 8f)
        val px = (navCx - tx) / scale; val py = (navCy - ty) / scale
        scale = newScale
        tx = cx - px * scale + (if (swipeAxis == 1) overX else 0f)
        ty = cy - py * scale + (if (swipeAxis == 2) overY else 0f)
        navCx = cx; navCy = cy; navSpan = span
        val rawTx = tx; val rawTy = ty
        clampViewport()
        // Only a plain one-finger drag at the page edge builds up a page swipe.
        val canSwipe = !navPinched && e.pointerCount == 1
        overX = if (canSwipe && swipeAxis == 1) rawTx - tx else 0f
        overY = if (canSwipe && swipeAxis == 2) rawTy - ty else 0f
        activateMiddle()
        notifySelection()
        listener?.onViewport()
        invalidate()
    }

    private fun endNavigate(e: MotionEvent) {
        lastPanEnd = e.eventTime; lastPanFromTx = navStartTx; lastPanFromTy = navStartTy; lastPanPage = at
        lastPanSmall = !navPinched && abs(tx - navStartTx) < 60 * density && abs(ty - navStartTy) < 60 * density
        val over = if (swipeAxis == 1) overX else overY
        val dir = if (over < 0) 1 else -1
        val fire = swipeAxis != 0 && !navPinched && abs(over) >= swipeThreshold && swipeLabel(dir) != null
        if (continuous) {
            settleOver(overX, overY)
            if (fire) listener?.onSwipePage(dir)
            else if (over == 0f && navMoved && !navPinched) velocity?.run {
                computeCurrentVelocity(1000, 12_000f * density / 2f)
                startFling(if (PAGE_WIDTH * scale > width - insetLeft - insetRight) xVelocity else 0f, yVelocity)
            }
        } else if (fire) {
            overX = 0f; overY = 0f
            listener?.onSwipePage(dir)
            // The new page slides in from the side the finger was pulling from.
            val inset = (if (swipeAxis == 1) width else height) * 0.35f / 0.55f
            settleOver(if (swipeAxis == 1) -Math.signum(over) * inset * 0.5f else 0f,
                if (swipeAxis == 2) -Math.signum(over) * inset * 0.5f else 0f, 280)
        } else settleOver(overX, overY)
        if (!navMoved && e.eventTime - navDownTime < 250) {
            if (e.eventTime - lastTapTime < 350) { if (continuous) fitKeeping(docY) else fitPage(); lastTapTime = 0 } else {
                lastTapTime = e.eventTime
                val px = toPageX(navDownX); val py = toPageY(navDownY)
                if (tapStopped) Unit   // the tap only stopped the scrolling
                else if (selectObjectAt(px, py)) performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                else if (tapHadSelection) clearSelection()
                // Wait out a double tap (which fits the page) before offering the menu.
                else if (px in 0f..PAGE_WIDTH && py in 0f..page.height) postDelayed(emptyTap, 360)
            }
        }
        markLayerIfMoved()
    }

    /** Ends a finger pan/zoom without its tap or page-swipe effects (a pen came down). */
    private fun abandonNavigate() {
        swipeAnim?.cancel(); overX = 0f; overY = 0f
        directDraw = false
        markLayerIfMoved()
        mode = Mode.IDLE
    }

    /**
     * The cached layer is drawn for one viewport: re-render it only if the page really moved.
     * A tap (or a phantom touch from charger noise) used to re-render the whole page each time.
     */
    private fun markLayerIfMoved() {
        if (tx != navStartTx || ty != navStartTy || scale != navStartScale) layerDirty = true
    }

    // ---- tools ----

    /** Whether (x, y) in view px would grab the selection or its resize handle. */
    private fun selTouches(sel: Selection, x: Float, y: Float, finger: Boolean): Boolean {
        if (sel.shape != null) return handleAt(sel, x, y, finger) >= 0 || onShape(sel, x, y, finger)
        val r = selViewRect(sel)
        return r.contains(x, y) || hypot(x - r.right, y - r.bottom) < 22f * density
    }

    private fun beginInput(e: MotionEvent, index: Int, finger: Boolean) {
        activePointer = e.getPointerId(index)
        activeIsFinger = finger
        moveEnds = null
        val vx = e.getX(index); val vy = e.getY(index)
        val x = toPageX(vx); val y = toPageY(vy)
        startX = x; startY = y; curX = x; curY = y

        val tt = e.getToolType(index)
        val btn = e.buttonState
        val buttonHeld = !finger && (btn and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_SECONDARY)) != 0
        effTool = when {
            tt == MotionEvent.TOOL_TYPE_ERASER -> Tool.ERASER
            buttonHeld && prefs.penButton == PenButtonAction.ERASER -> Tool.ERASER
            buttonHeld && prefs.penButton == PenButtonAction.LASSO -> Tool.LASSO
            else -> tool.tool
        }

        // Interact with an existing selection first.
        selection?.let { sel ->
            // The handles of a shape just drawn are only there for the tool that drew it.
            if (sel.quiet && effTool in setOf(Tool.ERASER, Tool.LASSO, Tool.AI_LASSO)) { clearSelection(); return@let }
            if (sel.shape != null) {
                pulledHandle = handleAt(sel, vx, vy, finger)
                if (pulledHandle >= 0) { mode = Mode.RESHAPE; listener?.onSelectionChanged(null); invalidate(); return }
                if (onShape(sel, vx, vy, finger)) { mode = Mode.MOVE_SEL; return }
                clearSelection()
                return@let
            }
            val r = selViewRect(sel)
            val hr = 22f * density
            if (hypot(vx - r.right, vy - r.bottom) < hr) { mode = Mode.SCALE_SEL; return }
            if (r.contains(vx, vy)) { mode = Mode.MOVE_SEL; return }
            clearSelection()
        }

        when (effTool) {
            Tool.PEN, Tool.HIGHLIGHTER -> {
                mode = Mode.DRAW
                drawKind = if (effTool == Tool.PEN) InkKind.PEN else InkKind.HIGHLIGHTER
                drawColor = if (effTool == Tool.PEN) tool.penColor else tool.hlColor
                drawWidth = if (effTool == Tool.PEN) tool.penWidth else tool.hlWidth
                drawPressure = !finger && effTool == Tool.PEN && tt == MotionEvent.TOOL_TYPE_STYLUS
                pts.clear()
                smX = x; smY = y; smP = pressureOf(e, index, finger)
                pts.add(x, y, smP)
                holdX = vx; holdY = vy
                handler.removeCallbacks(holdRunnable)
                handler.postDelayed(holdRunnable, HOLD_MS)
            }
            Tool.ERASER -> {
                mode = Mode.ERASE
                eraseStrokes = page.strokes.toMutableList()
                eraseTexts = page.texts.toMutableList()
                eraseChanged = false
                lastEX = x; lastEY = y
                eraseAt(x, y)
            }
            Tool.LASSO, Tool.AI_LASSO -> {
                mode = Mode.LASSO
                lassoPts.clear(); lassoPts += x; lassoPts += y
            }
            Tool.SHAPE, Tool.LINE -> mode = Mode.SHAPE
            Tool.TEXT -> mode = Mode.TEXT
            Tool.STICKER -> mode = Mode.STICKER
        }
        invalidate()
    }

    private var moveEnds: Pair<List<Stickers.End>, List<Stickers.End>>? = null
    private val stickerReach get() = (13f * density / scale).coerceIn(5f, 30f)
    private var endsFor: Page? = null
    private var pageEnds: List<Stickers.End> = emptyList()
    /** The connections of the circuit parts on the active page. */
    private fun ends(): List<Stickers.End> { if (endsFor !== page) { endsFor = page; pageEnds = Stickers.ends(page.strokes) }; return pageEnds }
    private fun stickerNow() = Stickers.place(tool, ends(), startX, startY, curX.coerceIn(0f, PAGE_WIDTH), curY.coerceIn(0f, page.height), stickerReach)
    private val endPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF3B6CFF.toInt() }

    private fun pressureOf(e: MotionEvent, index: Int, finger: Boolean, h: Int = -1): Float {
        if (finger) return 0.6f
        val p = if (h >= 0) e.getHistoricalPressure(index, h) else e.getPressure(index)
        return p.coerceIn(0.02f, 1f)
    }

    private fun inputMove(e: MotionEvent) {
        val index = e.findPointerIndex(activePointer)
        if (index < 0) return
        val vx = e.getX(index); val vy = e.getY(index)
        val x = toPageX(vx); val y = toPageY(vy)
        when (mode) {
            Mode.DRAW -> {
                for (h in 0 until e.historySize) {
                    addPoint(toPageX(e.getHistoricalX(index, h)), toPageY(e.getHistoricalY(index, h)), pressureOf(e, index, activeIsFinger, h))
                }
                addPoint(x, y, pressureOf(e, index, activeIsFinger))
                if (hypot(vx - holdX, vy - holdY) > HOLD_SLOP * density) {
                    holdX = vx; holdY = vy
                    handler.removeCallbacks(holdRunnable)
                    handler.postDelayed(holdRunnable, HOLD_MS)
                }
            }
            Mode.SNAPPED -> {
                if (snappedKind == ShapeKind.LINE) {
                    var ex = x; var ey = y
                    val ang = atan2(ey - startY, ex - startX)
                    val snap = (Math.round(ang / (Math.PI / 4)) * (Math.PI / 4)).toFloat()
                    if (abs(ang - snap) < 0.06f) {
                        val d = hypot(ex - startX, ey - startY)
                        ex = startX + cos(snap) * d; ey = startY + sin(snap) * d
                    }
                    snapped = listOf(floatArrayOf(startX, startY, ex, ey))
                }
            }
            Mode.ERASE -> {
                // sample along the path so fast swipes don't skip strokes
                val r = tool.eraserSize / 2f / scale
                val d = hypot(x - lastEX, y - lastEY)
                val steps = max(1, (d / (r * 0.6f)).toInt())
                for (s in 1..steps) eraseAt(lastEX + (x - lastEX) * s / steps, lastEY + (y - lastEY) * s / steps)
                lastEX = x; lastEY = y
            }
            Mode.LASSO -> if (tool.lassoRect) {
                lassoPts.clear()
                for (v in floatArrayOf(startX, startY, x, startY, x, y, startX, y)) lassoPts += v
            } else {
                if (hypot(x - lassoPts[lassoPts.size - 2], y - lassoPts[lassoPts.size - 1]) > 2f / scale) {
                    lassoPts += x; lassoPts += y
                }
            }
            Mode.SHAPE, Mode.TEXT, Mode.STICKER -> { curX = x; curY = y }
            Mode.MOVE_SEL -> {
                selDx = x - startX; selDy = y - startY; dragVx = vx; dragVy = vy
                // Circuit parts click onto the ends of the parts around them.
                if (hypot(selDx, selDy) * scale > 8 * density) {
                    val (mine, others) = moveEnds ?: page.strokes.partition { it.id in selection?.strokeIds.orEmpty() }.let { (a, b) -> Stickers.ends(a) to Stickers.ends(b) }.also { moveEnds = it }
                    if (mine.isNotEmpty() && others.isNotEmpty()) {
                        val (dx, dy, _) = Stickers.snap(mine.map { Stickers.End(it.x + selDx, it.y + selDy, it.ox, it.oy) }, others, stickerReach)
                        selDx += dx; selDy += dy
                    }
                }
                notifySelection(); listener?.onSelectionDrag(vx, vy)
                val inside = vx >= 0 && vx <= width && hypot(selDx, selDy) * scale > 6 * density
                edgeScrollAt(if (inside && selectedCount > 0) vy else null)
            }
            // The handle keeps its distance to the pen; only a real pull changes the shape.
            Mode.RESHAPE -> selection?.shape?.let { sh ->
                if (reshaped != null || hypot(x - startX, y - startY) * scale > 4 * density) {
                    val h = sh.handles
                    reshaped = sh.pulled(pulledHandle, (h[pulledHandle * 2] + x - startX).coerceIn(0f, PAGE_WIDTH), (h[pulledHandle * 2 + 1] + y - startY).coerceIn(0f, page.height))
                }
            }
            Mode.SCALE_SEL -> selection?.let { sel ->
                val b = sel.bounds
                val w0 = max(b.width(), 1f); val h0 = max(b.height(), 1f)
                val sx = (b.width() + (x - startX)) / w0
                val sy = (b.height() + (y - startY)) / h0
                selScale = max(sx, sy).coerceIn(0.1f, 10f)
                notifySelection()
            }
            else -> Unit
        }
        invalidate()
    }

    private fun addPoint(x: Float, y: Float, p: Float) {
        // light low-pass filter for smoother lines, stronger on pressure
        smX += (x - smX) * 0.6f
        smY += (y - smY) * 0.6f
        smP += (p - smP) * 0.35f
        val n = pts.size
        if (n >= 3 && hypot(smX - pts[n - 3], smY - pts[n - 2]) < 0.5f / scale.coerceAtLeast(0.5f)) {
            pts.set(n - 1, max(pts[n - 1], smP)); return
        }
        pts.add(smX, smY, smP)
    }

    private fun onHold() {
        if (mode != Mode.DRAW || pts.points < 4) return
        val xy = FloatArray(pts.points * 2) { i -> pts[(i / 2) * 3 + (i % 2)] }
        if (drawKind == InkKind.HIGHLIGHTER) {
            startX = xy[0]; startY = xy[1]
            snapped = listOf(floatArrayOf(startX, startY, xy[xy.size - 2], xy[xy.size - 1]))
            snappedKind = ShapeKind.LINE
            mode = Mode.SNAPPED
        } else {
            if (!prefs.holdToShape) return
            val res = ShapeRecognizer.recognize(xy) ?: return
            snapped = res.strokes
            snappedKind = res.kind
            if (res.kind == ShapeKind.LINE) {
                val s = res.strokes[0]
                startX = s[0]; startY = s[1]
                snapped = listOf(floatArrayOf(s[0], s[1], s[s.size - 2], s[s.size - 1]))
            }
            mode = Mode.SNAPPED
        }
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    private fun eraseAt(x: Float, y: Float) {
        val strokes = eraseStrokes ?: return
        val texts = eraseTexts ?: return
        val r = tool.eraserSize / 2f / scale
        val locked = page.lockedIds
        if (tool.eraserMode == EraserMode.STROKE) {
            val hit = strokes.filter { it.id !in locked && Geometry.strokeHitsCircle(it, x, y, r) }
            if (hit.isNotEmpty()) {
                val gone = Stickers.whole(strokes, hit.mapTo(HashSet()) { it.id }) - locked
                strokes.removeAll { it.id in gone }; eraseChanged = true
            }
            if (texts.removeAll { t ->
                    t.id !in locked && x >= t.x && x <= t.x + t.width && y >= t.y && y <= t.y + renderer.textHeight(t)
                }) eraseChanged = true
        } else {
            var i = 0
            while (i < strokes.size) {
                val s = strokes[i]
                if (s.id !in locked && Geometry.strokeHitsCircle(s, x, y, r)) {
                    val pieces = Geometry.eraseFromStroke(s, x, y, r)
                    if (pieces != null) {
                        strokes.removeAt(i)
                        strokes.addAll(i, pieces)
                        i += pieces.size
                        eraseChanged = true
                        continue
                    }
                }
                i++
            }
        }
    }

    private fun endInput(e: MotionEvent) {
        handler.removeCallbacks(holdRunnable)
        when (mode) {
            Mode.DRAW -> {
                if (pts.points > 0) {
                    val s = liveStroke().let {
                        if (it.id == "live") it.copy(id = newId()) else it
                    }
                    commit(page.copy(strokes = page.strokes + s))
                }
                pts.clear()
            }
            Mode.SNAPPED -> {
                val newStrokes = snapped.map { shapeStroke(it, drawKind, drawColor, drawWidth) }
                commit(page.copy(strokes = page.strokes + newStrokes))
                snapped = emptyList(); snappedKind = null
                setSelection(newStrokes.map { it.id }.toSet(), emptySet(), quiet = true)
            }
            Mode.ERASE -> {
                if (eraseChanged) commit(page.copy(strokes = eraseStrokes!!.toList(), texts = eraseTexts!!.toList()))
                eraseStrokes = null; eraseTexts = null
            }
            Mode.LASSO -> {
                if (effTool == Tool.AI_LASSO) finishAiLasso() else finishLasso()
                lassoPts.clear()
            }
            Mode.SHAPE -> {
                if (hypot(curX - startX, curY - startY) > 3f) {
                    val s = shapeNow()
                        .map { shapeStroke(it, InkKind.PEN, tool.penColor, tool.penWidth) }
                    commit(page.copy(strokes = page.strokes + s))
                    setSelection(s.map { it.id }.toSet(), emptySet(), quiet = true)
                }
            }
            Mode.STICKER -> {
                val p = stickerNow()
                if (p.strokes.isNotEmpty()) {
                    commit(page.copy(strokes = page.strokes + p.strokes))
                    if (p.joins.isNotEmpty()) performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                }
            }
            Mode.TEXT -> {
                if (hypot(curX - startX, curY - startY) * scale < 12 * density) {
                    // tap: edit the text under the pen, or start a box of default width
                    val locked = page.lockedIds
                    val hit = page.texts.lastOrNull { t ->
                        t.id !in locked && startX >= t.x && startX <= t.x + t.width && startY >= t.y && startY <= t.y + renderer.textHeight(t)
                    }
                    val w = (PAGE_WIDTH - startX - 10f * com.advnotes.app.model.MM).coerceIn(120f, PAGE_WIDTH * 0.45f)
                    listener?.onTextRequest(startX, startY, hit, hit?.width ?: w)
                } else {
                    // drag: the box spans what was dragged out (its width sets where lines wrap)
                    val l = min(startX, curX).coerceAtLeast(0f); val t = min(startY, curY).coerceAtLeast(0f)
                    listener?.onTextRequest(l, t, null, (max(startX, curX) - l).coerceIn(60f, PAGE_WIDTH - l))
                }
            }
            Mode.MOVE_SEL -> {
                edgeScrollAt(null)
                // A finger tap always slides a little; that isn't a move.
                if (activeIsFinger && hypot(selDx, selDy) * scale < 8 * density) {
                    selDx = 0f; selDy = 0f
                    // A tap on the shape just drawn asks for its menu.
                    selection?.takeIf { it.quiet }?.let { setSelection(it.strokeIds, emptySet()) }
                    notifySelection()
                }
                val i = e.findPointerIndex(activePointer).coerceAtLeast(0)
                if (listener?.onSelectionDrop(e.getX(i), e.getY(i)) == true) { selDx = 0f; selDy = 0f; notifySelection() } else dropSelectionOnPage()
            }
            Mode.SCALE_SEL -> applySelectionTransform()
            Mode.RESHAPE -> {
                val new = reshaped; val sel = selection
                reshaped = null; pulledHandle = -1
                if (new != null && sel != null) {
                    val byId = new.strokes.associateBy { it.id }
                    commit(page.copy(strokes = page.strokes.map { byId[it.id] ?: it }))
                }
                if (sel != null) setSelection(sel.strokeIds, emptySet(), quiet = sel.quiet)
            }
            else -> Unit
        }
        mode = Mode.IDLE
        activePointer = -1
        invalidate()
    }

    private fun cancelInput() {
        if (mode == Mode.MOVE_SEL) { edgeScrollAt(null); listener?.onSelectionDragCancel() }
        handler.removeCallbacks(holdRunnable)
        pts.clear(); snapped = emptyList(); lassoPts.clear()
        eraseStrokes = null; eraseTexts = null
        selDx = 0f; selDy = 0f; selScale = 1f
        reshaped = null; pulledHandle = -1
        mode = Mode.IDLE
        activePointer = -1
    }

    private var committing = false

    private fun commit(p: Page) {
        committing = true
        page = p
        committing = false
        listener?.onCommit(p)
    }

    // ------------------------------------------------------------------------------------
    // Audio players
    // ------------------------------------------------------------------------------------

    private fun audioFile(box: com.advnotes.app.model.AudioBox) =
        com.advnotes.app.AdvNotesApp.instance.repo.assetFile(notebookId, box.asset)

    /** Starts or pauses the card [box]; starting a different one stops the current playback. */
    private fun toggleAudio(box: com.advnotes.app.model.AudioBox) {
        if (playingAudioId == box.id) {
            val p = player
            if (p == null) { stopAudio(); return }
            if (audioPaused) { runCatching { p.start() }; audioPaused = false; startAudioTick() }
            else { runCatching { p.pause() }; audioPaused = true; handler.removeCallbacks(audioTick) }
            invalidate()
            return
        }
        val p = ensurePlayer(box) ?: return
        runCatching { p.start() }
        startAudioTick()
        invalidate()
    }

    /** Seeks the card [box] to [fraction] of its length and plays from there. */
    private fun seekAudio(box: com.advnotes.app.model.AudioBox, fraction: Float) {
        val p = ensurePlayer(box) ?: return
        val dur = if (audioDurMs > 0) audioDurMs else box.durationMs
        if (dur > 0) {
            val pos = (dur * fraction.coerceIn(0f, 1f)).toLong()
            runCatching { p.seekTo(pos.toInt()) }
            audioPosMs = pos
        }
        audioPaused = false
        runCatching { p.start() }
        startAudioTick()
        invalidate()
    }

    /** The prepared player for [box], loading it from the notebook's asset folder if needed. */
    private fun ensurePlayer(box: com.advnotes.app.model.AudioBox): android.media.MediaPlayer? {
        if (playingAudioId == box.id) return player
        stopAudio()
        val f = audioFile(box)
        if (!f.exists()) {
            android.widget.Toast.makeText(context, com.advnotes.app.i18n.tr("This recording's file is missing"), android.widget.Toast.LENGTH_SHORT).show()
            return null
        }
        val p = android.media.MediaPlayer()
        val ok = runCatching {
            p.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            p.setDataSource(f.path)
            p.prepare()
        }.isSuccess
        if (!ok) {
            runCatching { p.release() }
            android.widget.Toast.makeText(context, com.advnotes.app.i18n.tr("Cannot play this recording"), android.widget.Toast.LENGTH_SHORT).show()
            return null
        }
        val id = box.id
        p.setOnCompletionListener { handler.post { if (playingAudioId == id) stopAudio() } }
        p.setOnErrorListener { _, _, _ -> handler.post { stopAudio() }; true }
        audioDurMs = if (p.duration > 0) p.duration.toLong() else box.durationMs
        player = p
        playingAudioId = id
        audioPosMs = 0
        audioPaused = false
        return p
    }

    private fun startAudioTick() {
        handler.removeCallbacks(audioTick)
        handler.postDelayed(audioTick, 250)
    }

    /** Stops playback and releases the player. */
    private fun stopAudio() {
        handler.removeCallbacks(audioTick)
        player?.let { runCatching { it.release() } }
        player = null
        playingAudioId = null
        audioPaused = false
        audioPosMs = 0
        audioDurMs = 0
        invalidate()
    }

    // ------------------------------------------------------------------------------------
    // Selection
    // ------------------------------------------------------------------------------------

    private fun finishAiLasso() {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in lassoPts.indices step 2) { l = min(l, lassoPts[i]); r = max(r, lassoPts[i]); t = min(t, lassoPts[i + 1]); b = max(b, lassoPts[i + 1]) }
        // A tap or a tiny slip is not a loop; don't send it anywhere.
        if (lassoPts.size < 6 || max(r - l, b - t) * scale < 14 * density) return
        listener?.onAiLasso(page, lassoPts.toFloatArray())
    }

    private fun finishLasso() {
        val locked = page.lockedIds
        // A tap (no real loop drawn) selects the text box or picture under the pen — big boxes are hard to circle.
        var l0 = Float.MAX_VALUE; var t0 = Float.MAX_VALUE; var r0 = -Float.MAX_VALUE; var b0 = -Float.MAX_VALUE
        for (i in lassoPts.indices step 2) { l0 = min(l0, lassoPts[i]); r0 = max(r0, lassoPts[i]); t0 = min(t0, lassoPts[i + 1]); b0 = max(b0, lassoPts[i + 1]) }
        if (lassoPts.size >= 2 && max(r0 - l0, b0 - t0) * scale < 14 * density) {
            val px = lassoPts[0]; val py = lassoPts[1]
            val text = page.texts.lastOrNull { t -> t.id !in locked && px >= t.x && px <= t.x + t.width && py >= t.y && py <= t.y + renderer.textHeight(t) }
            val image = if (text == null) page.images.lastOrNull { im -> im.id !in locked && px >= im.x && px <= im.x + im.w && py >= im.y && py <= im.y + im.h } else null
            val audio = if (text == null && image == null) page.audios.lastOrNull { ab -> ab.id !in locked && px >= ab.x && px <= ab.x + ab.w && py >= ab.y && py <= ab.y + ab.h } else null
            if (text != null || image != null || audio != null)
                setSelection(emptySet(), setOfNotNull(text?.id), setOfNotNull(image?.id), setOfNotNull(audio?.id))
            return
        }
        if (lassoPts.size < 6) return
        loopArea = RectF(l0.coerceAtLeast(0f), t0.coerceAtLeast(0f), r0.coerceAtMost(PAGE_WIDTH), b0.coerceAtMost(page.height))
        val poly = lassoPts.toFloatArray()
        val strokes = page.strokes.filter { it.id !in locked && Geometry.strokeInPolygon(it, poly) }
        // a text box counts when the loop takes in where it starts, its first line or its middle
        val texts = page.texts.filter { t ->
            val h = renderer.textHeight(t); val line = min(h, t.size * 1.3f)
            t.id !in locked && (Geometry.pointInPolygon(t.x + t.width / 2, t.y + h / 2, poly) ||
                Geometry.pointInPolygon(t.x + min(t.width, 60f) / 2, t.y + line / 2, poly) ||
                Geometry.pointInPolygon(t.x + t.width / 2, t.y + line / 2, poly))
        }
        val images = page.images.filter { im -> im.id !in locked && Geometry.pointInPolygon(im.x + im.w / 2, im.y + im.h / 2, poly) }
        val audios = page.audios.filter { ab -> ab.id !in locked && Geometry.pointInPolygon(ab.x + ab.w / 2, ab.y + ab.h / 2, poly) }
        if (strokes.isEmpty() && texts.isEmpty() && images.isEmpty() && audios.isEmpty()) {
            // On an imported page, circling printed content selects that region (for Solve / To text).
            if (page.background != null) {
                var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
                for (i in poly.indices step 2) {
                    l = min(l, poly[i]); r = max(r, poly[i]); t = min(t, poly[i + 1]); b = max(b, poly[i + 1])
                }
                if (r - l > 10f && b - t > 10f) {
                    selection = Selection(emptySet(), emptySet(), RectF(l, t, r, b))
                    selDx = 0f; selDy = 0f; selScale = 1f
                    notifySelection(); invalidate()
                }
            }
            return
        }
        setSelection(strokes.map { it.id }.toSet(), texts.map { it.id }.toSet(), images.map { it.id }.toSet(), audios.map { it.id }.toSet())
    }

    /** The rectangle around the given items of page [p], or null when none of them is on it. */
    private fun boundsOf(p: Page, strokeIds: Set<String>, textIds: Set<String>, imageIds: Set<String>, audioIds: Set<String>): RectF? {
        val b = RectF()
        var first = true
        val tmp = RectF()
        for (s in p.strokes) if (s.id in strokeIds) {
            Geometry.bounds(s, tmp); if (first) { b.set(tmp); first = false } else b.union(tmp)
        }
        for (t in p.texts) if (t.id in textIds) {
            tmp.set(t.x, t.y, t.x + t.width, t.y + renderer.textHeight(t))
            if (first) { b.set(tmp); first = false } else b.union(tmp)
        }
        for (im in p.images) if (im.id in imageIds) {
            tmp.set(im.x, im.y, im.x + im.w, im.y + im.h)
            if (first) { b.set(tmp); first = false } else b.union(tmp)
        }
        for (ab in p.audios) if (ab.id in audioIds) {
            tmp.set(ab.x, ab.y, ab.x + ab.w, ab.y + ab.h)
            if (first) { b.set(tmp); first = false } else b.union(tmp)
        }
        return if (first) null else b
    }

    private fun setSelection(picked: Set<String>, textIds: Set<String>, imageIds: Set<String> = emptySet(), audioIds: Set<String> = emptySet(), quiet: Boolean = false) {
        val strokeIds = Stickers.whole(page.strokes, picked)
        val b = boundsOf(page, strokeIds, textIds, imageIds, audioIds)
        if (b == null) { clearSelection(); return }
        b.inset(-6f, -6f)
        val shape = if (textIds.isEmpty() && imageIds.isEmpty() && audioIds.isEmpty()) ShapeEdit.of(page, strokeIds) else null
        if (quiet && shape == null) { clearSelection(); return }   // axes and charts have no handles
        selection = Selection(strokeIds, textIds, b, imageIds, audioIds, shape, quiet)
        selDx = 0f; selDy = 0f; selScale = 1f
        layerDirty = true
        notifySelection()
        invalidate()
    }

    private fun applySelectionTransform() {
        val sel = selection ?: return
        if (selDx == 0f && selDy == 0f && selScale == 1f) return
        if (sel.ids.isEmpty()) { selDx = 0f; selDy = 0f; selScale = 1f; return } // region selections don't move
        val ox = sel.bounds.left; val oy = sel.bounds.top
        val sc = selScale; val dx = selDx; val dy = selDy
        val strokes = page.strokes.map { s ->
            if (s.id in sel.strokeIds) (if (sc != 1f) s.scaled(sc, sc, ox, oy) else s).translated(dx, dy) else s
        }
        val texts = page.texts.map { t ->
            if (t.id in sel.textIds) {
                val nx = ox + (t.x - ox) * sc + dx
                val ny = oy + (t.y - oy) * sc + dy
                t.copy(x = nx, y = ny, width = t.width * sc, size = t.size * sc)
            } else t
        }
        val images = page.images.map { im ->
            if (im.id in sel.imageIds) im.copy(x = ox + (im.x - ox) * sc + dx, y = oy + (im.y - oy) * sc + dy, w = im.w * sc, h = im.h * sc) else im
        }
        val audios = page.audios.map { ab ->
            if (ab.id in sel.audioIds) ab.copy(x = ox + (ab.x - ox) * sc + dx, y = oy + (ab.y - oy) * sc + dy, w = ab.w * sc, h = ab.h * sc) else ab
        }
        selDx = 0f; selDy = 0f; selScale = 1f
        commit(page.copy(strokes = strokes, texts = texts, images = images, audios = audios))
        setSelection(sel.strokeIds, sel.textIds, sel.imageIds, sel.audioIds)
    }

    // ---- locking things in place ----

    /** Padlocks by lock: worked out again only when the page changes. */
    private val lockBounds = HashMap<String, Pair<Page, RectF?>>()
    private fun lockRect(p: Page, l: com.advnotes.app.model.Lock): RectF? {
        lockBounds[l.id]?.let { if (it.first === p) return it.second }
        val ids = l.items.toSet()
        return boundsOf(p, ids, ids, ids, ids).also { if (lockBounds.size > 200) lockBounds.clear(); lockBounds[l.id] = p to it }
    }
    private val padlockSize get() = (24f * scale).coerceIn(7f * density, 13f * density)
    /** Middle of a padlock in view px: on the top right corner, but never off the page. */
    private fun padlockAt(r: RectF, dy: Float): android.graphics.PointF {
        val s = padlockSize
        return android.graphics.PointF(min(toViewX(r.right), toViewX(PAGE_WIDTH) - s - density), max(toViewY(r.top + dy), toViewY(dy) + s + density))
    }

    /** Locks what is selected: nothing selects, moves or erases it until its padlock is tapped. */
    fun lockSelection() {
        val ids = selection?.ids?.takeIf { it.isNotEmpty() } ?: return
        clearSelection()
        commit(page.copy(locked = page.locked.map { l -> l.copy(items = l.items - ids) }.filter { it.items.isNotEmpty() } + com.advnotes.app.model.Lock(items = ids.toList())))
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        invalidate()
    }

    private fun unlock(l: com.advnotes.app.model.Lock) {
        commit(page.copy(locked = page.locked.filter { it.id != l.id }))
        val ids = l.items.toSet()
        loopArea = null
        setSelection(page.strokes.map { it.id }.toSet() intersect ids, page.texts.map { it.id }.toSet() intersect ids,
            page.images.map { it.id }.toSet() intersect ids, page.audios.map { it.id }.toSet() intersect ids)
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
    }

    /** What tapping (x, y) on a padlock does, if there is one: the open one locks the selection, a closed one unlocks. */
    private fun padlockAction(x: Float, y: Float, finger: Boolean): (() -> Unit)? {
        val reach = padlockSize + (if (finger) 9f else 3f) * density
        selection?.takeIf { it.ids.isNotEmpty() && it.shape == null && mode == Mode.IDLE }?.let { sel ->
            val c = padlockAt(sel.bounds, 0f)
            if (hypot(x - c.x, y - c.y) < reach) return ::lockSelection
        }
        val l = page.locked.firstOrNull { l -> lockRect(page, l)?.let { r -> padlockAt(r, 0f).let { hypot(x - it.x, y - it.y) < reach } } == true } ?: return null
        return { unlock(l) }
    }
    /** Middle of the first padlock on the active page in view px, for tests. */
    val padlock: android.graphics.PointF? get() = (selection?.takeIf { it.ids.isNotEmpty() }?.bounds ?: page.locked.firstNotNullOfOrNull { lockRect(page, it) })?.let { padlockAt(it, 0f) }

    private var padlockTap: (() -> Unit)? = null
    private val lockFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF2FFFFFF.toInt(); setShadowLayer(3f, 0f, 1f, 0x40000000) }
    private val lockLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val lockBody = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun drawPadlock(c: Canvas, at: android.graphics.PointF, open: Boolean) {
        val s = padlockSize
        c.drawCircle(at.x, at.y, s, lockFill)
        val ink = if (open) 0xFF3B6CFF.toInt() else 0xFF59636F.toInt()
        lockLine.color = ink; lockBody.color = ink; lockLine.strokeWidth = s * 0.15f
        c.drawRoundRect(at.x - s * 0.40f, at.y - s * 0.06f, at.x + s * 0.40f, at.y + s * 0.52f, s * 0.13f, s * 0.13f, lockBody)
        // The shackle; on an open lock it is swung up and free on one side.
        val top = at.y - s * 0.56f; val w = s * 0.24f
        val p = Path().apply {
            moveTo(at.x - w, at.y - s * 0.04f); lineTo(at.x - w, top + w)
            arcTo(RectF(at.x - w, top, at.x + w, top + 2 * w), 180f, if (open) 150f else 180f)
            if (!open) lineTo(at.x + w, at.y - s * 0.04f)
        }
        c.drawPath(p, lockLine)
    }

    private fun drawPadlocks(c: Canvas) {
        if (!continuous || strip.isEmpty()) page.locked.forEach { l -> lockRect(page, l)?.let { drawPadlock(c, padlockAt(it, 0f), false) } }
        else for (i in strip.indices) {
            val p = sheet(i); if (p.locked.isEmpty()) continue
            val dy = rel(i)
            if (toViewY(dy + p.height) < 0 || toViewY(dy) > height) continue
            p.locked.forEach { l -> lockRect(p, l)?.let { drawPadlock(c, padlockAt(it, dy), false) } }
        }
        selection?.takeIf { it.ids.isNotEmpty() && it.shape == null && mode == Mode.IDLE }?.let { drawPadlock(c, padlockAt(it.bounds, 0f), true) }
    }

    fun hasSelection() = selection != null

    fun clearSelection() {
        if (selection == null) return
        selection = null
        selDx = 0f; selDy = 0f; selScale = 1f
        layerDirty = true
        listener?.onSelectionChanged(null)
        invalidate()
    }

    fun deleteSelection() {
        val sel = selection ?: return
        selection = null
        commit(page.copy(strokes = page.strokes.filter { it.id !in sel.strokeIds }, texts = page.texts.filter { it.id !in sel.textIds },
            images = page.images.filter { it.id !in sel.imageIds }, audios = page.audios.filter { it.id !in sel.audioIds }))
        listener?.onSelectionChanged(null)
    }

    /** What is selected, for copy/cut and moving to another page. */
    fun selectionClip(): com.advnotes.app.editor.Clip? {
        val sel = selection ?: return null
        return com.advnotes.app.editor.Clip(
            page.strokes.filter { it.id in sel.strokeIds }, page.texts.filter { it.id in sel.textIds },
            page.images.filter { it.id in sel.imageIds }, notebookId, page.id,
            page.audios.filter { it.id in sel.audioIds },
        ).takeIf { !it.isEmpty }
    }

    /** Whether the circled part of an imported page can be taken as a picture (its print isn't an item). */
    val canTakePicture: Boolean get() = selection != null && page.background != null && (loopArea?.let { it.width() > 10f && it.height() > 10f } == true)

    /** On an imported page a drag or copy means the question itself, unless only a placed item was picked. */
    val takesPicture: Boolean get() = canTakePicture && selection!!.let { it.ids.isEmpty() || it.strokeIds.isNotEmpty() }

    /** The circled part of the page as a picture, and where it was. */
    fun areaPicture(): Pair<Bitmap, RectF>? {
        val a = (if (selection?.ids?.isEmpty() == true) selection?.bounds else loopArea)?.let { RectF(it) } ?: return null
        return regionBitmap(a, 2000)?.let { it to a }
    }

    /** Where the pen took hold of the selection, on the page. */
    val grabX: Float get() = startX
    val grabY: Float get() = startY
    val selectedCount: Int get() = selection?.ids?.size ?: 0

    /** Where (x, y) in view px is on the active page. */
    fun viewToPage(x: Float, y: Float) = android.graphics.PointF(toPageX(x), toPageY(y))

    /** Items pasted onto a page arrive here to be selected once that page is shown. */
    var pendingSelect: Set<String>? = null

    fun duplicateSelection() {
        val sel = selection ?: return
        val off = 24f
        val ns = Stickers.fresh(page.strokes.filter { it.id in sel.strokeIds }.map { it.translated(off, off) })
        val nt = page.texts.filter { it.id in sel.textIds }.map { it.translated(off, off).copy(id = newId()) }
        val ni = page.images.filter { it.id in sel.imageIds }.map { it.translated(off, off).copy(id = newId()) }
        val na = page.audios.filter { it.id in sel.audioIds }.map { it.translated(off, off).copy(id = newId()) }
        commit(page.copy(strokes = page.strokes + ns, texts = page.texts + nt, images = page.images + ni, audios = page.audios + na))
        setSelection(ns.map { it.id }.toSet(), nt.map { it.id }.toSet(), ni.map { it.id }.toSet(), na.map { it.id }.toSet())
    }

    /** Only ink is selected, so it can be turned or kept as a sticker. */
    val onlyInk: Boolean get() = selection?.let { it.strokeIds.isNotEmpty() && it.textIds.isEmpty() && it.imageIds.isEmpty() && it.audioIds.isEmpty() } == true

    /** Turns the selected ink a quarter to the right. */
    fun turnSelection() {
        val sel = selection?.takeIf { onlyInk } ?: return
        val mine = page.strokes.filter { it.id in sel.strokeIds }
        val (cx, cy) = Stickers.middle(mine)
        var turned = Stickers.rotated(mine, 1, cx, cy)
        // Never off the page.
        val b = RectF(); turned.forEachIndexed { i, s -> val r = Geometry.bounds(s); if (i == 0) b.set(r) else b.union(r) }
        val dx = if (b.left < 0) -b.left else if (b.right > PAGE_WIDTH) max(PAGE_WIDTH - b.right, -b.left) else 0f
        val dy = if (b.top < 0) -b.top else if (b.bottom > page.height) max(page.height - b.bottom, -b.top) else 0f
        if (dx != 0f || dy != 0f) turned = turned.map { it.translated(dx, dy) }
        val byId = turned.associateBy { it.id }
        commit(page.copy(strokes = page.strokes.map { byId[it.id] ?: it }))
        setSelection(sel.strokeIds, emptySet())
    }

    fun recolorSelection(color: Int) {
        val sel = selection ?: return
        val strokes = page.strokes.map { s ->
            if (s.id in sel.strokeIds) {
                if (s.kind == InkKind.HIGHLIGHTER) s.copy(color = (color and 0x00FFFFFF) or (s.color and 0xFF000000.toInt()))
                else s.copy(color = color)
            } else s
        }
        val texts = page.texts.map { if (it.id in sel.textIds) it.copy(color = color) else it }
        commit(page.copy(strokes = strokes, texts = texts))
        layerDirty = true
        invalidate()
    }

    fun selectionBoundsPage(): RectF? = selection?.bounds?.let { RectF(it) }

    /** Renders just the selected content onto a plain background, for the AI solver. */
    fun selectionBitmap(maxSide: Int = 1280): Bitmap? {
        val sel = selection ?: return null
        val b = RectF(sel.bounds).apply { inset(-16f, -16f) }
        val s = min(maxSide / max(b.width(), b.height()), 4f)
        val w = (b.width() * s).roundToInt().coerceAtLeast(1)
        val h = (b.height() * s).roundToInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(paperColor.argb)
        c.scale(s, s)
        c.translate(-b.left, -b.top)
        // A region selection (no ink) sends everything in the area; otherwise only the selected ink,
        // on top of the imported page background if there is one.
        val excluded = if (sel.ids.isEmpty()) emptySet() else
            page.strokes.filter { it.id !in sel.strokeIds }.map { it.id }.toSet() + page.texts.filter { it.id !in sel.textIds }.map { it.id } +
                page.images.filter { it.id !in sel.imageIds }.map { it.id } + page.audios.filter { it.id !in sel.audioIds }.map { it.id }
        val bg = page.background?.let { Backgrounds.renderNow(notebookId, it) }
        renderer.drawPage(c, page, paperStyle, paperColor, excluded, drawPaper = false, background = bg, images = nowImages)
        return bmp
    }

    /** The part of the page currently on screen, in page units. */
    fun visiblePageRect(): RectF = RectF(
        toPageX(0f).coerceIn(0f, PAGE_WIDTH), toPageY(0f).coerceIn(0f, page.height),
        toPageX(width.toFloat()).coerceIn(0f, PAGE_WIDTH), toPageY(height.toFloat()).coerceIn(0f, page.height),
    )

    /** Renders a region of the page (paper, background, ink) to a bitmap. */
    fun regionBitmap(region: RectF, maxSide: Int = 1600): Bitmap? {
        if (region.width() < 1f || region.height() < 1f) return null
        val s = min(maxSide / max(region.width(), region.height()), 4f)
        val bmp = Bitmap.createBitmap((region.width() * s).roundToInt().coerceAtLeast(1), (region.height() * s).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(s, s)
        c.translate(-region.left, -region.top)
        val bg = page.background?.let { Backgrounds.renderNow(notebookId, it) }
        renderer.drawPage(c, page, paperStyle, paperColor, background = bg, images = nowImages)
        return bmp
    }

    /** Selected pen/highlighter strokes in drawing order (for handwriting recognition). */
    fun selectedImages(): List<com.advnotes.app.model.ImageBox> {
        val sel = selection ?: return emptyList()
        return page.images.filter { it.id in sel.imageIds }
    }

    fun selectedTexts(): List<TextBox> {
        val sel = selection ?: return emptyList()
        return page.texts.filter { it.id in sel.textIds }
    }

    fun scrollToBottom() {
        ty = -1e6f
        clampViewport(); afterViewportChange()
    }

    fun selectedStrokes(): List<Stroke> {
        val sel = selection ?: return emptyList()
        return page.strokes.filter { it.id in sel.strokeIds }
    }

    /** Replaces the selected ink with a text box (used by handwriting → text). */
    fun replaceSelectionWithText(text: String, size: Float) {
        val sel = selection ?: return
        val b = sel.bounds
        val tb = TextBox(x = b.left, y = b.top, width = max(b.width(), 200f), text = text, size = size, color = 0xFF1A1A1A.toInt())
        selection = null
        commit(page.copy(strokes = page.strokes.filter { it.id !in sel.strokeIds }, texts = page.texts.filter { it.id !in sel.textIds } + tb))
        listener?.onSelectionChanged(null)
    }

    private fun notifySelection() {
        val sel = selection ?: return
        if (sel.quiet) return
        val r = selViewRect(sel)
        listener?.onSelectionChanged(SelectionInfo(r.left, r.top, r.right, r.bottom, sel.strokeIds.size + sel.textIds.size + sel.imageIds.size + sel.audioIds.size))
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        // Leaving the app pauses playback; the card keeps its position.
        if (visibility != VISIBLE && playingAudioId != null && !audioPaused) {
            runCatching { player?.pause() }
            audioPaused = true
            handler.removeCallbacks(audioTick)
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacks(holdRunnable)
        stopAudio()
    }

    companion object {
        /** After the pen was last seen, a finger or palm is taken as the writing hand for this long. */
        const val PEN_GUARD_MS = 800L
        /** Hovering counts as near only while hover events keep coming. */
        const val PEN_HOVER_MS = 3000L
        /** A pen landing this soon after a small finger pan undoes it. */
        const val UNDO_PAN_MS = 600L
        /** How far one finger must travel before the page follows. */
        const val PAN_SLOP_DP = 12f
        /** Contact wider than this is a palm. */
        const val PALM_DP = 45f
        private const val HOLD_MS = 550L
        private const val HOLD_SLOP = 5f
    }
}
