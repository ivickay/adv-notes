package com.advnotes.app.ink

import com.advnotes.app.model.source
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.PAGE_WIDTH
import com.advnotes.app.model.Page
import com.advnotes.app.model.PaperColor
import com.advnotes.app.model.PaperStyle
import java.io.ByteArrayOutputStream

/** Renders whole pages off-screen (white, no ruling) for the AI: search, practice tests, marking. */
object PageRender {
    fun bitmap(nb: Notebook, p: Page, scale: Float = 1.2f): Bitmap {
        val bmp = Bitmap.createBitmap((PAGE_WIDTH * scale).toInt(), (p.height * scale).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        c.scale(scale, scale)
        val bg = p.background?.let { Backgrounds.renderNow(nb.id, it, 1400) }
        StrokeRenderer(1f).drawPage(c, p, PaperStyle.PLAIN, PaperColor.WHITE, background = bg,
            images = { Backgrounds.renderNow(nb.id, it.source, 800) })
        return bmp
    }

    fun jpeg(nb: Notebook, p: Page, scale: Float = 1.2f): ByteArray {
        val bmp = bitmap(nb, p, scale)
        return ByteArrayOutputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it); bmp.recycle(); it.toByteArray() }
    }
}
