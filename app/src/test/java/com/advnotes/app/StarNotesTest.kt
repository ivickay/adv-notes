package com.advnotes.app

import android.net.Uri
import com.advnotes.app.ink.ShapeEdit
import com.advnotes.app.ink.ShapeKind
import com.advnotes.app.model.InkKind
import com.advnotes.app.model.PaperStyle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** StarNote files made from scratch, with everything the importer knows about. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StarNotesTest {
    /** A protobuf message from field number to value. */
    private fun msg(vararg f: Pair<Int, Any?>): ByteArray = ByteArrayOutputStream().apply {
        fun varint(v: Long) { var x = v; while (x and 127L.inv() != 0L) { write(((x and 127) or 128).toInt()); x = x ushr 7 }; write(x.toInt()) }
        for ((n, v) in f) when (v) {
            null -> Unit
            is Number -> if (v is Float) { varint(n * 8L + 5); write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(v).array()) } else { varint(n * 8L); varint(v.toLong()) }
            else -> { val b = v as? ByteArray ?: v.toString().toByteArray(); varint(n * 8L + 2); varint(b.size.toLong()); write(b) }
        }
    }.toByteArray()
    private fun zip(files: Map<String, ByteArray>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> files.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } } }.toByteArray()
    private fun rect(l: Int, t: Int, r: Int, b: Int) = """{"bottom":$b,"left":$l,"right":$r,"top":$t}"""
    private fun id(s: String) = s.padEnd(36, '0')
    private fun move(dx: Int, dy: Int) = """{"values":[1.0,0.0,$dx.0,0.0,1.0,$dy.0,0.0,0.0,1.0]}"""

    private fun points(vararg items: Pair<String, List<Triple<Float, Float, Int>>>): ByteArray {
        val o = ByteArrayOutputStream(); val d = java.io.DataOutputStream(o)
        d.writeInt(1); d.write(ByteArray(72) { '0'.code.toByte() })
        val index = items.map { (i, p) -> val at = d.size(); d.writeInt(0); p.forEach { (x, y, pr) -> d.writeFloat(x); d.writeFloat(y); d.writeShort(0); d.writeShort(pr); d.writeInt(5) }; Triple(i, at, d.size() - at) }
        val start = d.size()
        index.forEach { (i, at, n) -> d.write(id(i).toByteArray()); d.writeInt(at); d.writeInt(n) }
        d.writeInt(start); return o.toByteArray()
    }

    private fun info(note: String, title: String, folder: String?, pages: String, modified: Long = 5) =
        msg(1 to note, 2 to 4L, 3 to modified, 4 to folder, 6 to title, 8 to 1, 20 to """{"pageNameList":[$pages]}""")
    private fun folder(id: String, name: String, parent: String? = null) = msg(1 to id, 4 to parent, 6 to name, 46 to """{"color":-7950388}""")

    private fun note(note: String): Map<String, ByteArray> {
        val line = { x: Float, y: Float -> (0..10).map { Triple(x + it * 10, y, 16000) } }
        val box = """{"textContent":"","featureCollection":"{\"features\":[{\"geometry\":{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[200,0]],[[200,0],[200,100]],[[200,100],[0,100]],[[0,100],[0,0]]]},\"properties\":{\"subType\":\"\"}}],\"universalShapeType\":\"rectangle\"}"}"""
        val cells = """{"a":{"KEY_TABLE_INFO":"{\"colWidths\":[100,100],\"rowHeights\":[50,50,50]}"}}"""
        val items = listOf(
            msg(1 to id("ink"), 4 to 0xFFCF3D3EL, 5 to 4.2f, 7 to rect(310, 420, 410, 420), 8 to move(210, 20), 11 to """{"maxPressure":32000.0}""", 12 to 49),
            msg(1 to id("gone"), 4 to 0xFF000000L, 5 to 4.2f, 7 to rect(0, 0, 100, 100), 12 to 49, 15 to 1),
            msg(1 to id("mark"), 4 to 0x7FFFE60FL, 5 to 42f, 7 to rect(100, 600, 200, 600), 12 to 15),
            msg(1 to id("box"), 4 to 0xFF000000L, 5 to 2.1f, 7 to rect(500, 500, 900, 700), 8 to """{"values":[2.0,0.0,500.0,0.0,2.0,500.0,0.0,0.0,1.0]}""", 12 to 40, 20 to box),
            msg(1 to id("text"), 4 to 0xFF000000L, 7 to rect(210, 2100, 810, 2200), 9 to """{"fontFace":"/x/Sriracha.ttf","textSize":84.0,"pointScale":1.0}""", 10 to "Law", 12 to 16, 22 to """<font style="color:#ff2b4faf;">Law</font>"""),
            msg(1 to id("pic"), 5 to 1f, 7 to rect(0, 0, 2100, 420), 12 to 19, 14 to """{"relativePath":"/p.png"}"""),
            msg(1 to id("table"), 4 to 0xFF000000L, 5 to 1.2f, 7 to rect(1000, 1000, 1400, 1300), 12 to 406657105, 24 to cells),
        )
        val page = { p: String, kind: String, src: String, more: String? -> msg(1 to msg(1 to p, 6 to rect(0, 0, 2100, 2970), 9 to kind, 10 to src, 11 to more)) }
        val png = ByteArrayOutputStream().also { android.graphics.Bitmap.createBitmap(21, 5, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return mapOf(
            "virtual/page/pb/x" to page("p1", "geo_layout", "document/$note/template/json/p1.template_json", null) + page("p2", "import_pdf", "document/$note/resource/content/Exam.pdf", """{"pageIndex":3}""") + page("p3", "geo_layout", "document/$note/template/json/p3.template_json", null),
            "template/json/p1.template_json" to """{"properties":{"resourceAttr":{"resName":"template_legal_documents"}}}""".toByteArray(),
            "template/json/p3.template_json" to """{"properties":{"resourceAttr":{"resName":"dots"},"imageAttr":{"relativePath":"note/templateRes/dots.svg"}}}""".toByteArray(),
            "note/templateRes/dots.svg" to """<svg viewBox="0 0 560 792" xmlns="http://www.w3.org/2000/svg"><path d="M0 83H560" stroke="black" stroke-opacity="0.5" stroke-width="2"/><circle cx="50" cy="50" r="9" fill="#f00"/></svg>""".toByteArray(),
            "resource/content/Exam.pdf" to "%PDF".toByteArray(), "resource/data/p.png" to png,
            "shape/p1#doc#7.zip" to zip(mapOf("s" to ByteArrayOutputStream().also { o -> items.forEach { o.write(msg(1 to it)) } }.toByteArray())),
            "stash/shape/p1#doc#9.zip" to zip(mapOf("s" to msg(1 to items[0]))),
            "point/p1/p1#d#points" to points("ink" to line(100f, 400f), "gone" to line(0f, 0f), "mark" to line(100f, 600f)),
        ).mapKeys { "$note/${it.key}" }
    }
    private fun file(name: String, files: Map<String, ByteArray>) = Uri.fromFile(File.createTempFile(name, ".note").apply { writeBytes(zip(files)) })

    @Test fun oneNoteWithEverything() = runBlocking {
        val app = AdvNotesApp.instance
        val pages = "\"p1\",\"p2\",\"p3\""
        val r = app.importer.importShared(listOf(file("one", note("n1") + ("n1/note/pb/note_info" to msg(1 to info("n1", "Gates_2026-12-19_23_36_20", "f1", pages)) + msg(1 to folder("f1", "Digital"))))))
        assertTrue(r.errors.toString(), r.errors.isEmpty())
        val nb = r.notebooks.single().notebook
        assertEquals("Gates", nb.title); assertEquals("Digital", app.repo.folders.value.single { it.id == nb.folder }.name)
        assertEquals(3, nb.pages.size); assertEquals(5L, nb.updatedAt)
        val p = nb.pages[0]
        assertEquals(1414.3f, p.height, 0.1f); assertEquals(PaperStyle.LEGAL, p.paper ?: nb.paper)
        val ink = p.strokes[0]
        assertTrue("what was erased stays away", p.strokes.none { it.x(0) < 1f && it.y(0) < 1f })
        assertEquals("moved as it was", 310f * 1000 / 2100, ink.x(0), 0.01f); assertEquals(200f, ink.y(0), 0.01f)
        assertEquals(0xFFCF3D3E.toInt(), ink.color); assertTrue(ink.pressure && ink.p(0) in 0.4f..0.7f)
        assertEquals(4.2f / 2.1f * 1.37f, ink.width, 0.01f)
        assertEquals(InkKind.HIGHLIGHTER, p.strokes[1].kind); assertEquals(20f, p.strokes[1].width, 0.01f)
        val box = ShapeEdit.of(p, p.strokes[2])!!
        assertEquals("still a shape with handles", ShapeKind.RECT, box.kind)
        assertEquals(900f / 2.1f, box.handles.filterIndexed { i, _ -> i % 2 == 0 }.max(), 0.1f)
        assertEquals("a table of 2 by 3", 3 + 7, p.strokes.size)
        val t = p.texts.single()
        assertEquals("Law", t.text); assertEquals(40f, t.size, 0.01f); assertEquals("SRIRACHA", t.font); assertEquals(0xFF2B4FAF.toInt(), t.color)
        assertEquals(1000f, p.images.single().w, 0.01f); assertTrue(app.repo.assetFile(nb.id, p.images[0].asset).exists())
        assertEquals(3, nb.pages[1].background!!.pdfPage); assertTrue(nb.pages[1].background!!.asset.endsWith(".pdf"))
        // An unknown paper is drawn from its own picture.
        val bmp = com.advnotes.app.ink.Backgrounds.renderNow(nb.id, nb.pages[2].background!!)!!
        assertEquals(0xFFFF0000.toInt(), bmp.getPixel(bmp.width * 50 / 560, bmp.width * 50 / 560)); assertEquals(0xFFFFFFFF.toInt(), bmp.getPixel(bmp.width / 2, bmp.width * 40 / 560))
    }

    /** Several notes exported at once are files in a file, with the folders listed beside them. */
    @Test fun filesInAFile() = runBlocking {
        val app = AdvNotesApp.instance
        app.repo.updateFolders { emptyList() }
        val top = "f".repeat(32); val sub = "e".repeat(32)
        fun single(n: String) = zip(note(n) + ("$n/note/pb/note_info" to msg(1 to info(n, n, sub, "\"p1\"")) + msg(1 to (folder(sub, "Tutorials", top) + msg(20 to """{"pageNameList":[]}""")))))
        val r = app.importer.importShared(listOf(file("many", mapOf("a.note" to single("n1"), "b.note" to single("n2"), "broken.note" to ByteArray(9), "extraInfo" to byteArrayOf(1), "userData/note/pb/z" to msg(5 to msg(1 to folder(top, "Year 3")))))))
        assertEquals(1, r.errors.size)
        assertEquals(listOf("n1", "n2"), r.notebooks.map { it.notebook.title }.sorted())
        val f = app.repo.folders.value.first { it.id == r.notebooks[0].notebook.folder }
        assertEquals("Tutorials", f.name); assertEquals("Year 3", app.repo.folders.value.first { it.id == f.parent }.name)
    }

    /** A backup brings the whole tree of folders, and the newest of a note that is there twice; folders are not made twice. */
    @Test fun backupWithFolders() = runBlocking {
        val app = AdvNotesApp.instance
        app.repo.updateFolders { emptyList() }
        val tree = listOf(folder("y", "Year 3"), folder("d", "Digital", "y"), info("n1", "Gates", "d", "\"p1\""), info("n2", "Loose", null, "\"p1\""))
        val all = file("backup", mapOf("note_tree" to ByteArrayOutputStream().also { o -> tree.forEach { o.write(msg(1 to it)) } }.toByteArray()) + note("n1") + note("n2"))
        val newer = file("newer", note("n1") + ("n1/note/pb/note_info" to msg(1 to info("n1", "Gates, newer", "d", "\"p1\"", 9)) + msg(1 to folder("d", "Digital", "y"))))
        val r = app.importer.importShared(listOf(all, newer))
        assertTrue(r.errors.toString(), r.errors.isEmpty())
        assertEquals(listOf("Gates, newer", "Loose"), r.notebooks.map { it.notebook.title }.sorted())
        assertEquals(listOf("Digital", "Year 3"), app.repo.folders.value.map { it.name }.sorted())
        val d = app.repo.folders.value.first { it.name == "Digital" }
        assertEquals("Year 3", app.repo.folders.value.first { it.id == d.parent }.name)
        assertEquals(d.id, r.notebooks.first { it.notebook.title == "Gates, newer" }.notebook.folder); assertNull(r.notebooks.first { it.notebook.title == "Loose" }.notebook.folder)
        app.importer.importShared(listOf(all)); assertEquals(2, app.repo.folders.value.size)
    }
}
