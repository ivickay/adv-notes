package com.advnotes.app.ink

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.model.PageBackground
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Renders imported page backgrounds (PDF pages or images) to bitmaps, with an in-memory cache.
 * The editor asks asynchronously ([get]) and is called back when a render finishes; export and AI
 * crops use [renderNow].
 */
object Backgrounds {
    /** Widest render in pixels. Enough for crisp text when zoomed in ~2x on a tablet. */
    const val RENDER_WIDTH = 2000
    /**
     * Pages are rendered no larger than they are shown: at full size a page is 23 MB, and zoomed out far enough to
     * see five or more of them they used to push each other out of the cache and be rendered again, for ever.
     */
    private val TIERS = intArrayOf(512, 1024, 1440, RENDER_WIDTH)
    private const val MB = 1024 * 1024

    private class Pictures(bytes: Int) : LruCache<String, Bitmap>(bytes) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
    private val cache = Pictures((Runtime.getRuntime().maxMemory() / 3).coerceIn(96L * MB, 192L * MB).toInt())
    /** The smallest size of each page outlives the larger ones, so there is always something to show. */
    private val previews = Pictures(48 * MB)
    private val pending = HashSet<String>()
    private val renderedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** How many pictures were rendered so far, for tests. */
    @Volatile var renders = 0; private set
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private fun key(notebookId: String, bg: PageBackground) = "$notebookId/${bg.asset}#${bg.pdfPage}" + if (bg.rotation != 0) "r${bg.rotation}" else ""

    fun file(notebookId: String, bg: PageBackground): File = AdvNotesApp.instance.repo.assetFile(notebookId, bg.asset)

    private fun cacheFor(tier: Int) = if (tier == TIERS[0]) previews else cache

    /**
     * The picture for showing it [width] px wide. While the right size is being rendered it is the nearest one there
     * is, or null the first time; [onReady] then runs on the main thread.
     */
    fun get(notebookId: String, bg: PageBackground, width: Int = RENDER_WIDTH, onReady: () -> Unit): Bitmap? {
        val k = key(notebookId, bg)
        val tier = TIERS.firstOrNull { it >= width } ?: RENDER_WIDTH
        cacheFor(tier).get("$k@$tier")?.let { return it }
        val other = TIERS.filter { it != tier }.sortedBy { if (it > tier) it - tier else 10_000 + tier - it }.firstNotNullOfOrNull { cacheFor(it).get("$k@$it") }
        if (other == null && tier != TIERS[0]) request(notebookId, bg, TIERS[0], onReady)
        request(notebookId, bg, tier, onReady)
        return other
    }

    /** Waits until the picture for [width] is there, asking for it if need be. */
    suspend fun await(notebookId: String, bg: PageBackground, width: Int) {
        val tier = TIERS.firstOrNull { it >= width } ?: RENDER_WIDTH
        while (cacheFor(tier).get(key(notebookId, bg) + "@$tier") == null) { get(notebookId, bg, width) {}; kotlinx.coroutines.delay(12) }
    }

    private fun request(notebookId: String, bg: PageBackground, tier: Int, onReady: () -> Unit) {
        val k = key(notebookId, bg) + "@$tier"
        // Rendered a moment ago and gone already: there is no room for it now, so don't go round in circles.
        if (android.os.SystemClock.elapsedRealtime() - (renderedAt[k] ?: -10_000L) < 1500) return
        synchronized(pending) { if (!pending.add(k)) return }
        executor.execute {
            val bmp = runCatching { render(file(notebookId, bg), bg.pdfPage, tier, bg.rotation) }.getOrNull()
            renders++
            if (bmp != null) { renderedAt[k] = android.os.SystemClock.elapsedRealtime(); cacheFor(tier).put(k, bmp) }
            synchronized(pending) { pending.remove(k) }
            if (bmp != null) main.post(onReady)
        }
    }

    // Small renders for the page sidebar: their own cache and thread, so they never delay or evict page renders.
    private val thumbCache = Pictures(24 * MB)
    private val thumbPending = HashSet<String>()
    private val thumbExecutor = Executors.newSingleThreadExecutor()

    /** Cached small bitmap of the background, or null while it renders ([onReady] runs on the main thread). */
    fun getThumb(notebookId: String, bg: PageBackground, width: Int, onReady: () -> Unit): Bitmap? {
        val k = key(notebookId, bg) + "@$width"
        thumbCache.get(k)?.let { return it }
        synchronized(thumbPending) { if (!thumbPending.add(k)) return null }
        thumbExecutor.execute {
            val bmp = runCatching { render(file(notebookId, bg), bg.pdfPage, width, bg.rotation) }.getOrNull()
            synchronized(thumbPending) { thumbPending.remove(k) }
            if (bmp != null) { thumbCache.put(k, bmp); main.post(onReady) }
        }
        return null
    }

    /** Synchronous render (call off the main thread). */
    fun renderNow(notebookId: String, bg: PageBackground, width: Int = RENDER_WIDTH): Bitmap? {
        for (t in TIERS) if (t >= width) cacheFor(t).get(key(notebookId, bg) + "@$t")?.let { return it }
        return runCatching { render(file(notebookId, bg), bg.pdfPage, width, bg.rotation) }.getOrNull()
    }

    /** The picture about [width] px wide (a PDF page exactly), turned by [rotation] degrees clockwise. */
    fun render(f: File, pdfPage: Int, width: Int, rotation: Int = 0): Bitmap? {
        if (!f.exists()) return null
        if (pdfPage < 0) {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, opts)
            var sample = 1
            while (opts.outWidth / (sample * 2) >= width) sample *= 2
            val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            return if (rotation == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { setRotate(rotation.toFloat()) }, true)
        }
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                if (pdfPage >= r.pageCount) return null
                r.openPage(pdfPage).use { p ->
                    val h = (width.toFloat() * (if (rotation % 180 == 0) p.height.toFloat() / p.width else p.width.toFloat() / p.height)).roundToInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    val turn = if (rotation == 0) null else Matrix().apply {
                        // Turned about the origin, pushed back into view, then scaled to the bitmap.
                        setRotate(rotation.toFloat())
                        postTranslate(if (rotation == 90) p.height.toFloat() else if (rotation == 180) p.width.toFloat() else 0f,
                            if (rotation == 180) p.height.toFloat() else if (rotation == 270) p.width.toFloat() else 0f)
                        val k = width / (if (rotation % 180 == 0) p.width else p.height).toFloat()
                        postScale(k, k)
                    }
                    p.render(bmp, null, turn, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return bmp
                }
            }
        }
    }

    /** Page sizes of a PDF as (width, height) in points. */
    fun pdfPageSizes(f: File): List<Pair<Int, Int>> =
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r -> (0 until r.pageCount).map { i -> r.openPage(i).use { it.width to it.height } } }
        }

    fun clear() { cache.evictAll(); previews.evictAll(); thumbCache.evictAll(); renderedAt.clear() }

}
