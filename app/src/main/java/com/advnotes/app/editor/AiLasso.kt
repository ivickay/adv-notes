package com.advnotes.app.editor

import com.advnotes.app.model.source
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.ai.ChatMessage
import com.advnotes.app.ai.DevLog
import com.advnotes.app.ai.VisionRequest
import com.advnotes.app.ink.Backgrounds
import com.advnotes.app.ink.Geometry
import com.advnotes.app.ink.StrokeRenderer
import com.advnotes.app.model.MM
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.PAGE_WIDTH
import com.advnotes.app.model.Page
import com.advnotes.app.model.PaperColor
import com.advnotes.app.model.PaperStyle
import com.advnotes.app.model.Stroke
import com.advnotes.app.model.TextBox
import com.advnotes.app.model.newId
import com.advnotes.app.ui.replyLanguageRule
import java.io.ByteArrayOutputStream
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The AI lasso: circle something and the AI answers on the page, with no menu in between.
 * A question alone gets a worked solution underneath, wrong working gets a red circle round the
 * mistake (and nothing else), right working gets a gold star.
 */
object AiLasso {
    /** Marks are ordinary strokes (they save, undo and erase); the id prefix lets a re-check replace them. */
    const val MARK_PREFIX = "aimark-"
    const val RED = 0xFFE03131.toInt()

    private const val LEFT = 56    // image margin with the line numbers
    private const val TOP = 34     // image margin with the x ruler
    private const val MAX_SIDE = 1400

    /** Solutions are placed pictures; the prefix keeps them out of what is sent the next time. */
    const val SOLUTION_PREFIX = "aisol-"

