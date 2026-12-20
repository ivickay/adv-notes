package com.advnotes.app.importer

import com.advnotes.app.ink.ShapeFactory
import com.advnotes.app.model.ImageBox
import com.advnotes.app.model.InkKind
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.PAGE_WIDTH
import com.advnotes.app.model.Page
import com.advnotes.app.model.PageBackground
import com.advnotes.app.model.PaperStyle
import com.advnotes.app.model.Stroke
import com.advnotes.app.model.TextBox
import com.advnotes.app.model.newId
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Reads StarNote's `.note` files (the format of Boox/Onyx notes): a single exported note or a backup of many.
 *
 * A file holds notes as directories, or, exported several at once, as whole `.note` files of their own.
 * Each note has its own directory in the ZIP. `note/pb/note_info` names it, its pages and its folder;
 * `shape/<page>#….zip` lists what is on a page (protobuf, one message per item) and `point/<page>/…#points` holds the
 * pen points. Pen strokes become editable ink with their pressure, shapes become our shapes, and typed text, pictures,
 * tables, PDF pages and paper come along. Field numbers were worked out by comparing exported notes with how StarNote
 * shows them; https://github.com/nrontsis/boox-note-optimizer documents most of the container.
 */
class StarNotes(file: File) : AutoCloseable {
    class Note(val id: String, val title: String, val folder: String?, val modified: Long, val created: Long, internal val from: StarNotes, internal val root: String, internal val pages: List<String>, internal val detached: Set<String>)
    class Dir(val id: String, val name: String, val parent: String?, val color: Int)

    private val zip = ZipFile(file)
    private val names = zip.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
    /** The notes of a file of files, unpacked next to it until this is closed. */
    private val inner = ArrayList<Pair<File, StarNotes>>()
    val notes: List<Note>
    /** Folders by StarNote's own id. A single exported note only names the one it is in. */
    val folders: Map<String, Dir>
    /** Files in here that couldn't be opened. */
    val unreadable = ArrayList<String>()

    init {
        val found = LinkedHashMap<String, Note>(); val dirs = LinkedHashMap<String, Dir>()
        val infos = names.filter { it.endsWith("/note/pb/note_info") || it == "note/pb/note_info" || it.substringAfterLast('/') == "note_tree" }
        for (name in infos) for (f in Proto(zip.getInputStream(zip.getEntry(name)).use { it.readBytes() }).all(1)) {
            val m = runCatching { Proto(f as ByteArray) }.getOrNull() ?: continue
            val id = m.text(1) ?: continue
            val pages = m.text(20)?.let(::pageList).orEmpty()
            if (pages.isEmpty()) {
                // Folders are listed like notes, without what only a note has.
                if (m.int(8) != 1) dirs[id] = Dir(id, m.text(6).orEmpty().trim(), m.text(4)?.ifBlank { null },
                    folderColor(m))
                continue
            }
            val root = if (name.endsWith("note_tree")) name.removeSuffix("note_tree") + "$id/" else name.removeSuffix("note/pb/note_info")
            if (id in found || names.none { it.startsWith(root) }) continue
            // Exports put the time into the name.
            val title = m.text(6).orEmpty().replace(Regex("""_\d{4}-\d\d-\d\d_\d\d_\d\d_\d\d$"""), "").trim()
            found[id] = Note(id, title, m.text(4)?.ifBlank { null }, m.long(3), m.long(2), this, root, pages, m.text(44)?.let(::pageList).orEmpty().toSet())
        }
        for (n in names) if (n.endsWith(".note", true)) {
            val f = File.createTempFile("star", null, file.absoluteFile.parentFile)
            try { zip.getInputStream(zip.getEntry(n)).use { i -> f.outputStream().use { i.copyTo(it) } }; inner += f to StarNotes(f) }
            catch (e: Exception) { f.delete(); unreadable += n.substringAfterLast('/') }
        }
        for ((_, b) in inner) { b.notes.forEach { n -> if ((found[n.id]?.modified ?: -1) < n.modified) found[n.id] = n }; dirs.putAll(b.folders.filterKeys { it !in dirs }) }
        // Beside the notes there may be lists of all folders.
        if (inner.isNotEmpty()) for (n in names) if (!n.endsWith(".note", true) && zip.getEntry(n).size in 1..5_000_000) runCatching { gather(Proto(zip.getInputStream(zip.getEntry(n)).use { it.readBytes() }), dirs, 0) }
        notes = found.values.toList(); folders = dirs
    }

