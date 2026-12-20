package com.advnotes.app

import com.advnotes.app.ink.Part
import com.advnotes.app.ink.Stickers
import com.advnotes.app.ink.Tool
import com.advnotes.app.ink.ToolState
import com.advnotes.app.model.Page
import com.advnotes.app.model.duplicated
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StickersTest {
    private val t = ToolState(tool = Tool.STICKER, stickerSize = 80f)
    private fun ends(s: List<com.advnotes.app.model.Stroke>) = Stickers.ends(s).map { Math.round(it.x) to Math.round(it.y) }

    @Test fun partsAreEquallyLong() {
        val two = Part.entries.filter { Stickers.ends(Stickers.make(it.name, 80f, 0, 3f)).size == 2 }
        assertTrue(two.size > 18)
        two.forEach { p -> for (q in 0..3) for (f in listOf(false, true)) {
            val e = Stickers.ends(Stickers.make(p.name, 80f, 0, 3f, q, f))
            assertEquals("$p", 80f, abs(e[0].x - e[1].x) + abs(e[0].y - e[1].y), 0.01f)
        } }
    }

    /** Four parts tapped one onto the next go round and close the loop. */
    @Test fun aLoopClosesByItself() {
        var page = emptyList<com.advnotes.app.model.Stroke>()
        fun put(k: Part, sx: Float, sy: Float, x: Float = sx, y: Float = sy) { page = page + Stickers.place(t.copy(sticker = k.name), Stickers.ends(page), sx, sy, x, y, 10f).strokes }
        put(Part.BATTERY, 300f, 300f)                          // 260..340
        put(Part.RESISTOR, 343f, 298f)                         // straight on: 340..420
        assertTrue(ends(page).contains(420 to 300))
        put(Part.CAPACITOR, 420f, 300f, 424f, 340f)            // pulled down
        assertTrue(ends(page).contains(420 to 380))
        put(Part.INDUCTOR, 420f, 380f, 380f, 382f)             // pulled left
        put(Part.LAMP, 340f, 380f)                             // straight on
        put(Part.WIRE, 260f, 380f, 263f, 305f)                 // up to the battery
        assertEquals(0, Stickers.free(Stickers.ends(page)).size)
        assertEquals(12, Stickers.ends(page).size)
    }

    @Test fun onwardLeavesAJoinedEndAlone() {
        val a = Stickers.place(t, emptyList(), 300f, 300f, 300f, 300f, 10f).strokes
        val b = a + Stickers.place(t, Stickers.ends(a), 340f, 300f, 340f, 300f, 10f).strokes
        val c = Stickers.place(t, Stickers.ends(b), 340f, 300f, 340f, 300f, 10f).strokes   // a branch off the joint
        assertTrue(ends(c).contains(340 to 380))
        val g = Stickers.place(t.copy(sticker = "GROUND"), Stickers.ends(b), 420f, 300f, 420f, 300f, 10f).strokes
        assertEquals(listOf(420 to 300), ends(g)); assertTrue("hangs down", g.all { s -> (0 until s.count).all { s.y(it) >= 299.9f } })
    }

    @Test fun copiesAndTurnsStayWhole() {
        val a = Stickers.make("DC_SOURCE", 80f, 0, 3f).map { it.translated(300f, 300f) }
        val p = Page(strokes = a).duplicated().strokes
        assertTrue(p.none { s -> a.any { it.id == s.id } })
        assertEquals(p.size, Stickers.whole(p + a, setOf(p[0].id)).size)
        val r = Stickers.rotated(p, 1, 300f, 300f)
        assertEquals(setOf(300 to 260, 300 to 340), ends(r).toSet())
        val minus = r.last(); assertEquals("the minus still lies flat", 0f, minus.y(0) - minus.y(minus.count - 1), 0.01f)
        assertEquals(setOf(260 to 300, 340 to 300), ends(Stickers.rotated(r, 3, 300f, 300f)).toSet())
    }
}
