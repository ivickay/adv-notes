package com.advnotes.app.editor

import android.annotation.SuppressLint
import android.util.Base64
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import com.advnotes.app.AdvNotesApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive

/**
 * Draws a solution (simple HTML with SVG diagrams) as handwriting: assets/solution/page.html lays it
 * out in a hidden WebView and returns a see-through PNG. Works offline; the page's content policy
 * blocks the network and any script in the solution.
 */
object SolutionRenderer {
    /** [height] is in page units, for the width asked for. */
    class Sheet(val png: ByteArray, val height: Float)

    /** Tests (Robolectric has no real WebView) draw something simple instead. */
    @androidx.annotation.VisibleForTesting
    var override: ((html: String, width: Int) -> Sheet)? = null

    private val lock = Mutex()
    private const val TIMEOUT = 25_000L

    internal class Bridge(val result: CompletableDeferred<Sheet>) {
        @JavascriptInterface
        fun done(png: String, height: Double, error: String) {
            if (error.isNotEmpty() || png.isEmpty()) result.completeExceptionally(IllegalStateException(error.ifEmpty { "nothing drawn" }))
            else runCatching { Sheet(Base64.decode(png, Base64.DEFAULT), height.toFloat()) }
                .fold({ result.complete(it) }, { result.completeExceptionally(it) })
        }
    }

    /** Throws when the page can't be drawn (no WebView, broken HTML, timeout). */
    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    suspend fun draw(html: String, width: Int, dark: Boolean): Sheet {
        override?.let { return it(html, width) }
        return lock.withLock {
            withContext(Dispatchers.Main) {
                val result = CompletableDeferred<Sheet>()
                val web = WebView(AdvNotesApp.instance)
                try {
                    web.settings.apply {
                        javaScriptEnabled = true
                        blockNetworkLoads = true
                        textZoom = 100   // the phone's font size must not change the layout
                    }
                    web.addJavascriptInterface(Bridge(result), "Page")
                    val call = "start(${JsonPrimitive(html)}, $width, 2, $dark)"
                    web.webViewClient = object : WebViewClient() {
                        private var started = false
                        override fun onPageFinished(view: WebView, url: String?) {
                            if (!started) { started = true; view.evaluateJavascript(call, null) }
                        }
                        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                            result.completeExceptionally(IllegalStateException("the page renderer stopped"))
                            return true
                        }
                    }
                    // Never shown, but it needs a size to lay anything out.
                    web.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.EXACTLY))
                    web.layout(0, 0, width, 1400)
                    web.loadUrl("file:///android_asset/solution/page.html")
                    withTimeout(TIMEOUT) { result.await() }
                } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                    throw IllegalStateException("drawing timed out")
                } finally {
                    web.destroy()
                }
            }
        }
    }
}