    private fun pageList(json: String): List<String> = runCatching { JSONObject(json).getJSONArray("pageNameList").let { a -> List(a.length()) { a.getString(it) } } }.getOrDefault(emptyList())

    private fun folderColor(m: Proto) = (runCatching { JSONObject(m.text(46)!!).getInt("color") }.getOrDefault(0xFF3F7BE0.toInt())) or 0xFF000000.toInt()

    /** Anything in [m] that looks like a folder: an id, a name and a colour, and no pages. */
    private fun gather(m: Proto, into: MutableMap<String, Dir>, depth: Int) {
        val id = runCatching { m.text(1) }.getOrNull(); val name = m.text(6)
        if (id != null && id.length in 32..36 && !name.isNullOrBlank() && m.text(46)?.contains("color") == true && m.int(8) != 1 && m.text(20)?.let(::pageList).orEmpty().isEmpty()) {
            if (id !in into) into[id] = Dir(id, name.trim(), m.text(4)?.ifBlank { null }, folderColor(m))
            return
        }
        if (depth < 4) m.messages().forEach { gather(it, into, depth + 1) }
    }

    override fun close() { inner.forEach { (f, b) -> runCatching { b.close() }; f.delete() }; zip.close() }

    // ---- one note ---------------------------------------------------------------------------

    /** An item of a page as stored, with its points when it has any. */
    private class Item(val m: Proto, val pts: List<FloatArray>?, val matrix: FloatArray, val box: FloatArray)

