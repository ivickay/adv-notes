package com.advnotes.app

import com.advnotes.app.editor.AiLasso
import com.advnotes.app.editor.AiLasso.Verdict
import com.advnotes.app.ink.Geometry
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.Page
import com.advnotes.app.model.Stroke
import com.advnotes.app.model.TextBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiLassoTest {
    private fun ink(id: String, x: Float, y: Float, w: Float = 30f, h: Float = 30f) =
        Stroke(id = id, color = 0, width = 3f, pts = floatArrayOf(x, y, 1f, x + w, y + h, 1f))

    private fun box(l: Float, t: Float, r: Float, b: Float) = floatArrayOf(l, t, r, t, r, b, l, b)
    private val oneLine: (TextBox) -> Float = { 30f }

    /** Two lines of working: a b c / d e f. */
    private val page = Page(strokes = listOf(
        ink("a", 100f, 100f), ink("b", 200f, 100f), ink("c", 300f, 100f),
        ink("d", 100f, 160f), ink("e", 200f, 160f), ink("f", 300f, 160f),
    ))
    private val all = box(80f, 80f, 360f, 220f)

    @Test fun readsEveryAction() {
        assertEquals(Verdict.Tick, AiLasso.parse("ACTION: TICK"))
        assertEquals(Verdict.None, AiLasso.parse("ACTION: NOTHING"))
        assertEquals(Verdict.Solve("x + 3 = 7\nx = 4"), AiLasso.parse("ACTION: SOLVE\nx + 3 = 7\nx = 4\n"))
        assertEquals(Verdict.Solve("<p>x = 4</p>"), AiLasso.parse("ACTION: SOLVE\n```html\n<p>x = 4</p>\n```"))
        // The whole reply is kept with it, for "Copy AI reply", and remembered by the solution's picture.
        val reply = "Working it out first.\nACTION: SOLVE\n<p>x = 4</p>"
        val v = AiLasso.parse(reply) as Verdict.Solve
        assertEquals(reply, v.raw)
        AiLasso.remember("aisol-1", v.raw)
        assertEquals(reply, AiLasso.replyFor("aisol-1"))
        assertEquals(null, AiLasso.replyFor("aisol-2"))
        // DeepSeek writes the solution first and the action last.
        assertEquals(Verdict.Solve("<p>x = 4</p>\n<p class=\"r\">so x is 4</p>"),
            AiLasso.parse("Let me think about it.\n<p>x = 4</p>\n<p class=\"r\">so x is 4</p>\n\nACTION: SOLVE"))
        // Thinking aloud with no solution before a closing action is still unreadable, not drawn.
        assertEquals(null, AiLasso.parse("I think it is 4.\nACTION: SOLVE"))
        assertEquals(Verdict.Mistake(2, 2, 120f, 240f), AiLasso.parse("ACTION: MISTAKE lines=2 x=120-240"))
        assertEquals(Verdict.Mistake(3, 4, 120f, 240f), AiLasso.parse("**ACTION: MISTAKE lines=3-4 x=120-240**"))
    }

    @Test fun onlyTheLastActionCounts() {
        assertEquals(Verdict.Tick, AiLasso.parse("ACTION: MISTAKE lines=1 x=1-2\nChecking again, the step is right.\nACTION: TICK"))
        assertNull(AiLasso.parse("The second line is wrong."))
        assertNull("a mistake without a place is not drawn", AiLasso.parse("ACTION: MISTAKE"))
        assertNull(AiLasso.parse("ACTION: SOLVE\n"))
    }

    @Test fun takesOnlyWhatIsCircledAndLeavesOldMarksOut() {
        val p = page.copy(strokes = page.strokes + ink(AiLasso.MARK_PREFIX + "1", 150f, 110f) + ink("far", 100f, 600f))
        val c = AiLasso.content(p, all, oneLine)!!
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), c.strokes.map { it.id })
        assertEquals(setOf(AiLasso.MARK_PREFIX + "1"), c.oldMarks)
        assertEquals(2, c.lines.size)
        assertNull(AiLasso.content(p, box(600f, 300f, 700f, 400f), oneLine))
    }

    @Test fun circleGoesRoundTheWrongPartOnly() {
        val c = AiLasso.content(page, all, oneLine)!!
        val f = AiLasso.frame(c)
        val m = Verdict.Mistake(2, 2, f.imageX(198f), f.imageX(232f))
        val area = AiLasso.mistakeArea(m, c, f)
        assertEquals(Geometry.bounds(page.strokes[4]), area)   // "e"
        val circle = Geometry.bounds(AiLasso.redCircle(area))
        assertTrue(circle.contains(area))
        assertFalse("stays off the neighbours", circle.contains(Geometry.bounds(page.strokes[3])) || circle.contains(Geometry.bounds(page.strokes[5])))
        assertEquals(AiLasso.RED, AiLasso.redCircle(area).color)
    }

    @Test fun badPositionsStayInsideTheCircledWork() {
        val c = AiLasso.content(page, all, oneLine)!!
        val f = AiLasso.frame(c)
        val area = AiLasso.mistakeArea(Verdict.Mistake(9, 12, 5000f, 6000f), c, f)
        assertEquals(c.lines[1].bounds.left, area.left, 2f)
        assertEquals(c.lines[1].bounds.right, area.right, 2f)
    }

    @Test fun starSitsBesideTheLastLine() {
        val c = AiLasso.content(page, all, oneLine)!!
        val t = AiLasso.star(c)
        val b = Geometry.bounds(t)
        assertTrue(b.left > 330f)
        assertTrue(b.centerY() in 160f..190f)
        assertTrue(AiLasso.isMark(t))
    }

    @Test fun solutionGoesUnderTheQuestion() {
        val nb = Notebook(title = "t", pages = listOf(page))
        val c = AiLasso.content(page, all, oneLine)!!
        val s = AiLasso.place(nb, page, c, 300f, true)
        assertTrue(s.y > c.region.bottom && s.y < c.region.bottom + 60f)
        assertFalse(s.nextPage)
    }

    @Test fun solutionNeverCoversWorkBelow() {
        val below = page.copy(strokes = page.strokes + ink("next", 100f, 230f, 600f, 40f))
        val c = AiLasso.content(below, all, oneLine)!!
        val s = AiLasso.place(Notebook(title = "t", pages = listOf(below)), below, c, 300f, true)
        assertTrue("starts below the next question: ${s.y}", s.y > 270f)
    }

    @Test fun pageGrowsForALongSolution() {
        val low = Page(strokes = listOf(ink("q", 100f, 1330f)))
        val c = AiLasso.content(low, box(80f, 1310f, 160f, 1380f), oneLine)!!
        val s = AiLasso.place(Notebook(title = "t", pages = listOf(low)), low, c, 600f, true)
        assertTrue(s.pageHeight > low.height)
        assertFalse(s.nextPage)
    }

    @Test fun solutionsAreWideEnoughToRead() {
        val right = Page(strokes = listOf(ink("q", 900f, 300f)))
        val (x, w) = AiLasso.span(AiLasso.content(right, box(880f, 280f, 960f, 360f), oneLine)!!)
        assertTrue(w >= 759f && x + w <= 1000f)
    }

    @Test fun anEarlierSolutionIsNotSentAsWork() {
        val p = Page(images = listOf(com.advnotes.app.model.ImageBox(id = AiLasso.SOLUTION_PREFIX + "1", asset = "a.png", x = 80f, y = 80f, w = 300f, h = 200f)))
        assertNull(AiLasso.content(p, all, oneLine))
    }

    @Test fun freeSpace() {
        val used = BooleanArray(100) { it in 20..29 || it in 35..39 }
        assertEquals(0, AiLasso.freeTop(used, 0, 20))
        assertEquals(40, AiLasso.freeTop(used, 15, 10))
        assertEquals(15, AiLasso.freeTop(used, 15, 5))
        assertEquals(30, AiLasso.freeTop(used, 16, 5))
        assertNull(AiLasso.freeTop(used, 50, 80))
    }

    @Test fun instructionsAreSentButCannotUnlockHints() {
        val s = AiLasso.system("A-level Maths, Edexcel.")
        assertTrue(s.contains("A-level Maths, Edexcel."))
        assertTrue(s.contains("never state the answer"))
        assertFalse(AiLasso.system("").contains("<student_instructions>"))
    }
}