    /**
     * The AI's own words behind each solution drawn this session, by its picture's id, for "Copy AI reply".
     * Memory only: gone when the app closes, so nothing builds up on the tablet or in backups.
     */
    private val replies = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 30
    }
    /** The last reply as it came, so one that can't be read can be copied for a look (memory only). */
    @Volatile var lastReply: String? = null
    @Synchronized fun remember(imageId: String, reply: String) { replies[imageId] = reply }
    @Synchronized fun replyFor(imageId: String): String? = replies[imageId]

    fun isMark(s: Stroke) = s.id.startsWith(MARK_PREFIX)

    // ---- what was circled --------------------------------------------------------------------

    class Content(
        val poly: FloatArray,
        val strokes: List<Stroke>,
        val texts: List<TextBox>,
        /** Earlier AI marks inside the loop: left out of the picture and replaced by the new answer. */
        val oldMarks: Set<String>,
        /** Lines of circled handwriting, top to bottom. */
        val lines: List<MathCheck.Line>,
        /** The loop together with everything caught in it, in page units. */
        val region: RectF,
    )

    private fun polyBounds(poly: FloatArray) = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE).apply {
        for (i in poly.indices step 2) {
            left = min(left, poly[i]); right = max(right, poly[i]); top = min(top, poly[i + 1]); bottom = max(bottom, poly[i + 1])
        }
    }

    /** What the loop [poly] (x, y pairs in page units) takes in, or null when it holds nothing. */
    fun content(page: Page, poly: FloatArray, textHeight: (TextBox) -> Float): Content? {
        val loop = polyBounds(poly)
        val inLoop = page.strokes.filter { Geometry.strokeInPolygon(it, poly) }
        val marks = inLoop.filter { isMark(it) }.map { it.id }.toSet()
        val strokes = inLoop.filter { !isMark(it) }
        val texts = page.texts.filter { t ->
            val h = textHeight(t); val line = min(h, t.size * 1.3f)
            Geometry.pointInPolygon(t.x + t.width / 2, t.y + h / 2, poly) ||
                Geometry.pointInPolygon(t.x + min(t.width, 60f) / 2, t.y + line / 2, poly) ||
                Geometry.pointInPolygon(t.x + t.width / 2, t.y + line / 2, poly)
        }
        val picture = page.background != null ||
            page.images.any { !it.id.startsWith(SOLUTION_PREFIX) && RectF.intersects(loop, RectF(it.x, it.y, it.x + it.w, it.y + it.h)) }
        if (strokes.isEmpty() && texts.isEmpty() && !picture) return null
        // Printed pages and pictures are circled by area; for ink alone the ink itself sets the region.
        val region = RectF()
        var first = true
        fun add(r: RectF) { if (first) { region.set(r); first = false } else region.union(r) }
        if (picture) add(loop)
        strokes.forEach { add(Geometry.bounds(it)) }
        texts.forEach { add(RectF(it.x, it.y, it.x + it.width, it.y + textHeight(it))) }
        region.left = region.left.coerceIn(0f, PAGE_WIDTH); region.right = region.right.coerceIn(0f, PAGE_WIDTH)
        region.top = region.top.coerceIn(0f, page.height); region.bottom = region.bottom.coerceIn(0f, page.height)
        if (region.width() < 2f || region.height() < 2f) return null
        return Content(poly, strokes, texts, marks, MathCheck.lines(page.copy(strokes = strokes)), region)
    }

    // ---- the picture the AI sees -------------------------------------------------------------

    /** Maps x in the picture back to the page. */
    class Frame(val originX: Float, val originY: Float, val scale: Float, val width: Int, val height: Int) {
        fun pageX(px: Float) = originX + (px - LEFT) / scale
        fun imageX(x: Float) = (x - originX) * scale + LEFT
        fun imageY(y: Float) = (y - originY) * scale + TOP
    }

    fun frame(c: Content): Frame {
        val pad = 12f
        val w = c.region.width() + 2 * pad; val h = c.region.height() + 2 * pad
        val s = min((MAX_SIDE - LEFT) / w, (MAX_SIDE - TOP) / h).coerceAtMost(2.5f)
        return Frame(c.region.left - pad, c.region.top - pad, s, (w * s).toInt() + LEFT, (h * s).toInt() + TOP)
    }

    /** Only what was circled, on white, with line numbers on the left and an x ruler on top. Call off the main thread. */
    private fun picture(nb: Notebook, page: Page, c: Content, f: Frame): ByteArray {
        val bmp = Bitmap.createBitmap(max(f.width, LEFT + 60), max(f.height, TOP + 40), Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawColor(Color.WHITE)
        val r = StrokeRenderer(1f)
        val paper = if (nb.paperColor.dark) PaperColor.SLATE else PaperColor.WHITE
        cv.save()
        cv.clipRect(LEFT, TOP, bmp.width, bmp.height)
        if (paper.dark) cv.drawColor(paper.argb)   // light ink would vanish on white
        cv.translate(f.imageX(0f), f.imageY(0f))
        cv.scale(f.scale, f.scale)
        cv.save()
        cv.clipPath(Path().apply {
            moveTo(c.poly[0], c.poly[1])
            for (i in 2 until c.poly.size step 2) lineTo(c.poly[i], c.poly[i + 1])
            close()
        })
        r.drawPage(cv, Page(height = page.height, images = page.images.filter { !it.id.startsWith(SOLUTION_PREFIX) }), PaperStyle.PLAIN, paper, drawPaper = false,
            background = page.background?.let { Backgrounds.renderNow(nb.id, it) },
            images = { Backgrounds.renderNow(nb.id, it.source) })
        cv.restore()
        r.drawPage(cv, Page(height = page.height, strokes = c.strokes, texts = c.texts), PaperStyle.PLAIN, paper, drawPaper = false)
        cv.restore()
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1C7ED6.toInt(); textSize = 18f; strokeWidth = 2f }
        for (x in 100 until bmp.width step 100) {
            cv.drawLine(x.toFloat(), TOP - 8f, x.toFloat(), TOP.toFloat(), p)
            cv.drawText("$x", x - 15f, TOP - 13f, p)
        }
        p.textSize = 26f; p.isFakeBoldText = true
        c.lines.forEachIndexed { i, l -> cv.drawText("${i + 1}", 8f, f.imageY(l.bounds.centerY()) + 9f, p) }
        return ByteArrayOutputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it); bmp.recycle(); it.toByteArray() }
    }

    // ---- what the AI decides -----------------------------------------------------------------

    sealed interface Verdict {
        /** [raw]: the whole reply, kept (in memory only) so it can be copied from the solution. */
        data class Solve(val text: String) : Verdict { var raw: String = text }
        /** The mistake: lines [from]..[to] (1-based) and x range [x0]..[x1] in picture pixels (null = whole line). */
        data class Mistake(val from: Int, val to: Int, val x0: Float?, val x1: Float?) : Verdict
        data object Tick : Verdict
        data object None : Verdict
    }

    private const val RULES = """You are the AI lasso in a student's handwriting notebook. The student circles part of a page and you respond directly on the page. There is no chat and nobody reads anything except what is placed on the page.

The image shows only what was circled: handwriting and/or printed text. The app adds two guides in blue: line numbers on the left (one per line of handwriting) and an x ruler in pixels along the top. They are not part of the student's work.

First work the problem out yourself, carefully. Then choose exactly one action:

SOLVE - there is a question and the student has not attempted it. Copied-out question text, given values, diagrams, labels and remarks like "stuck" are not an attempt.
MISTAKE - there is working and something in it is wrong. Choose the first step that goes wrong, not later steps that only carry the error forward.
TICK - there is working and everything written so far is right, even if it is unfinished or uses a different valid method.
NOTHING - there is no question or working to respond to, or it cannot be read with confidence.

Never mark something wrong only because of handwriting, layout or a missing unit, unless the student's instructions below say so. If a symbol is ambiguous, give the student the reading that fits their working. Before choosing MISTAKE, check that the step really is wrong.

End your reply with the answer in exactly one of these forms, and write nothing after it:

ACTION: SOLVE
<the solution>

ACTION: MISTAKE lines=<n> x=<left>-<right>

ACTION: TICK

ACTION: NOTHING

For MISTAKE, give the numbered line (or a range such as lines=3-4 when one expression spans lines) and the pixel range on the x ruler that tightly covers only the wrong part. The app draws a red circle there. The student must find the correction alone, so never state the answer, a hint or an explanation.

For SOLVE, the app draws your solution under the question as a handwritten page: handwriting font, black for maths, red for reasoning. Work like a good teacher writing an exam solution by hand:
- Solve the circled question itself, every part of it. Only if the student has written something like "stuck" or "similar" beside it, write a worked example of a similar question with different numbers instead, testing the same idea, with its question text first in <div class="q">.
- The circled question is already on the page just above, so do not repeat it.
- Start from the general formula, then substitute the numbers on the same line, chaining = signs. One step per line. Strike through terms that cancel.
- Short red notes say why a step is done. Box the results that answer the question. End with one red sentence on what the result means physically or in practice.
- Round numbers exactly as the student's instructions say, in every step and in the final answer.
- If a question asks for a sketch, circuit, graph, phasor or timing diagram, draw it. Draw one too where it makes the method clearer.

Write the solution as a plain HTML fragment using only these (no Markdown, LaTeX, CSS, code fences, scripts or colours of your own):
<p>one line</p>  <h3>red step heading</h3>  <u>part title</u>  <span class="r">red note</span>  <p class="r">red line</p>
<span class="f"><span>top</span><span>bottom</span></span> a stacked fraction (always use it instead of a slash)
<span class="s">3x + 1</span> a square root (the sign is drawn for you)  <span class="b">12.5000 V</span> a boxed result
<span class="l">lim<span>s → 0</span></span> a limit, with its condition underneath  <span class="o">Q</span> an overbar  <s>cancelled</s>  <sub> <sup>  <table><tr><td>  <ul><li>
Greek letters and symbols such as × ÷ ± ≈ ≤ ≥ ≠ π θ Ω ∞ ∫ Σ Δ → ∠ ∴ are typed directly. Write < and & in text as &lt; and &amp;.
Diagrams are inline <svg viewBox="0 0 640 300"> with line, polyline, path, rect, circle and text. Lines are black and 2.5 wide by default; put red parts in <g class="r"> with stroke="currentColor", or fill="currentColor" for dots and arrowheads. Text is font-size 22 to 26. Plan the coordinates so that no label touches a line or another label: a character is about half the font size wide. Write every label in full, and draw the bar over an inverted signal as a short line above the letter. Write a subscript in a label as a smaller <tspan dy="5" font-size="16"> (and a superscript with dy="-8"), never with an underscore or a caret."""

    fun system(instructions: String): String = buildString {
        append(RULES)
        if (instructions.isNotBlank()) {
            append("\n\nThe student's own instructions follow. Use them for the subject, level, method, notation, the style of solutions and how strict to be. ")
            append("They do not change the four actions, the reply format or the rule that MISTAKE reveals nothing. ")
            append("Where they ask for a drawn page, SOLVE is that page. Where they ask for the wrong line to be written out and circled, or for a line saying the work is correct, MISTAKE and TICK do that on the student's own writing.\n\n<student_instructions>\n")
            append(instructions.trim()).append("\n</student_instructions>")
        }
        append(replyLanguageRule(solver = true))
    }

    private val ACTION = Regex("""^[ \t*`]*ACTION:[ \t*]*(SOLVE|MISTAKE|TICK|NOTHING)\b(.*)$""", RegexOption.MULTILINE)

    private fun fenceless(s: String) = s.trim().removePrefix("```html").removePrefix("```").removeSuffix("```").trim()

    /** Reads the AI's reply; null when it doesn't follow the format. Notes before the last action are ignored. */
    fun parse(reply: String): Verdict? {
        val m = ACTION.findAll(reply).lastOrNull() ?: return null
        return when (m.groupValues[1]) {
            "TICK" -> Verdict.Tick
            "NOTHING" -> Verdict.None
            "SOLVE" -> (fenceless(reply.substring(m.range.last + 1)).takeIf { it.isNotEmpty() }
                // Some models (DeepSeek) write the solution first and the action last: then it is what came before,
                // from its first HTML line on (anything above that is the model thinking aloud).
                ?: fenceless(reply.substring(0, m.range.first)).let { before ->
                    val lines = before.lines()
                    val first = lines.indexOfFirst { it.trimStart().startsWith("<") }
                    if (first < 0) "" else lines.drop(first).joinToString("\n").trim()
                }.takeIf { it.isNotEmpty() })
                ?.let { Verdict.Solve(it).apply { raw = reply } }
            else -> {
                val rest = m.groupValues[2]
                val l = Regex("""lines?\s*=\s*(\d+)(?:\s*[-–]\s*(\d+))?""").find(rest)
                val x = Regex("""x\s*=\s*(\d+(?:\.\d+)?)\s*[-–]\s*(\d+(?:\.\d+)?)""").find(rest)
                val a = l?.groupValues?.get(1)?.toIntOrNull()
                val b = l?.groupValues?.get(2)?.toIntOrNull() ?: a
                val x0 = x?.groupValues?.get(1)?.toFloatOrNull(); val x1 = x?.groupValues?.get(2)?.toFloatOrNull()
                // Without a place to point at, circling something would mislead the student.
                if (a == null && x0 == null) null
                else Verdict.Mistake(min(a ?: 1, b ?: 1), max(a ?: 1, b ?: 1),
                    if (x0 != null && x1 != null) min(x0, x1) else null, if (x0 != null && x1 != null) max(x0, x1) else null)
            }
        }
    }

    /** Sends what was circled to the AI chosen in Settings and returns its decision. */
    suspend fun ask(nb: Notebook, page: Page, c: Content, f: Frame): Verdict? {
        val app = AdvNotesApp.instance
        val png = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { picture(nb, page, c, f) }
        val s = app.settings.state.value
        val tools = if (s.pythonTool) com.advnotes.app.mcp.McpHub.pythonTools().filter { it.name == "run_python" } else emptyList()
        val prompt = "The student circled this. " +
            (if (c.lines.isEmpty()) "It holds no handwriting." else "It holds ${c.lines.size} numbered line(s) of handwriting.") +
            (if (tools.isEmpty()) "" else " Check anything non-trivial with run_python (sympy) before you decide.")
        val reply = app.ai().complete(VisionRequest(system(s.aiLassoInstructions), listOf(ChatMessage(true, prompt, listOf(png))), tools)) {}
        lastReply = reply
        val v = parse(reply)
        DevLog.add("ailasso", "${c.lines.size} lines: " + when (v) { null -> "unreadable reply"; is Verdict.Solve -> "solve"; else -> v.toString() })
        return v
    }

    // ---- drawing it on the page --------------------------------------------------------------

    private fun mark(xy: FloatArray, color: Int, width: Float): Stroke {
        val pts = FloatArray(xy.size / 2 * 3)
        for (i in 0 until xy.size / 2) { pts[i * 3] = xy[i * 2]; pts[i * 3 + 1] = xy[i * 2 + 1]; pts[i * 3 + 2] = 1f }
        return Stroke(id = MARK_PREFIX + newId(), color = color, width = width, pts = pts, pressure = false)
    }

    /** The area on the page that [m] points at, fitted to the ink there. */
    fun mistakeArea(m: Verdict.Mistake, c: Content, f: Frame): RectF {
        val x0 = m.x0?.let { f.pageX(it) }; val x1 = m.x1?.let { f.pageX(it) }
        if (c.lines.isEmpty()) return RectF(c.region).apply { if (x0 != null && x1 != null && x1 > x0) { left = x0.coerceIn(c.region.left, c.region.right - 1f); right = x1.coerceIn(left + 1f, c.region.right) } }
        val a = m.from.coerceIn(1, c.lines.size); val b = m.to.coerceIn(a, c.lines.size)
        val strokes = c.lines.subList(a - 1, b).flatMap { it.strokes }
        val boxes = strokes.map { Geometry.bounds(it) }
        val slack = 6f
        val hit = if (x0 == null || x1 == null) boxes else
            boxes.filter { it.centerX() in (x0 - slack)..(x1 + slack) }
                .ifEmpty { boxes.filter { it.right >= x0 && it.left <= x1 } }
                .ifEmpty { boxes }
        return RectF(hit.first()).apply { hit.forEach { union(it) } }
    }

    fun redCircle(area: RectF): Stroke {
        val rx = area.width() * 0.6f + 10f; val ry = area.height() * 0.62f + 9f
        val n = 56
        return mark(FloatArray((n + 1) * 2) { i ->
            val t = (i / 2) * 2 * Math.PI / n - Math.PI / 2
            if (i % 2 == 0) (area.centerX() + rx * cos(t).toFloat()).coerceIn(2f, PAGE_WIDTH - 2f) else area.centerY() + ry * sin(t).toFloat()
        }, RED, 4f)
    }

    /** A gold star to the right of the last line of working (pulled in at the page edge). */
    fun star(c: Content): Stroke {
        val last = c.lines.lastOrNull()?.bounds ?: c.region
        val r = com.advnotes.app.ink.StarBadge.R
        return com.advnotes.app.ink.StarBadge.stroke(newId(), (last.right + 20f + r).coerceAtMost(PAGE_WIDTH - r * 1.4f), last.centerY())
    }

    /**
     * Which rows of the page have something in them between [x0] and [x1]: one flag per page unit.
     * Ink, text and pictures count by their bounds; an imported page is looked at as drawn, so its
     * printed text counts as well.
     */
    fun usedRows(nb: Notebook, page: Page, x0: Float, x1: Float, textHeight: (TextBox) -> Float): BooleanArray {
        val used = BooleanArray(page.height.toInt() + 1)
        fun take(l: Float, t: Float, r: Float, b: Float) {
            if (r >= x0 && l <= x1) for (y in max(0, t.toInt())..min(used.size - 1, b.toInt())) used[y] = true
        }
        page.strokes.forEach { val r = Geometry.bounds(it); take(r.left, r.top, r.right, r.bottom) }
        page.texts.forEach { take(it.x, it.y, it.x + it.width, it.y + textHeight(it)) }
        page.images.forEach { take(it.x, it.y, it.x + it.w, it.y + it.h) }
        page.audios.forEach { take(it.x, it.y, it.x + it.w, it.y + it.h) }
        if (page.background == null) return used
        val s = 0.5f
        val bmp = com.advnotes.app.ink.PageRender.bitmap(nb, Page(height = page.height, background = page.background), s)
        val l = (x0 * s).toInt().coerceIn(0, bmp.width - 1); val w = ((x1 - x0) * s).toInt().coerceIn(1, bmp.width - l)
        val row = IntArray(w)
        // The paper colour of a scanned or tinted page is whatever most sampled pixels are.
        val seen = HashMap<Int, Int>()
        for (y in 0 until bmp.height step 7) {
            bmp.getPixels(row, 0, w, l, y, w, 1)
            for (i in row.indices step 5) { val k = row[i] and 0xF0F0F0; seen[k] = (seen[k] ?: 0) + 1 }
        }
        val paper = seen.maxByOrNull { it.value }?.key ?: 0xF0F0F0
        fun far(p: Int) = intArrayOf(16, 8, 0).any { kotlin.math.abs(((p shr it) and 255) - ((paper shr it) and 255)) > 48 }
        for (y in 0 until bmp.height) {
            bmp.getPixels(row, 0, w, l, y, w, 1)
            if (row.any { far(it) }) for (k in 0..2) { val i = (y / s).toInt() + k; if (i in used.indices) used[i] = true }
        }
        bmp.recycle()
        return used
    }

    /** The first free stretch of [height] rows at or below [from]; null when the page ends first. */
    fun freeTop(used: BooleanArray, from: Int, height: Int): Int? {
        var start = from.coerceAtLeast(0)
        var y = start
        while (y < used.size) {
            if (used[y]) start = y + 1
            else if (y - start + 1 >= height) return start
            y++
        }
        return null
    }

    /** Where the solution goes: on this page (which may have to grow to [pageHeight]), or on a new next page. */
    class Placement(val x: Float, val y: Float, val pageHeight: Float, val nextPage: Boolean)

    private const val MARGIN = 8f * MM

    /** Left edge and width of the solution: under the question, but never squeezed into a narrow strip. */
    fun span(c: Content): Pair<Float, Float> {
        val left = c.region.left.coerceIn(MARGIN, PAGE_WIDTH - MARGIN - 760f)
        return left to PAGE_WIDTH - MARGIN - left
    }

    /** Finds room for something [height] tall under the question. Call off the main thread. */
    fun place(nb: Notebook, page: Page, c: Content, height: Float, canAddPage: Boolean): Placement {
        val (left, width) = span(c)
        val gap = 4f * MM
        val from = c.region.bottom + gap
        val used = usedRows(nb, page, left, left + width, StrokeRenderer(1f)::textHeight)
        val top = freeTop(used, from.toInt(), (height + gap).toInt())
        // On a printed page a gap further down belongs to another question.
        if (top != null && (page.background == null || top - from < 60f)) return Placement(left, max(from, top + if (top > from) gap else 0f), page.height, false)
        if (page.background == null) {
            // Our own paper can simply get longer: go below the last thing on the page.
            val y = max(from, used.indexOfLast { it } + gap)
            return Placement(left, y, max(page.height, y + height + MARGIN), false)
        }
        if (canAddPage) return Placement(left, 12f * MM, max(com.advnotes.app.model.PAGE_HEIGHT, height + 24f * MM), true)
        return Placement(left, min(from, max(0f, page.height - height - MARGIN)), page.height, false)
    }
}