    private inner class Reader(val note: Note, val asset: (String) -> File) {
        val warnings = LinkedHashSet<String>()
        private val mine = names.filter { it.startsWith(note.root) }
        private val copied = HashMap<String, String?>()

        /** Copies a file of the note into the notebook once and returns its name there. */
        fun take(path: String): String? = copied.getOrPut(path) {
            val e = zip.getEntry(note.root + path) ?: return@getOrPut null
            val ext = path.substringAfterLast('.', "").lowercase()
            val name = newId() + if (ext == "pdf") ".pdf" else ".img"
            asset(name).apply { parentFile?.mkdirs() }.outputStream().use { o -> zip.getInputStream(e).use { it.copyTo(o) } }
            name
        }

        private val points: Map<String, List<FloatArray>> by lazy {
            val out = HashMap<String, List<FloatArray>>()
            for (n in mine) if (n.removePrefix(note.root).startsWith("point/") && n.endsWith("#points")) runCatching { readPoints(zip.getInputStream(zip.getEntry(n)).use { it.readBytes() }, out) }
                .onFailure { warnings += "Some ink couldn't be read." }
            out
        }

        fun items(page: String): List<Item> {
            val out = LinkedHashMap<String, Item>()
            // Several files for a page: later ones replace what changed.
            for (n in mine.filter { it.removePrefix(note.root).startsWith("shape/$page#") && it.endsWith(".zip") }.sortedBy { it.substringAfterLast('#').removeSuffix(".zip").toLongOrNull() ?: 0 })
                ZipInputStream(zip.getInputStream(zip.getEntry(n))).use { z ->
                    while (z.nextEntry != null) for (f in Proto(z.readBytes()).all(1)) {
                        val m = runCatching { Proto(f as ByteArray) }.getOrNull() ?: continue
                        val id = m.text(1) ?: continue
                        // Erased things stay in the file with this set.
                        if (m.long(15) == 1L && m.int(12) != REFERENCE) { out.remove(id); continue }
                        out[id] = Item(m, points[id], matrix(m.text(8)), rect(m.text(7)))
                    }
                }
            return out.values.toList()
        }
        private val pageItems = HashMap<String, List<Item>>()
        fun itemsOf(page: String) = pageItems.getOrPut(page) { items(page) }

        /** Rectangle, layout kind and source of each page. */
        private val layouts: Map<String, Proto> by lazy {
            val out = HashMap<String, Proto>()
            for (n in mine) if (n.removePrefix(note.root).startsWith("virtual/page/pb/")) for (f in Proto(zip.getInputStream(zip.getEntry(n)).use { it.readBytes() }).all(1)) {
                val m = runCatching { Proto(f as ByteArray) }.getOrNull() ?: continue
                m.text(1)?.let { out[it] = m }
            }
            out
        }

        fun page(id: String): Page? {
            val lay = layouts[id]
            val r = rect(lay?.text(6)).takeIf { it[2] > it[0] && it[3] > it[1] } ?: floatArrayOf(0f, 0f, 2100f, 2970f)
            val k = PAGE_WIDTH / (r[2] - r[0])
            val put = Put(k, r[0], r[1], r[3] - r[1])
            val items = itemsOf(id)
            if (id in note.detached && items.isEmpty()) return null
            for (it in items) runCatching { add(put, it, null, 0) }.onFailure { warnings += "Something on page ${note.pages.indexOf(id) + 1} couldn't be read." }
            var page = Page(strokes = put.strokes, texts = put.texts, images = put.images, height = ((r[3] - r[1]) * k).coerceIn(100f, 20_000f))
            val source = lay?.text(10)?.removePrefix("document/")?.substringAfter('/')
            if (source != null && lay.text(9) == "import_pdf") {
                val name = take(source)
                if (name == null) warnings += "A PDF is missing from the file." else page = page.copy(background = PageBackground(name, runCatching { JSONObject(lay.text(11)!!).getInt("pageIndex") }.getOrDefault(0)))
            } else template(id, source)?.let { (paper, bg) -> page = page.copy(paper = paper, background = bg) }
            return page
        }

        private fun template(id: String, source: String?): Pair<PaperStyle, PageBackground?>? {
            val e = listOfNotNull(source, "template/json/$id.template_json").firstNotNullOfOrNull { zip.getEntry(note.root + it) ?: zip.getEntry(note.root + "document/" + note.id + "/" + it) } ?: return null
            val p = runCatching { JSONObject(zip.getInputStream(e).use { it.readBytes().decodeToString() }).getJSONObject("properties") }.getOrNull() ?: return null
            val res = p.optJSONObject("resourceAttr")?.optString("resName").orEmpty().lowercase()
            val path = p.optJSONObject("imageAttr")?.optString("relativePath").orEmpty()
            val known = when {
                "empty" in res || "blank" in res || res.isEmpty() -> PaperStyle.PLAIN
                "legal" in res -> PaperStyle.LEGAL
                else -> null
            }
            if (known != null) return known to null
            val file = path.ifEmpty { null }?.let { zip.getEntry(note.root + it) }
            if (file != null && path.endsWith(".svg", true)) {
                // Some other paper: drawn once for the whole note.
                val name = copied.getOrPut(path) {
                    val bmp = Svg.draw(zip.getInputStream(file).use { it.readBytes().decodeToString() }, 2000) ?: return@getOrPut null
                    (newId() + ".png").also { n -> asset(n).apply { parentFile?.mkdirs() }.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
                }
                if (name != null) return PaperStyle.PLAIN to PageBackground(name)
            } else if (file != null) take(path)?.let { return PaperStyle.PLAIN to PageBackground(it) }
            return when {
                "dot" in res || "point" in res -> PaperStyle.DOTTED
                "grid" in res || "square" in res -> PaperStyle.GRID
                "cornell" in res -> PaperStyle.CORNELL
                "line" in res || "rule" in res -> PaperStyle.COLLEGE_RULED
                else -> PaperStyle.PLAIN
            } to null
        }

        private fun add(put: Put, it: Item, over: FloatArray?, depth: Int) {
            val m = it.m
            val mat = if (over == null) it.matrix else times(over, it.matrix)
            val box = if (over == null) it.box else floatArrayOf(it.box[0] + over[2], it.box[1] + over[5], it.box[2] + over[2], it.box[3] + over[5])
            val grow = sqrt(abs(mat[0] * mat[4] - mat[1] * mat[3]))
            val color = m.long(4).toInt().let { c -> if (c ushr 24 == 0) c or 0xFF000000.toInt() else c }
            val width = m.float(5, 2f)
            when (val type = m.int(12)) {
                TEXT, 6 -> put.text(m, box, mat, color)
                PICTURE -> {
                    val rel = runCatching { JSONObject(m.text(14)!!) }.getOrNull()
                    val name = rel?.optString("relativePath")?.trimStart('/')?.ifEmpty { null }?.let { take("resource/data/$it") }
                    if (name == null) warnings += "A picture is missing from the file." else put.picture(name, box, mat)
                }
                SHAPE -> put.shape(JSONObject(JSONObject(m.text(20)!!).getString("featureCollection")), mat, color, width * grow, m.text(20)!!, box)
                EXCERPT -> {
                    // A part of a PDF page that was marked: a frame in its colour.
                    val e = JSONObject(JSONObject(m.text(24)!!).getJSONObject("a").getString("KEY_EXCERPT_INFO")); val l = e.getJSONArray("rectList")
                    for (i in 0 until l.length()) put.frame(rect(l.getJSONObject(i).toString()), e.getInt("color") or 0xFF000000.toInt())
                }
                TABLE -> put.table(JSONObject(JSONObject(m.text(24)!!).getJSONObject("a").getString("KEY_TABLE_INFO")), box, color, width * grow)
                REFERENCE -> {
                    // The rest of something that hangs over the edge of another page.
                    val ref = runCatching { JSONObject(m.text(26)!!).getJSONObject("shapeReferenceBean") }.getOrNull() ?: return
                    if (depth > 0) return
                    val src = itemsOf(ref.getString("pageId")).firstOrNull { o -> o.m.text(1) == ref.getString("shapeId") } ?: return
                    val by = ref.getJSONArray("matrixValues").let { a -> FloatArray(9) { a.getDouble(it).toFloat() } }
                    // These stay behind when the original is moved away from the edge, so see whether it still reaches this page.
                    if (src.box[3] + by[5] <= put.y0 || src.box[1] + by[5] >= put.y0 + put.h || src.box[2] + by[2] <= put.x0 || src.box[0] + by[2] >= put.x0 + PAGE_WIDTH / put.k) return
                    add(put, src, by, depth + 1)
                }
                else -> {
                    val pts = it.pts ?: return
                    if (type == 37) return   // scan lines of a filled area
                    val max = runCatching { JSONObject(m.text(11)!!).getDouble("maxPressure").toFloat() }.getOrDefault(4095f).coerceAtLeast(1f)
                    put.ink(pts, mat, color, width * grow, max, type)
                }
            }
        }
    }

    /** Collects the items of one page, turning StarNote's units into ours. */
    private class Put(val k: Float, val x0: Float, val y0: Float, val h: Float) {
        val strokes = ArrayList<Stroke>(); val texts = ArrayList<TextBox>(); val images = ArrayList<ImageBox>()
        private fun x(m: FloatArray, x: Float, y: Float) = (m[0] * x + m[1] * y + m[2] - x0) * k
        private fun y(m: FloatArray, x: Float, y: Float) = (m[3] * x + m[4] * y + m[5] - y0) * k

        fun ink(pts: List<FloatArray>, m: FloatArray, color: Int, width: Float, max: Float, type: Int) {
            if (pts.isEmpty()) return
            val marker = type == HIGHLIGHTER
            val even = marker || type == 2
            val out = FloatArray(pts.size * 3)
            pts.forEachIndexed { i, p ->
                out[i * 3] = x(m, p[0], p[1]); out[i * 3 + 1] = y(m, p[0], p[1])
                // Its pen is as wide as 1.37 · pressure^0.59; ours is 0.18 + 0.82 · pressure.
                out[i * 3 + 2] = if (even) 1f else (((p[2] / max).coerceIn(0f, 1f).pow(0.59f) - 0.18f) / 0.82f).coerceIn(0f, 1f)
            }
            strokes += Stroke(kind = if (marker) InkKind.HIGHLIGHTER else InkKind.PEN, pressure = !even,
                color = if (marker) (color and 0xFFFFFF) or 0x66000000 else color, width = if (marker) width * k else if (even) width * k / 0.7f else width * k * 1.37f, pts = out)
        }

        private fun line(xy: FloatArray, color: Int, width: Float) {
            strokes += Stroke(color = color, width = width * k / 0.7f, pressure = false, pts = FloatArray(xy.size / 2 * 3) { j -> when (j % 3) { 0 -> xy[j / 3 * 2]; 1 -> xy[j / 3 * 2 + 1]; else -> 1f } })
        }

        fun shape(fc: JSONObject, m: FloatArray, color: Int, width: Float, raw: String, box: FloatArray) {
            val features = fc.getJSONArray("features")
            for (i in 0 until features.length()) {
                val f = features.getJSONObject(i); val g = f.getJSONObject("geometry"); val c = g.getJSONArray("coordinates")
                val sub = (f.optJSONObject("properties")?.optString("subType").orEmpty() + g.optString("subType") + fc.optString("universalShapeType")).lowercase()
                val runs = ArrayList<MutableList<FloatArray>>()
                gather(c, runs)
                // Sides come one by one: join those that meet.
                val joined = ArrayList<MutableList<FloatArray>>()
                for (r in runs) { val l = joined.lastOrNull(); if (l != null && hypot(l.last()[0] - r[0][0], l.last()[1] - r[0][1]) < 0.01f) l += r.drop(1) else joined += r.toMutableList() }
                val kind = g.optString("type")
                for (r in joined) {
                    if (r.size < 2) continue
                    val p = FloatArray(r.size * 2) { j -> if (j % 2 == 0) x(m, r[j / 2][0], r[j / 2][1]) else y(m, r[j / 2][0], r[j / 2][1]) }
                    val e = p.size
                    when {
                        "oval" in sub || "circle" in sub || "ellipse" in sub || kind == "MultiPoint" -> {
                            val xs = r.map { it[0] }; val ys = r.map { it[1] }
                            val o = ShapeFactory.ellipse((xs.min() + xs.max()) / 2, (ys.min() + ys.max()) / 2, (xs.max() - xs.min()) / 2, (ys.max() - ys.min()) / 2)
                            line(FloatArray(o.size) { j -> if (j % 2 == 0) x(m, o[j], o[j + 1]) else y(m, o[j - 1], o[j]) }, color, width)
                        }
                        "wave" in sub && e == 4 -> {
                            val len = hypot(p[2] - p[0], p[3] - p[1]).coerceAtLeast(1f); val ux = (p[2] - p[0]) / len; val uy = (p[3] - p[1]) / len
                            val n = (len / 1.2f).toInt().coerceIn(2, 2000); val turns = Math.round(len / (27 * k)).coerceAtLeast(1)
                            line(FloatArray((n + 1) * 2) { j -> val q = (j / 2) / n.toFloat(); val a = 6.5f * k * kotlin.math.sin(q * turns * 2 * Math.PI).toFloat()
                                if (j % 2 == 0) p[0] + ux * len * q - uy * a else p[1] + uy * len * q + ux * a }, color, width)
                        }
                        kind == "DirectionLine" -> ShapeFactory.arrow(p[0], p[1], p[e - 2], p[e - 1]).forEach { line(it, color, width) }
                        kind == "BidirectionalLine" -> { ShapeFactory.arrow(p[0], p[1], p[e - 2], p[e - 1]).forEach { line(it, color, width) }; line(ShapeFactory.arrow(p[e - 2], p[e - 1], p[0], p[1])[1], color, width) }
                        else -> line(if (r.size > 12) p else ShapeFactory.poly(p), color, width)
                    }
                }
            }
            runCatching { JSONObject(raw).optString("textContent") }.getOrNull()?.takeIf { it.isNotBlank() && it != "null" }?.let { t ->
                texts += TextBox(x = (box[0] - x0) * k + 6f, y = (box[1] - y0) * k + 6f, width = ((box[2] - box[0]) * k - 12f).coerceAtLeast(40f), text = t, size = (runCatching { JSONObject(raw).getDouble("textSize").toFloat() }.getOrDefault(40f) * k).coerceIn(8f, 120f), color = color)
            }
        }

        /** Points out of arrays nested to any depth: each innermost list of points is one run. */
        private fun gather(a: JSONArray, out: MutableList<MutableList<FloatArray>>) {
            if (a.length() == 0) return
            val first = a.optJSONArray(0) ?: return
            if (first.optJSONArray(0) == null) out += MutableList(a.length()) { i -> a.getJSONArray(i).let { floatArrayOf(it.getDouble(0).toFloat(), it.getDouble(1).toFloat()) } }
            else for (i in 0 until a.length()) a.optJSONArray(i)?.let { gather(it, out) }
        }

        fun table(t: JSONObject, b: FloatArray, color: Int, width: Float) {
            fun edges(name: String, from: Float, to: Float): List<Float> {
                val a = t.getJSONArray(name); val v = List(a.length()) { a.getDouble(it).toFloat() }; val sum = v.sum().coerceAtLeast(1f)
                return v.runningFold(0f, Float::plus).map { from + (to - from) * it / sum }
            }
            val xs = edges("colWidths", (b[0] - x0) * k, (b[2] - x0) * k); val ys = edges("rowHeights", (b[1] - y0) * k, (b[3] - y0) * k)
            for (x in xs) line(ShapeFactory.poly(floatArrayOf(x, ys.first(), x, ys.last())), color, width)
            for (y in ys) line(ShapeFactory.poly(floatArrayOf(xs.first(), y, xs.last(), y)), color, width)
        }

        fun frame(b: FloatArray, color: Int) {
            val l = (b[0] - x0) * k; val t = (b[1] - y0) * k; val r = (b[2] - x0) * k; val m = (b[3] - y0) * k
            line(ShapeFactory.poly(floatArrayOf(l, t, r, t, r, m, l, m, l, t)), color, 5f)
        }

        fun picture(name: String, b: FloatArray, m: FloatArray) {
            val rot = if (abs(m[1]) > abs(m[0])) (if (m[3] > 0) 90 else 270) else if (m[0] < 0 && m[4] < 0) 180 else 0
            images += ImageBox(asset = name, x = (b[0] - x0) * k, y = (b[1] - y0) * k, w = ((b[2] - b[0]) * k).coerceAtLeast(1f), h = ((b[3] - b[1]) * k).coerceAtLeast(1f), rot = rot)
        }

        fun text(p: Proto, b: FloatArray, m: FloatArray, color: Int) {
            val html = p.text(22).orEmpty()
            val t = (p.text(10)?.ifBlank { null } ?: android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_COMPACT).toString()).trimEnd()
            if (t.isBlank()) return
            val st = runCatching { JSONObject(p.text(9)!!) }.getOrDefault(JSONObject())
            // Font, size and colour given in the text go before the box's own.
            val face = (Regex("""<font[^>]*\bface="([^"]+)"""").find(html)?.groupValues?.get(1) ?: st.optString("fontFace").substringAfterLast('/')).lowercase()
            val font = when {
                "sriracha" in face -> "SRIRACHA"; "caveat" in face -> "CAVEAT"; "mono" in face || "code" in face -> "MONO"
                "serif" in face && "sans" !in face || "times" in face || "lora" in face -> "SERIF"; "nunito" in face -> "NUNITO"
                else -> "SYSTEM"
            }
            val ink = Regex("""color:\s*#([0-9a-fA-F]{6,8})""").find(html)?.groupValues?.get(1)?.let { it.toLong(16).toInt() or 0xFF000000.toInt() } ?: (color or 0xFF000000.toInt())
            val grow = st.optDouble("pointScale", 1.0).toFloat() * sqrt(abs(m[0] * m[4] - m[1] * m[3])) * k
            val base = st.optDouble("textSize", 40.0).toFloat() * grow
            val size = Regex("""font-size:\s*([0-9.]+)px""").find(html)?.groupValues?.get(1)?.toFloatOrNull()?.let { it * grow } ?: base
            // Our text is always level: a tilted box keeps its size and its middle.
            val tilted = abs(m[1]) > 0.02f && abs(m[0]) > 0.02f && st.has("textWidth")
            val w = if (tilted) st.getDouble("textWidth").toFloat() * grow else (b[2] - b[0]) * k
            val h = if (tilted) st.getDouble("textHeight").toFloat() * grow else (b[3] - b[1]) * k
            val left = ((b[0] + b[2]) / 2 - x0) * k - w / 2
            // Smaller words stand on the line that the box's own size makes.
            val top = ((b[1] + b[3]) / 2 - y0) * k - h / 2 + (base - size).coerceAtLeast(0f) * 1.1f
            // A little wider than there, so that the same words never wrap earlier.
            texts += TextBox(x = left, y = top, width = (w + size * 0.3f).coerceIn(20f, (PAGE_WIDTH - left).coerceAtLeast(20f)), text = t, size = size.coerceIn(4f, 300f), color = ink, font = font)
        }
    }

    /** The note as a notebook with id [notebookId]; its files are written to where [asset] says. Also what couldn't be read. */
    fun read(note: Note, notebookId: String, asset: (String) -> File): Pair<Notebook, List<String>> {
        if (note.from !== this) return note.from.read(note, notebookId, asset)
        val r = Reader(note, asset)
        val pages = note.pages.mapNotNull { r.page(it) }.ifEmpty { listOf(Page()) }
        val paper = pages.filter { it.background == null }.groupingBy { it.paper }.eachCount().maxByOrNull { it.value }?.key ?: PaperStyle.PLAIN
        return Notebook(id = notebookId, title = note.title.ifBlank { "StarNote" }, paper = paper, pages = pages.map { if (it.paper == paper) it.copy(paper = null) else it },
            cover = com.advnotes.app.model.COVER_COLORS[(note.id.hashCode() and 0x7FFFFFFF) % com.advnotes.app.model.COVER_COLORS.size],
            createdAt = note.created.takeIf { it > 0 } ?: System.currentTimeMillis(), updatedAt = note.modified.takeIf { it > 0 } ?: System.currentTimeMillis()) to r.warnings.toList()
    }

    companion object {
        private const val TEXT = 16; private const val PICTURE = 19; private const val HIGHLIGHTER = 15; private const val SHAPE = 40
        private const val REFERENCE = 2000; private const val TABLE = 406657105; private const val EXCERPT = 41

        fun isStarNote(z: ZipFile) = z.entries().asSequence().any { it.name.endsWith("note/pb/note_info") || it.name.substringAfterLast('/') == "note_tree" || (it.name.endsWith(".note", true) && z.getInputStream(it).use(::isZip)) }

        /** Whether [i] starts like a ZIP: Samsung's files have a `note.note` too, which is something else. */
        fun isZip(i: java.io.InputStream) = i.read() == 0x50 && i.read() == 0x4B

        private fun rect(json: String?): FloatArray = runCatching { JSONObject(json!!).let { o ->
            val l = o.getDouble("left").toFloat(); val r = o.getDouble("right").toFloat(); val t = o.getDouble("top").toFloat(); val b = o.getDouble("bottom").toFloat()
            floatArrayOf(minOf(l, r), minOf(t, b), maxOf(l, r), maxOf(t, b))
        } }.getOrDefault(FloatArray(4))

        private fun matrix(json: String?): FloatArray = runCatching {
            val a = if (json!!.trimStart().startsWith("[")) JSONArray(json) else JSONObject(json).getJSONArray("values")
            FloatArray(9) { a.getDouble(it).toFloat() }
        }.getOrDefault(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f))

        private fun times(a: FloatArray, b: FloatArray) = FloatArray(9) { i -> val r = i / 3; val c = i % 3; a[r * 3] * b[c] + a[r * 3 + 1] * b[c + 3] + a[r * 3 + 2] * b[c + 6] }

        /** x, y and pressure by item id. The index at the end says where each item's points are; a newer file of a page wins. */
        private fun readPoints(b: ByteArray, out: MutableMap<String, List<FloatArray>>) {
            val d = ByteBuffer.wrap(b)   // big-endian
            if (b.size < 80) return
            var i = d.getInt(b.size - 4)
            while (i + 44 <= b.size - 4) {
                val id = String(b, i, 36, Charsets.US_ASCII).trim()
                val at = d.getInt(i + 36) + 4; val n = (d.getInt(i + 40) - 4) / 16
                if (at >= 0 && n > 0 && at + n * 16 <= b.size) out[id] = List(n) { k -> val p = at + k * 16; floatArrayOf(d.getFloat(p), d.getFloat(p + 4), (d.getShort(p + 10).toInt() and 0xFFFF).toFloat()) }
                i += 44
            }
        }
    }

    /** Just enough protobuf: fields by number, in order. */
    class Proto(b: ByteArray) {
        private val fields = HashMap<Int, MutableList<Any>>()
        init {
            var i = 0
            fun varint(): Long { var s = 0; var r = 0L; while (true) { val c = b[i++].toLong(); r = r or ((c and 127) shl s); if (c >= 0) return r; s += 7; require(s < 70) } }
            while (i < b.size) {
                val k = varint(); val f = (k ushr 3).toInt(); require(f > 0)
                val v: Any = when ((k and 7).toInt()) {
                    0 -> varint()
                    1 -> { i += 8; require(i <= b.size); ByteBuffer.wrap(b, i - 8, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).getDouble() }
                    5 -> { i += 4; require(i <= b.size); ByteBuffer.wrap(b, i - 4, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).getFloat() }
                    2 -> { val n = varint().toInt(); require(n >= 0 && i + n <= b.size); i += n; b.copyOfRange(i - n, i) }
                    else -> throw IllegalArgumentException("not protobuf")
                }
                fields.getOrPut(f) { ArrayList(1) } += v
            }
        }
        /** The fields that are messages themselves. */
        fun messages(): List<Proto> = fields.values.flatten().mapNotNull { (it as? ByteArray)?.takeIf { b -> b.size > 4 }?.let { b -> runCatching { Proto(b) }.getOrNull() } }
        fun all(f: Int): List<Any> = fields[f].orEmpty()
        fun text(f: Int): String? = (fields[f]?.last() as? ByteArray)?.decodeToString()
        fun long(f: Int): Long = fields[f]?.last() as? Long ?: 0L
        fun int(f: Int): Int = long(f).toInt()
        fun float(f: Int, default: Float): Float = fields[f]?.last() as? Float ?: default
    }
}

/** Draws the simple SVGs that note papers are made of: lines, rectangles, circles and paths. */
internal object Svg {
    fun draw(svg: String, width: Int): android.graphics.Bitmap? = runCatching {
        val p = android.util.Xml.newPullParser().apply { setInput(svg.reader()) }
        var c: android.graphics.Canvas? = null; var bmp: android.graphics.Bitmap? = null
        fun a(n: String) = p.getAttributeValue(null, n)
        fun f(n: String, d: Float = 0f) = a(n)?.removeSuffix("px")?.toFloatOrNull() ?: d
        while (p.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (p.eventType != org.xmlpull.v1.XmlPullParser.START_TAG) continue
            if (p.name == "svg") {
                val box = a("viewBox")?.trim()?.split(Regex("[ ,]+"))?.map { it.toFloat() } ?: listOf(0f, 0f, f("width"), f("height"))
                val s = width / box[2]
                bmp = android.graphics.Bitmap.createBitmap(width, (box[3] * s).toInt().coerceIn(1, width * 4), android.graphics.Bitmap.Config.ARGB_8888)
                c = android.graphics.Canvas(bmp).apply { drawColor(-1); scale(s, s); translate(-box[0], -box[1]) }
                continue
            }
            val path = android.graphics.Path()
            when (p.name) {
                "path" -> androidx.core.graphics.PathParser.createPathFromPathData(a("d") ?: continue)?.let { path.set(it) }
                "line" -> { path.moveTo(f("x1"), f("y1")); path.lineTo(f("x2"), f("y2")) }
                "rect" -> path.addRect(f("x"), f("y"), f("x") + f("width"), f("y") + f("height"), android.graphics.Path.Direction.CW)
                "circle" -> path.addCircle(f("cx"), f("cy"), f("r"), android.graphics.Path.Direction.CW)
                "ellipse" -> path.addOval(f("cx") - f("rx"), f("cy") - f("ry"), f("cx") + f("rx"), f("cy") + f("ry"), android.graphics.Path.Direction.CW)
                else -> continue
            }
            a("transform")?.let { t -> Regex("""rotate\(([^)]+)\)""").find(t)?.groupValues?.get(1)?.split(Regex("[ ,]+"))?.map { it.toFloat() }?.let { r ->
                path.transform(android.graphics.Matrix().apply { if (r.size >= 3) setRotate(r[0], r[1], r[2]) else setRotate(r[0]) }) } }
            fun paint(v: String?, opacity: Float): android.graphics.Paint? {
                if (v == null || v == "none") return null
                val col = runCatching { android.graphics.Color.parseColor(if (v.length == 4 && v[0] == '#') "#" + v.drop(1).map { "$it$it" }.joinToString("") else v) }.getOrNull() ?: return null
                return android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = col; alpha = (255 * opacity * f("opacity", 1f)).toInt().coerceIn(0, 255) }
            }
            paint(a("fill") ?: if (p.name in setOf("circle", "rect", "ellipse") && a("stroke") == null) "black" else null, f("fill-opacity", 1f))?.let { c?.drawPath(path, it) }
            paint(a("stroke"), f("stroke-opacity", 1f))?.let { it.style = android.graphics.Paint.Style.STROKE; it.strokeWidth = f("stroke-width", 1f); c?.drawPath(path, it) }
        }
        bmp
    }.getOrNull()
}
